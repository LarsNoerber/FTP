package de.ftpdeploy

import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.vfs.VirtualFile
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPSClient
import org.apache.commons.net.ftp.FTPFile
import net.schmizz.sshj.SSHClient
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.net.URI
import java.net.http.*
import java.time.Duration
import java.util.Base64

internal object MappingComparator {
    data class Difference(val file: VirtualFile, val target: String, val status: String)

    fun compare(files: List<VirtualFile>, profile: FtpSettings.Profile, password: String,
                indicator: ProgressIndicator, isCurrent: () -> Boolean = { true }): List<Difference> {
        FtpSettings.instance.requireDeploymentEnabled()
        val differences = mutableListOf<Difference>()
        fun inspect(file: VirtualFile, remoteHash: ByteArray?, status: String = "New", remoteSize: Long? = null) {
            val target = FtpUploader.targetPath(file, profile)
            if (!isCurrent()) throw com.intellij.openapi.progress.ProcessCanceledException()
            if (remoteHash == null) {
                differences.add(Difference(file, target, status))
                DeploymentFileState.instance.observedDifference(file, profile, DeploymentFileState.Status.NEW, refreshView = false)
            }
            else if (remoteSize != null && remoteSize != Files.size(Path.of(file.path))) {
                differences.add(Difference(file, target, "Changed"))
                DeploymentFileState.instance.observedDifference(file, profile, DeploymentFileState.Status.CHANGED, refreshView = false)
            } else {
                val before = DeploymentFileState.capture(file)
                val localHash = Files.newInputStream(Path.of(file.path)).use { hash(it, indicator) }
                if (!isCurrent()) throw com.intellij.openapi.progress.ProcessCanceledException()
                if (!localHash.contentEquals(remoteHash)) {
                    differences.add(Difference(file, target, "Changed"))
                    DeploymentFileState.instance.observedDifference(file, profile, DeploymentFileState.Status.CHANGED, refreshView = false)
                } else if (before == DeploymentFileState.capture(file))
                    DeploymentFileState.instance.record(file, profile, before.copy(source = "comparison"), refreshView = false)
            }
        }
        indicator.isIndeterminate = false
        fun progress(index: Int) {
            indicator.checkCanceled()
            FtpSettings.instance.requireDeploymentEnabled()
            if (!isCurrent()) throw com.intellij.openapi.progress.ProcessCanceledException()
            indicator.text = "Comparing ${files.size} mapped files"
            indicator.text2 = "${index + 1} of ${files.size}"
            indicator.fraction = (index + 1).toDouble() / files.size.coerceAtLeast(1)
        }
        try {
        when (profile.protocol) {
            "SFTP" -> {
                val ssh = SSHClient()
                try {
                    ssh.connectTimeout = 10_000; ssh.timeout = 30_000; ssh.loadKnownHosts()
                    ssh.connect(profile.host, profile.port); ssh.authPassword(RemoteSupport.user(profile), password)
                    ssh.newSFTPClient().use { sftp ->
                        files.forEachIndexed { index, file ->
                            progress(index)
                            val temp = Files.createTempFile("ftp-sync-", ".tmp")
                            try {
                                try {
                                    val size = sftp.stat(FtpUploader.targetPath(file, profile)).size
                                    if (size != Files.size(Path.of(file.path))) { inspect(file, ByteArray(0), "Changed", size); return@forEachIndexed }
                                    sftp.get(FtpUploader.targetPath(file, profile), temp.toString())
                                }
                                catch (ex: net.schmizz.sshj.sftp.SFTPException) {
                                    if (ex.statusCode.toString() == "NO_SUCH_FILE") { inspect(file, null); return@forEachIndexed }
                                    if (ex.statusCode.toString() == "PERMISSION_DENIED") { inspect(file, null, "Missing or unreadable"); return@forEachIndexed }
                                    throw ex
                                }
                                inspect(file, Files.newInputStream(temp).use { hash(it, indicator) })
                            } finally { Files.deleteIfExists(temp) }
                        }
                    }
                } finally { ssh.close() }
            }
            "WebDAV" -> {
                val configured = profile.webServerUrl.ifBlank { profile.host }
                val base = (if (configured.startsWith("http://") || configured.startsWith("https://")) configured else "https://$configured").trimEnd('/')
                val auth = Base64.getEncoder().encodeToString("${profile.username}:$password".toByteArray())
                val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                files.forEachIndexed { index, file ->
                    progress(index)
                    val path = FtpUploader.targetPath(file, profile).split('/').filter { it.isNotBlank() }
                        .joinToString("/") { java.net.URLEncoder.encode(it, Charsets.UTF_8).replace("+", "%20") }
                    val request = HttpRequest.newBuilder(URI.create("$base/$path")).timeout(Duration.ofMinutes(5))
                        .header("Authorization", "Basic $auth").header("Accept-Encoding", "identity").GET().build()
                    // Stream the body straight into the hash (no temp file) and skip the
                    // download entirely when the reported size already differs.
                    val response = http.send(request, HttpResponse.BodyHandlers.ofInputStream())
                    response.body().use { body ->
                        when {
                            response.statusCode() == 404 -> inspect(file, null)
                            response.statusCode() == 403 -> inspect(file, null, "Missing or unreadable")
                            response.statusCode() in 200..299 -> {
                                val reported = response.headers().firstValueAsLong("Content-Length")
                                if (reported.isPresent && reported.asLong != Files.size(Path.of(file.path)))
                                    inspect(file, ByteArray(0), "Changed", reported.asLong)
                                else inspect(file, hash(body, indicator))
                            }
                            else -> error("Comparison failed: HTTP ${response.statusCode()} for ${FtpUploader.targetPath(file, profile)}")
                        }
                    }
                }
            }
            else -> {
                val ftp: FTPClient = if (profile.protocol == "FTPS") FTPSClient(false) else FTPClient()
                ftp.setAutodetectUTF8(true)
                try {
                    ftp.connectTimeout = 10_000; ftp.defaultTimeout = 30_000; ftp.dataTimeout = Duration.ofSeconds(30)
                    ftp.connect(profile.host, profile.port)
                    check(ftp.login(if (profile.anonymous) "anonymous" else profile.username, if (profile.anonymous) "" else password)) { "FTP login failed: ${ftp.replyString}" }
                    if (ftp is FTPSClient) { ftp.execPBSZ(0); ftp.execPROT("P") }
                    ftp.enterLocalPassiveMode()
                    check(ftp.setFileType(org.apache.commons.net.ftp.FTP.BINARY_FILE_TYPE)) { "Cannot set binary transfer mode." }
                    check(ftp.changeWorkingDirectory(profile.rootPath.ifBlank { "/" })) { "Remote root not found." }
                    val directories = mutableMapOf<String, List<FTPFile>?>()
                    fun entries(directory: String): List<FTPFile>? {
                        if (directories.containsKey(directory)) return directories[directory]
                        if (directory.isNotEmpty()) {
                            val parent = directory.substringBeforeLast('/', "")
                            val name = directory.substringAfterLast('/')
                            val entry = entries(parent)?.firstOrNull { it.name == name }
                            if (entry == null) { directories[directory] = null; return null }
                            check(entry.isDirectory) { "Expected a server directory: $directory" }
                        }
                        val listing = ftp.listFiles(directory.ifBlank { "." }).toList()
                        check(ftp.replyCode in 200..299) { "Cannot read remote directory $directory: ${ftp.replyString}" }
                        directories[directory] = listing
                        return listing
                    }
                    files.forEachIndexed { index, file ->
                        progress(index)
                        val relative = FtpUploader.targetPath(file, profile, "")
                        val entry = entries(relative.substringBeforeLast('/', ""))?.firstOrNull { it.name == relative.substringAfterLast('/') }
                        if (entry == null) inspect(file, null)
                        else {
                            check(entry.isFile) { "Expected a regular remote file: $relative" }
                            if (entry.size != Files.size(Path.of(file.path))) { inspect(file, ByteArray(0), "Changed", entry.size); return@forEachIndexed }
                            val input = ftp.retrieveFileStream(relative)
                            if (input == null && ftp.replyCode == 550) {
                                inspect(file, null, "Missing or unreadable")
                                return@forEachIndexed
                            }
                            check(input != null) { "Cannot read remote file $relative: ${ftp.replyString}" }
                            val remoteHash = input.use { hash(it, indicator) }
                            check(ftp.completePendingCommand()) { "Could not finish comparison of $relative: ${ftp.replyString}" }
                            inspect(file, remoteHash)
                        }
                    }
                } finally { if (ftp.isConnected) ftp.disconnect() }
            }
        }
        } finally {
            // Invalidate only mapping roots containing compared files.
            DeploymentFileState.refresh(files)
        }
        return differences
    }

    private fun hash(input: InputStream, indicator: ProgressIndicator): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            indicator.checkCanceled()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest()
    }
}

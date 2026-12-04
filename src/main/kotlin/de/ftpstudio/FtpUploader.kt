package de.ftpdeploy

import com.intellij.openapi.vfs.VirtualFile
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPSClient
import net.schmizz.sshj.SSHClient
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64

object FtpUploader {
    data class UploadedFile(val localPath: String, val serverPath: String, val verifiedBytes: Long)
    fun upload(selection: VirtualFile, profile: FtpSettings.Profile, password: String,
               isCancelled: () -> Boolean = { false }, onFile: (VirtualFile, Int, Int) -> Unit = { _, _, _ -> }): List<UploadedFile> {
        return uploadFiles(listOf(selection), profile, password, isCancelled, onFile)
    }

    internal fun candidates(selection: VirtualFile, profile: FtpSettings.Profile,
                            onDirectory: ((VirtualFile) -> Unit)? = null): List<VirtualFile> =
        mutableListOf<VirtualFile>().also { collect(selection, profile, it, onDirectory) }

    internal fun uploadFiles(selections: List<VirtualFile>, profile: FtpSettings.Profile, password: String,
        isCancelled: () -> Boolean, onFile: (VirtualFile, Int, Int) -> Unit): List<UploadedFile> {
        FtpSettings.instance.requireDeploymentEnabled()
        require(selections.isNotEmpty() && selections.all {
            it.isValid && it.isInLocalFileSystem && matchingMapping(it, profile) != null
        }) { "Upload selection is outside the configured local mapping folders. No files were uploaded." }
        var current: VirtualFile? = null
        try {
            return performUpload(selections, profile, password, isCancelled) { file, index, total ->
                current = file
                onFile(file, index, total)
            }
        } catch (cancel: com.intellij.openapi.progress.ProcessCanceledException) { throw cancel }
        catch (ex: Exception) {
            if (!isCancelled() && FtpSettings.instance.isDeploymentEnabled()) {
                val failed = current ?: selections.asSequence().flatMap { candidates(it, profile).asSequence() }
                    .firstOrNull { matchingMapping(it, profile) != null }
                if (failed != null) DeploymentFileState.instance.failed(failed, profile, ex)
            }
            throw ex
        }
    }

    private fun performUpload(selections: List<VirtualFile>, profile: FtpSettings.Profile, password: String,
        isCancelled: () -> Boolean, onFile: (VirtualFile, Int, Int) -> Unit): List<UploadedFile> {
        checkTransferEnabled(isCancelled)
        val files = selections.flatMap { candidates(it, profile) }.distinctBy { it.path }
        require(files.isNotEmpty()) { "No uploadable files selected." }
        // Validate every destination before connecting, so a folder upload cannot
        // partially succeed before encountering a file outside the mappings.
        files.forEach { targetPath(it, profile) }

        if (profile.protocol == "SFTP") {
            return uploadSftp(files, profile, password, isCancelled, onFile)
        }
        if (profile.protocol == "WebDAV") {
            return uploadWebDav(files, profile, password, isCancelled, onFile)
        }
        val uploaded = mutableListOf<UploadedFile>()
        val client: FTPClient = if (profile.protocol == "FTPS") FTPSClient(false) else FTPClient()
        client.setAutodetectUTF8(true)
        try {
            checkTransferEnabled(isCancelled)
            client.connectTimeout = 10_000
            client.defaultTimeout = 10_000
            client.dataTimeout = java.time.Duration.ofSeconds(30)
            client.connect(profile.host, profile.port)
            check(client.login(if (profile.anonymous) "anonymous" else profile.username,
                if (profile.anonymous) "" else password)) { "FTP login failed: ${client.replyString}" }
            if (client is FTPSClient) { client.execPBSZ(0); client.execPROT("P") }; client.enterLocalPassiveMode()
            client.setFileType(FTP.BINARY_FILE_TYPE)
            val root = profile.rootPath.ifBlank { "/" }
            check(client.changeWorkingDirectory(root)) { "Remote root path not found: $root" }
            FtpConnectionState.instance.setConnected(true)
            for ((index, file) in files.withIndex()) {
                if (isCancelled()) break
                checkTransferEnabled(isCancelled)
                onFile(file, index + 1, files.size)
                val remoteRelative = targetPath(file, profile, "")
                val directory = remoteRelative.substringBeforeLast('/', "")
                // Each file starts at the configured root; ensureDirectory leaves
                // the connection in this file's destination directory.
                check(client.changeWorkingDirectory(root)) { "Cannot return to remote root: $root (${client.replyString})" }
                ensureDirectory(client, directory)
                val actualDirectory = client.printWorkingDirectory()
                    ?: error("FTP server did not confirm the destination directory: ${client.replyString}")
                val uploadStamp = DeploymentFileState.capture(file)
                val expectedSize = java.nio.file.Files.size(java.nio.file.Path.of(file.path))
                checkTransferEnabled(isCancelled)
                file.inputStream.use { input ->
                    check(client.storeFile(remoteRelative.substringAfterLast('/'), input)) {
                        "Upload failed for ${file.name}: ${client.replyString}"
                    }
                }
                checkTransferEnabled(isCancelled)
                val actualTarget = actualDirectory.trimEnd('/') + "/" + remoteRelative.substringAfterLast('/')
                val remoteName = remoteRelative.substringAfterLast('/')
                val remoteFile = client.mlistFile(remoteName)
                    ?: client.listFiles(remoteName).singleOrNull { it.name == remoteName && it.isFile }
                check(remoteFile != null && remoteFile.isFile) {
                    "Upload could not be verified: $actualTarget was not found on the server. ${client.replyString}"
                }
                verifySize(actualTarget, expectedSize, remoteFile.size)
                DeploymentFileState.instance.record(file, profile, uploadStamp)
                uploaded.add(UploadedFile(file.path, actualTarget, expectedSize))
            }
            return uploaded
        } catch (e: Exception) {
            FtpConnectionState.instance.setConnected(false)
            throw e
        } finally {
            if (client.isConnected) {
                try { client.logout() } catch (_: Exception) { }
                try { client.disconnect() } catch (_: Exception) { }
            }
        }
    }

    private fun uploadSftp(files: List<VirtualFile>, profile: FtpSettings.Profile,
                           password: String, isCancelled: () -> Boolean, onFile: (VirtualFile, Int, Int) -> Unit): List<UploadedFile> {
        val uploaded = mutableListOf<UploadedFile>()
        val ssh = SSHClient()
        try {
            checkTransferEnabled(isCancelled)
            ssh.connectTimeout = 10_000; ssh.timeout = 30_000; ssh.loadKnownHosts()
            ssh.connect(profile.host, profile.port)
            ssh.authPassword(if (profile.anonymous) "anonymous" else profile.username, password)
            val sftp = ssh.newSFTPClient()
            try {
                val root = profile.rootPath.ifBlank { "/" }
                for ((index, file) in files.withIndex()) {
                    if (isCancelled()) break
                    checkTransferEnabled(isCancelled)
                    onFile(file, index + 1, files.size)
                    val target = targetPath(file, profile, root)
                    val parent = target.substringBeforeLast('/', root)
                    sftp.mkdirs(parent)
                    val uploadStamp = DeploymentFileState.capture(file)
                    val expectedSize = java.nio.file.Files.size(java.nio.file.Path.of(file.path))
                    checkTransferEnabled(isCancelled)
                    sftp.put(file.path, target)
                    checkTransferEnabled(isCancelled)
                    verifySize(target, expectedSize, sftp.stat(target).size)
                    DeploymentFileState.instance.record(file, profile, uploadStamp)
                    uploaded.add(UploadedFile(file.path, target, expectedSize))
                }
            } finally { sftp.close() }
            FtpConnectionState.instance.setConnected(true)
            return uploaded
        } catch (e: Exception) {
            FtpConnectionState.instance.setConnected(false)
            throw e
        } finally {
            try { ssh.disconnect() } catch (_: Exception) { }
            try { ssh.close() } catch (_: Exception) { }
        }
    }

    private fun uploadWebDav(files: List<VirtualFile>, profile: FtpSettings.Profile,
                             password: String, isCancelled: () -> Boolean, onFile: (VirtualFile, Int, Int) -> Unit): List<UploadedFile> {
        val uploaded = mutableListOf<UploadedFile>()
        val configuredBase = profile.webServerUrl.ifBlank { profile.host }
        val base = (if (configuredBase.startsWith("http://") || configuredBase.startsWith("https://")) configuredBase else "https://$configuredBase")
            .trimEnd('/') + "/" + profile.rootPath.trim('/')
        val auth = Base64.getEncoder().encodeToString("${profile.username}:$password".toByteArray())
        val http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(15)).build()
        val knownDirectories = HashSet<String>()
        for ((index, file) in files.withIndex()) {
            if (isCancelled()) break
            checkTransferEnabled(isCancelled)
            onFile(file, index + 1, files.size)
            val path = targetPath(file, profile, "").split('/').filter { it.isNotBlank() }.joinToString("/") { java.net.URLEncoder.encode(it, Charsets.UTF_8).replace("+", "%20") }
            val segments = path.split('/')
            for (depth in 1 until segments.size) {
                checkTransferEnabled(isCancelled)
                val directory = base.trimEnd('/') + "/" + segments.take(depth).joinToString("/")
                if (!knownDirectories.add(directory)) continue
                val mkdir = HttpRequest.newBuilder(URI.create(directory)).timeout(java.time.Duration.ofSeconds(30))
                    .header("Authorization", "Basic $auth").method("MKCOL", HttpRequest.BodyPublishers.noBody()).build()
                val result = http.send(mkdir, HttpResponse.BodyHandlers.discarding())
                check(result.statusCode() in 200..299 || result.statusCode() == 405) { "Cannot create WebDAV directory: HTTP ${result.statusCode()}" }
            }
            val uri = URI.create("${base.trimEnd('/')}/$path")
            val localPath = java.nio.file.Path.of(file.path)
            val uploadStamp = DeploymentFileState.capture(file)
            val expectedSize = java.nio.file.Files.size(localPath)
            checkTransferEnabled(isCancelled)
            val request = HttpRequest.newBuilder(uri).timeout(java.time.Duration.ofMinutes(5))
                .header("Authorization", "Basic $auth")
                .PUT(HttpRequest.BodyPublishers.ofFile(localPath)).build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofString())
            check(response.statusCode() in 200..299) { "WebDAV upload failed (${response.statusCode()}): ${response.body().take(300)}" }
            checkTransferEnabled(isCancelled)
            val verification = HttpRequest.newBuilder(uri).timeout(java.time.Duration.ofSeconds(30))
                .header("Authorization", "Basic $auth").header("Accept-Encoding", "identity")
                .method("HEAD", HttpRequest.BodyPublishers.noBody()).build()
            val result = http.send(verification, HttpResponse.BodyHandlers.discarding())
            check(result.statusCode() in 200..299) { "Upload could not be verified: HTTP ${result.statusCode()} for $uri" }
            val remoteSize = result.headers().firstValueAsLong("Content-Length")
            check(remoteSize.isPresent) { "Upload could not be verified: server did not report the file size for $uri" }
            verifySize(uri.toString(), expectedSize, remoteSize.asLong)
            DeploymentFileState.instance.record(file, profile, uploadStamp)
            uploaded.add(UploadedFile(file.path, uri.toString(), expectedSize))
        }
        FtpConnectionState.instance.setConnected(true)
        return uploaded
    }

    private fun checkTransferEnabled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw com.intellij.openapi.progress.ProcessCanceledException()
        FtpSettings.instance.requireDeploymentEnabled()
    }

    private fun verifySize(target: String, expected: Long, actual: Long) {
        check(expected == actual) {
            "Upload verification failed for $target: local file has $expected bytes, server file has $actual bytes."
        }
    }

    internal fun matchingMapping(file: VirtualFile, profile: FtpSettings.Profile): FtpSettings.Mapping? {
        val local = normalize(file.path)
        val ignoreCase = java.io.File.separatorChar == '\\'
        return profile.mappings.filter { mapping ->
            val source = normalize(mapping.localPath)
            mapping.localPath.isNotBlank() && (local.equals(source, ignoreCase) || local.startsWith("$source/", ignoreCase))
        }.maxByOrNull { normalize(it.localPath).length }
    }

    internal fun targetPath(file: VirtualFile, profile: FtpSettings.Profile, root: String = profile.rootPath.ifBlank { "/" }): String {
        val mapping = matchingMapping(file, profile)
        require(mapping != null) {
            "File is outside the configured local mapping folders: ${file.path}\n" +
                "Add a mapping for its parent folder under Deployment > Mappings. No files were uploaded."
        }
        val relative = normalize(file.path).substring(normalize(mapping.localPath).length).trimStart('/')
        require(relative.isNotBlank()) { "The local mapping source must be a folder, not a file: ${mapping.localPath}" }
        return listOf(root.trim('/'), mapping.deploymentPath.trim('/'), relative)
            .filter { it.isNotBlank() }.joinToString("/")
            .let { if (root.startsWith('/')) "/$it" else it }
    }

    internal fun isExcluded(file: VirtualFile, profile: FtpSettings.Profile): Boolean {
        var current: VirtualFile? = file
        val ignoreCase = java.io.File.separatorChar == '\\'
        while (current != null) {
            val path = current.path.replace('\\', '/')
            val name = current.name
            if (profile.excludedPaths.any { excluded ->
                val pattern = excluded.trim().replace('\\', '/').trimEnd('/')
                pattern.isNotEmpty() && (path.equals(pattern, ignoreCase) || name.equals(pattern, ignoreCase))
            }) return true
            current = current.parent
        }
        return false
    }

    private fun collect(file: VirtualFile, profile: FtpSettings.Profile, into: MutableList<VirtualFile>,
                        onDirectory: ((VirtualFile) -> Unit)? = null) {
        if (isExcluded(file, profile)) return
        if (file.isDirectory) {
            onDirectory?.invoke(file)
            file.children.forEach { collect(it, profile, into, onDirectory) }
        } else if (file.isValid) into.add(file)
    }

    private fun normalize(path: String) = path.replace('\\', '/').trimEnd('/')

    private fun ensureDirectory(client: FTPClient, path: String) {
        if (path.isBlank()) return
        for (part in path.split('/').filter { it.isNotBlank() }) {
            FtpSettings.instance.requireDeploymentEnabled()
            if (!client.changeWorkingDirectory(part)) {
                check(client.makeDirectory(part) && client.changeWorkingDirectory(part)) {
                    "Cannot create remote directory: $part (${client.replyString})"
                }
            }
        }
    }
}

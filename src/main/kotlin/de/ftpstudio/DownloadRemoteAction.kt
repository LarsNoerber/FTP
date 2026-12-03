package de.ftpdeploy

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import org.apache.commons.net.ftp.FTPSClient
import org.apache.commons.net.ftp.FTPClient
import net.schmizz.sshj.SSHClient
import java.io.FileOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64

class DownloadRemoteAction(private val actionText: String = "Download from Deployment Server…") : AnAction(actionText) {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val profile = FtpSettings.instance.ensureProfile().copy()
        val remote = Messages.showInputDialog(project, "Remote path (relative to server root):", "Download from ${profile.name}", null) ?: return
        val local = Messages.showInputDialog(project, "Save to local file:", "Download from ${profile.name}", null, remote.substringAfterLast('/'), null) ?: return
        val password = FtpSettings.instance.password(profile) ?: ""
        object : Task.Backgroundable(project, "Downloading ${remote.substringAfterLast('/')}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    download(profile, password, remote, local)
                    FtpConnectionState.instance.setConnected(true)
                    com.intellij.openapi.application.invokeLater { Messages.showInfoMessage(project, "Downloaded to $local", "FTP Deploy") }
                } catch (ex: Exception) {
                    FtpConnectionState.instance.setConnected(false)
                    com.intellij.openapi.application.invokeLater { Messages.showErrorDialog(project, ex.message ?: "Download failed.", "FTP Deploy") }
                }
            }
        }.queue()
    }

    internal fun download(profile: FtpSettings.Profile, password: String, remote: String, local: String) {
        val path = listOf(profile.rootPath.trim('/'), remote.trim('/')).filter { it.isNotBlank() }.joinToString("/").let { if (profile.rootPath.startsWith('/')) "/$it" else it }
        java.io.File(local).absoluteFile.parentFile?.mkdirs()
        when (profile.protocol) {
            "SFTP" -> {
                val ssh = SSHClient()
                try { ssh.connectTimeout = 10_000; ssh.timeout = 30_000; ssh.loadKnownHosts(); ssh.connect(profile.host, profile.port); ssh.authPassword(profile.username, password); ssh.newSFTPClient().use { it.get(path, local) } }
                finally { ssh.disconnect() }
            }
            "WebDAV" -> {
                val configuredBase = profile.webServerUrl.ifBlank { profile.host }
                val relative = path.removePrefix(profile.rootPath).trimStart('/')
                val base = (if (configuredBase.startsWith("http://") || configuredBase.startsWith("https://")) configuredBase else "https://$configuredBase")
                    .trimEnd('/') + "/" + profile.rootPath.trim('/') + "/" + relative
                val auth = Base64.getEncoder().encodeToString("${profile.username}:$password".toByteArray())
                val req = HttpRequest.newBuilder(URI.create(base)).timeout(java.time.Duration.ofMinutes(5)).header("Authorization", "Basic $auth").GET().build()
                val res = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build().send(req, HttpResponse.BodyHandlers.ofFile(java.nio.file.Path.of(local)))
                check(res.statusCode() in 200..299) { "WebDAV download failed: HTTP ${res.statusCode()}" }
            }
            else -> {
                val ftp: FTPClient = if (profile.protocol == "FTPS") FTPSClient(false) else FTPClient()
                try {
                    ftp.connectTimeout = 10_000; ftp.defaultTimeout = 30_000; ftp.dataTimeout = java.time.Duration.ofSeconds(30); ftp.connect(profile.host, profile.port)
                    check(ftp.login(if (profile.anonymous) "anonymous" else profile.username, if (profile.anonymous) "" else password)) { "FTP login failed: ${ftp.replyString}" }
                    if (ftp is FTPSClient) { ftp.execPBSZ(0); ftp.execPROT("P") }; ftp.enterLocalPassiveMode(); ftp.setFileType(org.apache.commons.net.ftp.FTP.BINARY_FILE_TYPE)
                    check(ftp.changeWorkingDirectory(profile.rootPath)) { "Remote root path not found" }
                    val relative = remote.trimStart('/')
                    FileOutputStream(local).use { out -> check(ftp.retrieveFile(relative, out)) { "Download failed: ${ftp.replyString}" } }
                } finally { if (ftp.isConnected) try { ftp.logout(); ftp.disconnect() } catch (_: Exception) { } }
            }
        }
    }
}

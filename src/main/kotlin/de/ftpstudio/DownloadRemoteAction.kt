@file:Suppress("PackageDirectoryMismatch")

package de.ftpdeploy

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import java.io.FileOutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

class DownloadRemoteAction(actionText: String = "Download from Deployment Server...") : AnAction(actionText) {
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = FtpSettings.instance.isDeploymentEnabled()
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!FtpSettings.instance.isDeploymentEnabled()) return
        val profile = FtpSettings.instance.ensureProfile().copy()
        val remote = Messages.showInputDialog(project, "Remote path (relative to server root):", "Download from ${profile.name}", null) ?: return
        val local = Messages.showInputDialog(project, "Save to local file:", "Download from ${profile.name}", null, remote.substringAfterLast('/'), null) ?: return
        object : Task.Backgroundable(project, "Downloading ${remote.substringAfterLast('/')}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    val password = FtpSettings.instance.password(profile) ?: ""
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
        FtpSettings.instance.requireDeploymentEnabled()
        val path = listOf(profile.rootPath.trim('/'), remote.trim('/')).filter { it.isNotBlank() }.joinToString("/").let { if (profile.rootPath.startsWith('/')) "/$it" else it }
        java.io.File(local).absoluteFile.parentFile?.mkdirs()
        when (profile.protocol) {
            "SFTP" -> RemoteSupport.withSftp(profile, password) { it.get(path, local) }
            "WebDAV" -> {
                val relative = remote.trimStart('/')
                val base = RemoteSupport.webDavBase(profile).trimEnd('/') + "/" + RemoteSupport.encodeWebDavPath(relative)
                val req = HttpRequest.newBuilder(URI.create(base)).timeout(java.time.Duration.ofMinutes(5)).header("Authorization", RemoteSupport.basicAuth(profile, password)).GET().build()
                val res = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build().send(req, HttpResponse.BodyHandlers.ofFile(java.nio.file.Path.of(local)))
                check(res.statusCode() in 200..299) { "WebDAV download failed: HTTP ${res.statusCode()}" }
            }
            else -> RemoteSupport.withFtp(profile, password, 30_000, binary = true) { ftp ->
                FileOutputStream(local).use { out -> check(ftp.retrieveFile(remote.trimStart('/'), out)) { "Download failed: ${ftp.replyString}" } }
            }
        }
    }
}

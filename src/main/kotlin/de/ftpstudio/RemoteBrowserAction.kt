@file:Suppress("PackageDirectoryMismatch")

package de.ftpdeploy

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages

class RemoteBrowserAction : AnAction("Browse Deployment Server...") {
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = FtpSettings.instance.isDeploymentEnabled()
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!FtpSettings.instance.isDeploymentEnabled()) return
        val profile = FtpSettings.instance.ensureProfile().copy()
        object : Task.Backgroundable(project, "Reading ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    val password = FtpSettings.instance.password(profile) ?: ""
                    var path = profile.rootPath.ifBlank { "/" }
                    while (!indicator.isCanceled) {
                        FtpSettings.instance.requireDeploymentEnabled()
                        val entries = list(profile, password, path)
                        val names = listOf("../") + entries.map { if (it.directory) "${it.name}/" else it.name }
                        val choice = onEdt {
                            DeploymentChoiceDialog.choose(project, "Remote directory: $path", "Browse ${profile.name}", names)
                        }
                        if (choice < 0) break
                        if (choice == 0) path = path.trimEnd('/').substringBeforeLast('/', "").ifBlank { "/" }.let { "$it/" }
                        else {
                            val item = entries[choice - 1]
                            val remote = path.trimEnd('/') + "/" + item.name
                            if (item.directory) path = "$remote/"
                            else {
                                val local = onEdt {
                                    Messages.showInputDialog(project, "Save remote file to:", "Download", null, item.name, null)
                                } ?: continue
                                DownloadRemoteAction().download(profile, password, remote.removePrefix(profile.rootPath.trimEnd('/')).trimStart('/'), local)
                                com.intellij.openapi.application.invokeLater { Messages.showInfoMessage(project, "Downloaded to $local", "FTP Deploy") }
                            }
                        }
                    }
                } catch (ex: Exception) {
                    com.intellij.openapi.application.invokeLater { Messages.showErrorDialog(project, ex.message ?: "Remote browsing failed.", "FTP Deploy") }
                }
            }
        }.queue()
    }

    internal data class Entry(val name: String, val directory: Boolean)

    private fun <T> onEdt(block: () -> T): T {
        if (javax.swing.SwingUtilities.isEventDispatchThread()) return block()
        val task = java.util.concurrent.FutureTask<T> { block() }
        javax.swing.SwingUtilities.invokeAndWait(task)
        return task.get()
    }

    internal fun list(profile: FtpSettings.Profile, password: String, path: String): List<Entry> {
        FtpSettings.instance.requireDeploymentEnabled()
        return when (profile.protocol) {
            "SFTP" -> RemoteSupport.withSftp(profile, password, 10_000) { sftp ->
                sftp.ls(path).filter { it.name != "." && it.name != ".." }.map { Entry(it.name, it.isDirectory) }
            }
            "WebDAV" -> webDavList(profile, password, path)
            else -> RemoteSupport.withFtp(profile, password) { ftp ->
                val relative = path.removePrefix(profile.rootPath).trimStart('/').ifBlank { "." }
                ftp.listFiles(relative).filter { it.name != "." && it.name != ".." }.map { Entry(it.name, it.isDirectory) }
            }
        }
    }
    @Suppress("HttpUrlsUsage")
    private fun webDavList(profile: FtpSettings.Profile, password: String, path: String): List<Entry> {
        val base = RemoteSupport.webDavBase(profile)
        val relative = path.removePrefix(profile.rootPath).trimStart('/')
        val uri = java.net.URI.create(base.trimEnd('/') + "/" + RemoteSupport.encodeWebDavPath(relative))
        val req = java.net.http.HttpRequest.newBuilder(uri).timeout(java.time.Duration.ofSeconds(15)).header("Authorization", RemoteSupport.basicAuth(profile, password)).header("Depth", "1")
            .method("PROPFIND", java.net.http.HttpRequest.BodyPublishers.noBody()).build()
        val res = java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build().send(req, java.net.http.HttpResponse.BodyHandlers.ofString())
        check(res.statusCode() in 200..299) { "WebDAV listing failed: HTTP ${res.statusCode()}" }
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        val doc = factory.newDocumentBuilder().parse(res.body().byteInputStream())
        val nodes = doc.getElementsByTagNameNS("*", "response")
        return (0 until nodes.length).mapNotNull { i ->
            val node = nodes.item(i) as org.w3c.dom.Element
            val href = node.getElementsByTagNameNS("*", "href").item(0)?.textContent ?: return@mapNotNull null
            val name = java.net.URI.create(href).path.trimEnd('/').substringAfterLast('/')
            if (name.isBlank() || name == path.trimEnd('/').substringAfterLast('/')) null
            else Entry(name, node.getElementsByTagNameNS("*", "collection").length > 0)
        }
    }
}

package de.ftpdeploy

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import net.schmizz.sshj.SSHClient
import org.apache.commons.net.ftp.FTPSClient
import org.apache.commons.net.ftp.FTPClient
import java.util.Base64

class RemoteBrowserAction : AnAction("Browse Deployment Server…") {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val profile = FtpSettings.instance.ensureProfile().copy()
        val password = FtpSettings.instance.password() ?: ""
        object : Task.Backgroundable(project, "Reading ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    var path = profile.rootPath.ifBlank { "/" }
                    while (!indicator.isCanceled) {
                        val entries = list(profile, password, path)
                        val names = listOf("../") + entries.map { if (it.directory) "${it.name}/" else it.name }
                        val choice = onEdt {
                            Messages.showChooseDialog(project, "Remote directory: $path", "Browse ${profile.name}", null, names.toTypedArray(), names.first())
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

    internal fun list(profile: FtpSettings.Profile, password: String, path: String): List<Entry> = when (profile.protocol) {
        "SFTP" -> {
            val ssh = SSHClient()
            try { ssh.loadKnownHosts(); ssh.connectTimeout = 10_000; ssh.timeout = 10_000; ssh.connect(profile.host, profile.port); ssh.authPassword(if (profile.anonymous) "anonymous" else profile.username, password)
                ssh.newSFTPClient().use { sftp -> sftp.ls(path).filter { it.name != "." && it.name != ".." }.map { Entry(it.name, it.isDirectory) } }
            } finally { ssh.disconnect() }
        }
        "WebDAV" -> webDavList(profile, password, path)
        else -> {
            val ftp: FTPClient = if (profile.protocol == "FTPS") FTPSClient(false) else FTPClient()
            try { ftp.connectTimeout = 10_000; ftp.defaultTimeout = 10_000; ftp.dataTimeout = java.time.Duration.ofSeconds(10); ftp.connect(profile.host, profile.port); check(ftp.login(if (profile.anonymous) "anonymous" else profile.username, if (profile.anonymous) "" else password))
                if (ftp is FTPSClient) { ftp.execPBSZ(0); ftp.execPROT("P") }; ftp.enterLocalPassiveMode(); check(ftp.changeWorkingDirectory(profile.rootPath))
                val relative = path.removePrefix(profile.rootPath).trimStart('/').ifBlank { "." }
                ftp.listFiles(relative).filter { it.name != "." && it.name != ".." }.map { Entry(it.name, it.isDirectory) }
            } finally { if (ftp.isConnected) try { ftp.logout(); ftp.disconnect() } catch (_: Exception) { } }
        }
    }

    private fun webDavList(profile: FtpSettings.Profile, password: String, path: String): List<Entry> {
        val configured = profile.webServerUrl.ifBlank { profile.host }
        val base = (if (configured.startsWith("http")) configured else "https://$configured").trimEnd('/') + "/" + profile.rootPath.trim('/')
        val auth = Base64.getEncoder().encodeToString("${profile.username}:$password".toByteArray())
        val relative = path.removePrefix(profile.rootPath).trimStart('/')
        val uri = java.net.URI.create(base.trimEnd('/') + "/" + relative)
        val req = java.net.http.HttpRequest.newBuilder(uri).timeout(java.time.Duration.ofSeconds(15)).header("Authorization", "Basic $auth").header("Depth", "1")
            .method("PROPFIND", java.net.http.HttpRequest.BodyPublishers.noBody()).build()
        val res = java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build().send(req, java.net.http.HttpResponse.BodyHandlers.ofString())
        check(res.statusCode() in 200..299) { "WebDAV listing failed: HTTP ${res.statusCode()}" }
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        val doc = factory.newDocumentBuilder().parse(res.body().byteInputStream())
        val nodes = doc.getElementsByTagNameNS("*", "response")
        return (0 until nodes.length).mapNotNull { i ->
            val node = nodes.item(i) as org.w3c.dom.Element
            val href = node.getElementsByTagNameNS("*", "href").item(0)?.textContent ?: return@mapNotNull null
            val name = java.net.URLDecoder.decode(href.trimEnd('/').substringAfterLast('/'), Charsets.UTF_8)
            if (name.isBlank() || name == path.trimEnd('/').substringAfterLast('/')) null
            else Entry(name, node.getElementsByTagNameNS("*", "collection").length > 0)
        }
    }
}

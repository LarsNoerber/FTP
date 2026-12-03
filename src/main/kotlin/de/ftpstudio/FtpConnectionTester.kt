package de.ftpdeploy

import net.schmizz.sshj.SSHClient
import org.apache.commons.net.ftp.FTPSClient
import org.apache.commons.net.ftp.FTPClient
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64

object FtpConnectionTester {
    fun test(profile: FtpSettings.Profile, password: String) {
        require(profile.host.isNotBlank()) { "FTP host is empty." }
        require(profile.anonymous || (profile.username.isNotBlank() && password.isNotBlank())) { "Username or password is empty." }
        when (profile.protocol) {
            "SFTP" -> {
                val ssh = SSHClient()
                try {
                    ssh.connectTimeout = 10_000; ssh.timeout = 30_000; ssh.loadKnownHosts()
                    ssh.connect(profile.host, profile.port)
                    ssh.authPassword(if (profile.anonymous) "anonymous" else profile.username, password)
                    ssh.newSFTPClient().use { it.stat(profile.rootPath.ifBlank { "/" }) }
                } finally { ssh.disconnect() }
            }
            "WebDAV" -> {
                val configured = profile.webServerUrl.ifBlank { profile.host }
                val base = if (configured.startsWith("http://") || configured.startsWith("https://")) configured else "https://$configured"
                val auth = Base64.getEncoder().encodeToString("${profile.username}:$password".toByteArray())
                val request = HttpRequest.newBuilder(URI.create(base.trimEnd('/') + "/" + profile.rootPath.trim('/')))
                    .timeout(java.time.Duration.ofSeconds(30)).header("Authorization", "Basic $auth").header("Depth", "0")
                    .method("PROPFIND", HttpRequest.BodyPublishers.noBody()).build()
                val response = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build()
                    .send(request, HttpResponse.BodyHandlers.discarding())
                check(response.statusCode() in 200..299) { "WebDAV server returned HTTP ${response.statusCode()}" }
            }
            else -> {
                val client: FTPClient = if (profile.protocol == "FTPS") FTPSClient(false) else FTPClient()
                try {
                    client.connectTimeout = 10_000
                    client.defaultTimeout = 10_000
                    client.connect(profile.host, profile.port)
                    check(client.login(if (profile.anonymous) "anonymous" else profile.username,
                        if (profile.anonymous) "" else password)) { "Login failed: ${client.replyString}" }
                    if (client is FTPSClient) { client.execPBSZ(0); client.execPROT("P") }; client.enterLocalPassiveMode()
                    check(client.changeWorkingDirectory(profile.rootPath.ifBlank { "/" })) { "Remote root path not found: ${profile.rootPath}" }
                } finally { if (client.isConnected) try { client.logout(); client.disconnect() } catch (_: Exception) { } }
            }
        }
    }
}

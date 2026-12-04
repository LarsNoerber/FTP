package de.ftpdeploy

import net.schmizz.sshj.SSHClient
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPSClient
import java.time.Duration
import java.util.Base64

/** Shared connection helpers for FTP/FTPS/SFTP/WebDAV so all features behave consistently. */
internal object RemoteSupport {
    fun user(profile: FtpSettings.Profile) = if (profile.anonymous) "anonymous" else profile.username

    fun root(profile: FtpSettings.Profile) = profile.rootPath.ifBlank { "/" }

    /** Runs [block] with a logged-in SFTP session; always closes the client. */
    fun <T> withSftp(profile: FtpSettings.Profile, password: String, readTimeoutMs: Int = 30_000,
                     block: (net.schmizz.sshj.sftp.SFTPClient) -> T): T {
        val ssh = SSHClient()
        try {
            ssh.connectTimeout = 10_000
            ssh.timeout = readTimeoutMs
            ssh.loadKnownHosts()
            ssh.connect(profile.host, profile.port)
            ssh.authPassword(user(profile), password)
            return ssh.newSFTPClient().use(block)
        } finally {
            try { ssh.disconnect() } catch (_: Exception) { }
            try { ssh.close() } catch (_: Exception) { }
        }
    }

    /** Runs [block] with a logged-in FTP/FTPS client positioned in the profile root; always disconnects. */
    fun <T> withFtp(profile: FtpSettings.Profile, password: String, timeoutMs: Int = 10_000,
                    binary: Boolean = false, block: (FTPClient) -> T): T {
        val ftp: FTPClient = if (profile.protocol == "FTPS") FTPSClient(false) else FTPClient()
        ftp.setAutodetectUTF8(true)
        try {
            ftp.connectTimeout = 10_000
            ftp.defaultTimeout = timeoutMs
            ftp.dataTimeout = Duration.ofMillis(timeoutMs.toLong())
            ftp.connect(profile.host, profile.port)
            check(ftp.login(user(profile), if (profile.anonymous) "" else password)) { "FTP login failed: ${ftp.replyString}" }
            if (ftp is FTPSClient) { ftp.execPBSZ(0); ftp.execPROT("P") }
            ftp.enterLocalPassiveMode()
            if (binary) ftp.setFileType(org.apache.commons.net.ftp.FTP.BINARY_FILE_TYPE)
            check(ftp.changeWorkingDirectory(root(profile))) { "Remote root path not found: ${profile.rootPath}" }
            return block(ftp)
        } finally {
            if (ftp.isConnected) {
                try { ftp.logout() } catch (_: Exception) { }
                try { ftp.disconnect() } catch (_: Exception) { }
            }
        }
    }

    fun webDavBase(profile: FtpSettings.Profile): String {
        val configured = profile.webServerUrl.ifBlank { profile.host }
        val base = if (configured.startsWith("http://") || configured.startsWith("https://")) configured else "https://$configured"
        return base.trimEnd('/') + "/" + profile.rootPath.trim('/')
    }

    fun basicAuth(profile: FtpSettings.Profile, password: String): String =
        "Basic " + Base64.getEncoder().encodeToString("${profile.username}:$password".toByteArray())

    fun encodeWebDavPath(path: String): String = path.split('/').joinToString("/") {
        java.net.URLEncoder.encode(it, Charsets.UTF_8).replace("+", "%20")
    }
}

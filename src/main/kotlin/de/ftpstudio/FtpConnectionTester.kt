package de.ftpdeploy

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

object FtpConnectionTester {
    fun test(profile: FtpSettings.Profile, password: String) {
        FtpSettings.instance.requireDeploymentEnabled()
        require(profile.host.isNotBlank()) { "FTP host is empty." }
        require(profile.anonymous || (profile.username.isNotBlank() && password.isNotBlank())) { "Username or password is empty." }
        when (profile.protocol) {
            "SFTP" -> RemoteSupport.withSftp(profile, password) { it.stat(RemoteSupport.root(profile)) }
            "WebDAV" -> {
                val request = HttpRequest.newBuilder(URI.create(RemoteSupport.webDavBase(profile)))
                    .timeout(java.time.Duration.ofSeconds(30)).header("Authorization", RemoteSupport.basicAuth(profile, password)).header("Depth", "0")
                    .method("PROPFIND", HttpRequest.BodyPublishers.noBody()).build()
                val response = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(10)).build()
                    .send(request, HttpResponse.BodyHandlers.discarding())
                check(response.statusCode() in 200..299) { "WebDAV server returned HTTP ${response.statusCode()}" }
            }
            else -> RemoteSupport.withFtp(profile, password) { }
        }
    }
}

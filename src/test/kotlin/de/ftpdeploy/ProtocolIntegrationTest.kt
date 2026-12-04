package de.ftpdeploy

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.progress.EmptyProgressIndicator
import java.nio.file.Files
import java.nio.file.Path

/** Uses actual protocol servers and the production transfer implementation. */
class ProtocolIntegrationTest : BasePlatformTestCase() {
    fun testSftpRoundTrip() = exercise("SFTP")
    fun testWebDavRoundTrip() = exercise("WebDAV")
    fun testWebDavTrailingRoot() = exercise("WebDAV", "/remote/")
    fun testFtpsRoundTrip() = exercise("FTPS")
    fun testWebDavHttpsRoundTrip() = exercise("WebDAV", tls = true)

    private fun exercise(protocol: String, remoteRoot: String = "/remote", tls: Boolean = false) {
        val root = Files.createTempDirectory("ftp-protocol-")
        val python = Path.of(System.getProperty("user.dir"), "build/protocol-venv/Scripts/python.exe")
        val command = mutableListOf(python.toString(), "tools/protocol_servers.py", root.toString())
        if (protocol == "FTPS" && System.getenv("FTP_TEST_TLS13") != "true") command.add("--tls12")
        val process = ProcessBuilder(command)
            .redirectErrorStream(true).redirectOutput(root.resolve("server.log").toFile()).start()
        val oldHome = System.getProperty("user.home")
        val oldSsl = javax.net.ssl.SSLContext.getDefault()
        try {
            val ready = root.resolve("ready.json")
            val deadline = System.nanoTime() + 20_000_000_000L
            while (!Files.exists(ready) && process.isAlive && System.nanoTime() < deadline) Thread.sleep(50)
            check(Files.exists(ready)) { Files.readString(root.resolve("server.log")) }
            val ports = Files.readString(ready)
            fun port(key: String) = Regex("\"$key\":\\s*(\\d+)").find(ports)!!.groupValues[1].toInt()
            System.setProperty("user.home", root.resolve("home").toString())
            FtpSettings.instance.state.deploymentEnabled = true
            val local = Files.createDirectories(root.resolve("local"))
            val profile = FtpSettings.Profile(protocol = protocol, host = "127.0.0.1",
                port = port(if (protocol == "FTPS") "ftps" else "sftp"), username = "tester", rootPath = remoteRoot,
                webServerUrl = if (tls) "https://127.0.0.1:${port("https")}" else "http://127.0.0.1:${port("webdav")}",
                mappings = mutableListOf(FtpSettings.Mapping(local.toString(), "/nested")))
            val password = "local-test-only"
            if (tls) {
                // IntelliJ's test environment may install a permissive SSL context.
                val rejecting = object : javax.net.ssl.X509TrustManager {
                    override fun getAcceptedIssuers() = emptyArray<java.security.cert.X509Certificate>()
                    override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, auth: String) { throw java.security.cert.CertificateException("Untrusted test certificate") }
                    override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, auth: String) { throw java.security.cert.CertificateException("Untrusted test certificate") }
                }
                javax.net.ssl.SSLContext.setDefault(javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(rejecting), null) })
                assertFails { FtpConnectionTester.test(profile, password) }
                val store = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType())
                store.load(null, null)
                Files.newInputStream(root.resolve("cert.pem")).use {
                    store.setCertificateEntry("local", java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(it))
                }
                val managers = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
                managers.init(store)
                javax.net.ssl.SSLContext.setDefault(javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, managers.trustManagers, null) })
                assertFails { FtpConnectionTester.test(profile, password) }
                profile.webServerUrl = "https://localhost:${port("https")}"
            }
            if (protocol == "SFTP") {
                val hosts = root.resolve("home/.ssh/known_hosts")
                val trusted = Files.readString(hosts)
                Files.writeString(hosts, "")
                assertFails { FtpConnectionTester.test(profile, password) }
                Files.writeString(hosts, Files.readString(root.resolve("wrong_hosts")))
                assertFails { FtpConnectionTester.test(profile, password) }
                Files.writeString(hosts, trusted)
            }
            FtpConnectionTester.test(profile, password)
            assertFails { FtpConnectionTester.test(profile, "incorrect") }
            assertFails { FtpConnectionTester.test(profile.copy(rootPath = "/absent"), password) }
            for (name in listOf("plain.txt", "space name.txt", "ümlaut+file.txt", "empty.txt", "sub dir+/name.txt")) {
                val source = local.resolve(name)
                Files.createDirectories(source.parent)
                Files.writeString(source, if (name == "empty.txt") "" else "first content")
                val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(source)!!
                assertEquals("New", MappingComparator.compare(listOf(file), profile, password, EmptyProgressIndicator()).single().status)
                assertEquals(1, FtpUploader.upload(file, profile, password).size)
                assertEquals(Files.readString(source), Files.readString(root.resolve("remote/nested").resolve(name)))
                assertTrue(MappingComparator.compare(listOf(file), profile, password, EmptyProgressIndicator()).isEmpty())
                val parent = name.substringBeforeLast('/', "")
                assertTrue(RemoteBrowserAction().list(profile, password, "/remote/nested/$parent").any { it.name == name.substringAfterLast('/') })
                val downloaded = root.resolve("download-$name")
                DownloadRemoteAction().download(profile, password, "nested/$name", downloaded.toString())
                assertEquals(Files.readString(source), Files.readString(downloaded))
                if (name != "empty.txt") {
                    Files.writeString(root.resolve("remote/nested").resolve(name), "other content")
                    assertEquals("Changed", MappingComparator.compare(listOf(file), profile, password, EmptyProgressIndicator()).single().status)
                    FtpUploader.upload(file, profile, password)
                    assertEquals("first content", Files.readString(root.resolve("remote/nested").resolve(name)))
                }
            }
            val outside = root.resolve("unmapped.txt")
            Files.writeString(outside, "must stay local")
            val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(outside)!!
            assertFails { FtpUploader.upload(file, profile, password) }
            val largePath = local.resolve("large.bin")
            val bytes = ByteArray(8 * 1024 * 1024).also { java.util.Random(42).nextBytes(it) }
            Files.write(largePath, bytes)
            val large = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(largePath)!!
            FtpUploader.upload(large, profile, password)
            assertTrue(bytes.contentEquals(Files.readAllBytes(root.resolve("remote/nested/large.bin"))))
            val largeDownload = root.resolve("large-download.bin")
            DownloadRemoteAction().download(profile, password, "nested/large.bin", largeDownload.toString())
            assertTrue(bytes.contentEquals(Files.readAllBytes(largeDownload)))
            assertFails { FtpUploader.upload(large, profile, password, isCancelled = { true }) }
            assertFails { FtpUploader.upload(large, profile, password, isCancelled = { false }, onFile = { _, _, _ -> throw com.intellij.openapi.progress.ProcessCanceledException() }) }
            val excluded = profile.copy(excludedPaths = mutableListOf(large.path))
            assertTrue(FtpUploader.candidates(large, excluded).isEmpty())
            val nested = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(local.resolve("sub dir+/name.txt"))!!
            val overlap = profile.copy(mappings = (profile.mappings + FtpSettings.Mapping(nested.parent.path, "/specific")).toMutableList())
            assertEquals("/remote/specific/name.txt", FtpUploader.targetPath(nested, overlap))
            if (protocol == "WebDAV" && !tls && remoteRoot == "/remote") {
                for (name in listOf("fault500.txt", "badsize.txt")) {
                    val source = local.resolve(name)
                    Files.writeString(source, "must not report success")
                    val fault = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(source)!!
                    assertFails { FtpUploader.upload(fault, profile, password) }
                }
                assertFails { DownloadRemoteAction().download(profile, password, "truncated.txt", root.resolve("broken.txt").toString()) }
                val started = System.nanoTime()
                assertFails { FtpConnectionTester.test(profile.copy(rootPath = "/remote/slow-root"), password) }
                assertTrue("Request timeout must bound a stalled server", System.nanoTime() - started < 40_000_000_000L)
            }
            // Stopping the real server must turn a later operation into a failure.
            process.descendants().forEach { it.destroyForcibly() }
            process.destroyForcibly()
            assertTrue(process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS))
            assertFails { FtpConnectionTester.test(profile, password) }
            FtpSettings.instance.state.deploymentEnabled = false
            assertFails { FtpConnectionTester.test(profile, password) }
        } finally {
            FtpSettings.instance.state.deploymentEnabled = true
            System.setProperty("user.home", oldHome)
            javax.net.ssl.SSLContext.setDefault(oldSsl)
            process.descendants().forEach { it.destroyForcibly() }
            process.destroyForcibly()
            process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
            Files.copy(root.resolve("server.log"), Path.of("build/server-$protocol-$tls.log"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            root.toFile().deleteRecursively()
        }
    }

    private fun assertFails(action: () -> Unit) {
        try { action() } catch (_: Exception) { return }
        fail("Expected operation to fail")
    }
}

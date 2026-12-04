@file:Suppress("PackageDirectoryMismatch")

package de.ftpdeploy

import com.intellij.ide.projectView.ProjectView
import com.intellij.openapi.Disposable
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.util.Alarm
import com.intellij.ide.projectView.ProjectViewNode
import com.intellij.ide.projectView.ProjectViewNodeDecorator
import com.intellij.ide.projectView.PresentationData
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.JBColor
import java.security.MessageDigest

@State(name = "FtpDeployUploadHistory", storages = [Storage("ftp-deploy-uploads.xml")])
class DeploymentFileState : PersistentStateComponent<DeploymentFileState.History>, Disposable {
    data class Stamp(var timestamp: Long = 0, var length: Long = 0, var recordedAt: Long = 0, var source: String = "upload")
    data class History(var files: MutableMap<String, Stamp> = mutableMapOf(),
        var enabled: Boolean = true, var folders: Boolean = true,
        var newColor: String = "E5A34B", var changedColor: String = "75BEFF", var failedColor: String = "F27575", var excludedColor: String = "969696")
    enum class Status { CLEAN, NEW, CHANGED, FAILED }
    private val remoteDifferences = java.util.concurrent.ConcurrentHashMap<String, Status>()
    private val failures = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val folderCache = java.util.concurrent.ConcurrentHashMap<String, Status>()
    private val folderCacheRevisions = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val folderRootRevisions = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val folderCacheRoots = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val folderRootPaths = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val folderRequests = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var history = History()
    private val refreshAlarm = Alarm(Alarm.ThreadToUse.SWING_THREAD, this)

    init {
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            com.intellij.openapi.vfs.VirtualFileManager.VFS_CHANGES,
            object : com.intellij.openapi.vfs.newvfs.BulkFileListener {
                override fun after(events: List<com.intellij.openapi.vfs.newvfs.events.VFileEvent>) {
                    if (events.isNotEmpty()) refreshPaths(events.map { it.path })
                }
            })
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                FileDocumentManager.getInstance().getFile(event.document)?.let(::refresh)
            }
        }, this)
    }

    override fun dispose() {}

    @Synchronized override fun getState() = history.copy(files = history.files.toMutableMap())
    @Synchronized override fun loadState(state: History) {
        if (state.newColor == "6AAB73") state.newColor = "E5A34B"
        history = state
    }
    @Synchronized fun uploaded(file: VirtualFile, profile: FtpSettings.Profile): Stamp? = history.files[key(file, profile)]

    fun record(file: VirtualFile, profile: FtpSettings.Profile, stamp: Stamp, refreshView: Boolean = true) {
        synchronized(this) { history.files[key(file, profile)] = stamp.copy(recordedAt = System.currentTimeMillis()); failures.remove(key(file, profile)); remoteDifferences.remove(key(file, profile)) }
        if (refreshView) refresh(file)
    }

    @Synchronized fun appearance() = history.copy(files = mutableMapOf())
    @Synchronized fun setAppearance(value: History) {
        history = value.copy(files = history.files)
        repaint()
    }

    fun failed(file: VirtualFile, profile: FtpSettings.Profile, error: Exception) {
        // Classify errors without retaining server responses that could contain credentials.
        val text = error.message.orEmpty().lowercase()
        val reason = when {
            error is java.net.SocketTimeoutException || error is java.net.http.HttpTimeoutException -> "Connection or transfer timed out."
            error is java.net.UnknownHostException -> "Server hostname could not be resolved."
            text.contains("login") || text.contains("auth") || text.contains("401") -> "Authentication failed. Check the profile credentials."
            text.contains("permission") || text.contains("403") -> "Access denied. Check server permissions."
            text.contains("verif") -> "Destination or file-size verification failed."
            else -> "Upload failed. Check the connection, destination and server permissions."
        }
        failures[key(file, profile)] = reason; refresh(file)
    }

    fun failureReason(file: VirtualFile, profile: FtpSettings.Profile): String? = failures[key(file, profile)]

    fun observedDifference(file: VirtualFile, profile: FtpSettings.Profile, status: Status, refreshView: Boolean = true) {
        remoteDifferences[key(file, profile)] = status
        if (refreshView) refresh(file)
    }

    fun status(file: VirtualFile, profile: FtpSettings.Profile): Status {
        if (failures.containsKey(key(file, profile))) return Status.FAILED
        remoteDifferences[key(file, profile)]?.let { return it }
        val stamp = uploaded(file, profile) ?: return Status.NEW
        return if (stamp.timestamp != file.timeStamp || stamp.length != file.length ||
            FileDocumentManager.getInstance().isFileModified(file)) Status.CHANGED else Status.CLEAN
    }

    fun folderStatus(folder: VirtualFile, profile: FtpSettings.Profile): Status? {
        val cacheKey = profile.id + ":" + folder.path
        val mapping = FtpUploader.matchingMapping(folder, profile) ?: return null
        val mappingRoot = com.intellij.openapi.vfs.LocalFileSystem.getInstance()
            .findFileByPath(mapping.localPath.replace('\\', '/')) ?: return null
        val requestKey = profile.id + ":" + mappingRoot.path
        folderRootPaths[requestKey] = mappingRoot.path
        folderRootRevisions.putIfAbsent(requestKey, 0L)
        val cachedStatus = folderCache[cacheKey]
        val generation = folderRootRevisions[requestKey] ?: 0L
        if (cachedStatus != null && folderCacheRoots[cacheKey] == requestKey &&
            folderCacheRevisions[cacheKey] == generation) return cachedStatus
        // Stale values stay visible while a fresh summary is computed, so colors do not vanish after each change.
        if (folderRequests.add(requestKey)) {
            val snapshot = profile.copy(mappings = profile.mappings.map { it.copy() }.toMutableList(),
                excludedPaths = profile.excludedPaths.toMutableList())
            ApplicationManager.getApplication().executeOnPooledThread {
                try {
                    val summaries = mutableMapOf<String, Status>()
                    val files = FtpUploader.candidates(mappingRoot, snapshot) { directory ->
                        if (FtpUploader.matchingMapping(directory, snapshot) != null)
                            summaries.putIfAbsent(profile.id + ":" + directory.path, Status.CLEAN)
                    }
                    for (file in files) {
                        if (FtpUploader.matchingMapping(file, snapshot) == null) continue
                        val status = status(file, snapshot)
                        var parent = file.parent
                        while (parent != null && FtpUploader.matchingMapping(parent, snapshot) != null) {
                            val key = profile.id + ":" + parent.path
                            val previous = summaries[key] ?: Status.CLEAN
                            if (status.ordinal > previous.ordinal) summaries[key] = status
                            parent = parent.parent
                        }
                    }
                    if (folderRootRevisions[requestKey] == generation) {
                        folderCacheRoots.entries.filter { it.value == requestKey }.forEach { (key, _) ->
                            folderCacheRoots.remove(key, requestKey)
                            folderCache.remove(key)
                            folderCacheRevisions.remove(key)
                        }
                        summaries.forEach { (key, status) ->
                            folderCache[key] = status
                            folderCacheRoots[key] = requestKey
                            folderCacheRevisions[key] = generation
                        }
                    }
                } finally {
                    folderRequests.remove(requestKey)
                    repaint()
                }
            }
        }
        return cachedStatus
    }

    private fun scheduleRefresh(paths: Collection<String>?) {
        if (paths == null) {
            folderRootRevisions.keys.forEach { key -> folderRootRevisions.computeIfPresent(key) { _, value -> value + 1 } }
        } else {
            val normalizedPaths = paths.map(::normalizePath)
            folderRootPaths.forEach { (key, root) ->
                val normalizedRoot = normalizePath(root)
                if (normalizedPaths.any { path ->
                        path == normalizedRoot || path.startsWith("$normalizedRoot/") || normalizedRoot.startsWith("$path/")
                    }) {
                    folderRootRevisions.computeIfPresent(key) { _, value -> value + 1 }
                }
            }
        }
        refreshAlarm.cancelAllRequests()
        refreshAlarm.addRequest({ repaint() }, 250)
    }

    private fun normalizePath(path: String) = path.replace('\\', '/').trimEnd('/').let {
        if (java.io.File.separatorChar == '\\') it.lowercase() else it
    }

    private fun key(file: VirtualFile, profile: FtpSettings.Profile): String {
        val destination = listOf(profile.id, profile.protocol, profile.host, profile.port.toString(),
            profile.username, profile.anonymous.toString(), profile.webServerUrl,
            FtpUploader.targetPath(file, profile)).joinToString("\u0000")
        val hash = MessageDigest.getInstance("SHA-256").digest(destination.toByteArray()).joinToString("") { "%02x".format(it) }
        return "$hash:${file.path}"
    }

    companion object {
        val instance: DeploymentFileState get() = ApplicationManager.getApplication().getService(DeploymentFileState::class.java)
        // Capture before the transfer, so a concurrent edit stays marked as pending.
        fun capture(file: VirtualFile): Stamp {
            val attributes = java.nio.file.Files.readAttributes(java.nio.file.Path.of(file.path), java.nio.file.attribute.BasicFileAttributes::class.java)
            return Stamp(attributes.lastModifiedTime().toMillis(), attributes.size())
        }
        fun refresh(file: VirtualFile? = null) { instance.scheduleRefresh(file?.let { listOf(it.path) }) }
        fun refresh(files: Collection<VirtualFile>) { instance.scheduleRefresh(files.map { it.path }) }
        private fun refreshPaths(paths: Collection<String>) { instance.scheduleRefresh(paths) }
        private fun repaint() {
            ApplicationManager.getApplication().invokeLater {
                ProjectManager.getInstance().openProjects.filterNot { it.isDisposed }.forEach { ProjectView.getInstance(it).refresh() }
            }
        }
    }
}

class DeploymentNodeDecorator : ProjectViewNodeDecorator {
    override fun decorate(node: ProjectViewNode<*>, data: PresentationData) {
        val file = node.virtualFile ?: return
        if (!file.isValid || !file.isInLocalFileSystem) return
        val settings = FtpSettings.instance.state
        val profile = settings.profiles.firstOrNull { it.id == settings.selectedProfileId } ?: return
        if (profile.host.isBlank() || FtpUploader.matchingMapping(file, profile) == null) return
        val tracker = DeploymentFileState.instance
        val appearance = tracker.appearance()
        if (!appearance.enabled) return
        if (FtpUploader.isExcluded(file, profile)) {
            data.tooltip = "FTP Deploy: Excluded from deployment | Profile: ${profile.name}"
            data.forcedTextForeground = runCatching { java.awt.Color(Integer.parseInt(appearance.excludedColor, 16)) }
                .getOrDefault(JBColor.GRAY)
            return
        }
        val status = if (file.isDirectory) {
            if (!appearance.folders) return
            tracker.folderStatus(file, profile) ?: return
        } else tracker.status(file, profile)
        val label = when (status) {
            DeploymentFileState.Status.NEW -> "Missing on server or not yet verified"
            DeploymentFileState.Status.CHANGED -> "Modified since last upload or comparison"
            DeploymentFileState.Status.FAILED -> "Upload failed. Use Show Upload Status or retry the upload."
            else -> "No pending local changes"
        }
        val stamp = if (file.isDirectory) null else tracker.uploaded(file, profile)
        val time = stamp?.takeIf { it.recordedAt > 0 }?.let {
            " | Last " + it.source + ": " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.recordedAt))
        }.orEmpty()
        data.tooltip = "FTP Deploy: $label | Profile: ${profile.name}$time" +
            if (file.isDirectory) "" else " | Destination: ${FtpUploader.targetPath(file, profile)}"
        val hex = when (status) {
            DeploymentFileState.Status.NEW -> appearance.newColor
            DeploymentFileState.Status.CHANGED -> appearance.changedColor
            DeploymentFileState.Status.FAILED -> appearance.failedColor
            else -> {
                data.forcedTextForeground = com.intellij.util.ui.UIUtil.getTreeForeground()
                return
            }
        }
        data.forcedTextForeground = runCatching { java.awt.Color(Integer.parseInt(hex.removePrefix("#"), 16)) }.getOrDefault(JBColor.BLUE)
    }
}

package de.ftpdeploy

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.startup.StartupActivity
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType

/** Serializes checks across project windows and replaces obsolete queued requests. */
class DeploymentServerCheck {
    private data class Request(val project: Project, val profile: FtpSettings.Profile, val generation: Long)
    private var generation = 0L
    private var pending: Request? = null
    private var running = false
    private var lastConfiguration = ""

    @Synchronized fun request(project: Project, force: Boolean = false) {
        if (project.isDisposed) return
        val original = FtpSettings.instance.ensureProfile()
        val profile = original.copy(mappings = original.mappings.map { it.copy() }.toMutableList(),
            excludedPaths = original.excludedPaths.toMutableList())
        val configuration = profile.toString()
        if (!force && configuration == lastConfiguration) return
        lastConfiguration = configuration
        generation++
        pending = if (profile.host.isNotBlank() && profile.mappings.any { it.localPath.isNotBlank() })
            Request(project, profile, generation) else null
        if (running || pending == null) return
        running = true
        object : Task.Backgroundable(null, "Checking deployment files against server", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    while (!indicator.isCanceled) {
                        val next = synchronized(this@DeploymentServerCheck) {
                            pending.also { pending = null }
                        } ?: break
                        if (next.project.isDisposed) continue
                        try {
                            val password = FtpSettings.instance.password(next.profile).orEmpty()
                            indicator.isIndeterminate = true
                            indicator.text = "Scanning mapped folders"
                            val ignoreCase = java.io.File.separatorChar == '\\'
                            val mappings = next.profile.mappings.filter { it.localPath.isNotBlank() }
                                .distinctBy { pathKey(it.localPath, ignoreCase) }
                            val roots = mappings.filter { mapping ->
                                val path = mapping.localPath.replace('\\', '/').trimEnd('/')
                                mappings.none { parent ->
                                    if (parent === mapping) false else {
                                        val parentPath = parent.localPath.replace('\\', '/').trimEnd('/')
                                        path.startsWith("$parentPath/", ignoreCase) && parentPath.length < path.length
                                    }
                                }
                            }
                            val files = roots.flatMap { mapping ->
                                indicator.checkCanceled()
                                val folder = LocalFileSystem.getInstance().refreshAndFindFileByPath(mapping.localPath.replace('\\', '/'))
                                if (folder == null) emptyList() else {
                                    folder.refresh(false, true)
                                    FtpUploader.candidates(folder, next.profile)
                                }
                            }.distinctBy { it.path }
                            if (files.isNotEmpty()) {
                                indicator.text = "Comparing ${files.size} files in mapped folders"
                                indicator.text2 = null
                                MappingComparator.compare(files, next.profile, password, indicator) {
                                    synchronized(this@DeploymentServerCheck) { next.generation == generation } && !next.project.isDisposed
                                }
                            }
                        } catch (cancel: com.intellij.openapi.progress.ProcessCanceledException) {
                            if (indicator.isCanceled) break
                        } catch (_: Exception) {
                            val current = synchronized(this@DeploymentServerCheck) { next.generation == generation }
                            if (current && !next.project.isDisposed) {
                                NotificationGroupManager.getInstance().getNotificationGroup("FTP Deploy Checks")
                                    .createNotification("Deployment check could not be completed",
                                        "Some file colors still reflect the last known state. Check the connection, credentials and read permissions, then run Sync Check or apply deployment settings to retry.",
                                        NotificationType.WARNING).notify(next.project)
                            }
                        }
                    }
                } finally {
                    synchronized(this@DeploymentServerCheck) {
                        running = false
                        val next = pending
                        if (next != null && !indicator.isCanceled) request(next.project, true)
                        else pending = null
                    }
                    DeploymentFileState.refresh()
                }
            }
        }.queue()
    }

    companion object {
        private fun pathKey(path: String, ignoreCase: Boolean) =
            path.replace('\\', '/').trimEnd('/').let { if (ignoreCase) it.lowercase() else it }
        val instance: DeploymentServerCheck get() = ApplicationManager.getApplication().getService(DeploymentServerCheck::class.java)
        fun settingsChanged() {
            ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }?.let { instance.request(it, true) }
        }
    }
}

class DeploymentStartupCheck : StartupActivity.DumbAware {
    override fun runActivity(project: Project) { DeploymentServerCheck.instance.request(project) }
}

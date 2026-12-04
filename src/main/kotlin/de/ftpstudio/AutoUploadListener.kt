@file:Suppress("PackageDirectoryMismatch")

package de.ftpdeploy

import com.intellij.openapi.fileEditor.FileDocumentManagerListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.diagnostic.Logger

class AutoUploadListener : FileDocumentManagerListener {
    override fun beforeDocumentSaving(document: com.intellij.openapi.editor.Document) {
        if (!FtpSettings.instance.isDeploymentEnabled()) return
        val file = FileDocumentManager.getInstance().getFile(document) ?: return
        if (file.isDirectory || !file.isValid) return
        DeploymentFileState.refresh(file)
        val project = ProjectManager.getInstance().openProjects.firstOrNull { candidate ->
            !candidate.isDisposed && candidate.basePath?.let { base -> isUnder(file, base) } == true
        } ?: return
        val current = FtpSettings.instance.ensureProfile()
        if (!current.uploadOnSave || current.host.isBlank()) return
        if (FtpUploader.matchingMapping(file, current) == null || FtpUploader.isExcluded(file, current)) return
        val profile = current.copy(mappings = current.mappings.map { it.copy() }.toMutableList(),
            excludedPaths = current.excludedPaths.toMutableList())
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
        if (project.isDisposed || !file.isValid) return@invokeLater
        object : Task.Backgroundable(project, "Auto-uploading ${file.name} to ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    val password = FtpSettings.instance.password(profile) ?: ""
                    if (!profile.anonymous && (profile.username.isBlank() || password.isBlank())) return
                    FtpUploader.upload(file, profile, password, { indicator.isCanceled }) { currentFile, index, total ->
                        indicator.text = "Uploading ${currentFile.name}"
                        indicator.text2 = "File $index of $total"
                        indicator.fraction = index.toDouble() / total
                    }
                } catch (e: Exception) {
                    FtpConnectionState.instance.setConnected(false)
                    LOG.warn("FTP auto-upload failed for ${file.path}", e)
                }
            }
        }.queue()
        }
    }

    private fun isUnder(file: VirtualFile, basePath: String): Boolean {
        val base = basePath.replace('\\', '/').trimEnd('/')
        val path = file.path.replace('\\', '/')
        return path.startsWith("$base/") || path == base
    }

    companion object { private val LOG = Logger.getInstance(AutoUploadListener::class.java) }
}

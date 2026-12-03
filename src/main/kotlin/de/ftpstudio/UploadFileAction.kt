package de.ftpdeploy

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile

open class UploadFileAction(private val changedOnly: Boolean = false) : AnAction(), DumbAware {
    private fun selectedFile(e: AnActionEvent): VirtualFile? =
        e.getData(CommonDataKeys.VIRTUAL_FILE)
            ?: e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.firstOrNull()
            ?: e.getData(CommonDataKeys.PSI_FILE)?.virtualFile

    private fun selectedFiles(e: AnActionEvent): List<VirtualFile> =
        e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.toList()?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(selectedFile(e))

    override fun getActionUpdateThread() = com.intellij.openapi.actionSystem.ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        // Keep the action available in both editor and project-view contexts.
        // actionPerformed still validates that a file can actually be resolved.
        e.presentation.isEnabled = e.project != null && (!changedOnly || selectedFiles(e).any { it.isValid && it.isInLocalFileSystem })
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = selectedFile(e) ?: run {
            Messages.showInfoMessage(project, "Select a local file or directory in the project view or open a file in the editor.", "FTP Deploy")
            return
        }
        val original = FtpSettings.instance.ensureProfile()
        val profile = original.copy(mappings = original.mappings.map { it.copy() }.toMutableList(),
            excludedPaths = original.excludedPaths.toMutableList())
        val password = FtpSettings.instance.password(original) ?: ""
        if (profile.host.isBlank() || (!profile.anonymous && (profile.username.isBlank() || password.isBlank()))) {
            Messages.showErrorDialog(project, "Configure an FTP server under Settings → Build, Execution, Deployment → Deployment first.", "FTP Deploy")
            return
        }
        com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveAllDocuments()
        val selected = file
        val selections = if (changedOnly) selectedFiles(e) else listOf(selected)
        object : Task.Backgroundable(project, "Uploading ${selected.name} to ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    indicator.isIndeterminate = false
                    val files = if (changedOnly) selections.flatMap { FtpUploader.candidates(it, profile) }.distinctBy { it.path }.filter {
                        FtpUploader.matchingMapping(it, profile) != null &&
                            DeploymentFileState.instance.status(it, profile) != DeploymentFileState.Status.CLEAN
                    } else listOf(selected)
                    if (files.isEmpty()) {
                        com.intellij.openapi.application.invokeLater {
                            if (!project.isDisposed) Messages.showInfoMessage(project, "No pending uploads in the selection.", "FTP Deploy")
                        }
                        return
                    }
                    val uploaded = FtpUploader.uploadFiles(files, profile, password, { indicator.isCanceled }) { current, index, total ->
                        indicator.text = "Uploading ${current.name}"
                        indicator.text2 = "File $index of $total"
                        indicator.fraction = index.toDouble() / total
                    }
                    if (!indicator.isCanceled) {
                        indicator.text = "Upload complete"
                        FtpConnectionState.instance.setConnected(true)
                        com.intellij.openapi.application.invokeLater {
                            UploadSummaryDialog(project, profile.name, uploaded).show()
                        }
                    }
                } catch (ex: Exception) {
                    FtpConnectionState.instance.setConnected(false)
                    com.intellij.openapi.application.invokeLater {
                        Messages.showErrorDialog(project, ex.message ?: "FTP upload failed.", "FTP Deploy")
                    }
                }
            }
        }.queue()
    }
}

class UploadChangedFilesAction : UploadFileAction(true)

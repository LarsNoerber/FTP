@file:Suppress("PackageDirectoryMismatch")

package de.ftpdeploy

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile

open class UploadFileAction(private val changedOnly: Boolean = false, private val allMappings: Boolean = false) : AnAction(), DumbAware {
    private fun selectedFile(e: AnActionEvent): VirtualFile? =
        e.getData(CommonDataKeys.VIRTUAL_FILE)
            ?: e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.firstOrNull()
            ?: e.getData(CommonDataKeys.PSI_FILE)?.virtualFile

    private fun selectedFiles(e: AnActionEvent): List<VirtualFile> =
        e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.toList()?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(selectedFile(e))

    override fun getActionUpdateThread() = com.intellij.openapi.actionSystem.ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val settings = FtpSettings.instance.state
        val profile = settings.profiles.firstOrNull { it.id == settings.selectedProfileId }
        val files = selectedFiles(e)
        val roots = if (allMappings && profile != null) mappedFolders(profile) else emptyList()
        val hasSelection = if (allMappings) roots.isNotEmpty() else files.isNotEmpty() && files.all { profile != null && uploadable(it, profile) }
        e.presentation.isEnabled = FtpSettings.instance.isDeploymentEnabled() && e.project != null && profile != null && profile.host.isNotBlank() &&
            hasSelection
    }

    private fun uploadable(file: VirtualFile, profile: FtpSettings.Profile) =
        file.isValid && file.isInLocalFileSystem && FtpUploader.matchingMapping(file, profile) != null &&
            !FtpUploader.isExcluded(file, profile)

    private fun mappedFolders(profile: FtpSettings.Profile): List<VirtualFile> = profile.mappings
        .mapNotNull { mapping ->
            mapping.localPath.takeIf { it.isNotBlank() }?.let {
                com.intellij.openapi.vfs.LocalFileSystem.getInstance().findFileByPath(it.replace('\\', '/'))
            }
        }
        .filter { it.isValid && it.isDirectory && it.isInLocalFileSystem && uploadable(it, profile) }
        .distinctBy { it.path }

    fun hasAvailableMappingFolders(profile: FtpSettings.Profile): Boolean = mappedFolders(profile).isNotEmpty()

    /** Local snapshot only; call from a background thread. */
    fun pendingFileCount(profile: FtpSettings.Profile): Int = mappedFolders(profile)
        .flatMap { FtpUploader.candidates(it, profile) }.distinctBy { it.path }
        .count { DeploymentFileState.instance.status(it, profile) != DeploymentFileState.Status.CLEAN }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!FtpSettings.instance.isDeploymentEnabled()) return
        if (allMappings) {
            runForProject(project)
            return
        }
        val original = FtpSettings.instance.ensureProfile()
        val selections = selectedFiles(e)
        if (selections.isEmpty()) {
            Messages.showInfoMessage(project, "Select a local file or directory in the project view or open a file in the editor.", "FTP Deploy")
            return
        }
        if (selections.any { !uploadable(it, original) }) {
            Messages.showInfoMessage(project,
                "Select only non-excluded local files or folders within the active profile's mapping folders. No files were uploaded.", "FTP Deploy")
            return
        }
        val file = selectedFile(e) ?: run {
            Messages.showInfoMessage(project, "Select a local file or directory in the project view or open a file in the editor.", "FTP Deploy")
            return
        }
        startUpload(project, original, selections, file, allMappings = false)
    }

    fun runForProject(project: com.intellij.openapi.project.Project) {
        if (!allMappings || !FtpSettings.instance.isDeploymentEnabled()) return
        val original = FtpSettings.instance.ensureProfile()
        val selections = mappedFolders(original)
        if (selections.isEmpty()) {
            Messages.showInfoMessage(project, "No local mapping folders are available for the active profile.", "FTP Deploy")
            return
        }
        startUpload(project, original, selections, selections.first(), allMappings = true)
    }

    private fun startUpload(
        project: com.intellij.openapi.project.Project,
        original: FtpSettings.Profile,
        selections: List<VirtualFile>,
        selected: VirtualFile,
        allMappings: Boolean
    ) {
        if (!FtpSettings.instance.isDeploymentEnabled()) return
        val profile = original.copy(mappings = original.mappings.map { it.copy() }.toMutableList(),
            excludedPaths = original.excludedPaths.toMutableList())
        if (profile.host.isBlank()) {
            Messages.showErrorDialog(project, "Configure an FTP server under Settings → Build, Execution, Deployment → Deployment first.", "FTP Deploy")
            return
        }
        com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveAllDocuments()
        val taskTitle = if (allMappings) "Uploading changed mapped files to ${profile.name}" else "Uploading ${selected.name} to ${profile.name}"
        object : Task.Backgroundable(project, taskTitle, true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    val password = FtpSettings.instance.password(profile).orEmpty()
                    if (!profile.anonymous && (profile.username.isBlank() || password.isBlank())) {
                        com.intellij.openapi.application.invokeLater {
                            if (!project.isDisposed) Messages.showErrorDialog(project,
                                "Configure an FTP server under Settings → Build, Execution, Deployment → Deployment first.", "FTP Deploy")
                        }
                        return
                    }
                    indicator.isIndeterminate = false
                    val files = if (changedOnly) selections.flatMap { FtpUploader.candidates(it, profile) }.distinctBy { it.path }.filter {
                        FtpUploader.matchingMapping(it, profile) != null && !FtpUploader.isExcluded(it, profile) &&
                            DeploymentFileState.instance.status(it, profile) != DeploymentFileState.Status.CLEAN
                    } else selections
                    if (files.isEmpty()) {
                        com.intellij.openapi.application.invokeLater {
                            if (!project.isDisposed) {
                                val message = if (allMappings) "No changed files were found in the active profile's mapping folders."
                                    else "No pending uploads in the selection."
                                Messages.showInfoMessage(project, message, "FTP Deploy")
                            }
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
class UploadAllChangedFilesAction : UploadFileAction(changedOnly = true, allMappings = true)

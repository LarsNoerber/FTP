package de.ftpdeploy

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile

open class DeploymentExclusionAction(private val include: Boolean = false) : AnAction(), DumbAware {
    private fun selection(e: AnActionEvent): List<VirtualFile> =
        (e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)?.toList()
            ?: listOfNotNull(e.getData(CommonDataKeys.VIRTUAL_FILE)))
            .filter { it.isValid && it.isInLocalFileSystem }.distinctBy { it.path }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        val state = FtpSettings.instance.state
        val profile = state.profiles.firstOrNull { it.id == state.selectedProfileId }
        e.presentation.isEnabled = e.project != null && profile != null && selection(e).any {
            FtpUploader.isExcluded(it, profile) == include
        }
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val profile = FtpSettings.instance.ensureProfile()
        val files = selection(e)
        files.forEach { file ->
            if (include) {
                // Remove only this exact path; never weaken a shared name or parent-folder rule.
                profile.excludedPaths.removeAll { samePath(it, file.path) }
            } else if (!FtpUploader.isExcluded(file, profile)) {
                profile.excludedPaths.add(file.path.replace('\\', '/'))
            }
        }
        DeploymentFileState.refresh(files)
        if (include) DeploymentServerCheck.settingsChanged(project)
        if (include && files.any { FtpUploader.isExcluded(it, profile) }) Messages.showInfoMessage(project,
            "Some selected items are still excluded by a parent folder or a shared name rule. Include the parent folder or edit Settings > Tools > FTP Deploy > Excluded Paths.",
            "Deployment Exclusions")
    }

    private fun samePath(a: String, b: String) = a.trim().replace('\\', '/').trimEnd('/')
        .equals(b.replace('\\', '/').trimEnd('/'), java.io.File.separatorChar == '\\')
}

class IncludeInDeploymentAction : DeploymentExclusionAction(true)

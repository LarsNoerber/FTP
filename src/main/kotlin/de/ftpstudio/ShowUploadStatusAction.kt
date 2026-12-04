package de.ftpdeploy

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.ui.Messages

class ShowUploadStatusAction : AnAction(), DumbAware {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null && e.getData(CommonDataKeys.VIRTUAL_FILE)?.isDirectory == false
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        val profile = FtpSettings.instance.ensureProfile()
        if (FtpUploader.isExcluded(file, profile)) {
            Messages.showInfoMessage(project, "Excluded from deployment for profile ${profile.name}. Use Include in Deployment or edit Excluded Paths in deployment settings.", "Upload Status")
            return
        }
        if (file.isDirectory || FtpUploader.matchingMapping(file, profile) == null) {
            Messages.showInfoMessage(project, "This file has no deployment mapping.", "Upload Status"); return
        }
        val tracker = DeploymentFileState.instance
        val status = tracker.status(file, profile)
        val stamp = tracker.uploaded(file, profile)
        val message = when (status) {
            DeploymentFileState.Status.FAILED -> (tracker.failureReason(file, profile) ?: "The last upload attempt failed.") + " Retry Upload to FTP. The transfer dialog reports the original error; server responses are not stored."
            DeploymentFileState.Status.NEW -> "No successful upload or matching comparison has been recorded."
            DeploymentFileState.Status.CHANGED -> "Local changes are waiting to be uploaded."
            else -> "No pending local changes since the last upload or matching comparison."
        }
        val time = stamp?.takeIf { it.recordedAt > 0 }?.let {
            "\nLast ${it.source}: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.recordedAt))}"
        }.orEmpty()
        Messages.showInfoMessage(project, "$message\n\nProfile: ${profile.name}\nLocal file: ${file.path}\nDestination: ${FtpUploader.targetPath(file, profile)}$time", "Upload Status")
    }
}

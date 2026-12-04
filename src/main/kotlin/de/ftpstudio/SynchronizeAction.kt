@file:Suppress("PackageDirectoryMismatch")

package de.ftpdeploy

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import java.io.File

class SynchronizeAction : AnAction("Synchronize with Deployment Server…") {
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = FtpSettings.instance.isDeploymentEnabled()
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!FtpSettings.instance.isDeploymentEnabled()) return
        val profile = FtpSettings.instance.ensureProfile().copy(mappings = FtpSettings.instance.ensureProfile().mappings.toMutableList())
        val localRoot = Messages.showInputDialog(project, "Local directory:", "Synchronize", null, project.basePath ?: "", null) ?: return
        val remoteRoot = Messages.showInputDialog(project, "Remote directory relative to server root:", "Synchronize", null, ".", null) ?: return
        val direction = DeploymentChoiceDialog.choose(project, "Choose synchronization direction.", "Synchronize", listOf("Upload local to server", "Download server to local"))
        if (direction < 0) return
        object : Task.Backgroundable(project, "Synchronizing ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    val password = FtpSettings.instance.password(profile) ?: ""
                    FtpSettings.instance.requireDeploymentEnabled()
                    if (direction == 0) {
                        val root = LocalFileSystem.getInstance().refreshAndFindFileByPath(localRoot.replace('\\', '/'))
                            ?: error("Local directory not found: $localRoot")
                        require(root.isDirectory) { "Select a local directory." }
                        FtpUploader.upload(root, profile.copy(rootPath = join(profile.rootPath, remoteRoot), mappings = mutableListOf(FtpSettings.Mapping(root.path, "/"))), password,
                            { indicator.isCanceled }) { file, index, total ->
                            indicator.text = "Uploading ${file.name}"; indicator.text2 = "File $index of $total"; indicator.fraction = index.toDouble() / total
                        }
                    } else {
                        val target = File(localRoot).toPath()
                        downloadTree(profile, password, remoteRoot, target.toAbsolutePath().normalize(), indicator)
                    }
                    if (!indicator.isCanceled) com.intellij.openapi.application.invokeLater { Messages.showInfoMessage(project, "Synchronization finished.", "FTP Deploy") }
                } catch (ex: Exception) {
                    FtpConnectionState.instance.setConnected(false)
                    com.intellij.openapi.application.invokeLater { Messages.showErrorDialog(project, ex.message ?: "Synchronization failed.", "FTP Deploy") }
                }
            }
        }.queue()
    }

    private fun downloadTree(profile: FtpSettings.Profile, password: String, remote: String, local: java.nio.file.Path, indicator: ProgressIndicator) {
        FtpSettings.instance.requireDeploymentEnabled()
        java.nio.file.Files.createDirectories(local)
        for ((name, directory) in RemoteBrowserAction().list(profile, password, join(profile.rootPath, remote))) {
            if (indicator.isCanceled) return
            FtpSettings.instance.requireDeploymentEnabled()
            val remoteChild = join(remote, name)
            require(name.isNotBlank() && name != "." && name != ".." && !name.contains('/') && !name.contains('\\')) { "Invalid remote entry name." }
            val localChild = local.resolve(name).normalize()
            require(localChild.parent == local) { "Invalid remote entry path." }
            if (directory) downloadTree(profile, password, remoteChild, localChild, indicator)
            else {
                indicator.text = "Downloading $name"
                DownloadRemoteAction().download(profile, password, remoteChild, localChild.toString())
            }
        }
    }

    private fun join(a: String, b: String) = listOf(a.trim('/'), b.trim('/')).filter { it.isNotBlank() }.joinToString("/").let { if (a.startsWith('/')) "/$it" else it }
}

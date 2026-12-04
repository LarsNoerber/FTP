@file:Suppress("PackageDirectoryMismatch")

package de.ftpdeploy

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.*
import javax.swing.table.AbstractTableModel

class MappingSyncAction : AnAction(), DumbAware {
    private fun selectedFolder(e: AnActionEvent): VirtualFile? {
        val selection = e.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY)
        val file = if (selection != null) selection.singleOrNull() else e.getData(CommonDataKeys.VIRTUAL_FILE)
        return file?.takeIf { it.isValid && it.isDirectory && it.isInLocalFileSystem }
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val state = FtpSettings.instance.state
        val profile = state.profiles.firstOrNull { it.id == state.selectedProfileId }
        val folder = selectedFolder(e)
        e.presentation.isEnabled = FtpSettings.instance.isDeploymentEnabled() && e.project != null && profile != null && folder != null &&
            FtpUploader.matchingMapping(folder, profile) != null && !FtpUploader.isExcluded(folder, profile)
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        if (!FtpSettings.instance.isDeploymentEnabled()) return
        val folder = selectedFolder(e) ?: run {
            Messages.showInfoMessage(project, "Select exactly one local folder in the project view.", "Sync Check")
            return
        }
        val original = FtpSettings.instance.ensureProfile()
        if (FtpUploader.matchingMapping(folder, original) == null || FtpUploader.isExcluded(folder, original)) {
            Messages.showInfoMessage(project, "Select a non-excluded folder within the active profile's mapping folders.", "Sync Check")
            return
        }
        val profile = original.copy(mappings = original.mappings.map { it.copy() }.toMutableList(),
            excludedPaths = original.excludedPaths.toMutableList())
        val mappings = profile.mappings.filter { it.localPath.isNotBlank() }
        if (mappings.isEmpty()) {
            Messages.showInfoMessage(project, "Add a local folder mapping under Deployment > Mappings first.", "Sync Check")
            return
        }
        FileDocumentManager.getInstance().saveAllDocuments()
        object : Task.Backgroundable(project, "Comparing ${folder.name} with ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    val password = FtpSettings.instance.password(profile).orEmpty()
                    indicator.checkCanceled()
                    require(folder.isValid) { "The selected folder no longer exists: ${folder.path}" }
                    folder.refresh(false, true)
                    val files = FtpUploader.candidates(folder, profile).distinctBy { it.path }
                    require(files.isNotEmpty()) { "No files to compare in ${folder.path}. Check the excluded paths." }
                    val targets = files.map { FtpUploader.targetPath(it, profile) }
                    require(targets.distinct().size == targets.size) { "Several local files map to the same server destination. Correct the mappings first." }
                    val differences = MappingComparator.compare(files, profile, password, indicator)
                    FtpSettings.instance.requireDeploymentEnabled()
                    indicator.checkCanceled()
                    com.intellij.openapi.application.invokeLater {
                        if (project.isDisposed) return@invokeLater
                        if (differences.isEmpty()) Messages.showInfoMessage(project, "Folder: ${folder.path}\nCompared ${files.size} file(s). No content differences found.", "Sync Check")
                        else {
                            val preview = SyncPreview(project, differences, folder.path)
                            if (preview.showAndGet()) upload(project, profile, password, preview.chosen())
                        }
                    }
                } catch (cancel: com.intellij.openapi.progress.ProcessCanceledException) { throw cancel }
                catch (ex: Exception) {
                    com.intellij.openapi.application.invokeLater { Messages.showErrorDialog(project, ex.message ?: "Comparison failed.", "Sync Check") }
                }
            }
        }.queue()
    }

    private fun upload(project: Project, profile: FtpSettings.Profile, password: String, files: List<VirtualFile>) {
        if (files.isEmpty()) return
        object : Task.Backgroundable(project, "Uploading selected changes to ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    indicator.isIndeterminate = false
                    val uploaded = FtpUploader.uploadFiles(files, profile, password, { indicator.isCanceled }) { file, index, total ->
                        indicator.text = "Uploading ${file.name}"
                        indicator.fraction = index.toDouble() / total
                    }
                    if (!indicator.isCanceled) com.intellij.openapi.application.invokeLater {
                        if (!project.isDisposed) UploadSummaryDialog(project, profile.name, uploaded).show()
                    }
                } catch (cancel: com.intellij.openapi.progress.ProcessCanceledException) { throw cancel }
                catch (ex: Exception) {
                    com.intellij.openapi.application.invokeLater { Messages.showErrorDialog(project, ex.message ?: "Upload failed.", "Sync Check") }
                }
            }
        }.queue()
    }
}

private class SyncPreview(project: Project, private val rows: List<MappingComparator.Difference>, private val folderPath: String) : DialogWrapper(project) {
    private val selected = rows.map { it.status != "Missing or unreadable" }.toMutableList()
    private val model = object : AbstractTableModel() {
        override fun getRowCount() = rows.size
        override fun getColumnCount() = 4
        override fun getColumnName(column: Int) = arrayOf("Upload", "Status", "Local file", "Server destination")[column]
        override fun getColumnClass(column: Int): Class<*> = if (column == 0) Boolean::class.javaObjectType else String::class.java
        override fun isCellEditable(row: Int, column: Int) = column == 0
        override fun getValueAt(row: Int, column: Int): Any = when (column) {
            0 -> selected[row]; 1 -> rows[row].status; 2 -> rows[row].file.path; else -> rows[row].target
        }
        override fun setValueAt(value: Any?, row: Int, column: Int) {
            selected[row] = value == true; fireTableCellUpdated(row, column)
            isOKActionEnabled = selected.any { it }
        }
    }
    init { title = "Sync Check - ${rows.size} Differences"; setOKButtonText("Upload Selected"); init(); isOKActionEnabled = selected.any { it } }
    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, 10)).apply {
        add(JPanel(java.awt.GridLayout(0, 1, 0, 6)).apply {
            add(JLabel("Selected folder: $folderPath"))
            add(JLabel("Green: new. Blue: changed. Orange: unreadable, not preselected. Upload replaces server files."))
        }, BorderLayout.NORTH)
        add(JScrollPane(JTable(model).apply {
            autoResizeMode = JTable.AUTO_RESIZE_OFF
            setDefaultRenderer(String::class.java, object : javax.swing.table.DefaultTableCellRenderer() {
                override fun getTableCellRendererComponent(table: JTable, value: Any?, isSelected: Boolean,
                    hasFocus: Boolean, row: Int, column: Int): java.awt.Component {
                    val component = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column)
                    if (!isSelected) foreground = when (rows[table.convertRowIndexToModel(row)].status) {
                        "New" -> com.intellij.ui.JBColor(java.awt.Color(0x267A36), java.awt.Color(0x73C991))
                        "Changed" -> com.intellij.ui.JBColor(java.awt.Color(0x165DB3), java.awt.Color(0x75BEFF))
                        else -> com.intellij.ui.JBColor.ORANGE
                    }
                    toolTipText = value?.toString()
                    return component
                }
            })
            listOf(65, 160, 450, 450).forEachIndexed { index, width -> columnModel.getColumn(index).preferredWidth = width }
        }).apply { preferredSize = Dimension(950, 360) }, BorderLayout.CENTER)
        add(JPanel().apply {
            add(JButton("Select all").apply { addActionListener { selected.indices.forEach { selected[it] = true }; this@SyncPreview.model.fireTableDataChanged(); isOKActionEnabled = true } })
            add(JButton("Select none").apply { addActionListener { selected.indices.forEach { selected[it] = false }; this@SyncPreview.model.fireTableDataChanged(); isOKActionEnabled = false } })
        }, BorderLayout.SOUTH)
    }
    fun chosen() = rows.filterIndexed { index, _ -> selected[index] }.map { it.file }
}

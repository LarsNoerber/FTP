package de.ftpdeploy

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.*
import javax.swing.table.AbstractTableModel

internal class UploadSummaryDialog(
    project: Project,
    profileName: String,
    private val uploaded: List<FtpUploader.UploadedFile>
) : DialogWrapper(project) {
    init {
        title = "Upload Complete - $profileName"
        setOKButtonText("Close")
        init()
    }

    override fun createActions(): Array<Action> = arrayOf(okAction)

    override fun createCenterPanel(): JComponent {
        val table = JTable(object : AbstractTableModel() {
            override fun getRowCount() = uploaded.size
            override fun getColumnCount() = 3
            override fun getColumnName(column: Int) = when (column) {
                0 -> "Local file"
                1 -> "Server destination"
                else -> "Verified size (bytes)"
            }
            override fun getValueAt(row: Int, column: Int) =
                when (column) {
                    0 -> uploaded[row].localPath
                    1 -> uploaded[row].serverPath
                    else -> uploaded[row].verifiedBytes.toString()
                }
            override fun isCellEditable(row: Int, column: Int) = false
        }).apply {
            autoResizeMode = JTable.AUTO_RESIZE_OFF
            columnModel.getColumn(0).preferredWidth = 500
            columnModel.getColumn(1).preferredWidth = 500
            columnModel.getColumn(2).preferredWidth = 160
            fillsViewportHeight = true
        }
        val details = JTextArea(3, 60).apply { isEditable = false; lineWrap = true; wrapStyleWord = true }
        table.selectionModel.addListSelectionListener {
            val file = uploaded.getOrNull(table.selectedRow)
            details.text = file?.let { "Local: ${it.localPath}\nServer: ${it.serverPath}" }.orEmpty()
            details.caretPosition = 0
        }
        return JPanel(BorderLayout(0, 10)).apply {
            add(JLabel("Uploaded and verified ${uploaded.size} file(s) by server path and size. Select a row to view and copy its full paths."), BorderLayout.NORTH)
            add(JScrollPane(table).apply { preferredSize = Dimension(850, 320) }, BorderLayout.CENTER)
            add(JScrollPane(details), BorderLayout.SOUTH)
        }
    }
}

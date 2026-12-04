package de.ftpdeploy

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBList
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.ListSelectionModel

/** Shared directory and transfer-direction chooser. Call on the EDT. */
internal class DeploymentChoiceDialog private constructor(
    project: Project?, message: String, title: String, choices: List<String>
) : DialogWrapper(project, true) {
    private val label = JLabel(message)
    private val list = JBList<String>(choices).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        selectedIndex = 0
        accessibleContext.accessibleName = message
    }

    init {
        this.title = title
        init()
    }

    override fun getPreferredFocusedComponent(): JComponent = list
    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, 10)).apply {
        add(label, BorderLayout.NORTH)
        add(JScrollPane(list).apply { preferredSize = Dimension(580, 280) }, BorderLayout.CENTER)
    }

    companion object {
        fun choose(project: Project?, message: String, title: String, choices: List<String>): Int {
            if (choices.isEmpty()) return -1
            val dialog = DeploymentChoiceDialog(project, message, title, choices)
            return if (dialog.showAndGet()) dialog.list.selectedIndex else -1
        }
    }
}

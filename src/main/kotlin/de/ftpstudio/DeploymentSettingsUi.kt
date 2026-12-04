package de.ftpdeploy

import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.*

/** Shared, theme-aware spacing for settings in both the dialog and tool window. */
internal object DeploymentSettingsUi {
    fun hint(text: String): JComponent = JBLabel("<html>$text</html>").apply {
        foreground = UIUtil.getContextHelpForeground()
    }

    fun page(content: JComponent): JComponent = JBScrollPane(JPanel(BorderLayout()).apply {
        border = JBUI.Borders.empty(16)
        add(content, BorderLayout.NORTH)
    }).apply { border = JBUI.Borders.empty() }

    fun form(): JPanel = JPanel(GridBagLayout())

    fun section(form: JPanel, title: String, description: String) {
        val heading = JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            add(JLabel(title).apply { font = font.deriveFont(java.awt.Font.BOLD) }, BorderLayout.NORTH)
            add(hint(description), BorderLayout.CENTER)
        }
        form.add(heading, GridBagConstraints().apply {
            gridx = 0; gridy = form.componentCount; gridwidth = 2
            weightx = 1.0; fill = GridBagConstraints.HORIZONTAL
            insets = JBUI.insets(if (form.componentCount == 0) 0 else 20, 0, 10, 0)
        })
    }

    fun row(form: JPanel, label: String?, field: JComponent) {
        val row = form.componentCount
        if (label != null) form.add(JLabel(label).apply { labelFor = field }, GridBagConstraints().apply {
            gridx = 0; gridy = row; anchor = GridBagConstraints.LINE_START
            insets = JBUI.insets(5, 0, 5, 12)
        })
        form.add(field, GridBagConstraints().apply {
            gridx = if (label == null) 0 else 1; gridy = row
            gridwidth = if (label == null) 2 else 1
            weightx = 1.0; fill = GridBagConstraints.HORIZONTAL
            insets = JBUI.insets(5, 0)
        })
    }

    fun table(table: JTable) {
        table.rowHeight = maxOf(table.rowHeight, JBUI.scale(28))
        table.showHorizontalLines = false
        table.showVerticalLines = false
        table.fillsViewportHeight = true
        table.tableHeader.reorderingAllowed = false
    }
}

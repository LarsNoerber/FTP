package de.ftpdeploy

import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import javax.swing.*
import java.awt.Color
import java.awt.FlowLayout
import java.awt.Component
import java.awt.Graphics
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import com.intellij.util.ui.JBUI

class DeploymentAppearanceConfigurable : Configurable {
    private val enabled = JCheckBox("Show deployment colors (override Git colors for mapped items)")
    private val folders = JCheckBox("Color folders containing pending uploads")
    private val newColor = JTextField()
    private val changedColor = JTextField()
    private val failedColor = JTextField()
    private val excludedColor = JTextField()
    override fun getDisplayName() = "FTP Deploy Colors"
    override fun createComponent(): JComponent {
        val form = DeploymentSettingsUi.form()
        DeploymentSettingsUi.section(form, "Deployment colors", "Highlight upload status for files and folders inside your mappings.")
        DeploymentSettingsUi.row(form, null, enabled)
        DeploymentSettingsUi.row(form, null, folders)
        DeploymentSettingsUi.section(form, "Status palette", "Choose a color using the picker. You can also enter or copy its RGB hex value.")
        listOf("New / unknown:" to newColor, "Modified:" to changedColor,
            "Failed upload:" to failedColor, "Excluded:" to excludedColor).forEach { (label, field) ->
            field.columns = 8
            DeploymentSettingsUi.row(form, label, colorPicker(label.removeSuffix(":"), field))
        }
        reset()
        return DeploymentSettingsUi.page(form)
    }
    private fun colorPicker(title: String, field: JTextField): JComponent {
        fun currentColor(): Color? = field.text.trim().removePrefix("#")
            .takeIf { it.matches(Regex("[0-9a-fA-F]{6}")) }
            ?.toIntOrNull(16)?.let { Color(it) }
        val choose = JButton("Choose...").apply {
            toolTipText = "Choose the $title color"
            icon = object : Icon {
                override fun getIconWidth() = JBUI.scale(18)
                override fun getIconHeight() = JBUI.scale(18)
                override fun paintIcon(c: Component, g: Graphics, x: Int, y: Int) {
                    g.color = currentColor() ?: c.background
                    g.fillRect(x + 1, y + 1, iconWidth - 2, iconHeight - 2)
                    g.color = c.foreground
                    g.drawRect(x, y, iconWidth - 1, iconHeight - 1)
                }
            }
            addActionListener {
                val color = JColorChooser.showDialog(this, "$title color", currentColor() ?: Color.WHITE)
                if (color != null) field.text = "%06X".format(color.rgb and 0xFFFFFF)
            }
        }
        field.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = choose.repaint()
            override fun removeUpdate(e: DocumentEvent) = choose.repaint()
            override fun changedUpdate(e: DocumentEvent) = choose.repaint()
        })
        field.toolTipText = "RGB hex value (optional manual entry)"
        return JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
            add(choose)
            add(JLabel("Hex:"))
            add(field)
        }
    }

    override fun reset() {
        val state = DeploymentFileState.instance.appearance()
        enabled.isSelected = state.enabled; folders.isSelected = state.folders
        newColor.text = state.newColor; changedColor.text = state.changedColor; failedColor.text = state.failedColor; excludedColor.text = state.excludedColor
    }
    override fun isModified(): Boolean {
        val state = DeploymentFileState.instance.appearance()
        return enabled.isSelected != state.enabled || folders.isSelected != state.folders ||
            newColor.text != state.newColor || changedColor.text != state.changedColor || failedColor.text != state.failedColor || excludedColor.text != state.excludedColor
    }
    override fun apply() {
        val colors = listOf(newColor, changedColor, failedColor, excludedColor).map { it.text.trim().removePrefix("#").uppercase() }
        if (colors.any { !it.matches(Regex("[0-9A-F]{6}")) })
            throw ConfigurationException("Enter six hexadecimal digits for each color, for example 75BEFF.")
        val state = DeploymentFileState.instance.appearance()
        DeploymentFileState.instance.setAppearance(state.copy(enabled = enabled.isSelected, folders = folders.isSelected,
            newColor = colors[0], changedColor = colors[1], failedColor = colors[2], excludedColor = colors[3]))
    }
}

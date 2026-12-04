package de.ftpdeploy

import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.ConfigurationException
import javax.swing.*
import java.awt.GridLayout

class DeploymentAppearanceConfigurable : Configurable {
    private val enabled = JCheckBox("Show deployment colors (override Git colors for mapped items)")
    private val folders = JCheckBox("Color folders containing pending uploads")
    private val newColor = JTextField()
    private val changedColor = JTextField()
    private val failedColor = JTextField()
    private val excludedColor = JTextField()
    override fun getDisplayName() = "FTP Deploy Colors"
    override fun createComponent(): JComponent = JPanel(GridLayout(0, 1, 0, 8)).apply {
        add(enabled); add(folders)
        add(JLabel("New / unknown upload: RGB hex")); add(newColor)
        add(JLabel("Modified: RGB hex")); add(changedColor)
        add(JLabel("Failed upload: RGB hex")); add(failedColor)
        add(JLabel("Excluded: RGB hex")); add(excludedColor)
        reset()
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

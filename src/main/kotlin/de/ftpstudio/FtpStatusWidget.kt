package de.ftpdeploy

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.openapi.wm.CustomStatusBarWidget
import com.intellij.openapi.wm.WindowManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JComponent
import javax.swing.ButtonGroup
import javax.swing.JPopupMenu
import javax.swing.JRadioButtonMenuItem
import javax.swing.JMenuItem
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent

class FtpConnectionState {
    @Volatile var connected: Boolean = false
        private set
    @Volatile private var initialCheckStarted = false

    fun checkOnFirstOpen(project: Project) {
        synchronized(this) {
            if (initialCheckStarted) return
            initialCheckStarted = true
        }
        val settings = FtpSettings.instance
        val profile = settings.ensureProfile().copy()
        if (profile.host.isBlank()) return
        checkProfile(project, profile, settings.password(profile).orEmpty())
    }

    fun checkProfile(project: Project?, profile: FtpSettings.Profile, password: String) {
        setConnected(false)
        object : Task.Backgroundable(project, "Checking ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    FtpConnectionTester.test(profile, password)
                    setConnected(true)
                } catch (_: Exception) {
                    setConnected(false)
                }
            }
        }.queue()
    }

    fun setConnected(value: Boolean) {
        connected = value
        DeploymentFileState.refresh()
        ApplicationManager.getApplication().invokeLater {
        ProjectManager.getInstance().openProjects.forEach { project ->
            val statusBar = WindowManager.getInstance().getStatusBar(project)
            (statusBar?.getWidget(FtpStatusWidget.ID) as? FtpStatusWidget)?.refresh()
            statusBar?.updateWidget(FtpStatusWidget.ID)
        }
        }
    }

    companion object {
        val instance: FtpConnectionState get() = ApplicationManager.getApplication().getService(FtpConnectionState::class.java)
    }
}

class FtpStatusWidgetFactory : StatusBarWidgetFactory {
    override fun getId() = FtpStatusWidget.ID
    override fun getDisplayName() = "FTP Connection Status"
    override fun isAvailable(project: Project) = true
    override fun createWidget(project: Project): StatusBarWidget {
        FtpConnectionState.instance.checkOnFirstOpen(project)
        return FtpStatusWidget()
    }
    override fun disposeWidget(widget: StatusBarWidget) = widget.dispose()
    override fun canBeEnabledOn(statusBar: StatusBar) = true
}

private class FtpStatusWidget : CustomStatusBarWidget {
    private val dot = JLabel(ConnectionDotIcon(FtpConnectionState.instance.connected))
    private val component = JPanel(FlowLayout(FlowLayout.CENTER, 4, 0)).apply {
        isOpaque = false
        add(JLabel("FTP"))
        add(dot)
        toolTipText = if (FtpConnectionState.instance.connected) "FTP: Connected" else "FTP: Not connected"
    }

    init {
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) { if (e.isPopupTrigger) showPopup(e) }
            override fun mouseReleased(e: MouseEvent) { if (e.isPopupTrigger || e.button == MouseEvent.BUTTON1) showPopup(e) }
        }
        component.addMouseListener(mouse)
        component.components.forEach { it.addMouseListener(mouse) }
    }

    override fun ID() = ID
    override fun getComponent(): JComponent = component
    fun refresh() {
        dot.icon = ConnectionDotIcon(FtpConnectionState.instance.connected)
        component.toolTipText = if (FtpConnectionState.instance.connected) "FTP: Connected" else "FTP: Not connected"
        component.repaint()
    }
    private fun showPopup(e: MouseEvent) {
        val popup = JPopupMenu()
        val group = ButtonGroup()
        val state = FtpSettings.instance.state
        state.profiles.forEach { profile ->
            val item = JRadioButtonMenuItem(profile.name, profile.id == state.selectedProfileId)
            group.add(item)
            item.addActionListener {
                state.selectedProfileId = profile.id
                DeploymentServerCheck.settingsChanged()
                FtpConnectionState.instance.setConnected(false)
                val project = ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
                val secret = FtpSettings.instance.password(profile) ?: ""
                FtpConnectionState.instance.checkProfile(project, profile.copy(), secret)
            }
            popup.add(item)
        }
        popup.addSeparator()
        popup.add(JMenuItem("Deployment Settings…").apply {
            addActionListener {
                val project = ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
                ShowSettingsUtil.getInstance().showSettingsDialog(project, FtpSettingsConfigurable::class.java)
            }
        })
        popup.show(component, 0, component.height)
    }
    override fun install(statusBar: StatusBar) = Unit
    override fun dispose() = Unit

    companion object { const val ID = "FtpDeployConnectionStatus" }
}

private class ConnectionDotIcon(private val connected: Boolean) : Icon {
    override fun getIconWidth() = 12
    override fun getIconHeight() = 12
    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = if (connected) Color(0x35, 0xC7, 0x59) else Color(0x86, 0x8C, 0x96)
            g.fillOval(x + 2, y + 2, 8, 8)
        } finally { g.dispose() }
    }
}

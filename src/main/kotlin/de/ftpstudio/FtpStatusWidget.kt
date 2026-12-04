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
import com.intellij.ui.JBColor
import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JComponent
import javax.swing.JPopupMenu
import javax.swing.JMenuItem
import javax.swing.BorderFactory
import javax.swing.UIManager
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent

class FtpConnectionState {
    @Volatile var connected: Boolean = false
        private set
    @Volatile private var initialCheckStarted = false
    @Volatile var checking: Boolean = false
        private set
    @Volatile var connectionError: String? = null
        private set
    private var checkGeneration = 0L
    private var checkingProfile: String? = null

    fun checkOnFirstOpen(project: Project) {
        if (!FtpSettings.instance.isDeploymentEnabled()) return
        val settings = FtpSettings.instance
        val profile = settings.ensureProfile().copy()
        if (profile.host.isBlank()) return
        synchronized(this) {
            if (initialCheckStarted) return
            initialCheckStarted = true
        }
        checkProfile(project, profile)
    }

    /** Reads the password from PasswordSafe inside the background task, never on the EDT. */
    @Synchronized fun checkProfile(project: Project?, profile: FtpSettings.Profile) {
        if (!FtpSettings.instance.isDeploymentEnabled()) {
            setConnected(false)
            return
        }
        val configuration = profile.toString()
        if (checking && checkingProfile == configuration) return
        val generation = ++checkGeneration
        checkingProfile = configuration
        checking = true
        connectionError = null
        setConnected(false)
        object : Task.Backgroundable(project, "Checking ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                var success = false
                var error: String? = null
                try {
                    FtpSettings.instance.requireDeploymentEnabled()
                    FtpConnectionTester.test(profile, FtpSettings.instance.password(profile).orEmpty())
                    indicator.checkCanceled()
                    success = true
                } catch (_: com.intellij.openapi.progress.ProcessCanceledException) {
                    error = "Connection check cancelled"
                } catch (ex: Exception) {
                    // Classify locally; never display raw server responses or credentials.
                    val causes = generateSequence<Throwable>(ex) { it.cause }.take(12).toList()
                    val description = causes.joinToString(" ") { it.javaClass.simpleName + " " + it.message.orEmpty() }.lowercase()
                    error = when {
                        causes.any { it is java.net.SocketTimeoutException || it is java.net.http.HttpTimeoutException } || "timeout" in description -> "Connection timed out"
                        causes.any { it is java.net.UnknownHostException } -> "Server address could not be resolved"
                        "auth" in description || "login" in description || "401" in description || "username or password" in description -> "Login failed; check credentials"
                        causes.any { it is javax.net.ssl.SSLException } -> "Secure connection failed; check the certificate"
                        "root path" in description || "no_such_file" in description -> "Remote root path not found"
                        "403" in description || "permission" in description -> "Access denied; check server permissions"
                        causes.any { it is java.net.ConnectException } -> "Could not connect to server"
                        else -> "Connection check failed; check server settings"
                    }
                } finally {
                    synchronized(this@FtpConnectionState) {
                        if (generation == checkGeneration) {
                            checking = false
                            if (FtpSettings.instance.state.selectedProfileId == profile.id &&
                                FtpSettings.instance.isDeploymentEnabled()) {
                                connectionError = error
                                setConnected(success)
                            }
                        }
                    }
                }
            }
        }.queue()
    }

    fun setDeploymentEnabled(enabled: Boolean, project: Project?) {
        val settings = FtpSettings.instance
        if (settings.isDeploymentEnabled() == enabled) return
        settings.state.deploymentEnabled = enabled
        synchronized(this) { checkGeneration++; checking = false; connectionError = null }
        setConnected(false)
        if (!enabled) {
            DeploymentServerCheck.instance.pause()
            return
        }
        DeploymentServerCheck.settingsChanged(project)
        if (project != null && !project.isDisposed) {
            checkProfile(project, settings.ensureProfile().copy())
        }
    }

    fun setConnected(value: Boolean) {
        connected = value && FtpSettings.instance.isDeploymentEnabled()
        if (connected) connectionError = null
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
    override fun getDisplayName() = "Deployment Connection Status"
    override fun isAvailable(project: Project) = true
    override fun createWidget(project: Project): StatusBarWidget {
        FtpConnectionState.instance.checkOnFirstOpen(project)
        return FtpStatusWidget(project)
    }
    override fun disposeWidget(widget: StatusBarWidget) = widget.dispose()
    override fun canBeEnabledOn(statusBar: StatusBar) = true
}

private class FtpStatusWidget(private val project: Project) : CustomStatusBarWidget {
    private val indicator = JLabel(statusIcon())
    private val component = JPanel(FlowLayout(FlowLayout.CENTER, 0, 0)).apply {
        isOpaque = false
        add(indicator)
    }

    init {
        updateToolTip()
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) { if (e.isPopupTrigger || e.button == MouseEvent.BUTTON1) showPopup(e) }
            override fun mouseReleased(e: MouseEvent) { if (e.isPopupTrigger && !e.isConsumed) showPopup(e) }
        }
        component.addMouseListener(mouse)
        component.components.forEach { it.addMouseListener(mouse) }
    }

    override fun ID() = ID
    override fun getComponent(): JComponent = component
    fun refresh() {
        indicator.icon = statusIcon()
        updateToolTip()
        component.repaint()
    }
    private fun updateToolTip() {
        val settings = FtpSettings.instance.state
        val profile = settings.profiles.firstOrNull { it.id == settings.selectedProfileId }
        val name = profile?.name
        val protocol = profile?.protocol ?: "FTP"
        indicator.text = null
        val status = when {
            !FtpSettings.instance.isDeploymentEnabled() -> "$protocol: Disabled"
            FtpConnectionState.instance.checking -> "$protocol: Checking connection"
            FtpConnectionState.instance.connected -> "$protocol: Connected"
            else -> "$protocol: ${FtpConnectionState.instance.connectionError ?: "Not connected"}"
        }
        val text = name?.let { "$it — $status" } ?: status
        component.toolTipText = text
        indicator.toolTipText = text
        component.revalidate()
    }
    private fun statusIcon() = StatusGraphicIcon(
        FtpSettings.instance.isDeploymentEnabled(),
        FtpConnectionState.instance.connected,
        FtpConnectionState.instance.checking,
        FtpSettings.instance.state.let { state ->
            state.profiles.firstOrNull { it.id == state.selectedProfileId }?.protocol ?: "FTP"
        }
    )
    private fun showPopup(e: MouseEvent) {
        // GitHub-inspired neutral surfaces and blue accent, adapted for the active IDE theme.
        val popupBackground = UIManager.getColor("PopupMenu.background") ?: JBColor.background()
        val popupBorder = JBColor(Color(0xD0D7DE), Color(0x30363D))
        val popupForeground = JBColor(Color(0x1F2328), Color(0xE6EDF3))
        val mutedForeground = JBColor(Color(0x59636E), Color(0x9198A1))
        val hoverBackground = JBColor(Color(0xF3F4F6), Color(0x21262D))
        val popup = object : JPopupMenu() {
            init {
                isOpaque = false
                foreground = popupForeground
                border = object : javax.swing.border.AbstractBorder() {
                    override fun getBorderInsets(component: Component) = java.awt.Insets(7, 7, 7, 7)
                    override fun getBorderInsets(component: Component, insets: java.awt.Insets): java.awt.Insets {
                        insets.set(7, 7, 7, 7)
                        return insets
                    }
                    override fun paintBorder(
                        component: Component,
                        graphics: Graphics,
                        x: Int,
                        y: Int,
                        width: Int,
                        height: Int
                    ) {
                        val g = graphics.create() as Graphics2D
                        try {
                            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                            g.color = popupBorder
                            g.drawRoundRect(x, y, width - 1, height - 1, 24, 24)
                        } finally {
                            g.dispose()
                        }
                    }
                }
            }

            override fun paintComponent(graphics: Graphics) {
                val g = graphics.create() as Graphics2D
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g.color = popupBackground
                    g.fillRoundRect(0, 0, width, height, 24, 24)
                } finally {
                    g.dispose()
                }
            }
        }
        var reopenPopup: (() -> Unit)? = null
        val activeProject = project.takeUnless { it.isDisposed }
        val state = FtpSettings.instance.state
        val activeProfile = state.profiles.firstOrNull { it.id == state.selectedProfileId }
        val deploymentName = "${activeProfile?.protocol ?: "FTP"} Deploy"

        fun section(text: String) = JPanel(java.awt.BorderLayout()).apply {
            isOpaque = true
            background = popupBackground
            // Align section titles with the left edge of the menu content.
            border = BorderFactory.createEmptyBorder(12, 12, 6, 12)
            alignmentX = java.awt.Component.LEFT_ALIGNMENT
            add(javax.swing.JLabel(text).apply {
                font = font.deriveFont(java.awt.Font.BOLD, font.size2D - 2f)
                foreground = mutedForeground
                horizontalAlignment = javax.swing.SwingConstants.LEFT
            }, java.awt.BorderLayout.WEST)
            maximumSize = java.awt.Dimension(Int.MAX_VALUE, preferredSize.height)
        }
        fun pad(item: JMenuItem, canActivate: () -> Boolean = { true }) = item.apply {
            // Use a predictable icon/text grid instead of theme-specific menu columns.
            setUI(object : javax.swing.plaf.basic.BasicMenuItemUI() {
                override fun doClick(manager: javax.swing.MenuSelectionManager) {
                    // BasicMenuItemUI clears the popup before invoking the action listener.
                    if (canActivate()) super.doClick(manager)
                }
            })
            alignmentX = Component.LEFT_ALIGNMENT
            horizontalAlignment = javax.swing.SwingConstants.LEFT
            iconTextGap = 8
            if (icon == null) icon = SpacerIcon(16)
            foreground = popupForeground
            background = popupBackground
            isOpaque = true
            isContentAreaFilled = true
            isFocusPainted = false
            border = BorderFactory.createEmptyBorder(8, 12, 8, 16)
            model.addChangeListener {
                background = if (model.isArmed && isEnabled) hoverBackground else popupBackground
            }
        }
        fun separator() = JPanel().apply {
            isOpaque = true
            background = popupBorder
            alignmentX = Component.LEFT_ALIGNMENT
            preferredSize = java.awt.Dimension(1, 1)
            maximumSize = java.awt.Dimension(Int.MAX_VALUE, 1)
        }
        fun settingsAction() {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, FtpSettingsConfigurable::class.java)
        }

        popup.layout = javax.swing.BoxLayout(popup, javax.swing.BoxLayout.Y_AXIS)
        popup.add(JPanel(java.awt.BorderLayout()).apply {
            isOpaque = true
            background = popupBackground
            alignmentX = Component.LEFT_ALIGNMENT
            border = BorderFactory.createEmptyBorder(10, 12, 12, 12)
            add(javax.swing.JLabel("FTP Deploy").apply {
                font = font.deriveFont(java.awt.Font.BOLD, font.size2D + 2f)
                foreground = popupForeground
            }, java.awt.BorderLayout.WEST)
            maximumSize = java.awt.Dimension(Int.MAX_VALUE, preferredSize.height)
        })
        popup.add(separator())
        popup.add(section("GENERAL"))
        popup.add(pad(JMenuItem(
            if (FtpSettings.instance.isDeploymentEnabled()) "$deploymentName: ON" else "$deploymentName: OFF",
            DeploymentPowerIcon(FtpSettings.instance.isDeploymentEnabled())
        )).apply {
            toolTipText = "Click to turn $deploymentName ${if (FtpSettings.instance.isDeploymentEnabled()) "off" else "on"}"
            addActionListener {
                FtpConnectionState.instance.setDeploymentEnabled(!FtpSettings.instance.isDeploymentEnabled(), project)
                refresh()
                javax.swing.SwingUtilities.invokeLater { reopenPopup?.invoke() }
            }
        })
        popup.add(separator())
        popup.add(pad(JMenuItem("Deployment Settings...", com.intellij.icons.AllIcons.General.Settings)).apply {
            addActionListener { settingsAction() }
        })
        val profileItems = mutableMapOf<String, JMenuItem>()
        fun updateConnectionDisplay() {
            val enabled = FtpSettings.instance.isDeploymentEnabled()
            val selectedId = FtpSettings.instance.state.selectedProfileId
            state.profiles.forEach { profile ->
                profileItems[profile.id]?.apply {
                    val status = when {
                        !enabled -> "${profile.protocol} Deploy is OFF"
                        FtpConnectionState.instance.checking -> "Checking connection"
                        FtpConnectionState.instance.connected -> "Connected"
                        else -> FtpConnectionState.instance.connectionError ?: "Offline"
                    }
                    toolTipText = if (profile.id == selectedId) "${profile.name} (${profile.protocol}): $status" else "Select ${profile.name} (${profile.protocol})"
                    accessibleContext.accessibleDescription = toolTipText
                    repaint()
                }
            }
        }

        popup.add(separator())
        popup.add(section("PROFILE"))
        state.profiles.forEach { profile ->
            val profileItem = object : JMenuItem(profile.name, ProfileStateIcon { state.selectedProfileId == profile.id }) {
                override fun paintComponent(graphics: Graphics) {
                    super.paintComponent(graphics)
                    if (FtpSettings.instance.state.selectedProfileId == profile.id) {
                        ConnectionLedIcon(
                            FtpSettings.instance.isDeploymentEnabled(), FtpConnectionState.instance.connected,
                            FtpConnectionState.instance.checking
                        ).paintIcon(this, graphics, width - 28, (height - 16) / 2)
                    }
                }
            }
            profileItems[profile.id] = profileItem
            popup.add(pad(profileItem) { state.selectedProfileId != profile.id }.apply {
                border = BorderFactory.createEmptyBorder(8, 12, 8, 36)
                addActionListener {
                    if (state.selectedProfileId == profile.id) return@addActionListener
                    state.selectedProfileId = profile.id
                    DeploymentServerCheck.settingsChanged(project)
                    FtpConnectionState.instance.setConnected(false)
                    if (FtpSettings.instance.isDeploymentEnabled()) {
                        FtpConnectionState.instance.checkProfile(project, profile.copy())
                    }
                    refresh()
                    javax.swing.SwingUtilities.invokeLater { reopenPopup?.invoke() }
                }
            })
        }
        updateConnectionDisplay()
        if (state.profiles.isEmpty()) popup.add(pad(JMenuItem("No profile configured")).apply { isEnabled = false })

        val uploadAllAction = UploadAllChangedFilesAction()
        var uploadItem: JMenuItem? = null
        popup.add(separator())
        popup.add(section("ACTIONS"))
        if (activeProfile != null && uploadAllAction.hasAvailableMappingFolders(activeProfile)) {
            uploadItem = pad(JMenuItem("Upload All Changed Files (…)", com.intellij.icons.AllIcons.Actions.Upload)).apply {
                isEnabled = FtpSettings.instance.isDeploymentEnabled() && activeProject != null
                toolTipText = "Count reflects locally recorded file status; refreshed in the background"
                addActionListener { activeProject?.let { uploadAllAction.runForProject(it) } }
            }
            popup.add(uploadItem)
        }

        val resyncItem = pad(JMenuItem("Resync", com.intellij.icons.AllIcons.Actions.Refresh)).apply {
            isEnabled = FtpSettings.instance.isDeploymentEnabled() && activeProject != null &&
                activeProfile != null && activeProfile.host.isNotBlank() &&
                uploadAllAction.hasAvailableMappingFolders(activeProfile)
            toolTipText = "Check the connection and compare mapped files with the server"
            addActionListener {
                if (DeploymentServerCheck.instance.isRunning || FtpConnectionState.instance.checking)
                    return@addActionListener
                val targetProject = activeProject ?: return@addActionListener
                val profile = FtpSettings.instance.ensureProfile().copy()
                FtpConnectionState.instance.checkProfile(targetProject, profile)
                DeploymentServerCheck.instance.request(targetProject, force = true)
                refresh()
                javax.swing.SwingUtilities.invokeLater { reopenPopup?.invoke() }
            }
        }
        popup.add(resyncItem)
        var counting = false
        var lastCountStarted = 0L
        var animationFrame = 0
        val busyIcon = object : Icon {
            override fun getIconWidth() = 16
            override fun getIconHeight() = 16
            override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
                val g = graphics.create() as Graphics2D
                try {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    g.color = JBColor(Color(0x0969DA), Color(0x2F81F7))
                    g.stroke = java.awt.BasicStroke(2f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
                    g.drawArc(x + 2, y + 2, 11, 11, animationFrame * 45, 250)
                } finally { g.dispose() }
            }
        }
        fun updateActions() {
            val busy = DeploymentServerCheck.instance.isRunning || FtpConnectionState.instance.checking
            resyncItem.text = if (busy) "Resync running…" else "Resync"
            animationFrame = (animationFrame + 1) % 8
            resyncItem.icon = if (busy) busyIcon else com.intellij.icons.AllIcons.Actions.Refresh
            resyncItem.repaint()
            resyncItem.isEnabled = !busy && FtpSettings.instance.isDeploymentEnabled() && activeProject != null &&
                activeProfile != null && activeProfile.host.isNotBlank() && uploadAllAction.hasAvailableMappingFolders(activeProfile)
            if (uploadItem != null && activeProfile != null && !counting &&
                System.currentTimeMillis() - lastCountStarted >= 2000) {
                counting = true
                lastCountStarted = System.currentTimeMillis()
                val snapshot = activeProfile.copy(mappings = activeProfile.mappings.map { it.copy() }.toMutableList(),
                    excludedPaths = activeProfile.excludedPaths.toMutableList())
                ApplicationManager.getApplication().executeOnPooledThread {
                    val count = runCatching { uploadAllAction.pendingFileCount(snapshot) }.getOrNull()
                    ApplicationManager.getApplication().invokeLater {
                        counting = false
                        if (!project.isDisposed && popup.isVisible) {
                            uploadItem?.text = if (count == null) "Upload All Changed Files (?)" else "Upload All Changed Files ($count)"
                            popup.pack()
                        }
                    }
                }
            }
        }
        updateActions()

        popup.add(javax.swing.Box.createVerticalStrut(8))

        val graphics = component.graphicsConfiguration
        val screen = component.locationOnScreen
        val bounds = graphics?.bounds ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val insets = graphics?.let { java.awt.Toolkit.getDefaultToolkit().getScreenInsets(it) } ?: java.awt.Insets(0, 0, 0, 0)
        val usableTop = bounds.y + insets.top
        val usableBottom = bounds.y + bounds.height - insets.bottom
        val spaceAbove = screen.y - usableTop
        val spaceBelow = usableBottom - (screen.y + component.height)
        val popupHeight = popup.preferredSize.height
        val popupWidth = popup.preferredSize.width
        val y = if (spaceAbove >= popupHeight || spaceAbove >= spaceBelow) -popupHeight else component.height
        val popupX = component.width - popupWidth
        reopenPopup = {
            if (component.isShowing && !popup.isVisible) {
                val event = MouseEvent(
                    component, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0,
                    component.width / 2, component.height / 2, 1, false, MouseEvent.BUTTON1
                )
                showPopup(event)
            }
        }
        val statusTimer = javax.swing.Timer(350) {
            updateConnectionDisplay()
            updateActions()
            popup.pack()
        }
        popup.addPopupMenuListener(object : javax.swing.event.PopupMenuListener {
            override fun popupMenuWillBecomeVisible(event: javax.swing.event.PopupMenuEvent) {
                updateConnectionDisplay()
                statusTimer.start()
            }
            override fun popupMenuWillBecomeInvisible(event: javax.swing.event.PopupMenuEvent) { statusTimer.stop() }
            override fun popupMenuCanceled(event: javax.swing.event.PopupMenuEvent) { statusTimer.stop() }
        })
        popup.show(component, popupX, y)
    }
    override fun install(statusBar: StatusBar) = Unit
    override fun dispose() = Unit

    companion object { const val ID = "FtpDeployConnectionStatus" }
}

private class StatusGraphicIcon(private val enabled: Boolean, private val connected: Boolean,
                                private val checking: Boolean, protocol: String) : Icon {
    private val text = if (enabled) protocol else "$protocol off"
    private val textFont = UIManager.getFont("Label.font") ?: java.awt.Font("Dialog", java.awt.Font.PLAIN, 12)
    private val width = JLabel().getFontMetrics(textFont).stringWidth(text) + 26
    override fun getIconWidth() = width
    override fun getIconHeight() = 18

    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val foreground = component.foreground ?: Color.GRAY
            val width = iconWidth

            g.font = textFont
            g.color = foreground
            val metrics = g.fontMetrics
            g.drawString(text, x + 5, y + (iconHeight - metrics.height) / 2 + metrics.ascent)

            val centerX = x + width - 9
            val centerY = y + iconHeight / 2
            val isConnected = enabled && connected
            g.color = when {
                !enabled -> Color(0x86, 0x8C, 0x96)
                checking -> Color(0xBF, 0x87, 0x20)
                isConnected -> Color(0x6E, 0x9F, 0x75)
                else -> Color(0xC4, 0x77, 0x70)
            }
            g.stroke = java.awt.BasicStroke(1.5f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
            g.drawOval(centerX - 5, centerY - 5, 10, 10)
            if (enabled && checking) {
                g.drawLine(centerX, centerY - 3, centerX, centerY)
                g.drawLine(centerX, centerY, centerX + 2, centerY + 1)
            } else if (isConnected) {
                g.drawLine(centerX - 2, centerY, centerX - 1, centerY + 1)
                g.drawLine(centerX - 1, centerY + 1, centerX + 2, centerY - 2)
            } else {
                g.drawLine(centerX - 2, centerY - 2, centerX + 2, centerY + 2)
                g.drawLine(centerX + 2, centerY - 2, centerX - 2, centerY + 2)
            }
        } finally { g.dispose() }
    }
}

private class SpacerIcon(private val size: Int) : Icon {
    override fun getIconWidth() = size
    override fun getIconHeight() = size
    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) = Unit
}

private class ProfileStateIcon(private val selected: () -> Boolean) : Icon {
    override fun getIconWidth() = 16
    override fun getIconHeight() = 16

    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val centerX = x + iconWidth / 2
            val centerY = y + iconHeight / 2
            g.color = if (selected()) JBColor(Color(0x0969DA), Color(0x2F81F7)) else JBColor.GRAY
            g.drawOval(centerX - 6, centerY - 6, 12, 12)
            if (selected()) g.fillOval(centerX - 3, centerY - 3, 6, 6)
        } finally {
            g.dispose()
        }
    }
}

private class DeploymentPowerIcon(private val enabled: Boolean) : Icon {
    override fun getIconWidth() = 16
    override fun getIconHeight() = 16

    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = if (enabled) JBColor(Color(0x1A7F37), Color(0x3FB950)) else JBColor.GRAY
            g.stroke = java.awt.BasicStroke(1.8f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
            g.drawArc(x + 2, y + 2, 12, 12, 135, 270)
            g.drawLine(x + 8, y + 1, x + 8, y + 8)
        } finally { g.dispose() }
    }
}

private class ConnectionLedIcon(private val enabled: Boolean, private val connected: Boolean,
                                private val checking: Boolean) : Icon {
    override fun getIconWidth() = 16
    override fun getIconHeight() = 16

    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val color = when {
                !enabled -> JBColor.GRAY
                checking -> JBColor(Color(0x9A6700), Color(0xD29922))
                connected -> JBColor(Color(0x1A7F37), Color(0x3FB950))
                else -> JBColor(Color(0xCF222E), Color(0xF85149))
            }
            g.color = Color(color.red, color.green, color.blue, 45)
            g.fillOval(x + 1, y + 1, 14, 14)
            g.color = color
            g.fillOval(x + 4, y + 4, 8, 8)
        } finally { g.dispose() }
    }
}

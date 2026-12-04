package de.ftpdeploy

import com.intellij.openapi.options.Configurable
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.application.invokeLater
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBTextField
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.*
import javax.swing.table.AbstractTableModel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

class FtpSettingsConfigurable : Configurable {
    private var root: JPanel? = null
    private fun copyProfiles(): MutableList<FtpSettings.Profile> {
        FtpSettings.instance.ensureProfile()
        return FtpSettings.instance.state.profiles.map { profile ->
        profile.copy(mappings = profile.mappings.map { it.copy() }.toMutableList(), excludedPaths = profile.excludedPaths.toMutableList())
        }.toMutableList()
    }
    private val profiles = copyProfiles()
    private val secrets = profiles.associate { it.id to FtpSettings.instance.password(it).orEmpty() }.toMutableMap()
    private var baseline = copyProfiles()
    private var baselineSelected = FtpSettings.instance.state.selectedProfileId
    private val tables = mutableListOf<JTable>()
    private var selected = profiles.indexOfFirst { it.id == FtpSettings.instance.state.selectedProfileId }.coerceAtLeast(0)
    private var updatingProfileList = false
    private lateinit var profileList: JBList<String>
    private val name = JBTextField(); private val host = JBTextField(); private val port = JBTextField("21")
    private val username = JBTextField(); private val password = JPasswordField(); private val rootPath = JBTextField("/")
    private val webUrl = JBTextField(); private val visibleProject = JCheckBox("Visible only for this project")
    private val anonymousLogin = JCheckBox("Login as anonymous")
    private val uploadOnSave = JCheckBox("Upload files automatically after saving")
    private val protocol = JComboBox(arrayOf("FTP", "FTPS", "SFTP", "WebDAV"))
    private val mappings = mutableListOf<FtpSettings.Mapping>()
    private val exclusions = mutableListOf<String>()
    private var initialProfileCount = 0
    private lateinit var mappingModel: MappingModel
    private lateinit var excludedModel: ExcludedModel

    override fun getDisplayName() = "Deployment"
    override fun createComponent(): JComponent {
        val main = JPanel(BorderLayout(16, 0)).apply {
            border = com.intellij.util.ui.JBUI.Borders.empty(12)
        }
        profileList = JBList<String>().apply { selectionMode = ListSelectionModel.SINGLE_SELECTION }
        name.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = refreshProfiles()
            override fun removeUpdate(e: DocumentEvent) = refreshProfiles()
            override fun changedUpdate(e: DocumentEvent) = refreshProfiles()
        })
        val profilePanel = JPanel(BorderLayout(0, 10))
        profilePanel.add(JScrollPane(profileList), BorderLayout.CENTER)
        val buttons = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 0))
        val add = JButton("Add")
        val remove = JButton("Remove")
        add.toolTipText = "Add a deployment server profile"
        remove.toolTipText = "Remove the selected server profile"
        buttons.add(add); buttons.add(remove)
        profilePanel.add(JPanel(BorderLayout(0, 6)).apply {
            add(JLabel("Server profiles").apply { font = font.deriveFont(java.awt.Font.BOLD) }, BorderLayout.NORTH)
            add(DeploymentSettingsUi.hint("Select a server to configure."), BorderLayout.CENTER)
            add(buttons, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        add.addActionListener {
            saveFields()
            val newProfile = FtpSettings.Profile(name = "New server")
            profiles.add(newProfile)
            selected = profiles.lastIndex
            refreshProfiles(); loadFields()
        }
        remove.addActionListener {
            if (profiles.size > 1) {
                saveFields()
                profiles.removeAt(selected.coerceIn(profiles.indices))
                selected = (selected - 1).coerceAtLeast(0).coerceAtMost(profiles.lastIndex)
                refreshProfiles(); loadFields()
            }
        }
        profileList.addListSelectionListener {
            if (!updatingProfileList && !it.valueIsAdjusting && profileList.selectedIndex >= 0 && profileList.selectedIndex != selected) {
                saveFields()
                selected = profileList.selectedIndex
                loadFields()
            }
        }

        val tabs = JTabbedPane()
        tabs.addTab("Connection", connectionPanel())
        tabs.addTab("Mappings", mappingsPanel())
        tabs.addTab("Excluded Paths", excludedPanel())
        main.add(profilePanel, BorderLayout.WEST); main.add(tabs, BorderLayout.CENTER)
        profilePanel.preferredSize = Dimension(210, 450)
        initialProfileCount = profiles.size
        root = main; refreshProfiles(); loadFields()
        return main
    }

    private fun connectionPanel(): JComponent {
        val p = DeploymentSettingsUi.form()
        anonymousLogin.addActionListener {
            password.isEnabled = !anonymousLogin.isSelected
            username.isEnabled = !anonymousLogin.isSelected
        }
        host.emptyText.text = "ftp.example.com"
        webUrl.emptyText.text = "https://example.com (optional)"
        port.columns = 6
        DeploymentSettingsUi.section(p, "Server", "Choose the protocol and address for this profile.")
        listOf("Profile name:" to name, "Protocol:" to protocol, "Host:" to host, "Port:" to port).forEach {
            (label, field) -> DeploymentSettingsUi.row(p, label, field)
        }
        DeploymentSettingsUi.section(p, "Authentication", "Credentials are stored securely in the IDE Password Safe.")
        DeploymentSettingsUi.row(p, null, anonymousLogin)
        DeploymentSettingsUi.row(p, "Username:", username)
        DeploymentSettingsUi.row(p, "Password:", password)
        DeploymentSettingsUi.section(p, "Deployment", "Mappings resolve their server destinations relative to the root path.")
        DeploymentSettingsUi.row(p, "Root path:", rootPath)
        DeploymentSettingsUi.row(p, "Web server URL:", webUrl)
        DeploymentSettingsUi.row(p, null, visibleProject)
        DeploymentSettingsUi.row(p, null, uploadOnSave)
        protocol.addActionListener {
            val defaults = setOf("21", "22", "443")
            if (port.text in defaults) port.text = when (protocol.selectedItem) {
                "SFTP" -> "22"
                "WebDAV" -> "443"
                else -> "21"
            }
        }
        val test = JButton("Test Connection")
        test.addActionListener { testConnection() }
        DeploymentSettingsUi.row(p, null, JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 8)).apply { add(test) })
        return DeploymentSettingsUi.page(p)
    }

    private fun mappingsPanel(): JComponent {
        mappingModel = MappingModel()
        val table = JTable(mappingModel).apply {
            setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
            fillsViewportHeight = true
            preferredScrollableViewportSize = Dimension(500, 120)
        }
        DeploymentSettingsUi.table(table)
        val local = JBTextField().apply { emptyText.text = "Select a local source folder" }
        val remote = JBTextField().apply { emptyText.text = "/ = connection root" }
        val web = JBTextField().apply { emptyText.text = "/" }
        val chooseLocal = JButton("Browse...")
        val chooseRemote = JButton("Browse server...")
        val remove = JButton("Remove mapping")
        val preview = JTextArea(3, 40).apply {
            isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
        }
        var loading = false
        fun updatePreview() {
            val mapping = mappings.getOrNull(table.selectedRow)
            preview.text = if (mapping == null) "Add a mapping, then select it to edit its paths." else {
                val source = mapping.localPath.trimEnd('/', '\\').ifBlank { "<local folder>" }
                val serverRoot = rootPath.text.trimEnd('/').ifBlank { "/" }
                val destination = serverRoot.trimEnd('/') + "/" + mapping.deploymentPath.trim('/')
                "Example upload:\n$source/example.txt\n${destination.trimEnd('/')}/example.txt"
            }
        }
        fun loadMapping() {
            loading = true
            try {
                val mapping = mappings.getOrNull(table.selectedRow)
                local.text = mapping?.localPath.orEmpty()
                remote.text = mapping?.deploymentPath.orEmpty()
                web.text = mapping?.webPath.orEmpty()
                listOf(local, remote, web, chooseLocal, chooseRemote, remove).forEach { it.isEnabled = mapping != null }
                updatePreview()
            } finally { loading = false }
        }
        val listener = object : DocumentListener {
            private fun changed() {
                if (loading) return
                val row = table.selectedRow
                val mapping = mappings.getOrNull(row) ?: return
                mapping.localPath = local.text
                mapping.deploymentPath = remote.text
                mapping.webPath = web.text
                mappingModel.fireTableRowsUpdated(row, row)
                updatePreview()
            }
            override fun insertUpdate(e: DocumentEvent) = changed()
            override fun removeUpdate(e: DocumentEvent) = changed()
            override fun changedUpdate(e: DocumentEvent) = changed()
        }
        listOf(local, remote, web).forEach { it.document.addDocumentListener(listener) }
        rootPath.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = updatePreview()
            override fun removeUpdate(e: DocumentEvent) = updatePreview()
            override fun changedUpdate(e: DocumentEvent) = updatePreview()
        })
        table.selectionModel.addListSelectionListener { if (!it.valueIsAdjusting) loadMapping() }
        val add = JButton("Add mapping").apply {
            addActionListener {
                mappings.add(FtpSettings.Mapping())
                mappingModel.fireTableDataChanged()
                table.setRowSelectionInterval(mappings.lastIndex, mappings.lastIndex)
                local.requestFocusInWindow()
            }
        }
        remove.addActionListener {
            val row = table.selectedRow
            if (row in mappings.indices) {
                mappings.removeAt(row); mappingModel.fireTableDataChanged()
                if (mappings.isNotEmpty()) table.setRowSelectionInterval(row.coerceAtMost(mappings.lastIndex), row.coerceAtMost(mappings.lastIndex))
                loadMapping()
            }
        }
        chooseLocal.addActionListener { choosePath(table, true); loadMapping() }
        chooseRemote.addActionListener { chooseRemotePath(table) { loadMapping() } }
        val details = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createTitledBorder("Selected mapping")
        }
        fun field(title: String, description: String, input: JComponent, button: JButton? = null) {
            val group = JPanel(BorderLayout(0, 5)).apply {
                border = BorderFactory.createEmptyBorder(8, 10, 8, 10)
                alignmentX = JComponent.LEFT_ALIGNMENT
            }
            val text = JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                add(JLabel(title).apply { font = font.deriveFont(java.awt.Font.BOLD) })
                add(DeploymentSettingsUi.hint(description))
            }
            group.add(text, BorderLayout.NORTH)
            val entry = JPanel(BorderLayout(8, 0)); entry.add(input, BorderLayout.CENTER)
            if (button != null) entry.add(button, BorderLayout.EAST)
            group.add(entry, BorderLayout.CENTER)
            details.add(group)
        }
        field("1. Local source folder", "Files inside this folder keep their subfolder structure during upload.", local, chooseLocal)
        field("2. Server destination", "Relative to Connection > Root path. Use / to upload directly into that root.", remote, chooseRemote)
        field("3. Web path (optional)", "Saved as reference only; this field does not change the upload destination.", web)
        details.add(JPanel(BorderLayout()).apply {
            border = BorderFactory.createEmptyBorder(8, 10, 10, 10)
            alignmentX = JComponent.LEFT_ALIGNMENT
            add(preview, BorderLayout.CENTER)
        })
        val content = JPanel(BorderLayout(0, 12))
        val overview = JPanel(BorderLayout(0, 8))
        overview.add(JPanel(BorderLayout(0, 8)).apply {
            add(DeploymentSettingsUi.hint("Map local folders to destinations on this server. Select a row to edit it."), BorderLayout.NORTH)
            add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 0)).apply { add(add); add(remove) }, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        overview.add(JScrollPane(table), BorderLayout.CENTER)
        content.add(overview, BorderLayout.NORTH)
        content.add(details, BorderLayout.CENTER)
        content.add(DeploymentSettingsUi.hint("Overlapping mappings use the most specific local folder. Save changes with Apply."), BorderLayout.SOUTH)
        content.border = BorderFactory.createEmptyBorder(12, 12, 12, 12)
        loadMapping()
        return JScrollPane(content)
    }

    private fun choosePath(table: JTable, mapping: Boolean) {
        val row = table.selectedRow
        val validRow = if (mapping) row in mappings.indices else row in exclusions.indices
        if (!validRow) { Messages.showInfoMessage(root, "Select an entry first.", "FTP Deploy"); return }
        val currentPath = if (mapping) mappings[row].localPath else exclusions[row]
        val chooser = JFileChooser(java.io.File(currentPath)).apply {
            dialogTitle = if (mapping) "Choose Local Folder" else "Choose Excluded File or Folder"
            fileSelectionMode = if (mapping) JFileChooser.DIRECTORIES_ONLY else JFileChooser.FILES_AND_DIRECTORIES
        }
        if (chooser.showOpenDialog(root) == JFileChooser.APPROVE_OPTION) {
            val chosen = chooser.selectedFile.absolutePath.replace('\\', '/')
            if (mapping) { mappings[row].localPath = chosen; mappingModel.fireTableRowsUpdated(row, row) }
            else { exclusions[row] = chosen; excludedModel.fireTableRowsUpdated(row, row) }
            table.selectionModel.setSelectionInterval(row, row)
        }
    }

    private fun chooseRemotePath(table: JTable, onChosen: () -> Unit = {}) {
        val row = table.selectedRow
        if (row < 0) { Messages.showInfoMessage(root, "Select a mapping first.", "FTP Deploy"); return }
        val selectedMapping = mappings[row]
        saveFields()
        val profile = profiles[selected].copy()
        val secret = secrets[profile.id].orEmpty()
        object : Task.Backgroundable(null, "Browsing ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    var path = profile.rootPath.ifBlank { "/" }
                    while (!indicator.isCanceled) {
                        val entries = RemoteBrowserAction().list(profile, secret, path).filter { it.directory }
                        val choices = listOf("Use this directory: $path", "../") + entries.map { "${it.name}/" }
                        val choiceTask = java.util.concurrent.FutureTask {
                            DeploymentChoiceDialog.choose(null, "Remote directory: $path", "Choose Deployment Path", choices)
                        }
                        javax.swing.SwingUtilities.invokeAndWait(choiceTask)
                        val choice = choiceTask.get()
                        if (choice < 0) break
                        if (choice == 0) {
                            com.intellij.openapi.application.invokeLater {
                                val currentRow = mappings.indexOfFirst { it === selectedMapping }
                                if (currentRow >= 0 && profiles[selected].id == profile.id) {
                                    selectedMapping.deploymentPath = path.removePrefix(profile.rootPath.trimEnd('/')).trim('/').let { "/$it" }
                                    mappingModel.fireTableRowsUpdated(currentRow, currentRow)
                                    onChosen()
                                }
                            }
                            break
                        }
                        path = if (choice == 1) path.trimEnd('/').substringBeforeLast('/', "").ifBlank { "/" }.let { "$it/" }
                            else path.trimEnd('/') + "/" + entries[choice - 2].name + "/"
                    }
                } catch (e: Exception) {
                    com.intellij.openapi.application.invokeLater { Messages.showErrorDialog(root, e.message ?: "Remote browsing failed.", "FTP Deploy") }
                }
            }
        }.queue()
    }

    private fun excludedPanel(): JComponent {
        excludedModel = ExcludedModel(); val table = JTable(excludedModel).also { tables.add(it) }
        DeploymentSettingsUi.table(table)
        val p = JPanel(BorderLayout(0, 12)).apply { border = com.intellij.util.ui.JBUI.Borders.empty(16) }
        p.add(JScrollPane(table), BorderLayout.CENTER)
        val bar = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 6, 0)); val add = JButton("Add Exclusion"); val remove = JButton("Remove"); val choose = JButton("Choose Path…")
        add.addActionListener { exclusions.add(""); excludedModel.fireTableDataChanged() }
        remove.addActionListener { val i = table.selectedRow; if (i >= 0) { exclusions.removeAt(i); excludedModel.fireTableDataChanged() } }
        choose.addActionListener { choosePath(table, false) }
        bar.add(add); bar.add(remove); bar.add(choose)
        p.add(JPanel(BorderLayout(0, 10)).apply {
            add(DeploymentSettingsUi.hint("Skip these local files and folders during deployment. Excluding a folder also skips its contents."), BorderLayout.NORTH)
            add(bar, BorderLayout.CENTER)
        }, BorderLayout.NORTH)
        val selectedPath = JBTextField().apply { isEditable = false; emptyText.text = "Select an exclusion to see its path" }
        table.selectionModel.addListSelectionListener { if (!it.valueIsAdjusting) selectedPath.text = exclusions.getOrNull(table.selectedRow).orEmpty() }
        val bottom = JPanel(BorderLayout(8, 0)); bottom.add(JLabel("Excluded path:"), BorderLayout.WEST); bottom.add(selectedPath, BorderLayout.CENTER)
        p.add(bottom, BorderLayout.SOUTH)
        return p
    }

    private fun refreshProfiles() {
        updatingProfileList = true
        try {
            profileList.setListData(profiles.mapIndexed { index, profile ->
                if (index == selected) name.text.ifBlank { "FTP Server" } else profile.name
            }.toTypedArray())
            profileList.selectedIndex = selected.coerceIn(profiles.indices)
        } finally { updatingProfileList = false }
    }
    private fun loadFields() {
        if (profiles.isEmpty()) profiles.add(FtpSettings.Profile())
        val s = profiles[selected.coerceIn(profiles.indices)]
        name.text = s.name; host.text = s.host; username.text = s.username
        protocol.selectedItem = s.protocol
        port.text = s.port.toString()
        password.text = secrets[s.id].orEmpty(); rootPath.text = s.rootPath; webUrl.text = s.webServerUrl
        visibleProject.isSelected = s.visibleOnlyForProject; anonymousLogin.isSelected = s.anonymous
        uploadOnSave.isSelected = s.uploadOnSave
        password.isEnabled = !s.anonymous; username.isEnabled = !s.anonymous
        mappings.clear(); mappings.addAll(s.mappings.map { it.copy() })
        exclusions.clear(); exclusions.addAll(s.excludedPaths)
        if (::mappingModel.isInitialized) mappingModel.fireTableDataChanged()
        if (::excludedModel.isInitialized) excludedModel.fireTableDataChanged()
    }
    private fun saveFields() {
        tables.forEach { if (it.isEditing) it.cellEditor.stopCellEditing() }
        if (profiles.isEmpty()) return
        val s = profiles[selected.coerceIn(profiles.indices)]
        s.name = name.text.ifBlank { "FTP Server" }; s.host = host.text.trim(); s.port = port.text.toIntOrNull() ?: 21
        s.username = username.text.trim(); s.protocol = protocol.selectedItem?.toString() ?: "FTP"
        s.rootPath = rootPath.text.ifBlank { "/" }; s.webServerUrl = webUrl.text.trim()
        s.visibleOnlyForProject = visibleProject.isSelected; s.anonymous = anonymousLogin.isSelected
        s.uploadOnSave = uploadOnSave.isSelected
        s.mappings = mappings.map { it.copy() }.toMutableList(); s.excludedPaths = exclusions.toMutableList()
        secrets[s.id] = String(password.password)
    }

    private fun testConnection() {
        if (!FtpSettings.instance.isDeploymentEnabled()) {
            Messages.showInfoMessage(root, "FTP Deploy is disabled. Enable it from the status-bar menu before testing a connection.", "FTP Deploy")
            return
        }
        saveFields()
        val profile = profiles[selected].copy()
        val secret = secrets[profile.id].orEmpty()
        if (profile.host.isBlank()) {
            Messages.showErrorDialog(root, "Enter an FTP host first.", "FTP Deploy")
            return
        }
        if (!profile.anonymous && (profile.username.isBlank() || secret.isBlank())) {
            Messages.showErrorDialog(root, "Enter a username and password, or enable anonymous login.", "FTP Deploy")
            return
        }
        object : Task.Backgroundable(null, "Testing FTP connection to ${profile.name}", true) {
            override fun run(indicator: ProgressIndicator) {
                try {
                    FtpConnectionTester.test(profile, secret)
                    FtpConnectionState.instance.setConnected(true)
                    invokeLater { Messages.showInfoMessage(this@FtpSettingsConfigurable.root, "${profile.protocol} connection successful.", "FTP Deploy") }
                } catch (e: Exception) {
                    FtpConnectionState.instance.setConnected(false)
                    val detail = e.message ?: "FTP connection failed."
                    invokeLater { Messages.showErrorDialog(this@FtpSettingsConfigurable.root, detail, "FTP Deploy") }
                }
            }
        }.queue()
    }
    override fun isModified(): Boolean {
        saveFields()
        return profiles != baseline || profiles.getOrNull(selected)?.id != baselineSelected ||
            profiles.any { secrets[it.id].orEmpty() != FtpSettings.instance.password(it).orEmpty() }
    }
    override fun apply() {
        saveFields()
        require(profiles.all { it.port in 1..65535 }) { "Port must be between 1 and 65535." }
        val settings = FtpSettings.instance
        val updatedActiveProfile = profiles[selected]
        val previousActiveProfile = settings.state.profiles.firstOrNull { it.id == settings.state.selectedProfileId }
        val connectionChanged = previousActiveProfile == null ||
            settings.state.selectedProfileId != updatedActiveProfile.id ||
            previousActiveProfile.protocol != updatedActiveProfile.protocol ||
            previousActiveProfile.host != updatedActiveProfile.host ||
            previousActiveProfile.port != updatedActiveProfile.port ||
            previousActiveProfile.username != updatedActiveProfile.username ||
            previousActiveProfile.anonymous != updatedActiveProfile.anonymous ||
            previousActiveProfile.rootPath != updatedActiveProfile.rootPath ||
            settings.password(previousActiveProfile).orEmpty() != secrets[updatedActiveProfile.id].orEmpty()
        settings.state.profiles = profiles.map { it.copy(mappings = it.mappings.map { m -> m.copy() }.toMutableList(), excludedPaths = it.excludedPaths.toMutableList()) }.toMutableList()
        settings.state.selectedProfileId = profiles[selected].id
        DeploymentFileState.refresh()
        profiles.forEach { settings.setPassword(it, secrets[it.id].orEmpty()) }
        baseline = copyProfiles()
        baselineSelected = settings.state.selectedProfileId
        DeploymentServerCheck.settingsChanged()
        if (connectionChanged) {
            val profile = settings.ensureProfile().copy()
            FtpConnectionState.instance.setConnected(false)
            if (settings.isDeploymentEnabled() && profile.host.isNotBlank()) {
                FtpConnectionState.instance.checkProfile(null, profile)
            }
        }
    }
    override fun reset() {
        profiles.clear(); profiles.addAll(copyProfiles())
        if (profiles.isEmpty()) profiles.add(FtpSettings.Profile())
        selected = profiles.indexOfFirst { it.id == FtpSettings.instance.state.selectedProfileId }.coerceAtLeast(0)
        secrets.clear(); profiles.forEach { secrets[it.id] = FtpSettings.instance.password(it).orEmpty() }
        baseline = copyProfiles(); baselineSelected = FtpSettings.instance.state.selectedProfileId
        if (::profileList.isInitialized) { refreshProfiles(); loadFields() }
    }
    override fun disposeUIResources() { root = null }

    private inner class MappingModel : AbstractTableModel() {
        private val columns = arrayOf("Local source folder", "Server destination", "Web path (reference)")
        override fun getRowCount() = mappings.size
        override fun getColumnCount() = columns.size
        override fun getColumnName(column: Int) = columns[column]
        override fun getValueAt(row: Int, column: Int) = when (column) { 0 -> mappings[row].localPath; 1 -> mappings[row].deploymentPath; else -> mappings[row].webPath }
        override fun isCellEditable(row: Int, column: Int) = false
        override fun setValueAt(value: Any?, row: Int, column: Int) { val m = mappings[row]; when(column) { 0 -> m.localPath=value?.toString().orEmpty(); 1 -> m.deploymentPath=value?.toString().orEmpty(); else -> m.webPath=value?.toString().orEmpty() }; fireTableCellUpdated(row,column) }
    }
    private inner class ExcludedModel : AbstractTableModel() {
        override fun getRowCount() = exclusions.size
        override fun getColumnCount() = 1
        override fun getColumnName(column: Int) = "Excluded path"
        override fun getValueAt(row: Int, column: Int) = exclusions[row]
        override fun isCellEditable(row: Int, column: Int) = true
        override fun setValueAt(value: Any?, row: Int, column: Int) { exclusions[row] = value?.toString().orEmpty(); fireTableCellUpdated(row,column) }
    }
}

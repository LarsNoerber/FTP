package de.ftpdeploy

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@State(name = "FtpDeploySettings", storages = [Storage("ftp-deploy.xml")])
class FtpSettings : PersistentStateComponent<FtpSettings.State> {
    data class Mapping(var localPath: String = "", var deploymentPath: String = "/", var webPath: String = "/")
    data class Profile(
        var id: String = java.util.UUID.randomUUID().toString(), var name: String = "FTP Server",
        var host: String = "", var port: Int = 21, var username: String = "", var anonymous: Boolean = false,
        var protocol: String = "FTP",
        var rootPath: String = "/", var webServerUrl: String = "", var visibleOnlyForProject: Boolean = true,
        var uploadOnSave: Boolean = false,
        var mappings: MutableList<Mapping> = mutableListOf(), var excludedPaths: MutableList<String> = mutableListOf()
    )
    data class State(
        var profiles: MutableList<Profile> = mutableListOf(), var selectedProfileId: String = "",
        var deploymentEnabled: Boolean = true,
        // Legacy fields kept so settings written by versions 0.1.0 and earlier can be migrated.
        var name: String = "", var host: String = "", var port: Int = 21,
        var username: String = "", var remoteDirectory: String = "/"
    )

    private var state = State()
    override fun getState() = state
    override fun loadState(state: State) {
        this.state = state
        if (state.profiles.isEmpty() && state.host.isNotBlank()) {
            val migrated = Profile(
                name = state.name.ifBlank { "FTP Server" }, host = state.host,
                port = state.port, username = state.username, rootPath = state.remoteDirectory.ifBlank { "/" }
            )
            state.profiles.add(migrated)
            state.selectedProfileId = migrated.id
            val legacyPassword = PasswordSafe.instance.getPassword(
                CredentialAttributes(generateServiceName("FTP Deploy", "server"))
            )
            if (!legacyPassword.isNullOrEmpty()) setPassword(migrated, legacyPassword)
        }
        state.profiles.forEach { profile ->
            if (profile.host.contains("com.intellij.diagnostic.PluginException") || profile.host.length > 255) profile.host = ""
        }
        // Drop extra empty profiles left behind by the earlier profile editor.
        val nonEmpty = state.profiles.filter { profile ->
            profile.host.isNotBlank() || profile.username.isNotBlank() || profile.mappings.isNotEmpty() ||
                profile.excludedPaths.isNotEmpty() || !password(profile).isNullOrEmpty()
        }
        if (nonEmpty.isEmpty() && state.profiles.size > 1) {
            val keep = state.profiles.firstOrNull { it.id == state.selectedProfileId } ?: state.profiles.first()
            state.profiles.clear()
            state.profiles.add(keep)
            state.selectedProfileId = keep.id
        } else if (nonEmpty.isNotEmpty()) {
            state.profiles.retainAll(nonEmpty.toSet())
            if (state.profiles.none { it.id == state.selectedProfileId }) state.selectedProfileId = state.profiles.first().id
        }
        ensureProfile()
    }
    fun ensureProfile(): Profile {
        if (state.profiles.isEmpty()) state.profiles.add(Profile())
        if (state.selectedProfileId.isBlank() || state.profiles.none { it.id == state.selectedProfileId }) state.selectedProfileId = state.profiles.first().id
        return state.profiles.first { it.id == state.selectedProfileId }
    }
    fun isDeploymentEnabled(): Boolean = state.deploymentEnabled
    fun requireDeploymentEnabled() {
        check(state.deploymentEnabled) { "FTP Deploy is disabled. Enable it from the status-bar menu to use deployment features." }
    }
    fun password(profile: Profile = ensureProfile()): String? = PasswordSafe.instance.getPassword(credentials(profile))
    fun setPassword(profile: Profile, value: String) = PasswordSafe.instance.set(credentials(profile), Credentials(profile.username, value))
    private fun credentials(profile: Profile) = CredentialAttributes(generateServiceName("FTP Deploy", profile.id))

    companion object {
        val instance: FtpSettings get() = ApplicationManager.getApplication().getService(FtpSettings::class.java)
    }
}

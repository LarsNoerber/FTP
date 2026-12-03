# FTP Deploy project rules

These rules apply to this repository, an IntelliJ Platform plugin for Android Studio. Read `README.md` for setup,
supported features, compatibility, and local build commands before changing those areas.

## Structure and responsibilities

- Plugin sources are under `src/main/kotlin/de/ftpstudio/`. Existing Kotlin declarations use package `de.ftpdeploy`;
  preserve package names unless deliberately migrating all affected references and registrations.
- `FtpSettings` owns persisted profile and mapping state. Keep passwords in IntelliJ `PasswordSafe`; do not move
  credentials into persisted profile fields.
- `FtpConnectionTester` owns protocol connection checks. Keep protocol-specific connection/listing behavior consistent
  across FTP, FTPS, SFTP, and WebDAV features.
- Actions own user-invoked transfers and browsing. Keep network and filesystem work off the Swing event dispatch
  thread, and send UI updates back through IntelliJ's UI mechanisms.
- `FtpSettingsConfigurable` owns deployment settings UI and its editable profile, mapping, and exclusion tables.
  Preserve edits between profile switches and settings apply/reset operations.
- `FtpStatusWidget` and `FtpConnectionState` own the status bar indicator and shared connection state. Avoid duplicate
  concurrent checks when multiple projects/widgets open.
- Update `src/main/resources/META-INF/plugin.xml` when adding or moving services, configurables, actions, listeners,
  or status widgets. Preserve plugin ID, persisted settings identifiers, and widget/action IDs unless migration is
  requested.

## Runtime and compatibility

- Never block the EDT on FTP/SFTP/WebDAV network operations or file transfers. Apply sensible connection/read timeouts
  and close clients in `finally`/`use` blocks.
- Treat remote paths as server paths; do not resolve them with local filesystem APIs. Keep mapping paths and root-path
  behavior consistent for each protocol.
- Handle connection, authentication, missing-path, and transfer errors with useful user-facing messages. Do not log
  or expose passwords, authorization headers, or other credentials.
- Preserve existing profile migration behavior and PasswordSafe credential keys. Do not silently discard configured
  mappings or exclusions.
- Keep user-facing plugin strings in English, consistent with the existing settings and action labels.
- Preserve the IntelliJ Platform baseline and supported build range in `build.gradle.kts` unless compatibility changes
  are requested.

## Working on changes

- Preserve existing user edits. Do not reset files, commit, publish, upload, or install plugins unless requested.
- Use `rg` to find source files and references. Keep generated `build/`, `.gradle/`, and IDE output out of source edits.
- For requested builds, use the Gradle wrapper and report the resulting artifact. `buildPlugin` creates the installable
  ZIP under `build/distributions/`; `build` also compiles and packages the project but is not the documented install
  workflow.
- Do not add or run tests unless requested. Report the checks actually performed and any unresolved limitations.
- Update `README.md` when user-visible features, installation steps, supported protocols, or build instructions change.

# FTP Deploy for Android Studio

Deploy mapped project files over FTP, FTPS, SFTP or WebDAV. Configure server profiles, upload pending changes, compare remote contents and track deployment status. Free and MIT-licensed.

Current release: **26.12.024**. [User Guide](https://larsnoerber.github.io/FTP/guide.html) · [Privacy Policy](https://larsnoerber.github.io/FTP/privacy-policy.html) · [Issues](https://github.com/LarsNoerber/FTP/issues)

## Local protocol integration checks

The protocol tests start real AsyncSSH SFTP, pyftpdlib FTPS and WsgiDAV HTTP/HTTPS servers on loopback with dynamically assigned ports and disposable test directories. They call the plugin's connection, upload, download, listing and comparison code inside an isolated IntelliJ test application. No saved IDE profiles or real server credentials are used.

On Windows, prepare Python 3.12 and run:

```powershell
py -3.12 -m venv build/protocol-venv
.\build\protocol-venv\Scripts\python.exe -m pip install -r tools/protocol-requirements.txt
.\gradlew.bat test --tests de.ftpdeploy.ProtocolIntegrationTest
```

The report is written to `build/reports/tests/test/index.html`. Coverage includes authentication failure, missing root, new files, nested directories, empty files, spaces, Unicode and literal plus signs, upload verification, download contents, same-size remote changes, overwrite, unmapped selections, disabled deployment and a trailing slash in the WebDAV root. Servers stop after each test. Additional checks cover 8 MiB binary upload/download, unknown and changed SSH host keys, HTTPS rejection with an untrusted certificate and a mismatched hostname, trusted HTTPS, explicit FTPS with required protected data connections, exclusion filtering, most-specific mapping selection, cancellation before transfer and at the per-file callback, stopped servers, HTTP 500, incorrect upload verification size, truncated downloads and a stalled request bounded by its timeout. FTPS runs against a TLS 1.2 test server: TLS 1.3 showed intermittent transfer-completion timeouts with this local Java/pyOpenSSL combination and is not considered verified. Set the environment variable `FTP_TEST_TLS13=true` to reproduce that variant. These checks do not establish interoperability with every server, FTPS certificate/hostname validation, cancellation in the middle of every blocking library call, or correct rendering in a running IDE.

Local protocol testing found and fixed WebDAV download and browsing URL encoding for special characters, literal plus-sign decoding in listings, and downloads with a trailing slash in the configured root. FTPS tests also found and fixed missing UTF-8 negotiation for file names.

## Build

Open this directory in Android Studio as a Gradle project and select **Use Gradle Wrapper**. The project requires Java 17 or newer and downloads its Gradle and IntelliJ Platform dependencies on the first build.

Run the Gradle task `buildPlugin`, or from PowerShell:

```powershell
.\gradlew.bat buildPlugin
```

The installable plugin ZIP is written to `build/distributions/ftp-deploy-plugin-26.12.024.zip`. Published builds are available on the [GitHub Releases page](https://github.com/LarsNoerber/FTP/releases).

## Install for a local test

In Android Studio, open **Settings → Plugins → ⚙ → Install Plugin from Disk…**, select the ZIP above, and restart Android Studio. The build targets the IntelliJ Platform 2025.3 baseline and declares compatibility with platform builds 251 through 263.

The plugin currently provides FTP, FTPS, SFTP and WebDAV profiles; connection testing; mappings and excluded paths; remote directory selection for mapping deployment paths; recursive file/folder upload; optional upload on save; upload of pending files across all mapped folders; transfer progress and status-bar indicator; a remote directory browser; remote file download; and directory synchronization in either upload or download direction. Use the status-bar menu to disable FTP Deploy and pause server checks and deployment actions. Synchronization is a selected one-way pass; automatic conflict detection and merge decisions are not implemented.

For setup and step-by-step explanations of upload modes, Sync Check, status colors, exclusions, and server tools, see the [FTP Deploy User Guide](https://larsnoerber.github.io/FTP/guide.html).

## Changes in 0.3.12

- Upload remains available while a project is open, including during indexing, and resolves editor files. Missing selections produce a message.
- Manual upload saves pending document changes; upload on save is queued after saving.
- Profile edits stay in the settings dialog until Apply. Reset restores saved profiles, credentials, mappings and exclusions; active table edits are committed before switching profiles or applying.
- SFTP and WebDAV use bounded connection/request timeouts. FTPS data transfers enable protected data channels.
- Remote download and synchronization paths no longer duplicate the server root. Synchronization stops without a success message when canceled.
- WebDAV directory listings support XML namespaces, and uploads create missing child directories.

## Folder mappings

In **Deployment > Mappings**, add a mapping and select its row to edit the paths below the overview.

1. **Local source folder**: the folder on your computer whose files should be uploaded. Choose it with **Browse...**.
2. **Server destination**: a path relative to the connection's **Root path**. `/` means that root itself. For example, root `/var/www` and destination `/assets` upload into `/var/www/assets`. **Browse server...** selects an existing destination.
3. **Web path (optional)**: stored reference information only; currently not used for transfers or opening URLs.

The example below the fields shows where `example.txt` would be uploaded. Files retain their subfolder structure. If mappings overlap, the most specific local source folder wins. Click **Apply** to save changes, or **Reset** to restore saved settings.

## Changes in 0.3.13

Uploads require a matching local folder mapping. Files outside all configured mapping folders are rejected before any transfer begins, rather than uploaded into the connection root. Auto-upload ignores files outside mappings. Successful single-file uploads display the destination server path. On Windows, local folder matching ignores letter case.

After a successful manual upload, a scrollable summary lists every transferred local file and its server destination. Select a row to view and copy the full paths. WebDAV destinations are shown as URLs.

## Changes in 0.3.14

FTP/FTPS uploads stay in the destination directory after creating it. Each subsequent file starts from the configured connection root before entering its own destination. The upload summary uses the server-confirmed working directory instead of only the calculated path. Previous versions could create the correct directories but upload the files into the connection root.

Uploads are counted as successful only after verifying that the destination file exists and its reported size matches the local byte count. FTP/FTPS use MLST or a file listing, SFTP uses stat, and WebDAV uses HEAD with Content-Length. If verification is unavailable or fails, the operation reports an error instead of success. This is a path and size check, not a byte-for-byte content comparison. The summary includes the verified byte count for each file.

## Sync check (0.3.15)

Select exactly one local folder in the project view, then use **Find Action** (Ctrl+Shift+A) to run **Sync Check - Upload Changed Files...**. Only this folder and its files/subfolders are compared. There is no separate mapping-folder chooser. The comparison respects exclusions and uses the most specific configured mapping for each file. Every compared file must have a matching mapping. The preview displays the selected folder path. The action is disabled for files or multiple selected folders.

Existing remote files are read and compared with SHA-256, so changes of equal file size are detected. This requires remote read permissions and downloads file contents during comparison. SFTP uses temporary files that are removed after comparison; FTP/FTPS and WebDAV stream remote contents for hashing. Comparison runs in the background and can be canceled.

The preview shows new files in green and changed content in blue, with text statuses and upload checkboxes. Select all, select none, or choose individual files; **Upload selected** uploads only that selection and uses the existing destination/size verification and summary. Server-only files are not deleted. The comparison is a snapshot; concurrent local or remote edits can change the result before upload.

## Changes in 0.3.16

Sync Check is scoped to the single local folder selected in the project tree, including its subfolders. The mapping-folder chooser and Tools menu entry were removed. Mappings still determine each file's destination; they do not expand the comparison to other local folders.

## Marketplace preparation

The `marketplace/` folder contains the English listing description, release notes, draft listing fields and three 1280 x 800 feature diagrams. The diagrams are informational artwork, not screenshots. The active **Neon Gate** icon pairs an upload arrow with an illuminated cyan-to-violet gateway, representing file deployment from project to server. Separate light- and dark-theme SVGs are included under `src/main/resources/META-INF/`; unused concepts remain in `design/icon-drafts/`.

Open configuration under **Settings > Tools > FTP Deploy** or select the **FTP Deploy** tool window from the right-side icon stripe. The tool window includes the deployment profile, mapping, exclusion, and color settings, plus the enable/disable switch. Use **Apply** and **Reset** for the selected settings tab. Fresh installations initialize a default profile before creating the settings view.

The descriptor identifies LarsNoerber as vendor with a GitHub profile URL. The plugin is free of charge and its project code is MIT-licensed; compatibility across the declared 251–263.* range has not been validated with Plugin Verifier. See the [Privacy Policy](https://larsnoerber.github.io/FTP/privacy-policy.html) for the plugin's data practices.

## Deployment colors in the project tree

Mapped, non-excluded files for the active server profile appear orange when no successful upload or matching comparison has been recorded, blue when locally modified since that point, and red after a failed upload attempt. A verified upload clears the pending color. Up-to-date mapped files use the normal tree foreground (white in a dark theme). Deployment colors take precedence over Git colors while deployment coloring is enabled.

Folders also indicate pending files in their subfolders. Red takes precedence over blue, then orange. Folder summaries are computed in the background. Files outside mappings retain their normal IDE appearance. Excluded files and folders inside upload mappings appear gray by default. Editing, saving, VFS file changes, uploads and profile/settings changes refresh the display.

Hover over a file or folder to see its deployment status and profile. File tooltips also show the destination and the time of the last recorded upload or matching comparison. **Show Upload Status** in the project context menu shows these details and, after a failed attempt, a safe error category with retry guidance. Full server responses are not retained; the original transfer dialog reports the error. Failure markers last for the current IDE session and clear after a successful upload or matching comparison.

Select one or more local files or folders, then right-click and choose **FTP Deploy > Upload Changed Files** to upload only mapped, non-excluded new, modified or failed files. Selected folders include their subfolders. The same action is available from the editor context menu for its current file. Unchanged files are skipped. This uses the locally recorded state without contacting the server for comparison first. The action saves pending document edits and shows the normal verified upload summary. It overwrites the corresponding server files and does not delete remote files. An empty selection of pending files produces an informational message.

Choose **FTP Deploy > Upload All Changed Files** in the project/editor context menu or the FTP status-bar menu to upload all new, modified or failed files across every available mapping folder in the active profile. Excluded files and folders are skipped. The action uses locally recorded file status and does not compare contents with the server first; run Sync Check when you need a remote content comparison. Pending editor changes are saved before upload, and the normal verified upload summary is shown. The command is blocked while FTP Deploy is disabled in the status-bar menu.

Under **Settings > Tools > FTP Deploy > FTP Deploy Colors**, enable or disable deployment colors and folder coloring, and customize the new, modified and failed colors using six-digit RGB hex values. These settings are saved locally; disabling colors preserves upload history and does not disable Upload Changed Files.

**Sync Check - Upload Changed Files...** records matching files as clean after comparing their contents with SHA-256. This also establishes a baseline for files uploaded before this feature existed, without uploading them again. A file changed during local comparison is not recorded as clean.

Upload history survives IDE restarts and is scoped to the profile, connection and destination path. Earlier uploads from versions without this feature are initially unknown and appear orange. Local change tracking uses file timestamps/sizes and unsaved editor changes; it is not a continuous remote comparison and cannot detect independent server changes or local changes that preserve both timestamp and size. Use Sync Check for a content comparison against the server. An upload baseline is captured before transfer so concurrent local edits remain pending.

## Context menu

Deployment actions are grouped under **FTP Deploy** in the project-tree and editor context menus: **Upload to FTP**, **Upload Changed Files**, and **Show Upload Status**. **Upload Changed Files** supports files, folders and multiple selections. Sync Check is omitted from the context menu and remains available through Find Action for exactly one selected folder. Remote browsing, downloads and directory synchronization remain available in the Tools menu.

## Automatic server checks

On project startup, after applying deployment settings, and when switching the active profile in the status bar, the plugin compares local files under the active profile's mapping folders against the server in one cancellable background task with a single progress indicator. Overlapping mappings are scanned from their outermost roots once, and excluded paths are skipped. Folder color summaries are also computed in the background from one scan per mapping root instead of rescanning every project-tree folder. Matching contents use the normal tree color (white in dark themes); missing remote files are orange and different contents are blue. These checks do not upload, download into the project, or delete files. Existing remote files are read for SHA-256 comparison, which requires read permissions and can transfer substantial data for large mappings. Checks across project windows are serialized; obsolete queued configurations are superseded.

Colors reflect the last completed comparison until another check finishes. If a check fails, a notification explains that the displayed state may be stale. Changes made independently on the server between checks require another Sync Check, settings Apply or project restart. The previous default green pending color is migrated to orange; custom colors remain configurable.

## Changes in 0.3.17

Adds persistent deployment history, file and folder colors, configurable colors, upload-status details, automatic background server comparison, and a grouped FTP Deploy context menu. Upload Changed Files supports individual files, folders and multiple selections. Sync Check remains available through Find Action. Up-to-date mapped files use the normal theme foreground, while missing or unverified files appear orange by default.

## Changes in 0.3.18

Remote browsing, mapping destination selection and synchronization direction use a shared list dialog instead of deprecated Messages selection dialogs. Kotlin compilation uses JVM interface defaults to avoid generated calls to obsolete decorator and status-widget overloads. The platform baseline and compatibility range are unchanged. The plugin descriptor includes LarsNoerber as vendor.

## Exclude files and folders from deployment

In the project-tree or editor context menu, choose **FTP Deploy > Exclude from Deployment** for selected files or folders. Multiple selections are supported. The action saves exact local paths in the active profile's existing Excluded Paths list, which persists across IDE restarts. Excluding a folder excludes its descendants. Existing exclusions and upload history are preserved. Future manual uploads, upload-on-save and server comparisons skip excluded items; already running operations can finish using their earlier settings snapshot. Exclusion does not delete local or remote files.

Excluded files and folders inside upload mappings appear gray, including items excluded by a parent folder or a shared name rule. The tooltip identifies the exclusion and active profile. Customize the excluded color under **FTP Deploy Colors**. Disabling deployment colors also disables exclusion coloring.

Choose **Include in Deployment** to remove exact-path exclusions for the selected items. If an item remains excluded by a parent or a shared name rule, the plugin explains where to adjust that rule without removing exclusions for unrelated items. Including files queues a background server check. Both actions are also reflected in **Settings > Tools > FTP Deploy > Excluded Paths**.

## Status-bar settings shortcut

Click the FTP status-bar indicator to open its menu. **SFTP Deploy: ON/OFF** controls whether the plugin may connect to deployment servers. When disabled, queued automatic server checks are discarded, new comparisons and transfers are blocked, and the status bar shows **FTP off**. A network request already in progress may finish before it stops. The setting is saved in IDE settings and remains disabled after restarting the IDE. Choose **Deployment Settings...** to open **Tools > FTP Deploy** directly, or use the **FTP Deploy** tool window in the right-side icon stripe for profile, mapping, exclusion, and color settings.

## Mapping scope of deployment colors

All FTP Deploy colors and tooltips apply only to a configured local mapping folder and its descendants, including the gray exclusion color. Parent folders above mapping roots and files outside all mappings keep their standard IDE/Git appearance. Folder status colors are restricted to folders within mappings as well. A file outside mappings can still appear blue because it has uncommitted Git changes; this is independent of FTP Deploy.

Uploads and Sync Check are disabled for selections outside the active profile's mappings, including parent folders above a mapping root. Upload actions also reject excluded items and mixed selections containing unmapped or excluded entries. Runtime validation rejects an out-of-mapping upload selection before connecting; it does not silently upload only a subset. Both upload commands accept multiple mapped selections.

## License and third-party notices

FTP Deploy is distributed free of charge. Its project code is licensed under the **MIT License**; see [LICENSE](LICENSE). The same text is packaged in the plugin JAR at `META-INF/LICENSE.txt`.

Bundled libraries retain their own licenses. The plugin JAR includes `META-INF/THIRD-PARTY-NOTICES.txt` and the complete third-party texts under `META-INF/licenses/`, including upstream SSHJ notices and its BCrypt license header. `META-INF/licenses/SOURCES.json` records the exact source URLs or bundled JAR entries used. The existing library JARs remain unmodified. Keep these notices when redistributing the plugin, and update them when dependency versions change.

## Changes in 26.12.001

Replaces the plugin's previous upload/check mark with the **Neon Gate** icon in both light and dark themes. The arrow shows files moving upward into deployment; the cyan-violet gate represents the route from the local project to the server. Marketplace listing text now explains this visual identity. Alternative icon concepts remain in `design/icon-drafts/`. Automatic server comparisons are limited to active mapping folders, run in one cancellable background task, and display counts instead of file paths.

## Changes in 26.12.005

- Allow the plugin to update without an IDE restart: running background checks are cancelled when the plugin unloads, and project startup uses the current ProjectActivity API.

## Changes in 26.12.006

- Refresh the status-bar popup with GitHub-inspired light and dark colors, clearer separation, and more generous spacing.

## Changes in 26.12.007

- Restore the popup background from the active IDE theme. Align section headings to the left and clarify FTP Deploy ON/OFF, connection status, profile, settings, and upload controls with labeled sections and separators.

## Changes in 26.12.008

- Left-align popup section headings, remove the repeated profile name, and label the settings button.

## Changes in 26.12.009

- Show Settings as a text button and keep the popup open when toggling FTP Deploy or selecting a profile.

## Changes in 26.12.010

- Place deployment settings on their own row and left-align section headings in full-width header rows.

## Changes in 26.12.011

- Add an upload icon to the Upload All Changed Files popup action.

## Changes in 26.12.012

- Align profile, settings, and upload rows on a shared icon and text grid, with section headings aligned to the text column.

## Changes in 26.12.013

- Refresh the popup after profile selection and update its connection status while it remains open.

## Changes in 26.12.003

The status bar popup is organized into PROFILE, ACTIONS and GENERAL sections with inline profile selection and more spacing.

## Changes in 26.12.002

Connection setup for browsing, downloads and connection tests is shared across FTP, FTPS, SFTP and WebDAV. Anonymous login and empty root paths behave consistently. Server comparisons check file sizes before hashing and stream WebDAV bodies. WebDAV uploads create each directory once per run, and connections are closed more reliably.

## Popup appearance

Profile rows use radio-style selection circles, with a blue dot for the active profile. Clicking the active profile does nothing and keeps the popup open. Selecting a different profile switches deployment to that profile and, while FTP Deploy is enabled, starts a connection check and refreshes the background server comparison.

Choose **Resync** in the status-bar menu's **ACTIONS** section, directly below **Upload All Changed Files** without a separator, to check the active profile's connection and compare its mapped files with the server again. The comparison runs in the background and updates file status colors without uploading or downloading files into the project. Resync requires FTP Deploy to be enabled and an available local mapping folder.

While a connection check or server comparison is running, the row shows **Resync running…** with an animated indicator and is disabled to prevent duplicate manual requests.

The status bar keeps its compact FTP indicator. Its tooltip includes the active profile name and connection status. Connection tooltips show safe failure categories such as login failure, timeout, unresolved server address or denied access. Raw server responses are not shown in these tooltips.

During a connection check, the status-bar indicator and the active profile's LED turn amber instead of red. When the check finishes they show green for a successful connection or red for an unsuccessful check; deployment disabled remains gray.

**Upload All Changed Files (12)** includes a background-updated count of new, changed and failed files across the active profile's available mapping folders, respecting exclusions and counting overlapping files once. The count is a local snapshot, includes unsaved editor changes, and refreshes while the menu is open. An ellipsis means the count is being calculated; a question mark means it could not be calculated. The upload action checks the files again when invoked.

The status-bar popup has a bold FTP Deploy header and section headings aligned with the left edge of the menu content. Action rows use a shared icon and text grid, a settings gear, and rounded corners. The full FTP Deploy ON/OFF row toggles deployment and uses a power icon. A connection LED beside the selected profile updates while the popup is open: green for connected, amber while checking, red for offline, and gray when deployment is disabled. Hover over the profile row for its status tooltip.

## Changes in 26.12.014

- Add a settings gear, align popup text and section headings, increase corner rounding, and show connection status beside the selected profile.

## Changes in 26.12.015

- Add an FTP Deploy popup header and left-aligned section headings.
- Toggle deployment from the full row with a power icon and show connection status as an LED with a tooltip.

## Changes in 26.12.016

- Use server icons for profiles and ignore clicks on the active profile.
- Add Resync to check the connection and compare mapped files with the server manually.

## Changes in 26.12.017

- Restore radio-style profile selection and group Resync with upload actions.
- Show Resync progress and the last successful comparison time; prevent duplicate manual checks.
- Show the active profile in the status bar and safe connection error details in tooltips.
- Count pending upload files in the background while the menu is open.

## Changes in 26.12.018

- Show the active profile in the status-bar tooltip instead of adjacent text.
- Left-align Last checked and use a smaller font.
- Keep the popup open when clicking the active profile.
- Show amber connection indicators while checking instead of a temporary offline indication.

## Changes in 26.12.019

- Remove the Last checked row and its unused timestamp tracking.
- Update the guide, privacy policy and Marketplace description for Resync, connection feedback, profile selection and pending-upload counts.
- Clean up unused imports and obsolete menu documentation.

## Settings layout

Deployment settings use a server profile sidebar and separate Connection, Mappings and Excluded Paths tabs. Connection fields are grouped into Server, Authentication and Deployment sections. Tables use roomier rows, and explanatory text follows the active IDE theme. The color settings use the same section layout.

## Changes in 26.12.020

- Group connection settings into Server, Authentication and Deployment sections.
- Refresh the profile sidebar, mapping and exclusion tables, and color settings with consistent spacing and theme-aware hints.

- Color settings provide a Choose button with a live swatch for each status. Pick colors visually or enter RGB hex values manually; Apply saves the chosen palette.

## Changes in 26.12.021

The status bar displays the active profile's protocol (FTP, FTPS, SFTP or WebDAV), including when deployment is off. Connection tooltips also identify the protocol. The FTP Deploy product name remains the same.

## Changes in 26.12.022

Pin the Gradle wrapper to 9.0.0 to avoid Kotlin build-plugin deprecation warnings introduced by newer Gradle versions. Settings search indexing remains enabled. Headless IntelliJ startup and shutdown warnings may still appear during index generation.

## Changes in 26.12.023

- Match the status menu ON/OFF row to the active profile protocol, for example SFTP Deploy or WebDAV Deploy.
- Place profile and mapping Add/Remove controls above their lists; exclusion controls already appear above the list.
- Fix WebDAV download and browsing paths with spaces, Unicode, literal plus signs and trailing root slashes.
- Negotiate UTF-8 on FTP/FTPS servers that advertise support.
- Add local SFTP, FTPS and HTTP/HTTPS WebDAV integration tests; see coverage and remaining limitations above.

## Changes in 26.12.024

- Update the guide, privacy notice, Marketplace description and GitHub README for the current settings and protocol-aware deployment controls.
- Document WebDAV URL/port configuration, integration-test scope and remaining FTPS/TLS 1.3 limitations.
- Include settings improvements, color pickers, WebDAV path fixes and FTP/FTPS UTF-8 negotiation from the preceding local releases.

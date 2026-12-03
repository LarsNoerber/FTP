# FTP Deploy for Android Studio

## Build

Open this directory in Android Studio as a Gradle project and select **Use Gradle Wrapper**. The project requires Java 17 or newer and downloads its Gradle and IntelliJ Platform dependencies on the first build.

Run the Gradle task `buildPlugin`, or from PowerShell:

```powershell
.\gradlew.bat buildPlugin
```

The installable plugin ZIP is written to `build/distributions/ftp-deploy-plugin-0.3.17.zip`.

## Install for a local test

In Android Studio, open **Settings → Plugins → ⚙ → Install Plugin from Disk…**, select the ZIP above, and restart Android Studio. The build targets the IntelliJ Platform 2025.3 baseline and declares compatibility with platform builds 251 through 263.

The plugin currently provides FTP, FTPS, SFTP and WebDAV profiles; connection testing; mappings and excluded paths; remote directory selection for mapping deployment paths; recursive file/folder upload; optional upload on save; transfer progress and status-bar indicator; a remote directory browser; remote file download; and directory synchronization in either upload or download direction. Synchronization is a selected one-way pass; automatic conflict detection and merge decisions are not implemented.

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

Existing remote files are read and compared with SHA-256, so changes of equal file size are detected. This requires remote read permissions and downloads file contents during comparison. SFTP and WebDAV use temporary files that are removed after comparison. Comparison runs in the background and can be canceled.

The preview shows new files in green and changed content in blue, with text statuses and upload checkboxes. Select all, select none, or choose individual files; **Upload selected** uploads only that selection and uses the existing destination/size verification and summary. Server-only files are not deleted. The comparison is a snapshot; concurrent local or remote edits can change the result before upload.

## Changes in 0.3.16

Sync Check is scoped to the single local folder selected in the project tree, including its subfolders. The mapping-folder chooser and Tools menu entry were removed. Mappings still determine each file's destination; they do not expand the comparison to other local folders.

## Marketplace preparation

The `marketplace/` folder contains the English listing description, release notes, draft listing fields and three 1280 x 800 feature diagrams. The diagrams are informational artwork, not screenshots. Plugin icons are included under `src/main/resources/META-INF/`.

Open configuration under **Settings > Tools > FTP Deploy**. Fresh installations initialize a default profile before creating the settings view.

The release ZIP is a local preparation artifact. Public publisher details and a license/EULA still need to be chosen before submission; compatibility across the declared 251?263.* range has not been validated with Plugin Verifier.

## Deployment colors in the project tree

Mapped, non-excluded files for the active server profile appear orange when no successful upload or matching comparison has been recorded, blue when locally modified since that point, and red after a failed upload attempt. A verified upload clears the pending color. Up-to-date mapped files use the normal tree foreground (white in a dark theme). Deployment colors take precedence over Git colors while deployment coloring is enabled.

Folders also indicate pending files in their subfolders. Red takes precedence over blue, then orange. Folder summaries are computed in the background. Files outside mappings and excluded files retain their normal IDE appearance. Editing, saving, VFS file changes, uploads and profile/settings changes refresh the display.

Hover over a file or folder to see its deployment status and profile. File tooltips also show the destination and the time of the last recorded upload or matching comparison. **Show Upload Status** in the project context menu shows these details and, after a failed attempt, a safe error category with retry guidance. Full server responses are not retained; the original transfer dialog reports the error. Failure markers last for the current IDE session and clear after a successful upload or matching comparison.

Select one or more local files or folders, then right-click and choose **FTP Deploy > Upload Changed Files** to upload only mapped, non-excluded new, modified or failed files. Selected folders include their subfolders. The same action is available from the editor context menu for its current file. Unchanged files are skipped. This uses the locally recorded state without contacting the server for comparison first. The action saves pending document edits and shows the normal verified upload summary. It overwrites the corresponding server files and does not delete remote files. An empty selection of pending files produces an informational message.

Under **Settings > Tools > FTP Deploy > FTP Deploy Colors**, enable or disable deployment colors and folder coloring, and customize the new, modified and failed colors using six-digit RGB hex values. These settings are saved locally; disabling colors preserves upload history and does not disable Upload Changed Files.

**Sync Check - Upload Changed Files...** records matching files as clean after comparing their contents with SHA-256. This also establishes a baseline for files uploaded before this feature existed, without uploading them again. A file changed during local comparison is not recorded as clean.

Upload history survives IDE restarts and is scoped to the profile, connection and destination path. Earlier uploads from versions without this feature are initially unknown and appear orange. Local change tracking uses file timestamps/sizes and unsaved editor changes; it is not a continuous remote comparison and cannot detect independent server changes or local changes that preserve both timestamp and size. Use Sync Check for a content comparison against the server. An upload baseline is captured before transfer so concurrent local edits remain pending.

## Context menu

Deployment actions are grouped under **FTP Deploy** in the project-tree and editor context menus: **Upload to FTP**, **Upload Changed Files**, and **Show Upload Status**. **Upload Changed Files** supports files, folders and multiple selections. Sync Check is omitted from the context menu and remains available through Find Action for exactly one selected folder. Remote browsing, downloads and directory synchronization remain available in the Tools menu.

## Automatic server checks

On project startup, after applying deployment settings, and when switching the active profile in the status bar, the plugin compares all mapped, non-excluded local files against the active server in the background. Matching contents use the normal tree color (white in dark themes); missing remote files are orange and different contents are blue. These checks do not upload, download into the project, or delete files. Existing remote files are read for SHA-256 comparison, which requires read permissions and can transfer substantial data for large mappings. Checks across project windows are serialized; obsolete queued configurations are superseded. The progress task can be canceled.

Colors reflect the last completed comparison until another check finishes. If a check fails, a notification explains that the displayed state may be stale. Changes made independently on the server between checks require another Sync Check, settings Apply or project restart. The previous default green pending color is migrated to orange; custom colors remain configurable.

## Changes in 0.3.17

Adds persistent deployment history, file and folder colors, configurable colors, upload-status details, automatic background server comparison, and a grouped FTP Deploy context menu. Upload Changed Files supports individual files, folders and multiple selections. Sync Check remains available through Find Action. Up-to-date mapped files use the normal theme foreground, while missing or unverified files appear orange by default.

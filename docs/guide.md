---
layout: default
title: FTP Deploy User Guide
---

# FTP Deploy User Guide

Updated for **26.12.024** (December 4, 2026).

The settings sidebar has **Add** and **Remove** above the server-profile list. Connection fields are grouped into Server, Authentication and Deployment sections. Mapping Add/Remove controls are above the mapping table; exclusion controls are above their list. Color settings offer **Choose...**, a live swatch and six-digit RGB hex input. Apply saves edits and Reset restores saved values.

The status indicator and its ON/OFF menu row follow the active protocol: **FTP**, **FTPS**, **SFTP** or **WebDAV**, for example **WebDAV Deploy: ON** and **WebDAV off**. References to FTP labels below also apply to these protocol-specific labels.

FTP Deploy lets you move project files between Android Studio and an FTP, FTPS, SFTP, or WebDAV server. Configure one or more server profiles, map local folders to remote destinations, then upload selected files or review differences before uploading.

## 1. Configure a server profile

1. Open **Settings > Tools > FTP Deploy** or select **FTP Deploy** from the right-side tool-window icon stripe. The tool window provides **Deployment** and **Colors** tabs with **Apply** and **Reset** controls, plus an **Enable FTP Deploy** switch.
2. Select or add a profile and enter the server host, port, protocol, username, and server root. For WebDAV, enter the Web server URL when it differs from the host.
3. Enter the password in the password field. The IDE stores it in JetBrains Password Safe.
4. Choose **Test Connection** to check authentication and access to the configured root.
5. Click **Apply** to save the profile.

The compact protocol indicator (**FTP**, **FTPS**, **SFTP** or **WebDAV**) at the bottom of the IDE opens the deployment menu. Hover over it for the active profile name and connection status. The profile uses a selection circle; clicking the active profile keeps the popup open without starting another check. Selecting a different profile switches the target and starts connection and mapped-file checks while deployment is enabled.

The connection indicator is green after a successful connection, amber during a connection check, red when offline or a check fails, and gray when deployment is disabled. A successful check is a snapshot, not a continuously open connection. Failure tooltips show categories such as login failure or timeout without exposing raw server responses.

## 2. Add folder mappings

Open the **Mappings** tab in FTP Deploy settings and add a mapping for each local folder you want to deploy.

- **Local source folder** is a folder on your computer. Use **Browse...** to choose it.
- **Server destination** is relative to the profile's **Root path**. `/` means the root itself. For example, root `/var/www` plus destination `/assets` sends files into `/var/www/assets`.
- **Web path** is reference information only; FTP Deploy does not currently use it for transfers or open web URLs.

Files keep their directory structure below the mapped local folder. If mappings overlap, the most specific local source folder determines a file's destination. Click **Apply** to save mapping changes.

## 3. Exclude files and folders

In the project tree or editor, right-click and choose **FTP Deploy > Exclude from Deployment**. Exclusions are saved for the active profile. Excluding a folder excludes its descendants. Use **Include in Deployment** to remove an exact path exclusion, or edit the list under **Settings > Tools > FTP Deploy > Excluded Paths**.

Excluded files and folders are skipped by uploads and server comparisons and appear gray when deployment colors are enabled. Exclusions never delete local or remote files.

## 4. Upload files

Right-click a mapped file or folder and choose **FTP Deploy > Upload to FTP**. The plugin recursively collects eligible files under selected folders. It rejects selections outside the active profile's mappings and selections containing excluded items.

After saving pending editor changes, FTP Deploy uploads the selection in the background. Existing remote files at those destinations are overwritten. The upload summary lists each local file, its server destination, and the size reported by the server. The plugin verifies destination path and size; it does not perform a byte-for-byte comparison after upload.

### Upload changed files from a selection

Choose **FTP Deploy > Upload Changed Files** to upload only pending files within the selected mapped file or folders. New, changed, and previously failed files are included; locally unchanged files are skipped. The action uses the local upload history and does not contact the server to compare contents first.

### Upload all changed files from the mappings

Choose **Upload All Changed Files** in the project/editor context menu or the FTP status-bar menu. This scans the available local folders configured in the active profile and uploads all locally new, changed, or failed files. Excluded files and folders are skipped. Editor documents are saved first, and the regular upload summary appears when the transfer finishes.

In the status-bar menu, the command includes a count such as **Upload All Changed Files (12)**. It counts locally new, changed and failed files in the background, respects exclusions, counts overlapping files once, and includes unsaved editor changes. The count refreshes while the menu is open. An ellipsis means calculation is pending; a question mark means it failed. The upload action checks the files again when invoked.

This command uses local file status. To check for server content differences, use Resync or Sync Check below.

### Upload after saving

Enable **Upload files automatically after saving** in the profile settings to upload mapped, non-excluded files after you save them. This option is separate from the manual upload commands.

## 5. Compare a folder with the server (Sync Check)

Select exactly one local folder inside an active mapping. Use **Find Action** (Ctrl+Shift+A) and run **Sync Check - Upload Changed Files...**. The comparison includes that folder and its descendants, respecting mappings and exclusions.

FTP Deploy reads existing remote files and compares SHA-256 hashes, so it can detect content changes even when file sizes match. This requires remote read permissions and can transfer the contents of mapped files to your computer for comparison. The preview identifies new and changed content and lets you choose which files to upload. Remote-only files are not deleted.

Sync Check is a snapshot. Local or remote files can change after the preview and before the upload. A concurrent local edit remains marked as pending when detected.

The plugin also performs an automatic background server comparison when a project opens, after deployment settings are applied, when the active profile changes, or when deployment is enabled again. These checks do not upload, download into the project, or delete files; they read remote content to calculate comparisons. Use the status-bar switch below to stop new comparisons and deployment requests.

### Resync all mapped folders

Choose **Resync** in the status-bar menu's **ACTIONS** section, directly below **Upload All Changed Files**. It checks the active profile connection and compares mapped, non-excluded local files with the server to refresh deployment colors. Resync reads remote contents as needed for comparison; it does not upload changes, write downloads into the project, or delete files.

While a connection check or comparison is running, the row shows **Resync running?** with an animated indicator and is disabled to prevent duplicate manual requests. The comparison runs in a cancellable background task. Resync requires deployment to be enabled and an available local mapping folder. Use the separate Sync Check command when you want a preview and a choice of files to upload.

## 6. Read deployment status in the project tree

With deployment colors enabled, mapped files indicate their locally recorded state:

- **Orange:** no successful upload or matching comparison has been recorded, or the file is missing remotely.
- **Blue:** the local file differs from its last recorded upload/comparison or its remote content differs.
- **Red:** the last upload failed.
- **Gray:** the item is excluded from deployment.
- **Normal text color:** the file matches the last recorded upload or comparison.

Folder colors summarize the status of files below mapped folders. Hover over an item for its profile, destination, and last recorded action. Choose **Show Upload Status** from the project context menu for details about a file. Colors are a local status view, not a continuous server monitor.

Change color preferences under **Settings > Tools > FTP Deploy > FTP Deploy Colors**. Disabling colors preserves upload history and does not turn off transfer actions.

## 7. Browse, download, and synchronize

Use the **Tools** menu actions to:

- **Browse Deployment Server...** to list remote directories and download an individual file.
- **Download from Deployment Server...** to download a file by its remote path.
- **Synchronize with Deployment Server...** to transfer a directory tree in one direction, either local-to-server or server-to-local.

These actions use the active profile. Uploads overwrite corresponding remote files. Downloads write files into the selected local destination. Directory synchronization is a one-way transfer; it does not merge conflicts or delete files that exist only on one side.

## 8. Pause deployment connections

Click the **FTP** status-bar indicator and click **SFTP Deploy: ON** to turn deployment off. The label changes to the protocol followed by **off**. While disabled, automatic server checks are discarded and new connection tests, uploads, downloads, browsing, and synchronization are blocked. The setting persists across IDE restarts. A network request already in progress may finish before it stops.

Click **SFTP Deploy: OFF** in the same menu to resume server checks and deployment actions. The full row is clickable. **Deployment Settings...** opens the plugin settings.

## 9. Choose a protocol

- **FTP** sends credentials and file contents without encryption. Use it only on a trusted network.
- **FTPS** protects the FTP connection and transfer data with TLS.
- **SFTP** uses SSH and the IDE process user's `~/.ssh/known_hosts` file to verify the server host key.
- **WebDAV** uses HTTPS by default. If you enter an `http://` address, the connection is not encrypted.

Use a server root that already exists. Configure mappings and exclusions carefully: deployments overwrite matching remote files. The plugin does not offer remote conflict merging or automatic deletion of remote-only files.

## WebDAV configuration

For `https://cloud.example.com/remote.php/dav/files/alice/FTP-Deploy-Test/`, set Protocol to WebDAV, Host to `cloud.example.com`, Web server URL to `https://cloud.example.com`, and Root path to `/remote.php/dav/files/alice/FTP-Deploy-Test/`. Supply the account username and password or app password. A mapping destination of `/` uploads into that root. Use your server's actual WebDAV endpoint.

WebDAV joins Web server URL (or Host when the URL is blank) and Root path. Do not duplicate the root in both fields. A missing scheme defaults to HTTPS. Put custom ports in the URL, such as `https://cloud.example.com:8443`; the separate Port field is not used for WebDAV. Spaces, Unicode and literal plus signs are supported in transferred file names.

## Local verification and remaining limitations

Repeatable tests call the plugin against loopback SFTP, FTPS and HTTP/HTTPS WebDAV servers. They check authentication, missing roots, nested paths, empty files, special characters, 8 MiB binary round trips, content comparison, exclusions, mapping precedence, cancellation checkpoints, stopped servers, HTTP failures, incorrect verification sizes, truncated downloads and request timeout. HTTPS checks cover rejected trust, a mismatched hostname and a trusted certificate. See the [README](https://github.com/LarsNoerber/FTP#local-protocol-integration-checks) for commands.

FTPS round trips passed with a TLS 1.2 server requiring encrypted control and data connections. TLS 1.3 showed intermittent transfer-completion timeouts with the local Java/pyOpenSSL combination and remains unresolved. FTPS certificate/hostname validation, every server implementation, immediate interruption of every blocking library call and the live IDE interface are not established by these checks. The full declared IDE range has not been validated with Plugin Verifier.

## Privacy and support

See the [Privacy Policy](privacy-policy.html) for details about local settings, credentials, server connections, comparisons, IDE logs, and GitHub Pages. Report issues in the [FTP Deploy repository](https://github.com/LarsNoerber/FTP/issues); do not post passwords or private server details in public issues.

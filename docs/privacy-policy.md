---
layout: default
title: FTP Deploy Privacy Policy
---

# FTP Deploy Privacy Policy

**Last updated: December 4, 2026**

This notice explains data handling in the FTP Deploy Android Studio plugin and on its project website. The plugin is published by **Lars Noerber**. The plugin is free of charge and does not require an account with the publisher.

## 1. Scope and roles

FTP Deploy is software that runs inside Android Studio or another compatible JetBrains IDE. It transfers data between your computer and the deployment server that you configure. The publisher does not operate a server that receives your project files, server credentials, or deployment history.

When you use the plugin, you choose the data, files, destinations, and remote server. The plugin processes them locally to carry out your instructions and connects directly to that configured server. The server operator receives the network traffic and data needed for the requested operation and is responsible for their own handling of it.

The source repository and this policy are hosted by GitHub. JetBrains provides the IDE and Marketplace infrastructure. GitHub and JetBrains process service data under their own privacy notices and terms; they are separate services outside the plugin publisher's control.

## 2. Data the plugin handles locally

The plugin stores or uses the following information on your computer:

- **Deployment profile settings:** profile names, protocol, server host and port, username, anonymous-login setting, server root, WebDAV base URL, and whether upload after saving is enabled.
- **Folder and path settings:** local mapping folder paths, remote destination paths, optional web paths, and excluded local paths. Local paths can reveal project names, usernames, or folder structures.
- **Appearance settings:** deployment-color preferences and color values.
- **Deployment history:** a local file path, a derived profile/server/destination key, file modification time and size, the time of a successful upload or comparison, and whether that record came from an upload or comparison. This information lets the IDE display deployment status after a restart. It does not contain file contents or the server password.
- **Temporary comparison data:** Sync Check, Resync and automatic background checks can download remote files to temporary files on your computer to calculate SHA-256 comparisons. Those temporary files are deleted when each comparison finishes. File deletion is not a guarantee of secure overwriting on every storage device.
- **In-memory status:** current connection/check state, comparison results, locally calculated pending-upload counts, folder display summaries, and categorized failure status are held in memory while the IDE runs. The plugin does not retain full server error responses in deployment history.

Profile settings and deployment history use the IDE's local persistent settings. They may be included in your own system backups, IDE configuration backups, or disk images. The plugin does not synchronize these settings to the publisher. Server passwords are stored separately through the JetBrains IDE Password Safe, not in the plugin's profile XML. Password Safe storage and any synchronization or backup of it are controlled by the IDE and your operating system configuration.

## 3. When the plugin connects to your server

The plugin connects to the server in the active profile when you:

- test a connection;
- browse remote directories or download a selected remote file;
- upload selected files or folders, including upload after save if you enable that option;
- synchronize a directory in either direction;
- run Sync Check or choose Resync from the status-bar menu; or
- open a project, apply deployment settings, switch the active profile, include previously excluded files, or enable deployment again, which can trigger a background comparison of mapped, non-excluded files.

The background comparison can read remote file contents for SHA-256 comparison. It is limited to configured mappings and exclusions, but it can run without a separate confirmation each time after a project is opened or deployment settings change. Use **SFTP Deploy: ON/OFF** in the status-bar menu to block new checks and deployment requests. This setting persists across IDE restarts; an in-progress request may finish before it stops. Removing or clearing the relevant server profile or mappings also prevents those comparisons. Clicking an already active profile does not start a new check. The pending-upload count uses local file state and does not itself contact the server. Upload after save is a separate profile setting that is off unless enabled.

Depending on the operation, the configured server may receive or observe your IP address, connection time, protocol, username, authentication data, requested paths and filenames, directory listings, file sizes, file contents, and protocol commands. Uploads send the selected file contents. Downloads and comparisons receive remote file contents. Listing, existence checks, and post-upload size verification exchange paths and file metadata. The plugin does not send this information to the publisher.

### Protocol and transport security

- **FTP** does not encrypt credentials, commands, or file contents. Anyone able to observe the connection may be able to read them.
- **FTPS** uses TLS for the FTP connection and protected data channel.
- **SFTP** uses SSH and the IDE process user's local `~/.ssh/known_hosts` file to verify the server host key; password authentication is used by this plugin.
- **WebDAV** uses HTTPS when the configured URL uses HTTPS or has no scheme. If you explicitly configure HTTP, credentials and content are not protected by TLS.

You are responsible for choosing a suitable protocol and verifying the server and destination. The server operator may retain its own access, authentication, and transfer logs under its own policy.

## 4. Logs, diagnostics, and telemetry

### Optional developer integration tests

The source repository includes optional tests that start SFTP, FTPS and WebDAV servers bound to loopback addresses on the developer computer. They are development tools and are not bundled plugin services or started during ordinary plugin use. They generate temporary test credentials, SSH keys, a TLS certificate and test files, copy server diagnostics into the local build directory and stop their server processes after testing. Test reports and diagnostics may contain local paths and the fixed test username. Preparing these tests downloads Python and Gradle dependencies from their respective package repositories. The tests do not use saved deployment profiles or production credentials.

The visual color picker and protocol-dependent status labels process settings locally and do not contact an external service. The deployment switch is labeled for the active protocol, for example **SFTP Deploy: ON/OFF** or **WebDAV Deploy: ON/OFF**, with the same connection-blocking behavior described above.

The plugin contains no advertising, analytics, or telemetry feature, and it does not send usage statistics or diagnostic reports to the publisher. It does not contact a publisher-operated service during ordinary plugin use.

The plugin can write a warning to the local IDE log when automatic upload fails. That warning includes the local file path and exception details supplied by the IDE or network library. The plugin does not intentionally put the password into that warning, but exception details can contain server or network information. IDE logs are stored and managed by the IDE. If you choose to send IDE logs to JetBrains, attach them to a public issue, or share them with another person, review them first for paths, hostnames, usernames, server responses, or other sensitive information.

The IDE may independently check for updates, validate its installation, collect diagnostic information, or offer optional product-data collection. Those activities are controlled by JetBrains and your IDE settings, not by FTP Deploy. Installing or updating the plugin through JetBrains Marketplace also involves JetBrains' services.

## 5. GitHub Pages, repository, and issue tracker

This policy and the project pages are hosted on GitHub Pages. The pages do not add publisher-controlled analytics or advertising scripts. According to GitHub's documentation, GitHub logs and stores visitors' IP addresses for security purposes when a GitHub Pages site is visited. GitHub may also process technical request data under its own privacy and security practices. The publisher does not receive GitHub's visitor logs. See the [GitHub General Privacy Statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement) and [GitHub Pages documentation](https://docs.github.com/en/pages/getting-started-with-github-pages/what-is-github-pages).

If you create a public issue, discussion, pull request, or other contribution, GitHub makes the content and associated account information public according to the repository settings. Do not post passwords, private server information, personal data, or IDE logs containing sensitive information in a public GitHub area. GitHub processes account and service data under its own [privacy statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).

## 6. Recipients and international processing

The plugin publisher does not sell personal data and does not provide plugin-collected data to advertisers or data brokers. The plugin has no publisher-operated cloud backend or analytics provider.

Data is disclosed to the deployment server you configure when needed for your chosen operation. IDE and Marketplace traffic is handled by JetBrains. Website visits and public repository activity are handled by GitHub. Those providers may use infrastructure or service providers in other countries and apply their own international-transfer safeguards. Consult the linked provider notices for current details; the publisher cannot determine or control their specific storage locations or retention periods.

## 7. Retention and deletion

Profile settings and deployment history remain in the IDE configuration until you remove them or remove the corresponding IDE configuration. To remove saved passwords, delete the FTP Deploy credentials from the JetBrains Password Safe as well; deleting a profile does not necessarily remove a Password Safe entry automatically. Temporary comparison files are deleted at the end of each comparison. In-memory status is discarded when the IDE process ends.

The publisher does not receive or retain your server profiles, credentials, project files, local deployment history, or connection logs. Data already sent to a deployment server is controlled by that server operator. GitHub and JetBrains retain data according to their respective privacy notices and service settings.

## 8. Required data and automated decisions

You do not have to provide deployment data to the publisher. The plugin cannot connect to a server unless you configure the relevant profile fields, and it cannot upload a file unless you select it or enable upload after save. You can leave optional profile fields, such as a web path, blank. If you do not provide the fields needed for an operation, that operation will not work.

The plugin does not use profiling or automated decision-making that produces legal effects or similarly significant effects about you.

## 9. Legal bases and data-subject rights

The plugin's local processing is initiated and controlled by you to provide the deployment functions you request. The publisher does not independently collect plugin-use data. If you contact the publisher through a public GitHub contribution, the publisher may process the account name and message content to respond to the request and maintain the project. Public contributions are also processed by GitHub under GitHub's own terms and privacy statement.

Where applicable under data-protection law, you may have rights to request access, rectification, erasure, restriction, portability, or to object to processing, and you may lodge a complaint with a competent supervisory authority. These rights apply to the extent provided by the law and to processing for which the relevant party is responsible. Requests concerning data held by JetBrains, GitHub, or your deployment-server operator must be directed to that provider. Requests concerning public GitHub contributions should be made through GitHub's available processes. Do not include sensitive personal information in a public issue; public issues are visible to everyone.

## 10. Children's data

FTP Deploy is a developer tool and is not designed to collect personal data from children. The publisher does not knowingly collect children's data through the plugin.

## 11. Changes and contact

This notice will be revised if the plugin's data practices or hosting arrangements change. The latest version is published on [GitHub Pages](https://larsnoerber.github.io/FTP/privacy-policy.html); the source is available in the [FTP Deploy repository](https://github.com/LarsNoerber/FTP).

For questions about this notice, use the [FTP Deploy GitHub repository](https://github.com/LarsNoerber/FTP/issues). GitHub issues are public: do not include passwords, private information, or other sensitive personal data in an issue. For data access, deletion, or other rights requests, use the private contact method listed on the publisher's GitHub profile if one is available; if no private contact method is listed, ask for a private contact route without posting the personal details of your request.

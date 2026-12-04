---
layout: default
title: FTP Deploy Privacy Policy
---

# FTP Deploy Privacy Policy

**Last updated: December 4, 2026**

FTP Deploy is an Android Studio plugin published by Lars Noerber. The plugin does not include analytics, advertising, or telemetry, and it does not send project data to the plugin author.

## Data handled by the plugin

The plugin stores deployment profiles, server addresses, usernames, mappings, exclusions, and local deployment status in the IDE's local configuration. Server passwords are stored separately in the JetBrains Password Safe. The plugin does not store passwords in its profile configuration.

When you test a connection, browse a remote directory, upload or download files, or run synchronization, the plugin sends the information needed for that operation to the server configured in your profile. This can include the server address, username, credentials, remote paths, and selected file contents. FTP, FTPS, SFTP, and WebDAV are supported. FTP does not encrypt traffic; use an encrypted protocol when your server supports it.

Deployment history and comparison state are stored locally by the IDE. File comparisons may read remote file contents to calculate SHA-256 checksums. Temporary files used during comparison are removed when the operation completes.

## Third-party services

The plugin itself does not contact the plugin author's website or send diagnostic reports. Android Studio and the JetBrains Marketplace may independently check for plugin updates or process installation and diagnostic data according to JetBrains' policies and your IDE settings. Network activity to your configured deployment server is controlled by the actions you perform and your upload-on-save setting.

## Data retention and deletion

You control the deployment profiles and local project data. Remove profiles or the plugin's IDE settings to delete locally stored profile and deployment state. Remove the corresponding credentials from the JetBrains Password Safe if you also want to delete saved passwords. Data already sent to a deployment server is subject to that server operator's retention practices.

## Changes and contact

This policy may be updated when the plugin's data practices change. For questions, use the [FTP Deploy GitHub repository](https://github.com/LarsNoerber/FTP) or open an issue there.

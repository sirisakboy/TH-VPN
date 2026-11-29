# Superseded: Drive removed at the user's request

The current app no longer includes Firebase, Google Sign-In, Play Services authentication or Google Drive uploads. Do not configure OAuth to use it.

Reports are opt-in, local-only, bounded to 200 immutable JSON files in private no-backup storage. Existing upload consent is disabled and old upload work is cancelled during initialization. Preview and local deletion remain available. The Files export action writes a user-selected JSON snapshot without uploading or deleting the originals. Files previously uploaded by older versions must be deleted separately by their owner; removing the integration does not remotely delete them.

The payload still excludes raw logs, credentials, server host/path/SNI, account identifiers and browsing history. Attach an exported JSON file in chat for analysis. Testing another VPN still cannot extract its private configuration.

See [the new local-only foundation](arena-local-rebuild.md) for implementation details, compatibility, learning references and remaining native-engine/device verification.

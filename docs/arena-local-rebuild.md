# Arena VPN: local-only foundation, no Google device services

## User decision

Update the existing app, not a parallel installation. Remove Google account/Play Services requirements because the user's device cannot use them. This supersedes earlier Firebase/Drive setup instructions.

## Implemented in this phase

- Remove Firebase, Credential Manager sign-in integrations, Google Identity, Google Auth, Drive worker and their Gradle plugins/dependencies/config files.
- Open the app directly without authentication, including offline use of already imported configurations.
- App-owned Kotlin packages are now `com.arenavpn.android`; service is `ArenaVpnService`, theme is `ArenaVpnTheme`. Third-party protocol packages/JNI names are not rewritten.
- Keep **applicationId `com.aistudio.h25vpn.bxtkp`** intentionally. It is the installed-app identity, not a dependency on an H25 service. Changing it would create a separate app. Preserve preferences/report storage, increase versionCode to 22 and versionName to 2.0.0-local.
- Replace service attempt orchestration with the new platform-free `core/ConnectionCoordinator`: explicit start → traffic verification → accepted, failure → next route, finite exhaustion, cancellation propagation. The platform service remains the adapter for native engines/TUN/foreground lifecycle.
- A native engine's running flag is not a speed-test result. Keep the existing actual HTTPS-through-tunnel verification and exact SIM/Host/server pairing.
- Log socket-protection failures; SSH now closes and fails instead of continuing after protection failure, which risks a routing loop. Remove an unmeasured 35 ms ping fallback.
- Old background upload consent is revoked and both old WorkManager upload names are cancelled on initialization. AndroidX WorkManager remains only to clean up legacy jobs; it does not require Play Services. No new uploader/server is introduced.
- Reports stay local and opt-in. Preview/delete or explicitly export a JSON snapshot with Android's Storage Access Framework (`CreateDocument`). Export does not delete the originals. Local Files works without Google Drive. Attach exported reports in chat when analysis is needed.
- Do not use Google DNS: the serialized legacy GOOGLE DNS enum maps to Cloudflare and is hidden from new selections. Build-time Maven `google()` is a dependency repository, not a device/account runtime requirement.
- CI checks the resolved release runtime graph for GMS/Firebase/Google Identity/Data Transport dependencies and fails if reintroduced.

## Not claimed complete

This is **not** a from-scratch rewrite of every protocol engine or the entire UI. Existing Xray `libv2ray.aar`, SSH, OpenVPN and tun2socks integrations are retained as adapters; their complete provenance/version/reproducible native build audit and independent device traffic tests are still required before replacing them. Renaming a package does not prove that it caused, or fixed, connection failures. No replacement cryptographic protocol is invented.

Subsequent engine work should use a known-good, user-owned configuration and first prove direct mode without carrier spoofing; then validate TUN packet flow and DNS; only then add exact Host/SNI pairing. Debug each layer independently rather than attributing every failure to a promo host.

## Android primary references studied

- VpnService contract: https://developer.android.com/reference/android/net/VpnService
- VPN development: https://developer.android.com/develop/connectivity/vpn
- Signing/update identity: https://developer.android.com/studio/publish/app-signing
- User-selected document export: https://developer.android.com/training/data-storage/shared/documents-files

The key lifecycle is prepare/consent, protect upstream sockets, establish the TUN, exchange actual packets, and close on revocation. The new coordinator separates native startup from traffic verification so these failures can be distinguished.

## Upgrade and verification

Same applicationId is necessary but **not sufficient** for an in-place update: the installed app's signing certificate must match the replacement APK (and the replacement versionCode must be acceptable). CI development builds may use an ephemeral key; they cannot be promised to update a previously signed installation. Provision the original signing key through secure CI secrets, never in chat/Git. Do not uninstall just to bypass a mismatch if retaining data matters; export reports/configs first and diagnose the signing identity.

CI runs existing pairing/privacy/parser tests, the new coordinator tests, dependency checks and release assembly. Physical-device tests still needed: no-GMS first launch, update over the actual installed certificate, preserved data, Files export/cancel, old-worker cleanup, native sockets/TUN/DNS, and each real SIM/profile. No Google OAuth setup is needed by this version.

## Follow-up correctness review fixes
- All selected routes, even with automatic scanning off, now await engine readiness and pass a full HTTPS >1 Mbps sample via Android's VPN Network before Connected. Loopback proxy tests are no longer accepted as TUN proof. No direct-network fallback is provided.
- TLS certificate and hostname authentication are mandatory, including carrier SNI. A server without a valid certificate for that SNI now fails instead of silently accepting interception. This can reject previously insecure profiles; do not weaken TLS to make a promotion appear usable.
- SSH endpoint keys use private local trust-on-first-use pins and block changed keys. First use is NOT independently authenticated; verify the fingerprint with the server operator. There is no silent key replacement.
- Injector HTTP headers are bounded, require status 101/200, and preserve a direct SSH banner through a pushback stream attached to the socket returned to Trilead. Regression tests cover both HTTP success modes, direct banners, rejection, truncation and size limits. Full WebSocket framing support is not implemented by this raw injector.
- Disable Android backup for stored account data; catch missing Files provider; label unimplemented auto-reconnect honestly.
- Still requires no-GMS physical-device and SIM tests. A carrier promotion is not evidence of SNI entitlement, unlimited data, or valid server credentials. No expiry or subscription is bypassed.

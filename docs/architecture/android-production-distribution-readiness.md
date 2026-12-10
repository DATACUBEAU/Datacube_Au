# Android production distribution readiness

The currently published website APK is a debug variant, signed with the persistent registered test certificate. A matching package name and Digital Asset Links certificate prove continuity and link ownership, not Play Protect clearance or verified developer identity.

## Release gates

- Retain package `au.datacube.app`, existing signing identity, and increasing version codes. No automatic signing-key replacement, export, or rotation.
- CI builds an unsigned ARM64 release variant and checks package identity, non-debuggable metadata and ABI. No signed production release is published by this check.
- Authorized eligible operator must review signing-key custody and distribution registration, including existing certificate ownership. A public debug certificate must not automatically be promoted to production trust.
- Independently review merged manifest permissions, SDK dependencies, native libraries, update integrity, privacy behavior, and real-device installation. The website updater intentionally requests Android installation approval; do not suppress protections or bypass Android warnings.
- Distinguish browser download caution, unknown source permission, developer verification and Play Protect classification using the exact warning text. If classified harmful, suspend affected release distribution until reviewed. Use the official appeal channel if classification is incorrect.
- Preserve existing installations; test signed in-place update with the same package and signer before production promotion. Validate browser authentication, local documents, inference, notification navigation, and update cancellation.
- No PWA substitution, silent installation, or Play Protect override.

Official references:
- https://developer.android.com/developer-verification
- https://support.google.com/googleplay/android-developer/answer/2992033

This is a preflight, not a security certification. Physical-device evidence and operator verification remain required.


## OPPO artifact inspection — December 4, 2026

Downloaded actual GitHub Actions artifact 15761610082 from main eaaa66782d22075f88d25494cd1f70d83897d7c8 / run 47174086154. Recomputed SHA-256 of the enclosed unsigned APK (86,967,595 bytes): 9a95930dc67e5de85b557ca35b2952237030172ca2118c4c0aa0048d75df2a42, matching the archived checksum. Badging identifies au.datacube.app, min SDK 26, target 35, ARM64 only and no debuggable flag. Permissions: notifications, optional microphone, internet/network state, foreground service/data sync/special use, wake lock, boot completed, signature-scoped dynamic receiver. No REQUEST_INSTALL_PACKAGES, SMS, contacts, location or accessibility permission in the reviewed report. Exported MainActivity exposes launcher and official HTTPS deep links; other explicitly exported services/receivers are library components with declared REVOCATION_NOTIFICATION, BIND_JOB_SERVICE or DUMP permissions. This limited metadata and archive inspection is not a malware assessment, signature verification or independent security clearance. No APK was installed, signed, submitted or published.

Found release-review versionCode 4 / versionName 1.0.3, below the last published website test versionCode 2068. Review workflow now derives both review versions from full Git history using the existing website release version convention and verifies exact badging; 2068 is a historical lower bound, not a substitute for checking the latest published version before any actual release. Both channel review packages remain unsigned. Generic release-review artifact is development-channel, not website-channel. OPPO review now includes native-library and runtime-dependency evidence with an ad SDK exclusion gate. Full signing custody, warning resolution, operator verification and physical-device checks remain required.


## Shared distribution candidate evidence

Website and Uptodown share the exact website-channel APK, with a direct updater. OPPO uses its separate store-channel APK. The Native Android job builds unsigned ARM64 editions of both from one checkout and version. Its paired manifest binds the APK SHA-256 hashes to the source commit and checks release metadata, the updater permission and provider, and native ABIs. The generic development APK is a separate preflight.

The explicit unsigned website review setting enables only the release variant and rejects a configured signing key. Standard website builds still require the registered key. These review artifacts stay in Actions and cannot update an installed app. Signing custody, latest marketplace version floors, independent security clearance and a same-signer upgrade on authorized hardware remain release gates.

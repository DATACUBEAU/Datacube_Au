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

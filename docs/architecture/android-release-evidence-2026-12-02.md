# AU physical-device and APK release evidence — 2026-12-02

Current main bfbf065 passed Native Android CI run 46886304256, including emulator tests and unsigned release metadata. The hosted runner did not run physical-model probes or certify Play Protect. Current public test APK is version 1.0.2068 (commit 57610f4); no new public release. Keep distribution held.

## Security evidence

- The previously green Strix run 46877477643 skipped install, scan and enforcement because the credential was absent. Do not count it as a vulnerability assessment. Owner decision: defer Strix; it is manual-only and does not run on normal PRs. A requested scan without a credential still fails rather than pretending to have assessed the code. Credential-free Critical SaaS Gates, Supabase migration checks, native lint/unit/emulator tests and APK review remain independent. This is not equivalent to an external vulnerability assessment or Play Protect clearance.
- The source manifest requests microphone, internet, network state, notifications, foreground service permissions and REQUEST_INSTALL_PACKAGES for explicit website updates. No source-level SMS, call-log, contacts, accessibility or location permission was found in this manifest; audit the **merged** manifest and all dependencies separately.
- Verify the exact warning wording and affected APK hash using the authorized device/operator. A browser warning, unknown-source approval and harmful-app classification are distinct. Do not disable Play Protect or alter signing identity to avoid detection.
- Before any new distribution, obtain independent APK review, non-debuggable same-signer package, verified signed update and official warning resolution. If incorrectly flagged, use https://developers.google.com/android/play-protect/warning-dev-guidance and the official appeal channel. No appeal is claimed filed.

## Physical device test matrix

Use only an approved, security-cleared test build on authorized test hardware. Do not install an APK while an unresolved harmful-app warning is present. Use non-sensitive synthetic documents, no real student data.

| Model | Minimum suggested tier | Evidence |
| --- | --- | --- |
| SmolLM2 360M | 3 GB RAM ARM64 | Pending physical device |
| Qwen3 0.6B | 3 GB RAM ARM64 | Pending physical device |
| Qwen2 0.5B | 3 GB RAM ARM64 | Pending physical device |
| Qwen3 1.7B INT4 | 5 GB RAM ARM64 | Pending physical device |
| Qwen2.5 1.5B | 5 GB RAM ARM64 | Pending physical device |
| Gemma 4 E2B / E4B | 6 / 8 GB RAM ARM64 | Pending physical device |

After selecting each exact checksum-verified model, run existing opt-in AuIntelligenceDeviceTest study probe (auStudyModelProbe) and cold/warm/reload latency probe. Record Android version, ABI, total/available RAM, model SHA-256, cold/warm first output and total time, memory pressure, cancellation, grounded source accuracy, study notes/practice/podcast script, and crash-free repeated operation. Do not promote experimental models automatically. Qwen2.5 0.5B conversion artifact from 46651900751 is review-only, digest 0959291c92e6109af941fbad29d33629d39f251f367a23349002cf5a6ea77f48; no runtime certification.

Neither a source scan nor successful CI is Play Protect clearance.

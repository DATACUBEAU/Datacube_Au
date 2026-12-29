# DataCube AU — Normal release and agent handoff

## 29 December 2026 · Website reward update awaiting Android release

This supersedes the earlier website reward restriction in source only. The published 1.0.2417 APK is unchanged. The owner accepted device-only Start.io completion for the website edition and its future Uptodown distribution. The existing foreground host still owns offers and playback. Each completed video grants five uses for one feature on the current device and account. An exhausted window can refill without extending its two-hour deadline. These balances can be altered locally and never grant paid or server entitlements. OPPO continues to require signed AdMob verification. Saved podcast playback is free. Failed website podcast generation returns the local debit within its original window.

Before claiming live delivery, verify the signed website build on a physical device with authorized test inventory, confirm image picker and voice resume, skipped and completed videos, account switching and offline behavior, and check actual provider reporting separately. Listen to the same document using both the new narration and a previous episode. No marketplace submission is authorized by this change.

## 29 December 2026 · Signed Android 1.0.2417

This update supersedes earlier release status below. [CircleCI production job 16](https://app.circleci.com/pipelines/circleci/3fwDCYkBy6cWo7qcTxDW2w/e9545d11-ae5d-44ec-a7d8-ee991af79dac/20/workflows/27e03178-0001-4f2c-aa04-bc40ce75c81a/jobs/16) passed on main `490170f559da27500db7e4ae24f79852047b6639`. [GitHub release](https://github.com/DATACUBEAU/Datacube_Au/releases/tag/android-test-490170f559da) is marked pre-release and contains both production-signed ARM64 editions. The website updater returned 2417 and matched the website APK digest.

- Website SHA-256 `02d2b748cabb50c5d23b2be99e880342fd57c1f28f5e13e85e9e6d9fdd1c664f`
- OPPO SHA-256 `eac21a72a1e02bb83c810af6c78a4d2b79a114150dbf4275828007488de4a91d`

Store submissions remain paused. Device upgrades, live impressions and end-to-end AdMob rewards remain unverified. Website Start.io video rewards remain disabled. PRs #238–240 were included in the release commit's history. Optional startup change #220 remains deferred.

**Prepared:** 10 December 2026  
**Repository:** `DATACUBEAU/Datacube_AU`  
**Purpose:** Give the next developer/agent one reliable starting point to finish a normal app release without repeating completed work or consuming development/build usage unnecessarily.

> **Release posture at handoff: normal-release qualification, not perfection.** Do not keep expanding scope or delay launch for every backlog item. Assemble one reviewed source commit, qualify it through CircleCI, complete signing/update integrity and essential device/security checks, then ship a normal release. Non-critical defects, polish and performance targets that do not break core use move to the post-release backlog. Never waive data integrity, account security, signing continuity or basic install/update safety.

## 1. Read this first — current repository state

| Item | Exact state at handoff |
|---|---|
| `main` | `6ab3c7b8c6984996bd9b63ee5dfa7c76735e3424` |
| Consolidated Android candidate | [Draft PR #213](https://github.com/DATACUBEAU/Datacube_AU/pull/213), `5cf7f8f68f667f39d15a0e5b64ad83824d482fc4` |
| Startup warmup adjustment | [Draft PR #220](https://github.com/DATACUBEAU/Datacube_AU/pull/220), `8521ef900dd6fdb176dae209a4922129aaa1fee6`; based on the candidate branch, not main |
| CircleCI evidence-gate changes | [Draft PR #221](https://github.com/DATACUBEAU/Datacube_AU/pull/221), `67f0d68fdf6bd2859840cb39597ca907bea0e466`; base is `circleci-project-setup` at `1a73508732fd214a19ed05675c54ba5712cb1c9a` |
| Billing webhook bounded-read fix | [Draft PR #219](https://github.com/DATACUBEAU/Datacube_AU/pull/219), `16e43cc4aaba60c9e94e863e243d3a8768050a9f`; based on main |
| Canonical execution ledger | [Issue #164](https://github.com/DATACUBEAU/Datacube_AU/issues/164) |
| Superseded branches | PRs #215 and #216 were closed after their trees were shown to match work already integrated into main |
| CircleCI hosted build | Not yet evidenced as successfully executed for the final candidate |

**Important ancestry rule:** #213, #220, #219 and #221 are not one linear branch. Do not merge them blindly or assume a green workflow on one proves the others. Reconcile each required patch onto one reviewed release commit, inspect the final diff, then run the hosted CircleCI pipeline on that exact commit. Keep independent review requirements.

## 2. Product and architecture context

DataCube AU is an education/productivity application focused on document intelligence, local-first AI/RAG, study support and related productivity tools. The Android client is Kotlin/Jetpack Compose. Room, WorkManager and on-device model/inference infrastructure support local document and study workflows. Supabase is the control plane for authentication, profiles and existing backend/billing functions; Vercel hosts web/application services. GitHub is the source-of-truth repository.

Preserve the product's established capabilities and their existing implementation: document upload/extraction/indexing, grounded RAG/chat, offline access, smart notes, predictions, practice/study tools, diagrams, voice notes, podcast generation/playback, notifications and background processing. Do not remove a feature merely because a beta checklist is being simplified.

### Product constraints that remain binding

- Preserve package ID `au.datacube.app`, authentication/session behavior, existing local user data and the original signing identity.
- Preserve local-first behavior. Do not add mandatory cloud inference or send private documents, chats, audio or study content to ad providers.
- Do not replace model identity validation, cache/account isolation, extraction checkpoints, worker cancellation or usage settlement safeguards with shortcuts.
- Do not silently change existing paid rights, billing records, quota semantics or account deletion behavior.
- Do not introduce new cloud spend, checkout, production SQL migrations, secrets, or provider credentials without explicit authorization.

## 3. Work already completed or evidenced

The following items are recorded in the source history, candidate PRs and execution ledger. Treat the evidence at its stated scope; do not overclaim it.

### Consolidated candidate and Android checks

PR #213 consolidates the previously reconciled work from #163, #165 and #173, plus subsequent study/PDF/audio changes. Its description records:
- APK versioning/package evidence and native model identity/cache corrections.
- Semantic-query cache scoping to the saved local account.
- Early PDF review, resumable extraction checkpoints and cleanup behavior.
- Native audio-focus/playback work and study-tool changes.
- Isolated monetization/receipt precision changes without enabling live serving.

The reported exact-source Android retry on the candidate passed **301 JVM tests and 110 emulator tests**, with **5 opt-in skips**. The first Android test attempt had a Podcast-to-Practice return-navigation timeout; the same test passed on retry. This remains an intermittent test signal, not proof of a confirmed production navigation defect.

The candidate's seven recorded GitHub Actions workflows passed at the time of the report. These are historical results for the candidate SHA; rerun the required checks after any reconciliation or source change.

### Unsigned APK review artifacts

Two independently produced unsigned review APKs were reported byte-identical within their respective edition builds and passed the stated package/permission/ARM64 checks. These are **unsigned review artifacts**, not signed release deliverables:

| Edition | Reported SHA-256 |
|---|---|
| OPPO | `c25a4ce71a5cb185771b32f6d37b6d1ac200542d3113ba1123afc7c9c8b7d286` |
| Uptodown / website | `9fd9ca37995a92b6dfa1aed135354f4167bc350cbaeef59e998a619d9977d4ec` |

Reported version: `1.0.2296`. Rebuild hashes will change if the source, build inputs, or version changes. Never reuse these hashes as evidence for a later APK.

### Backend and billing

PR #219 bounds request-body reads before buffering payment webhook payloads, preserving the existing 256,000-byte limit, decoding/signature/admission order and idempotent processing. Six applicable workflow checks were reported green. It remains a draft and requires review/reconciliation; this is not approval to activate or change payment production settings.

Account deletion/retention work remains separately unresolved in #159 and related audit PRs. Do not claim deletion integrity is fully qualified.

### CircleCI preparation

The existing `.circleci/config.yml` and `.circleci/android-review.sh` are on branch `circleci-project-setup`. The reviewed config:
- Uses a full Git checkout because versioning depends on Git history.
- Builds with Android tooling and uses Gradle dependency caches keyed from Android build inputs.
- Runs Android JVM tests, script tests, lint and instrumentation-test compilation.
- Produces separate unsigned ARM64 OPPO and website review APKs.
- Records package/manifest/permission, ZIP alignment, signature-state and SHA-256 evidence.
- Stores the paired review artifacts.

The workflow currently filters to **only** `circleci-project-setup`. A build on another branch will not run under that filter unless the pipeline filters are deliberately and reviewedly updated. The prior CLI configuration validation was reported successful, but hosted CircleCI execution is still pending.

PR #221 proposes CI-only additions: dependency-free ARM64 ELF LOAD-segment alignment verification (16 KiB minimum), fixture tests, reuse of the existing dependency audit, and clearing stale review output before artifact staging. Four Python fixture tests were reported passing against the exact committed checker/test files. PR #221 has not been merged or hosted-validated. Recheck its implementation and compatibility with the actual APKs before adoption.

## 4. Startup and known limitations

### Startup performance

The candidate measurements missed the stated 1,200 ms target:
- Cold login: 1,798 ms.
- Returning Home: 1,702 ms.

A prior baseline was reported as 3,485 ms and 3,001 ms respectively, so the current measurements improved materially but remain above target.

PR #220 moves optional speech-engine warmup from process startup to the existing authenticated workspace first-draw callback, retaining the 1,200 ms delay and on-demand narration behavior. Its GitHub Actions run failed before Kotlin compilation because Maven Central returned HTTP 429 while Gradle downloaded Guava and Protobuf dependencies. This is an external dependency-rate-limit failure; it does not prove the patch compiles or improves startup. No performance gain is claimed. PR #220 remains draft and requires CircleCI/source verification plus controlled cold/warm measurement.

### Other known limitations

- Podcast-to-Practice navigation test is intermittent; root cause not established. Do not hide it by merely increasing timeouts or skipping the test.
- Physical ARM64 model inference and media testing remain outstanding.
- Android security warning / Play Protect status remains unresolved. Distinguish browser download warnings, unknown-source permission prompts, developer verification and harmful-app classifications. Do not bypass Play Protect or suppress warnings.
- Same-signer in-place upgrade preserving existing local data has not been demonstrated.
- Independent review of the exact consolidated source and final APK remains outstanding.
- CircleCI hosted execution for the final release commit is outstanding.
- Account deletion/retention review is outstanding.
- Commercial ad delivery is not verified as live (see next section).

These items should be tracked transparently. They are not automatically release blockers. Classify each by user impact; defer non-critical issues to routine post-release updates. Do not describe them as fixed.

## 5. Advertising — launch intent and actual implementation status

**Product intent recorded from the owner on 10 December 2026:** advertising is intended to be live at launch, not merely configured/staged. The owner says production ad configuration is staged and wants actual live serving.

**Repository evidence is more restrictive than that assumption.** The current `docs/architecture/ad-configuration-sandbox.md` explicitly describes provider routing as disabled/sandbox behavior: production configurations return DISABLED; no live ad IDs, runtime SDK integration, real network ad requests, impressions, revenue or reward grants are established by those tests. The monetization plan also states that provider selection by build channel is not proof of publisher approval or serving permission. Therefore, do **not** report that ads are live merely because production settings or placement configuration exist.

Current intended channel mapping documented in the repository:
- Website / Uptodown edition: Start.io.
- OPPO edition: AdMob.

PR #205 is an opt-in native-ad rendering test using Google's public demo application/ad-unit IDs and a test-only app identity. It is not production ad-delivery proof. The normal release variants are documented as excluding the ad SDK. No live production ad ID or provider approval has been verified in this handoff.

### What must happen to make launch ads genuinely live

1. Inspect the actual provider dashboards and production app/placement configuration. Verify the publisher account owner, app approval/readiness, exact production app IDs/ad-unit IDs, and whether the production serving switch is enabled.
2. Verify the actual Android runtime integration for each distribution edition. A compile-time channel enum or staged configuration alone cannot display ads.
3. Verify privacy policy, applicable consent and age/eligibility handling, store/provider policy, and no-ad behavior for unknown/ineligible users. Do not infer consent or age eligibility.
4. Test a genuine provider-delivered production-eligible impression on an authorized beta device, using provider-approved test procedures first. Confirm provider reporting independently; never fabricate impression/revenue evidence.
5. Keep rewarded grants disabled unless the provider's server-side verification is implemented and tested. Client callbacks or clicks are not proof of a rewarded completion. Preserve the approved synthetic quota contract below.
6. Do not send document contents, chat text, voice recordings or personal study data to ad networks. Ads must not block core learning, offline use, reading, generation or audio.

If the provider dashboard is truly already approved and staged, the remaining task may be a controlled provider-side activation after the above checks—not a source-code flag flip. This handoff does **not** change any production dashboard, credentials, SDK state or serving toggle. Report ads as **not yet verified live** until actual delivery evidence exists.

## 6. Reward and monetization contract — do not regress

The current approved synthetic reward policy is **five uses per feature** for image, voice-note and podcast allowances, with a **two-hour reset/window**. This supersedes older proposals (including ten-use or five-hour variants) in historical planning documents.

- Keep the feature caps separate: five image, five voice-note and five podcast uses per two-hour window.
- Do not stack or extend an active window; unused units expire according to the current policy.
- Keep server-side verification, idempotency, replay protection and account/device isolation requirements.
- The reported disposable PostgreSQL verification covered the five-operation/two-hour contract; it does not mean live ad rewards are enabled.
- Do not credit rewards for clicks, client-only claims or unverified impressions.
- Do not make core learning dependent on ads being available.

## 7. Normal release path — exact sequence

### Gate A — source freeze and candidate assembly

1. Fetch current main and all relevant PR heads.
2. Reconcile #213 with #220 only after deciding whether the warmup change is accepted for release; do not assume it is safe based on an uncompiled patch.
3. Review #219 separately and merge only if its backend review/tests are still current and required.
4. Review #221 separately against the exact CircleCI branch and actual build script. Preserve its base/branch ancestry; do not accidentally merge the review branch into main.
5. Inspect the final combined diff for duplicated or reverted changes. Record one exact release-candidate SHA.
6. Update this handoff and issue #164 with the chosen source SHA and accepted/deferred PRs.

### Gate B — CircleCI unsigned qualification build

1. Connect/authorize the CircleCI project if not already connected.
2. Ensure the intended release-candidate branch/commit actually matches CircleCI workflow filters. The current workflow runs only on `circleci-project-setup`; correct that intentionally before expecting a build on another branch.
3. Run one hosted pipeline on the exact release-candidate SHA. Avoid repeated builds of unchanged source.
4. Confirm Gradle cache restoration/saving, JVM tests, lint, instrumentation compilation, both edition builds and all APK checks.
5. Confirm artifacts are unsigned review artifacts and that the pair's source SHA, version, package/channel metadata, merged permissions, native alignment and SHA-256 evidence are attached.
6. If Maven Central returns HTTP 429, report dependency-fetch throttling. Do not downgrade dependencies or treat an incomplete job as a code pass without investigation.

### Gate C — release signing and essential device acceptance

1. An authorized key custodian must sign using the existing approved signing identity. Never regenerate, replace, export, expose or rotate the key as a convenience.
2. Verify package ID `au.datacube.app`, monotonically increasing version code, signer certificate continuity and signed APK integrity.
3. Install as an in-place upgrade over an authorized existing install using the same signer. Verify login/session, local documents, model files, offline access, RAG, notes, practice, podcast/voice playback, notifications and cancellation/data integrity.
4. Verify the exact Android security warning and resolve/appeal it through official channels as appropriate. Do not instruct users to disable Play Protect.
5. Complete an authorized physical ARM64 smoke test covering cold/warm launch, inference, memory pressure, audio/media, notifications, document indexing and app upgrade.
6. Keep a controlled rollout and rollback path. Label the build accurately for its release channel and document known limitations.

### Gate D — normal release distribution

Only after Gates A–C pass and the owner authorizes distribution:
- Produce final signed OPPO and website/Uptodown editions from the exact qualified source.
- Publish to the approved release destinations and verify downloaded hashes against the signed artifacts.
- Confirm update behavior and preserve a known-good rollback artifact.
- Record release version, commit, hashes, signer fingerprint (never private key material), CI URL and distribution URLs. Keep known non-critical issues visible in release notes and the post-release backlog.

## 8. Known open pull requests / workstreams

| PR | Purpose | Handoff treatment |
|---|---|---|
| #213 | Consolidated Android release candidate | Draft; central source candidate; needs independent review and exact-source qualification |
| #220 | Defer narration warmup until workspace draw | Draft; stacked on #213; CI was blocked by Maven Central 429; needs compile and performance evidence |
| #221 | CircleCI ELF/OSV evidence gates | Draft; based on CircleCI setup branch; review and hosted validation required |
| #219 | Bound billing webhook request reads | Draft; six checks reported green; review/reconcile separately |
| #159 / #141 | Account deletion, retention, worker integrity | Unresolved; review scope and decide whether required for release |
| #205 | Native ad demo rendering | Opt-in demo test only; not proof of production ads |
| #163 / #165 / #173 | Packaging/model identity/semantic cache fixes | Reconciled into #213 per candidate description; avoid reimplementing |

Other old open PRs may be stale or unrelated. Inspect current ancestry and ownership before closing or merging them.

## 9. Agent operating checklist

Before taking action:
- [ ] Read this file and root `AGENTS.md`.
- [ ] Fetch current main and PR heads; compare with SHAs above.
- [ ] Read latest comments on issue #164.
- [ ] Confirm whether the owner wants launch ads enabled now or only after provider approval/delivery proof; current intent is live beta ads, actual serving remains unverified.
- [ ] Identify the one next action that advances beta qualification without duplicating work.

Before declaring release-ready:
- [ ] One reviewed release commit identified.
- [ ] CircleCI hosted run passed on that exact commit.
- [ ] Both unsigned APK editions and evidence manifests retained.
- [ ] Original signer used; same-signer upgrade and local data preservation passed.
- [ ] Physical ARM64 smoke test completed.
- [ ] Android warning status resolved/understood through official process.
- [ ] Ads are either genuinely verified live with approval/consent controls, or explicitly declared disabled at launch; never imply live delivery without evidence.
- [ ] Reward verification remains secure; no unverified reward credits.
- [ ] Known limitations, hashes, CI run and rollback path documented.
- [ ] Owner explicitly authorizes distribution.

## 10. Canonical links and evidence

- [Repository](https://github.com/DATACUBEAU/Datacube_AU)
- [Main branch](https://github.com/DATACUBEAU/Datacube_AU/tree/main)
- [Execution ledger #164](https://github.com/DATACUBEAU/Datacube_AU/issues/164)
- [Consolidated candidate #213](https://github.com/DATACUBEAU/Datacube_AU/pull/213)
- [Startup warmup #220](https://github.com/DATACUBEAU/Datacube_AU/pull/220)
- [CircleCI evidence gates #221](https://github.com/DATACUBEAU/Datacube_AU/pull/221)
- [Billing webhook #219](https://github.com/DATACUBEAU/Datacube_AU/pull/219)
- [Ad configuration sandbox decision](architecture/ad-configuration-sandbox.md)
- [Android distribution readiness](architecture/android-production-distribution-readiness.md)
- [Monetization and reward plan](architecture/local-first-launch-monetization-plan.md)

**Final status at handoff:** Do not restart broad development or chase perfection. Assemble and qualify one normal-release source commit, let CircleCI compile and produce the unsigned review APK pair, then complete authorized signing and essential same-signer/device acceptance. Defer non-critical fixes to routine updates. The owner wants real ads at launch, but repository evidence does not yet prove production SDK integration or live provider delivery. No production ad switch, signing operation, release, or deployment has been performed by this documentation handoff.


## 19 December 2026 — release-candidate workflow reconciliation

Verified main `168ce790a10cfee42cd32366acf1d532d48812e5`; PR #235 is open/draft at `fac5907a067720c38f8159cffa3641276a6b0daf` with all seven exact-head workflows passing ([Native Android](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50487007525)). A separate review branch builds on this exact parent, incorporating the existing #221 unsigned review evidence scripts rather than importing its old source tree. The previous review script lacked the explicit OPPO unsigned flag required by the current Gradle configuration; both edition flags are now explicit. CircleCI review runs only for the named review branch or main; the existing main-only signing/publishing job requires successful unsigned review and manual approval. No signing configuration, package identity, Android runtime, billing or advertising behavior is changed. This is a source-level preparation, not hosted CircleCI/build acceptance. The exact candidate SHA and run evidence belong in ledger #164.

AdMob public demo instrumentation [attempt 3](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/48131839319/attempts/3) again failed on the provider load callback with code 0 after compilation; provider contract tests passed. This does not prove commercial delivery or a rendering failure. Both production SDKs remain excluded from reviewed release APKs. Do not ship with a claim of live ads; owner must explicitly accept an ad-free launch or complete provider integration and delivery gates first. Keep the 16+ audience and conservative eligibility rules, and retain verified-only rewards.

Latest published GitHub prerelease observed on 19 December: `android-test-9f1bcfe5c65e`, version `1.0.2275`, published 11 December. The review gate rejects version codes at or below 2275. Recheck the latest published version immediately before any future signing/publication. Local verification: four native ELF fixture tests passed; Bash syntax and parsed YAML branch/approval/unsigned gate assertions passed. CircleCI CLI and hosted execution are not established by these checks.

## 20 December 2026 — Android integration candidate

The combined review includes #237, #238, #239 and #240. Start.io lists DataCube AU for Android with a missing store URL. AdMob lists the Android app with limited serving pending store review. The approved account and active native unit alone do not establish app approval or impressions. The app identifiers are public Gradle defaults. Keep any overrides consistent with the registrations. No OPPO store submission has been authorized.

CircleCI review and signing must agree on the sole native provider in each runtime inventory. The optional native membership response must be deployed with the privacy disclosure before expecting requests. No requests for unknown or non-free plans, or before affirmative adult opt-in. Verify consent, revocation, actual provider rendering on an authorized device and reporting before claiming activation. No reward integration. See ledger #164 for exact candidate checks.

Quick Notes and podcast use a bounded sample. Full scans checkpoint and pause. Android and Kokoro voice choices require installed voices. Validate timing, IME and audio on hardware.

## 27 December 2026 — Android rewards and production trigger

This entry supersedes the older branch trigger and exhausted-window guidance above. CircleCI receives GitHub tag pushes for Datacube_Au. After release authorization, the build tag is `android-release-<first 12 lowercase hex characters of the current main SHA>`. The job checks the tag, remote main and OPPO rewarded placement before restoring the signing key. Branch pushes and the updater's `android-test-*` tags are excluded. A tag publishes both signed editions through the existing job. No preview job is required.

The OPPO client shares one account-scoped controller across gallery/camera, voice sends and podcast generation or regeneration. Each category has its own five-use window. A verified refill at zero restores five uses until the original deadline. Pause, playback and receipt rechecks do not spend a use. Keep V1 offline lease limits separate. The website/Uptodown edition keeps its existing access until trusted server verification is available for that provider.

For release acceptance, run RewardHostTest and the disposable reward-refill.sql fixture. On a signed OPPO install, check picker return, recording pause, navigation away, delayed verification, depleted balances and paid exemptions. Confirm the signed callback against a real approved test event. A dashboard probe never credits a balance. Check both APK signatures, their commit and the updater manifest before reporting publication.

## 28 December 2026 — Manual CircleCI production release

This supersedes the December 27 trigger instructions. In Datacube → Trigger Pipeline choose main for both Config Source and Checkout Source. Run once after release authorization. The existing production job accepts manual API events on main, checks the current remote main before signing, and ignores Git pushes and tags. No release trigger tag is needed. The updater still needs the android-test-* release generated by the publishing script. Verify both APK signatures, version, commit and live update manifest after the job completes. OPPO store submission and Android Developer Verification are separate from signing.

## 28 December 2026 — Joint advertising checks

The website and Uptodown use the Start.io build. OPPO uses the AdMob build. The distribution setting selects one SDK per APK. The installer label has no effect on routing. The manual release job now checks the Gradle placement inventory against the registered public IDs, checks compiled DEX entries and provider metadata, and validates both direct seller records and the website association against the signed package. A change of account or placement requires reviewing the public pins in `apps/android/scripts/verify_ad_channels.py`. Run `python3 apps/android/scripts/test_verify_ad_channels.py` for offline fixtures. The script reads local release inputs only.

The production site serves the two existing direct records and the 146 reseller records from the Start.io publisher portal as of 728c320c958d01d01af172e4fccca117542c994c. The follow-up Start.io scan reports only two additional direct records, Rubicon and The MediaGrid. Leave those out unless the publisher confirms those direct relationships. The app URL currently points to the developer website. Verify eligibility for direct downloads and add the actual public third-party listing when available. A seller scan cannot prove an impression.

AdMob shows an approved publisher, three active units, a configured server callback at /api/rewards and limited app serving pending a supported store listing. Production has the matching reward unit and enabled feature flag. The three database functions are service-only. Start.io has no verified receipt adapter. Keep its existing access without requiring a video. Before accepting an OPPO rollout, confirm marketplace permission for rewarded placements and a real signed test callback. The observed dashboards had no impressions and the reward ledger had no attempts. The OTA update still offers 1.0.2407. No new APK release or store submission was requested.

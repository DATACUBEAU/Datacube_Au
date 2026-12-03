# AU advertising configuration — disabled sandbox

The existing distribution contract selects Start.io for website builds and AdMob for OPPO builds. The new NativeAdConfiguration and NativeAdGate separate provider selection from serving permission. Every build is disabled, including development; no live ad IDs, SDK, network requests, tracking, rewarded grants or third-party credentials are introduced.

The unit test simulates eligible and ineligible states entirely locally. It does not show a real ad, generate revenue, or credit a reward. No provider signup is required for these tests.

Before live integration: eligible publisher ownership, provider and store approval, privacy review, genuine age/consent eligibility, account entitlements, and provider-specific verification must be established. Unknown or ineligible age means no ad request. Core local learning remains available irrespective of ad availability or eligibility. Keep document contents, chat, audio, and other personal study data out of ad requests. Do not impose a mandatory ad prerequisite. Actual reward amounts and premium tool membership remain undecided. Do not activate new checkout or rewards.

Public release remains subject to the unresolved Play Protect concern, signing review and device validation. This branch does not modify the publishing workflow or the existing signing identity.

## Channel isolation

Website builds keep their existing registered test signing gate and direct updater. OPPO and development builds do not request APK installation permission or include the direct updater FileProvider. UI, scheduling, worker and installer entry points fail closed outside website. The OPPO artifact generated in CI is unsigned and review-only. No public release is enabled. Build channel is a declared variant, not proof of an actual store download; source attribution and aggregate analytics remain separate work. No live ad SDK, credentials, payment setup or ad request is introduced.

The local Settings diagnostic shows the compiled update channel and Android-reported installer package when available, without sending it to a backend. Installer metadata never changes the ad route. NativeAdRouter exposes a provider-neutral adapter boundary, exact provider lookup and no cross-provider fallback. Its tests inject local fake adapters; all production configurations still return DISABLED and cannot invoke any adapter. No real SDK or ad network connection is present. Aggregate first-launch telemetry, external SDK integration, provider/store approval and applicable consent remain separate work.

## Isolated provider SDK integration (December 3)

The Android JVM unit-test classpath pins Google Mobile Ads 25.5.0 and Start.io 5.3.1. Typed compile contracts reference their native ad APIs. The routing tests use local fake adapters, synthetic eligibility and no real user information. No SDK initialization, account credential, advertising identifier, network ad request, impression or reward is executed. CI checks debug and release runtime dependency trees to ensure neither SDK enters an application APK. Provider documentation: https://developers.google.com/admob/android/rel-notes and https://support.start.io/hc/en-us/articles/360014774799-Integration-via-Maven . Actual SDK runtime integration and store approval remain unverified. Do not treat compile success as consent, publisher approval, live ad delivery or revenue.

## SDK outage isolation

The first provider dependency build failed with Maven Central HTTP 429 (run 47115520317), before Kotlin compilation. SDK compile contracts now live in an opt-in test source set and use an independent manually triggered job. Normal CI still executes the synthetic routing and eligibility tests and checks that no ad SDK enters runtime. Neither package distribution nor ordinary regression tests depend on ad-network SDK availability. The SDK compatibility job must actually succeed before any claim of API compatibility. No live advertising is enabled.

## Three distribution sources

Website and Uptodown use the same declared direct edition; OPPO uses the store edition. Local Settings shows a bounded installer category (OPPO, Uptodown, other, unknown) rather than raw installer package names. Exact package matches are best-effort diagnostics only, not security or ad authorization. Browser downloads cannot prove the originating website. Store consoles and server-side download events must be separate from install attribution and active-use counts. No upload of installer data or persistent identifier has been implemented. Provider and updater routing still use the compiled channel; validate real-device store behavior and store updater rules before publication.

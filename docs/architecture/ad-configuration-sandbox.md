# AU advertising configuration — disabled sandbox

The existing distribution contract selects Start.io for website builds and AdMob for OPPO builds. The new NativeAdConfiguration and NativeAdGate separate provider selection from serving permission. Every build is disabled, including development; no live ad IDs, SDK, network requests, tracking, rewarded grants or third-party credentials are introduced.

The unit test simulates eligible and ineligible states entirely locally. It does not show a real ad, generate revenue, or credit a reward. No provider signup is required for these tests.

Before live integration: eligible publisher ownership, provider and store approval, privacy review, genuine age/consent eligibility, account entitlements, and provider-specific verification must be established. Unknown or ineligible age means no ad request. Core local learning remains available irrespective of ad availability or eligibility. Keep document contents, chat, audio, and other personal study data out of ad requests. Do not impose a mandatory ad prerequisite. Actual reward amounts and premium tool membership remain undecided. Do not activate new checkout or rewards.

Public release remains subject to the unresolved Play Protect concern, signing review and device validation. This branch does not modify the publishing workflow or the existing signing identity.

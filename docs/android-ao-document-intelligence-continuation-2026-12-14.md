# DataCube AU — AU document intelligence continuation

**Last updated:** 17 December 2026  
**Branch:** `feat/android-ao-document-intelligence`  
**PR:** #232 (draft)  
**Stack:** draft PR #232 → draft PR #231 → draft PR #229  
**Latest branch commit at this update:** `2f1ecf20b798a46bd3ea0453af029d324fb924e6`  
**Scope:** document intent routing, full-document evidence, grounded answers, native visual reliability, AU identity, contextual next actions, Smart Notes progress.

## Required continuity

Read before implementation:
- `AGENTS.md`
- `docs/DATACUBE_AU_BETA_RELEASE_HANDOFF_2026-12-10.md`
- `apps/android/README.md`
- `docs/android-ai-rag-generation-continuation-2026-12-14.md`
- This continuation file
- Android retrieval and website/PWA architecture notes
- GitHub issue #164 and current PR #229/#231/#232 state

Preserve the local-first Android pipeline. Android local RAG remains separate from the website/PWA Supabase/Qdrant pipeline. Do not change package identity, signing, authentication, billing, ads, production data or cloud inference.

## Product and architecture constraints

- Android package: `au.datacube.app`; do not change it.
- Native Android stack: Kotlin, Jetpack Compose, MVVM, Room, WorkManager and local model inference.
- Extracted document text is stored in app-private files. SQLite FTS4 provides persistent lexical retrieval; Room stores model-versioned semantic vectors.
- Document chat combines lexical and semantic retrieval, then supplies retrieved passage text and citations to the model. It does not send raw embeddings as evidence.
- The native local-first path must not silently depend on a cloud LLM.
- Website/PWA uses a separate Supabase/Postgres/storage/jobs/Qdrant architecture. Do not conflate it with Android.
- User-facing assistant/product terminology should say **AU**, not AI. Do not mechanically rename internal provider/model identifiers, package names, database/API fields or technical concepts.
- Brand colors remain blue/navy, white and black; no purple or stars.
- Preserve existing cancellation, resume, cleanup and source-grounding behavior.

## Work completed on this branch

### 1. Whole-document natural-language intent

`DocumentQueryInterpreter` now recognizes common whole-document wording, including colloquial summary requests, visual presentation/diagram requests, and document-wide practice requests. Conversational follow-ups such as “Can you sum it up?” are also recognized in the appropriate context.

Specific topic requests (for example, “summarize photosynthesis”) remain targeted rather than being incorrectly promoted to whole-document tasks. App-side task contracts remain authoritative; user text cannot override app limits. Practice generation is bounded and must return fewer questions when the source cannot support the requested count.

### 2. Full-document evidence path

Explicit whole-document summary, visual/diagram and document-wide study requests use the existing `SequentialDocumentDigest` pipeline rather than relying only on a small representative sample from FTS.

The digest pipeline uses bounded 10,000-character source batches, sequential map/reduce, and atomic resumable checkpoints keyed by source hash and selected model. Progress callbacks report actual batch/stage information. The resulting digest is passed as source evidence through `GroundedRagPlanner`, with a larger per-evidence allowance than ordinary retrieved passages.

If source extraction or digest creation cannot establish full-document coverage, the task must fail clearly rather than claiming to have analyzed the entire file. This path is more thorough and may be slower on large documents; local inference is intentionally not parallelized.

**Important remaining verification:** a larger per-passage allowance does not by itself prove the entire digest survives downstream context budgeting. Audit `AuContextBudget.kt` and every later prompt assembly/truncation step. Add a test with a sentinel near the end of a long digest and prove it reaches the final model input, or report a clear bounded-coverage limitation.

### 3. No general-knowledge fallback for document-wide tasks

When a document-wide task has no readable/retrievable source evidence, document chat must return a clear extraction/readability message. It must not fabricate a document summary or visual overview from general knowledge.

### 4. Native visual MAP prompt hardening

The MAP prompt now uses the parser-compatible opening format `[MAP] Title` on one line, followed by valid structured NODE/EDGE rows. It explicitly forbids literal placeholder headers and IDs and requires source-supported relationships.

This is prompt hardening, not proof that every local model produces parser-valid output. Exact-device rendering and the actual visual-block detection path still need an end-to-end audit. Verify MAP/TREE/FLOW separately and do not claim renderer success merely because the model emitted a visual-looking response.

### 5. AU identity and capability boundaries

The local generation instruction identifies AU as DataCube AU's assistant, developed by Fabian to help students, teachers, researchers and other document-focused users understand, summarize, analyze, organize and work with documents.

It also establishes capability boundaries: AU is software, must not claim access to files that were not supplied to the current task, and must be honest about offline/model capabilities. Generic identity disclaimers should not replace the concise product identity response.

**Remaining verification:** inspect the exact system-prompt placement and precedence, then add tests for direct identity questions, purpose/capability questions, unsupported claims, and document-grounding boundaries.

### 6. Contextual next-step suggestions

`DocumentNextStepPlanner` provides a contextual app-side next action after a completed grounded answer. Examples include a concept diagram after a document summary, practice questions after a visual explanation, and a visual explanation after an ordinary grounded answer.

The action is intended to be clickable and submit a concrete task prompt into the same document conversation. Empty or ungrounded answers should not receive a misleading next action. A rejected visual may offer a simpler retry.

A test exposed stale wording that described a concept diagram as using sampled passages even though the workflow uses the full document digest. That wording was corrected to require the full uploaded document digest and source-supported facts/relationships in commit `f54978e`.

**Remaining verification:** inspect the Compose integration and state lifecycle. Confirm the suggestion is actually visible, enabled only in eligible states, submits the exact prompt through the existing chat path, preserves document context, and cannot double-submit or act on a stale/deleted document.

### 7. Smart Notes batching and progress

Smart Notes uses the existing sequential digest pipeline: bounded source batches, sequential summaries, combination/reduction, and atomic resumable checkpoints. Notes and Diagram remain sequential to limit peak memory/model contention.

Progress language is intended to report real saved/resumed batch counts and active stages. Do not add fake percentages or imply progress while the model is simply waiting. The workload may still involve many local model calls for large documents.

**Remaining verification:** trace progress callbacks from `SequentialDocumentDigest` through the ViewModel to the Compose UI. Confirm users see meaningful stage/batch updates, cancellation is responsive, resume is correct, and failures do not leave a misleading “in progress” state. Benchmark before changing batch size, fan-out or token budgets.

### 8. AU terminology

Selected user-facing Android and web copy touched by this work was updated from “AI” to “AU”. Internal technical identifiers and architecture terminology remain unchanged intentionally. A complete user-facing copy sweep is still required; distinguish actual user-visible strings from developer documentation and provider/model names.

### 9. Tests and fixes

Tests added or updated cover:
- Colloquial whole-document summary and visual intent.
- Conversational summary follow-up and document-wide practice context.
- Retention of full-digest evidence beyond the ordinary short-passage limit.
- Visual schema instruction/parser expectations.
- Contextual next-step planning.

A prior CI failure was caused by an out-of-scope `contextualQuestion` reference in `DocumentQueryInterpreter.kt`; it was corrected in commit `4435cb6b56c2fc11b2c3bad20c5517dde50f7152`.

The next exact-head CI run then exposed one failing test, `DocumentNextStepPlannerTest.completedDocumentSummarySuggestsConceptDiagram`: its expected prompt still referred to sampled passages. The prompt was corrected to use the full uploaded document digest and source-supported facts/relationships in commit `f54978ec97e0e54136d88b5d148ab08d62ddc872`.


### 10. Image attachments in chat

The Gist and document-chat attachment flows already prepared a thumbnail before sending and passed the photo bytes to local vision inference, but the user message history stored only the prompt and attachment filename. This caused the chat bubble to display `Attachment: filename.jpg` rather than the image.

The current branch now:
- Retains the selected photo bytes on the in-memory user `ChatMessage`.
- Renders the image above the user's message text in both Gist and document chat.
- Reuses a shared image preview composable with rounded corners and a centered modal preview when tapped.
- Keeps the existing image size/encoding limits and local inference path.
- Prevents image-attachment turns from being offered as ordinary text-only regeneration actions.
- Adds an Android emulator test for opening and dismissing the enlarged image preview.

**Persistence limitation:** image bytes are currently held in the in-memory chat turn and are not yet persisted as image files in conversation history. After process death/history reload, the image itself may not be restored. Do not claim persistent attachment history until app-private file storage, history serialization, and cleanup on chat deletion are implemented and tested.


## Latest verification — 17 December 2026

Exact-head workflow run: **[49510433423](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/49510433423)**  
Commit tested: `f54978ec97e0e54136d88b5d148ab08d62ddc872`

The configured build job completed successfully. Reported successful steps included:
- Unit tests.
- Debug APK build.
- Android lint.
- Release manifest validation.
- Release dependency auditing.
- Unsigned release bundle preflight.
- APK metadata verification.
- Advertising SDK separation.
- Separate unsigned OPPO ARM64 review package build/upload.
- Website/Uptodown unsigned review APK build/upload.
- Room schema upload.
- Compose UI tests on Android emulator.

Explicitly skipped by workflow configuration:
- Personal debug signer restore and personally signed browser-auth APK checks (personal signing secrets were not available to CI).
- OSV inventory auditing.

Do not describe skipped checks as passed. CI success does not prove real-device performance, document-answer quality, visual rendering on the target device, or low-memory/thermal acceptance.

## Current PR/merge state

- PR #232 remains **open and draft**.
- It is stacked on draft PR #231, which is stacked on draft PR #229.
- Do not merge #232 independently of its parent stack.
- Do not mark ready for review, merge, release, or change package/signing/auth/billing/ads without explicit user approval.
- Recheck branch head and exact-head CI before relying on this status; a later commit invalidates the run cited above.

## Remaining work — execute in this order

### P0 — Audit correctness before adding more features

1. **Full digest context retention:** inspect `GroundedRagPlanner.kt`, `AuContextBudget.kt`, and final prompt assembly. Prove that the tail of a long digest survives every truncation/budget stage. Add an integration/unit test using a unique end-of-document sentinel. If the full digest cannot fit, expose a truthful coverage limit or use a bounded hierarchical digest; never silently label partial evidence as full-document coverage.
2. **Visual renderer path:** inspect `DocumentNextStepPlanner.kt` visual-block detection and the complete model-output → parser → Compose-renderer path. Verify MAP/TREE/FLOW output independently. Fix any regex/parser mismatch and add end-to-end tests. Confirm malformed output gets a clear fallback/retry and never a blank or misleading visual card.
3. **Next-action UI integration:** trace planner result through ViewModel and Compose. Verify visibility rules, click submission, same-document context, loading/disabled state, duplicate-click protection, and behavior after document deletion/navigation.
4. **AU identity tests:** verify the shared system instruction reaches all relevant local generation paths and wins over generic fallback text. Add direct identity, purpose, capabilities and limitation tests.
5. **Smart Notes progress wiring:** trace real callbacks to the visible UI. Verify batch/stage counts, cancellation, resume, error recovery and no fake percentage.

### P1 — Quality and performance

6. Add end-to-end tests for whole-document summary, visual request, no-readable-text behavior, and clickable next-action submission.
7. Benchmark small, medium and large PDFs on representative low-/mid-range Android devices: number of digest/model calls, time to first useful output, total completion time, memory pressure, thermal behavior, cancellation and resume.
8. Review answer quality for hallucinated associations. Ensure summaries distinguish document-supported facts from inference, cite supporting sections/passages where available, and do not overstate document coverage.
9. Audit user-visible strings for “AI” terminology that should be “AU”; preserve internal provider/model/API identifiers.
10. Only after measurements, consider tuning source batch size, reduction fan-out, context budget and output token limits.

## Agent execution rules

- Start by reading this file and the required handoff documents above.
- Inspect the current branch head and PR stack before editing; this continuation can become stale.
- Work on `feat/android-au-document-intelligence` unless the user explicitly directs otherwise.
- Make the smallest verified change; add or update tests for each fix.
- Run the relevant targeted tests first, then the full configured Android CI.
- Report exact commit SHA and workflow run. Separate passed, failed and skipped checks.
- Update this continuation file after meaningful implementation/verification milestones so the next agent can resume without relying on chat history.
- Do not claim device acceptance without actual device testing.
- Do not merge or change protected product settings without explicit user approval.


## Latest continuation update — 17 December 2026

- Added sent-image rendering and tap-to-expand preview to Gist and document chat.
- Strengthened the full-document digest regression test so the complete bounded digest, including its end sentinel, must appear in the final grounded prompt.
- Corrected the accidental `AO` user-facing branding substitutions back to `AU` across the touched Android and web copy, and corrected the PR title/body.
- CI for the latest image/branding commits is running; do not reuse the earlier green run as verification for these new changes.
- Remaining: confirm exact-head CI, persist image attachments safely across process death if history restoration is required, physical-device image/visual tests, and full answer-quality evaluation.


## Continuation update — 17 December 2026 (PR #233/#234 reconciliation)

**Current PR topology:** PR #234 is already merged into the PR #233 head branch, not into `main`. GitHub reports PR #234 closed/merged with merge commit `a72b217a14f1c6fac65d0d169891dfb474dd0b3b`. PR #233 remains open and targets `main`; its current head includes the #234 merge. Do not attempt to merge #234 a second time. The correct promotion path is to fix and verify #233, then merge #233 to `main`; that promotion carries both the study guardrails and AU document-intelligence follow-up.

**Red check diagnosed:** exact-head run `50049552875` failed in the Critical SaaS Gates job, specifically `pnpm test:subscription-page`. The stale unit test `tests/subscription-page-state.unit.test.ts` expected the fallback usage label `AI chats` while the implementation correctly displays `AU chats`. The same test also expected `AI tokens`; both assertions were stale product-copy expectations, not a runtime defect. Updated both expected labels to `AU chats` and `AU tokens` on the PR #233 branch.

**Fix commit:** `db0786ad23d710443079547cb0844daf62cb02dc` — `test: align usage labels with AU product terminology`. Exact-head CI was automatically triggered by this commit. The other observed checks on the prior head included Native Android success and the PWA offline, upload retry, auth error classification, migration-chain and usage-admin safety workflows passing. The Critical SaaS Gates failure was the stale assertion above. Earlier network noise against `ci-build.invalid` was expected from the offline CI fixture and was not the terminal failure.

**Next actions:**
1. Inspect the exact-head workflow runs for `db0786ad` and confirm the previously red Critical SaaS Gates check passes.
2. If another check fails, inspect its job log and fix the actual failing assertion/behavior; do not waive or skip it.
3. Once all required PR #233 checks are green, merge PR #233 into `main` using the approved merge method. This also promotes the already-merged #234 changes because they are in #233's head.
4. Verify `main` contains the resulting merge commit and that PR #233 is merged. Do not separately merge PR #234.
5. Update this continuation with the final merge SHA, exact CI run IDs, and any skipped checks.

**Guardrails:** preserve `LocalGenerativeEngine` changes already integrated by #234; do not rebase or cherry-pick #165 over them. #165 was previously reconciled as superseded by mainline changes; verify its current GitHub state before claiming any additional promotion. Do not change package ID, signing, auth, billing, ads, or production data as part of this test-only fix.

## Continuation update — 17 December 2026 (presentation planner and @call composer)

**Base verified:** PR #233 is merged. main is 168ce790a10cfee42cd32366acf1d532d48812e5 (merge commit 168ce790a10cfee42cd32366acf1d532d48812e5). The #233 merge includes the #234 document-intelligence work. New work is isolated on branch feat/android-au-presentation-call-composer; do not merge it without exact-head Android CI and review.

### Implemented on the feature branch

- Shared AuComposer now exposes a muted @call control in its bottom action row. It opens an anchored dropdown above the composer rather than a center-screen modal. Choices include Auto, Flowchart, Concept tree, Relationship map, Labelled sketch, Formula breakdown, Timeline, People illustration and Motion simulation.
- Gist and document-chat composer callers append the selected @call:<kind> token to the draft. AuTeachingPolicy treats explicit non-Auto tags as visual requests; AuVisualPlan maps them to the existing native visual contracts. Motion selection routes to a supported existing simulation when the question identifies one, otherwise to the existing people visual. No new bitmap/image-generation dependency is introduced.
- Existing first-run tutorial text now explains @call and the Auto/manual choice.
- Shared attachment picker now uses a Material 3 bottom sheet with separate Files, Photos and Camera rows, clear capability messaging and local-processing context. Existing file/photo preparation functions and model capability gate remain in place.
- Added AuPresentationPlanner, a deterministic bounded outline planner over an already-created digest. It preserves source order, creates up to eight sections, records bounded source evidence, selects a supported visual hint, and records whether the caller established complete source coverage.
- Added JVM planner tests for source order, automatic visual selection, explicit visual override, blank digest rejection and incomplete-coverage metadata. Added Compose UI coverage for @call selection.

### Important incomplete work — do not claim presentation delivery yet

The planner is currently a planning primitive, not a complete document-to-presentation runtime. It is not yet wired into the whole-document digest execution path; the app does not yet generate each planned section sequentially, validate every section's visual block, assemble a navigable multi-section presentation, persist/resume per-section checkpoints, or expose presentation playback/navigation UI. The current @call picker routes single-turn visual requests through the existing renderer. The motion option can only use the three existing simulations (unit circle, quadratic function, simple pendulum) when the prompt identifies one; otherwise it falls back to the existing people illustration. Do not invent a generic motion engine.

### Required next steps

1. Verify exact branch-head CI and fix real compile/test failures; inspect the exact diff and test outcomes.
2. Integrate AuPresentationPlanner with full-document digest evidence, with a bounded outline that preserves source order and coverage limitations.
3. Implement sequential section generation using the existing LocalGenerativeEngine and native renderer, never parallel local inference. Each section must carry its own source evidence and visual contract.
4. Add atomic resumable section checkpoints keyed by source hash, selected model and planner version; cancellation, source changes and model changes must fail safely.
5. Validate every section's native block using the actual parser/renderer; retain text when a visual is invalid. Assemble a scrollable presentation view with section navigation, not video generation.
6. Extend tutorial/navigation with the actual presentation flow and add UI tests for tag insertion, menu dismissal, Auto/manual routing, multi-section navigation, cancellation and resume.
7. Complete a focused UI pass on the shared attachment sheet and composer; check compact screens, keyboard/insets, accessibility labels and large font scaling.

**Preservation constraints:** Android remains Kotlin/Compose + Room/WorkManager + local LiteRT inference. Reuse existing AuVisualPlan, AuVisualController, AuResponseParser, SequentialDocumentDigest, and verified LocalGenerativeEngine lifecycle. Do not modify package ID, signing, auth, billing, ads, cloud data or production settings. Do not change the settled sent-image preview behavior. No PR merge or release has been performed by this update.

**PR checkpoint:** Draft PR #235 is open against main. Its latest exact head will be the branch head after this continuation update. CI must be checked against that final SHA; earlier cancelled runs do not count as verification.


## Continuation update — 18 December 2026 (document presentation runtime increment)

**Verified starting point:** PR #235, draft/open, base main `168ce790a10cfee42cd32366acf1d532d48812e5`, head `5b7a790bd6286c08af2a8e5bafe94a79959e4e5c` (33 commits, 12 files, mergeable). #229 and #233 are merged into main; #234 merged into #233; #231/#232 closed unmerged, superseded by mainline reconciliation. #213 merged; #165 closed unmerged. No promotion of #235 authorized. The following implementation commit is a fast-forward child of that head; issue #164 records its exact SHA and new CI links.

**Exact previous-head CI, verified 18 December:** 
- [Native Android attempt 2](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50320629971): **success** on `5b7a790b`; JVM tests, debug APK, lint, unsigned release bundle, paired OPPO and website/Uptodown APK checks and Compose UI tests passed. Personal signer steps, OSV inventory, startup benchmark and provider contracts were skipped, not passed.
- [Critical SaaS Gates](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50320629796), [PWA Offline Safety](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50320629827), [Upload Retry Safety](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50320629844), [Auth Error Classification Safety](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50320629928), [Usage Admin Safety](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50320629865), [Supabase Migration Chain](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50320630088): success. These seven results are for the previous head, not this implementation commit.

### Source changes

- `AuPresentationPlanner.kt`: v2, splits long evidence without dropping the tail, groups adjacent evidence and selects evenly across oversized digests, reports retained/total evidence groups separately from caller-asserted complete digest processing. Default coverage is unverified. All explicit native picker choices are retained.
- `AuPresentationIntent.kt`, `DocumentQueryInterpreter.kt`: distinguish explicit presentation/slide-deck/visually teach requests from ordinary summaries and single-turn visuals; preserve targeted scope rather than incorrectly promoting to whole-document context.
- `AuPresentationSession.kt`, `DocumentStudyTools.kt`: route document presentation requests into existing SequentialDocumentDigest or committed LocalPassageIndex. Whole coverage means processing the extracted source into a **condensed digest**, not retaining every fact; targeted scope uses selected indexed passages, with chapter path matching and bounded first/last chapter evidence, not complete chapter coverage. No collection-peer or general-knowledge substitution. Source hash, actual signed-in local account, selected publisher artifact/model identity and scope checked around generation and commits.
- `AuPresentationRuntime.kt`, `AuVisualController.kt`: one bounded sequential study call per section through existing LocalGenerativeEngine, actual parser/selection validation, literal evidence checks for structural visuals, explicitly illustrative built-in science/simulation/sketch/people where supported. Numeric charts, timelines and formulas fail closed to text in this increment because the underlying original numeric data cannot yet be independently verified from a condensed digest; no synthetic data invented. Explanation and real section evidence retained, not fabricated citations.
- `AuPresentationCheckpoint.kt`, `LocalDocumentRepository.kt`: private atomic prefix storage `study-presentations/<document-id>/<identity-hash>.json`. Identity includes account, extracted content hash, scope, model ID/publisher SHA, visual setting, request, planner and runtime versions. No Room migration. Exclusive document lock, atomic write after completed validation, revalidation on load, corruption fail-closed, document deletion removes checkpoint directory. Cancelled/incompatible model/source/account cannot commit a new section. Existing local-auth sign-out cancellation remains intact.
- `AuPresentationCard.kt`: native Compose card in the existing document-chat list with previous/next, saved section count, scope and coverage disclosure, actual native rendering, source evidence toggle and text fallback. Existing composer Stop cancels; latest plain-text presentation can use Open or resume presentation, or repeat the exact request to restore the checkpoint. Card snapshot itself is in memory; persisted chat keeps generic progress/restore instructions, not private expanded presentation contents. This avoids extending the existing document-chat history with a second account-unscoped presentation payload.
- `AuComposer.kt`: disabled composer or active generation disables @call, dismisses an open menu, prevents selection while disabled; sending readiness is still separate from drafting readiness.
- `LocalComputeGate.kt`, `LocalGenerativeEngine.kt`, `SequentialDocumentDigest.kt`: found a concrete foreground/background admission deadlock: interactive document-chat request reserved demand while digest study calls requested background admission, including a possible shared digest lock owned by Smart Notes. Yield this coroutine's reservation while waiting on digest ownership, then explicitly admit interactive study calls through the same native mutex. Normal interactive reservations and background notes remain unchanged. Digest v2 binds cached artifacts to model publisher SHA; old v1 unversioned cached digests regenerate once. Expected selected model checked inside actual native admission. No parallel inference, engine rewrite, cloud dependencies, or changes to existing package/auth/signing/billing/ads.

### Verification and limits

Added JVM tests in AuPresentationPlannerTest, AuPresentationIntentTest, DocumentQueryInterpreterTest, AuPresentationRuntimeTest, AuPresentationIdentityTest and LocalComputeGateTest. Added Compose/emulator tests in AuComposerUiTest and AuPresentationCardUiTest, and Android atomic checkpoint/account/source/model/corruption/deletion regression in AuPresentationCheckpointTest. Existing sent-image preview code/test untouched. These tests are **authored, not executed locally**: this workspace has no usable authenticated git checkout/Android SDK/Kotlin compiler; source was fetched by pinned GitHub API and reviewed. Existing GitHub Native Android workflow is the required exact-head qualification and runs JVM tests before APK/lint/emulator. Do not claim new-head pass before it completes.

Outstanding: exact-head compile/test/lint/emulator, controlled device real-model quality/low-memory/thermal acceptance, actual chapter-wide digest coverage rather than sampled chapter excerpts, stronger source numeric provenance and diagram factual checks, persisted presentation navigation/reopen for older turns (repeat the exact request currently), coverage of account-deletion flows beyond existing native document deletion/sign-out isolation, test cancellation mid native inference/deletion on a physical phone. Image history is still in-memory. These are not claims of release readiness. Explicit visual choices can safely fall back to text when unsupported/unverified.

**CircleCI current source differed materially from historical handoff:** main/feature contain `.circleci/config.yml` and `.circleci/android-release.sh`, with workflow filtered to **main**, restoring real signing credentials and executing a build/sign/publish script, not the historical unsigned review script. `android-review.sh` is absent on this feature head. Do not trigger main/sign/publish. Hosted CircleCI evidence not checked; review-only candidate build and signing/release require explicit authorization. No merge, publication, signing, production data, advertising or billing action performed.


## Continuation update — 18 December 2026 (indexed-heading digest)

**Verified parent:** PR #235 is draft/open and mergeable, branch `feat/android-au-presentation-call-composer` against main `168ce790a10cfee42cd32366acf1d532d48812e5`. Parent `2b7f1aca069195a9375e22854bc17e76cef18f80` passed **all seven** exact-head GitHub PR workflows:
- [Native Android](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50350325329), attempt 1: completed success. JVM unit tests, debug APK, lint, unsigned release bundle, ARM64 metadata, separate OPPO and website/Uptodown unsigned APK builds, paired manifest checks and Compose emulator tests succeeded. Evidence artifacts uploaded. Personal signing, personal browser-auth APK, OSV, provider contract and startup benchmark jobs/steps were skipped, not passed. No physical-device or production-ad evidence.
- [Critical SaaS Gates](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50350325429), [PWA Offline Safety](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50350325374), [Upload Retry Safety](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50350325386), [Auth Error Classification Safety](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50350325268), [Usage Admin Safety](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50350325337), [Supabase Migration Chain](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50350325372): success. These results apply only to the parent, not this follow-up. New-head links and exact SHA belong in #164.

**Scope defect addressed:** The parent selected first/last four chapter passages. This follow-up instead uses the existing committed FTS4 index and sequential digest on every passage in one unambiguous matched structural heading range. No replacement ingestion or model engine. Topic requests still use bounded retrieval and never claim complete source coverage.

- `AuPresentationScope.kt` resolves exact heading type/identifier (including numbered subsections), optionally exact title, and traverses verified index batches in source ordinal order. Rejects no match, disjoint/ambiguous ranges and incomplete or changed index scans, rather than silently choosing only the first chapter or expanding to the whole document.
- `AuPresentationSession.kt` streams the matching passage texts and local page/passage references to a temporary private staged input, bounded to 128 MiB and one batch in memory. SHA-256 of these bytes identifies the derived input. Existing `SequentialDocumentDigest` processes it with bounded sequential local calls, saving digest progress in an account/source/scope/model/request-keyed directory. The staged input is replaced before use and deleted in finally; document deletion removes the whole presentation directory. A process-death remnant is not treated as a committed input. A resumed request re-scans the committed index but reuses the matching digest checkpoint and valid presentation sections. Source/account/selected model checks run before entry and during digest processing.
- `SequentialDocumentDigest.kt` adds defaulted checkpoint root, expected model ID and external validity guard; existing Smart Notes, Podcast and document-chat callers preserve their prior defaults. No engine or storage schema replacement.
- `AuPresentationCheckpoint.kt` scopes digest directories beneath the existing exclusive per-document presentation storage. `AuPresentationCard.kt` reports matched-index-passages count and explicitly distinguishes heading recognition/condensation from original chapter completeness. The complete digest-processing indicator refers to the selected indexed range, not all original source facts.
- Tests: `AuPresentationScopeTest.kt` covers exact identifiers, nested paths, ordered middle/tail across batches, ambiguous/multi-heading and incomplete scan rejection, cancellation. `AuPresentationScopeIndexTest.kt` uses the real FTS4 index and a multi-batch chapter fixture. `AuPresentationCheckpointTest.kt` verifies scoped digest storage changes with account/source/model and is removed on document deletion. `AuPresentationCardUiTest.kt` covers accurate matched-index scope label and navigation. Existing image preview behavior unchanged.

**Verification of this follow-up:** Source review, exact-parent interface and call-site check; no local Android compile/tests (no SDK/Kotlin compiler and deliberately no redundant build infrastructure). New blob content is checked against local Git object hashes. Run existing exact-head Native Android and six safety workflows for this commit. Parent success is not new-head success. No CircleCI hosted release run, merge, signing, publication, ad configuration, database, authentication or billing change performed.

**Remaining limitations:** An indexed heading can be imperfectly recognized/truncated, and an indexed range includes overlapping passages. Full processing of that matched range is not complete original chapter extraction or factual presentation coverage. Ambiguous or unavailable structural scope fails clearly; topic retrieval is still partial. Digest condensation can omit details. Charts/formulas/timelines remain conservative text fallback pending independent original numeric provenance; model explanation and illustrative visuals still need physical-device acceptance. Historical presentation reopening via exact request remains unchanged. Account deletion beyond native document deletion/sign-out still needs qualification. Before public release, verify exact candidate, controlled CircleCI configuration/hosted evidence, existing-signer upgrade/data preservation, physical ARM64 performance and provider approval/delivery if ads are required at launch. Release remains subject to owner approval.

## Continuation update — 18 December 2026 (existing interaction and study stabilization)

**Scope and baseline:** Owner requested stabilization of existing local AU interaction, retrieval, native calls/visuals and study tools rather than new product features. Exact inspected parent `994df6d250135d5b5d56d659233ce7281e9f9762`, PR [#235](https://github.com/DATACUBEAU/Datacube_Au/pull/235), branch `feat/android-au-presentation-call-composer`, open/draft and mergeable at inspection, main `168ce790a10cfee42cd32366acf1d532d48812e5`. Baseline safety workflows passed: [Critical SaaS](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50353572484), [PWA Offline](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50353572420), [Upload Retry](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50353572407), [Auth Error](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50353572446), [Usage Admin](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50353572513), [Supabase Migration](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50353572539). [Native Android](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50353572452) failed: JVM tests, instrumentation compilation, debug/lint and both unsigned distribution builds succeeded; emulator test `AppResponsiveUiTest.documentStudyToolsAreInteractiveOnExpandedPhoneWidth` timed out at 5 s (one failure, five skipped in emulator results). This test contains two waits for the Practice button, one after entering Practice and one after system Back from Podcast; available log does not identify which. A similar timeout occurred historically. Source review did not establish a root cause; do NOT mask this with a longer deadline or assert it was fixed. The exact new head and its CI outcomes will be recorded in ledger #164.

**Existing architecture verified by source review:**
- `AuFollowUp`, `DocumentQueryInterpreter`, `AuIntelligenceRouter`, `AuConversationContext`, `AuContextBudget`: resolve current intent, prior topic, and bounded recent/relevant conversation; direct requests avoid retrieval; targeted document requests use FTS4 and/or semantic retrieval; multi-hop requests at most three planned searches and one bounded recovery. Full-document summary/visual/digest routes are distinct from targeted searches. The on-device engine receives relevant conversation and evidence in a bounded prompt; stored chat is not fine-tuning or an unlimited native context.
- `LocalPassageIndex`, `SemanticIndexWorker`, `LocalSemanticSearch`, `LocalEmbeddingRuntime`, `CrossDocumentSearch`: persistent FTS4 index uses source-ordered ~800-character passages with overlap and structural paths. Semantic worker reads committed passages, embeds with verified installed `embeddinggemma-2-270m` (`embeddinggemma-2-270m:litert-text-v2-structured` index namespace), stages and publishes complete model-versioned vectors to Room. Search embeds the question once per exact cache key, scores cosine similarity in bounded batches, combines with lexical ranking, and falls back to lexical results when vectors are unavailable. Cross-document search already reuses its prepared vector per collection document. No new master index or cloud LLM is required. A persisted document embedding and a generative digest are different artifacts.
- `LocalGenerativeEngine` uses the already verified selected artifact and LiteRT CPU model execution, creates bounded conversations, and shares exclusive native admission via `LocalComputeGate`. Model instances may be reused, or swapped to respect available RAM; do not claim fixed latency or simultaneous inference. Optional native evidence tool (`AuEvidenceTool`) is gated by selected model, effort, available memory, and the existing native-tools setting, and can return only authorized selected excerpts (bounded calls); it is not a general device/function control system. Keep that gate. Visuals are declarative supported renderer contracts, not image or video generation; plain text fallback remains.
- Anvit comparison: reviewed open-source MIT repository [LikhithV02/Anvit at a9aa7659f22c215693a953a4c22ddd09f8109721](https://github.com/LikhithV02/Anvit/tree/a9aa7659f22c215693a953a4c22ddd09f8109721), particularly `QueryRouter.kt`, `AgenticRagOrchestrator.kt`, `HybridRetriever.kt`, `ChatViewModel.kt`, `DocumentIngestionService.kt`, `RagAgentTools.kt`, `QueryDecomposer.kt`, `RelevanceEvaluator.kt`, `SelfCritiqueLoop.kt`: fast routing, hybrid retrieval/fusion, bounded history, escalation for ambiguous/complex queries and corrective retry. AU already has analogous bounded mechanisms. Anvit's additional local model planning/review calls would increase latency if used universally. No code copied or assertion made that prior AU code was directly imported from Anvit.
- Smart Notes first uses `SequentialDocumentDigest` (bounded sequential ~10,000-character input batches, 384-token map/reduce calls with fan-out 5; source/model keyed resumable checkpoints), then notes output (up to 1500 tokens) and diagram (up to 650). Ordinary questions should not wait on this expensive preparation. A first long-document digest is inherently slower than retrieving indexed evidence. Do not eagerly regenerate summaries on every question/import or infer performance without measurement.

**Changes in this milestone (all existing paths):**
- `DocumentQueryInterpreter.kt`: distinguish explicit whole-source requests from chapter/section/topic/focus requests (with useful whole-source formatting/count modifiers); preserve single-digit identifiers; preserve natural semantic query separately from lexical spelling hints. `LocalPassageIndex.kt`: retain single-digit FTS search terms. These changes do not promise exhaustive coverage for targeted chat retrieval; presentation's exact indexed-heading digest path remains unchanged.
- `AuVisualProtocol.kt`, `AuFollowUp.kt`, `AuTeachingPolicy.kt`, `AuVisualPlan.kt`, `AuPresentationIntent.kt`, `AuIntelligenceRouter.kt`: share supported call-tag parsing; latest visual choice takes precedence; picker-only follow-up inherits actual previous topic, not its stale picker. Strip mechanical tags and contextual prompt wrapper from retrieval; compare only the latest request for additional multi-hop searches. No additional native function or renderer.
- `CrossDocumentSearch.kt`, `DocumentStudyTools.kt`: use the same natural semantic text for open-file and collection-peer search so existing exact-key query-vector cache can be reused where account/artifact/runtime conditions permit; preserve separate lexical search.
- `GeneratedStudySessions.kt`: user-initiated Notes/Revision/Practice model calls and Notes digest use existing foreground admission (previously background admission could wait behind the 30-second recent-chat grace). Pin selected model across study stages with existing expected-model checks. True worker indexing retains background priority. No parallel inference, checkpoint duplication, model reload redesign, or unrequested automatic summary job.
- `StudyActivityTimeline.kt`: keep current stage/progress/stop displayed by existing caller; collapse historical activity details by default, still expandable. No app redesign, palette, composer attachment or ads/billing modifications.

**Regression checks added:** `DocumentQueryInterpreterTest.kt` (targeted/whole scope, numeric heading, natural query without control markers), `AuFollowUpTest.kt` (picker-only/continuation context), `AuCallVisualRoutingTest.kt` (latest picker, stale motion, Auto), `AuIntelligenceEngineTest.kt` (no stale comparison escalation), `AppResponsiveUiTest.kt` (collapsed/expanded activity). Reviewed exact-parent interfaces and affected call sites. No local Gradle/Android/Kotlin compile/test tooling in this workspace; these tests are authored, NOT locally passed. Existing GitHub Native Android verification will execute JVM tests before emulator checks; final candidate must pass exact-head CI. Measure cold/warm query retrieval, fresh vs resumed digest, tokens/sec, model switching/thermal delay, cancellation and native rendering on physical ARM64 phones before release claims.

**Remaining:** Diagnose recurring responsive Practice navigation timeout from exact emulator evidence if it recurs; do not suppress. Audit actual physical-device native tool usage, selected model latency, chat history and diagram quality, summary first-run time, user-visible ad/attachment popup behavior and icon polish; keep ads/provider configuration unchanged without explicit owner authorization. Unknown or ambiguous targeted scope can still need one clarification; heuristics are not model-level comprehension. No new Android features, CircleCI release execution, merges, signing, publishing, authentication, billing or production data changes.

## Continuation update — shorthand and composer highlighting

Parent PR #235 head `2abd7b90765983da9ccca57a8e5fcbb006a0fcd3`, base `168ce790a10cfee42cd32366acf1d532d48812e5`, is open/draft. Seven exact-parent workflows passed, including [Native Android](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50386153915); provider contracts, startup benchmark, personal signing and OSV were skipped. Results do not apply to this follow-up.

`AuFollowUp.kt` recognizes standalone “diagram”, “visual”, “simpler”, “simplify” and “shorter” as revisions of an existing topic; it asks for a topic if none exists and preserves current visual selection. `AuVisualProtocol.kt` exposes ranges of known call tokens, and `AuComposer.kt` uses a length-preserving Compose visual transformation with the existing theme primary color in both ordinary and expanded editors. Message text, selection offsets and native visual routing are unchanged. `AuFollowUpTest.kt` adds shorthand and known-token range checks. Exact-head Android CI is required; tests were not run locally. No new source data, model, renderer, package or signing changes.

Still outstanding: inline suggestions triggered by typing @, presentation shorthand routing, grounded numerical chart provenance in ordinary document chat, device/model testing, ad provider and delivery audit. No claim of completion or production readiness. Record new commit and exact workflow URLs in ledger #164. Do not merge, sign or publish without owner approval.


## Release workflow continuation — 19 December 2026

PR #235 exact head `fac5907a067720c38f8159cffa3641276a6b0daf`, base `168ce790a10cfee42cd32366acf1d532d48812e5`, remains open/draft with all seven exact-head GitHub Actions checks passing, including [Native Android](https://github.com/DATACUBEAU/Datacube_Au/actions/runs/50487007525). Separate candidate branch `review/android-release-candidate-20261219` reuses the existing #221 CircleCI unsigned review and evidence workflow against the presentation source. Corrected OPPO unsigned Gradle flag and added an explicit approval gate before the existing main-only signing/publication job. No native behavior or signing identity changed. AdMob demo test attempt 3 failed before rendering (provider code 0); production ads and rewarded grants remain unverified/disabled. See release handoff and ledger #164 for exact candidate SHA and pending hosted qualification. No signing, release or merge performed.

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

# DataCube AU — AO document intelligence continuation

**Date:** 14 December 2026  
**Branch:** `feat/android-ao-document-intelligence`  
**Stack:** draft PR #232 → draft PR #231 → draft PR #229  
**Scope:** document intent routing, source-grounded answers, native visual reliability, AO identity, contextual next actions, Smart Notes progress.

## Required continuity

Read before implementation:
- `AGENTS.md`
- `docs/DATACUBE_AU_BETA_RELEASE_HANDOFF_2026-12-10.md`
- `apps/android/README.md`
- `docs/android-ai-rag-generation-continuation-2026-12-14.md`
- Android retrieval and website/PWA architecture notes
- GitHub issue #164 and current PR #229/#231 state

Preserve the local-first Android pipeline. Android local RAG remains separate from the website/PWA Supabase/Qdrant pipeline. Do not change package identity, signing, authentication, billing, ads, production data or cloud inference.

## Findings

### 1. Whole-document intent was too literal

`DocumentQueryInterpreter` recognized "summarize the key ideas" but did not classify common requests such as "sum up this document", "give me the gist of this notebook", or "give me a visual presentation of this document" as whole-document tasks. Such wording could fall through to narrow lexical/semantic retrieval and provide irrelevant passages.

The interpreter now routes colloquial summary, visual-document and document-wide practice requests through the overview retrieval path, including numeric requests such as "generate 10,000 practice questions from this document". Specific topic requests such as "summarize photosynthesis" remain targeted questions rather than whole-document overviews. The grounded prompt now receives an explicit task contract: synthesize the document's main subject, sections, concepts, details and conclusions; create a source-grounded visual overview; or generate at most five practice questions in chat, returning fewer when the source cannot support five.

### 2. Whole-document requests need full-document evidence, not just overview sampling

A second issue was found after tracing the actual chat retrieval path: even when a request was correctly classified as an overview, Android chat selected up to eight representative passages from the FTS index. That is appropriate for "what is this document about?" but insufficient for an explicit request to summarize or visually present the complete document.

The query plan now distinguishes explicit full-document summary, visual/diagram and document-wide practice tasks from ordinary sampled overviews. Those tasks use the existing SequentialDocumentDigest pipeline: bounded 10,000-character source batches, ordered map/reduce, atomic resumable checkpoints keyed by source hash and selected model. Progress callbacks report real saved batch counts and current summarization/combination stages. The resulting digest is retained as a single source-evidence item through GroundedRagPlanner rather than being cut to the ordinary 1,300-character passage limit. If the extracted source is too large or unavailable for a verified full digest, the request fails clearly instead of claiming to have summarized the whole file from a small sample.

This path is intentionally more thorough and can take longer on large documents than a sampled overview. It reuses the existing local model and does not create parallel inference jobs. Device latency and thermal behavior still require benchmarking.

### 3. Empty document-wide retrieval could fall back to general knowledge

When no passages were retrieved, document chat could use the general-knowledge fallback. That is acceptable for some ordinary questions when clearly labelled, but wrong for a whole-document summary or visual request.

Document-wide tasks now return a clear extraction/readability message when no source passages are available. They do not fabricate a summary from general knowledge.

### 4. Native visual schema needed clearer MAP instructions

The native visual renderer expects structured rows. A local model may interpret placeholder descriptions like `NODE | id | label` as a literal header row, then emit invalid IDs and edges. The MAP instruction now includes concrete row-shape examples and explicitly forbids literal placeholder headers/IDs. A second mismatch was found: the prompt had told the model to put the title on a separate line after `[MAP]`, but the native parser only recognizes `[MAP] Title` on the same line. The prompt now shows the parser-compatible line layout explicitly, and tests cover both valid same-line and invalid separate-line title placement. It still requires source-supported relationships and does not invent chart values.

This is prompt hardening, not proof that every local model will always produce a valid diagram. Exact-device visual acceptance and a bounded repair path remain follow-up work.

### 5. AO identity was missing from the local system instruction

The local engine's system prompt did not tell the model who developed AO or why it exists. It could therefore respond with generic "I am a large language model" disclaimers.

The shared local generation instruction now identifies AO as DataCube AU's assistant, developed by Fabian to help students, teachers, researchers and other document-focused users understand, summarize, analyze, organize and work with documents. It also states practical limits: AO is software, must not claim access to files not supplied to the current task, and must be honest about offline/model capabilities. The model is instructed not to use generic closing invitations because the app presents contextual next actions separately.

### 6. Contextual next actions

After a completed grounded document answer, the Android document chat can show one clickable next action:
- A document overview can suggest creating a concept diagram.
- A completed visual can suggest creating practice questions.
- A regular grounded answer can suggest a visual explanation.

The action sends a concrete prompt into the same document conversation. A rejected visual offers a simpler-diagram retry rather than pretending it rendered. No action is shown for empty/un-grounded answers. This is deterministic app-side routing, not a claim that the model has independently planned or completed the next task.

### 7. Smart Notes batching and progress

Smart Notes already uses `SequentialDocumentDigest`: it reads the extracted document in bounded 10,000-character blocks, summarizes them sequentially, combines summaries with a fan-out of five, and checkpoints progress in an atomic file. It resumes from saved section state when the document hash and selected model still match. Notes and Diagram are generated sequentially to reduce peak memory/model contention.

This work changes visible progress language to report actual batches saved/resumed and active summarization/combination stages. It does not add fake percentages. The number of model calls can still be high for large documents; batch-size/token changes require measurements on representative low-/mid-range devices before changing the memory budget.

### 8. AO terminology

User-facing product copy that called the assistant "AI" has been updated to "AO" in the Android and web copy touched by this change. Internal package names, model/provider identifiers, database/API fields and technical architecture terminology remain unchanged; broad mechanical renaming would break compatibility and is not intended.

## Changes on this branch

- Expanded `DocumentQueryInterpreter` overview intent handling for colloquial summary, visual presentation, and document-wide practice generation.
- Added unit coverage for those natural-language intents.
- Prevented general-knowledge fallback when a document-wide task has no readable source passages.
- Clarified native MAP output schema with concrete examples and explicit placeholder prohibitions.
- Added a shared AO identity and capability/limitation instruction to local text generation.
- Added `DocumentNextStepPlanner` and a clickable next action in document chat.
- Improved Smart Notes batch-stage labels to report saved/resumable work.
- Updated selected user-facing AI terminology to AO.
- Corrected a stale emulator UI assertion: the current Smart Note button reads "Generate Notes and Diagram", not the obsolete "Generate Smart Note". The correction is mirrored on parent, prior child and this branch.

## Verification and current status

- Added tests for colloquial document intent, full-document context selection, digest retention through prompt construction, visual schema instruction and next-step planning.
- Parent PR #229 and prior child PR #231 previously failed only at the same stale Compose assertion in `AppResponsiveUiTest.kt:328`; JVM tests/build/lint had completed successfully. The assertion was corrected on all affected branches.
- Exact-head CI reruns after that correction and this branch's changes are required before claiming success.
- No physical-device performance, visual rendering or low-memory acceptance is claimed.
- Keep PRs draft and stacked. Do not merge/release without the required review and exact-head checks.

## Next execution

1. Verify exact-head JVM, lint, build and emulator UI results on this branch.
2. Add end-to-end tests for summary, visual request, no-readable-text behavior and clickable next-action submission.
3. Exercise native MAP/TREE/FLOW output against the parser; add at most one bounded repair attempt only if measured device cost is acceptable.
4. Benchmark Smart Notes on representative small, medium and large PDFs: total digest calls, first visible output, completion time, RAM/thermal pressure, cancellation and resume.
5. Only after those measurements, consider tuning chunk size, fan-out or output token budgets.

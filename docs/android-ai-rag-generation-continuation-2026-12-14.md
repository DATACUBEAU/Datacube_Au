# DataCube AU — Android AI/RAG and generation continuation

**Prepared:** 14 December 2026  
**Repository:** DATACUBEAU/Datacube_Au  
**Implementation branch:** fix/android-rag-generation-guardrails-v2  
**Parent work:** draft PR #229, feat/android-study-tools-workspaces, exact parent head be03cfa5cf975634a6354ecedd6e75dfb19cac57  
**Scope:** Android local document lifecycle, retrieval/embedding persistence, study generation limits, and native diagram generation. This is an engineering continuation, not release authorization.

## 1. Required continuity material read before implementation

Read and reconciled:
- AGENTS.md — mandatory agent entry point and GitHub/CircleCI/source-preservation rules.
- docs/DATACUBE_AU_BETA_RELEASE_HANDOFF_2026-12-10.md — project boundaries, release posture, known limitations and no-go gates.
- docs/android-au-native-retrieval-pipeline.md — Android local retrieval design and acceptance expectations.
- docs/architecture/datacube-au-ai-rag-pipeline.md — website/PWA backend RAG architecture.
- GitHub issue #164 and its newest comments, including the December 13 AU-13/AU-14 checkpoint for PR #229.

The canonical ledger requires exact-head evidence, narrow review branches, no fabricated CI/device claims, and no unrelated changes. Root AGENTS.md designates CircleCI as Android compile/test/unsigned-APK infrastructure; do not run a redundant local Android build unless specifically needed to diagnose a reproducible issue.

## 2. Architecture boundaries confirmed

**Android local RAG is not the website Qdrant pipeline.** Preserve these as separate systems.

| Concern | Android | Website/PWA |
|---|---|---|
| Source storage | App-private files | Supabase Storage |
| Metadata/jobs | Room | Supabase Postgres |
| Lexical retrieval | Separate SQLite FTS4 database | Bounded Postgres fallback |
| Semantic vectors | Room local_semantic_chunks | Qdrant |
| Embedding runtime | Verified on-device EmbeddingGemma 2 270M | Worker-side AllMiniLML6V2 |
| Background processing | WorkManager | Server RAG worker |
| Generation | Selected local LiteRT-LM model | VPS/provider router |

Do not move Android documents to Qdrant or add a second Android vector store. No cloud inference or private-document upload is implied by this work.

## 3. Android document lifecycle traced

1. LocalDocumentRepository.import() copies PDF/TXT/MD into app-private documents/, calculates SHA-256, and inserts document metadata plus initial durable extraction jobs in one Room transaction.
2. Imports with the same source SHA-256 and extension reuse the existing document row; the temporary duplicate copy is deleted and no duplicate jobs are inserted.
3. LocalJobScheduler.enqueueRecoverable() recovers missing extraction jobs on startup and inspects existing extracted documents. It schedules lexical indexing only when the FTS index is not current; if FTS is current and a compatible embedding model is installed, it checks/schedules semantic indexing.
4. DocumentTextExtractionWorker writes extracted text through a temporary file and publishes it by atomic move where supported. PDF extraction has durable checkpoints.
5. LexicalIndexWorker calls LocalPassageIndex.build(). It streams the full extracted text, preserves page markers, creates approximately 800-character passages with 120-character overlap, records a source SHA-256 and index version, and commits the completed FTS index transactionally. Interrupted transactions roll back rather than publish partial lexical data.
6. SemanticIndexWorker consumes the committed lexical passages in bounded batches. It writes versioned vectors into a staging namespace in Room, persists each completed batch, resumes from the staged count after interruption, then transactionally publishes the complete staging namespace.
7. Document chat retrieves full-document BM25 passages and, when enabled and ready, semantic matches. GroundedRagPlanner.fuse() combines the two ranked result sets. The selected passage text, page and source metadata—not raw vector bytes—are placed in the LLM context.
8. Document deletion is currently orchestrated by DataCubeViewModel.delete(): cancel local jobs, lexical work and semantic work; delete document/extracted data; remove the separate FTS rows; clear saved study/chat/audio references. Room's foreign-key cascade removes semantic vector rows when the parent document is deleted.

### Persistence conclusion

A successfully completed lexical index and semantic vector index persist across ordinary app restarts in app-private databases. They are not regenerated merely because the phone restarts. Reuse is guarded by source size/mtime/index version, source SHA-256 metadata, document ID, embedding model/version ID and passage count.

Important nuance:
- **Completed lexical index:** persistent and reused.
- **Interrupted lexical index:** its one SQLite build transaction rolls back, so a later attempt must rebuild that document's lexical passages from the source. This is not the normal completed-index restart path, but it is not resumable at passage checkpoints.
- **Interrupted semantic index:** committed staging batches are retained and resumed.
- **Embedding model update:** the versioned index namespace changes; semantic vectors must be rebuilt for the new compatible model.
- **App uninstall / clear-data:** app-private document/index data is removed. “Permanent” means until user deletion or Android app-data removal, not across uninstall or device replacement.

The query embedding cache is intentionally ephemeral, scoped by verified embedding-model identity and the saved local account. It is not the persistent document index. Document passage embeddings are the durable records.

## 4. Actual gaps and follow-up work

### A. Generation planning and output limits

Current Practice controls and prompt generation are bounded to 1–15 questions. The parser validates each record, checks that SOURCE refers to supplied evidence, removes duplicate prompts and caps displayed questions to the selected count. The model output is also bounded by the local generation token budget and the output parser.

However:
- The free-text student instruction is a focus hint, not a new task prompt. Before this continuation, it appeared after the task definition without a sufficiently explicit final constraint. A conflicting instruction could compete with the app-set count or output schema.
- Practice/Revision currently build a compact overview from at most ten representative passages (then the prompt budgets at most eight). This is intentionally bounded for low-memory devices, but it is not a full-document coverage proof.
- There is no separate evidence-aware feasibility estimator that predicts the number of distinct answerable questions before generation, nor a resumable multi-batch question-generation queue.
- The system should never invent questions to satisfy a requested count. A future planner should report the requested maximum, the evidence-supported result, and any reason for returning fewer; it must not promise a count the source cannot support.

**Implemented in this continuation:** student focus is explicitly marked as preference data, and a final application-enforced contract is appended after it. Practice is instructed to stay at the app-selected maximum and return fewer when supplied passages cannot support distinct questions. Digest Notes and diagram prompts also receive trailing task/source boundaries. Regression tests cover a conflicting “generate 10,000 questions” focus instruction.

### B. Diagram / native visual path

The Android chat visual path is already native and structured:
1. AuTeachingPolicy.plan() distinguishes AUTO, REQUESTED and TEXT_ONLY.
2. AuVisualPlan.select() selects a supported schema (TREE, FLOW, WORKFLOW, SKETCH, chart/plot, MAP, TIMELINE, PEOPLE, etc.).
3. LocalGenerativeEngine.generate() adds that schema to the local model's system instruction.
4. The LLM emits declarative tags/rows, not an image file or executable UI.
5. AuVisualController.complete() checks that the returned answer contains a block matching the requested schema. It has a narrow numbered-list recovery for FLOW; otherwise it retains the answer and reports that the visual could not be rendered.
6. AuResponseParser parses bounded native blocks and AuRichResponse/Compose renderers draw them. AuDiagramInspector provides an expanded diagram inspection surface.

This is **native diagram/illustration rendering, not general raster image generation**. The local text model does not create arbitrary photorealistic images. For supported educational visuals, it should output the native contract instead of refusing merely because it cannot create a bitmap. Numeric charts must use supplied or correctly derived values; missing measurements must not be fabricated.

Follow-up:
- Test explicit and implicit visual intent across chat, document chat and Smart Notes.
- Test malformed TREE/FLOW/SKETCH/MAP/chart output and ensure the app never claims a visual rendered when no valid native block exists.
- Consider a bounded repair/retry path for malformed non-FLOW visuals, only if it can preserve evidence and avoid a second large model call on low-memory phones.
- Make the UI distinction between “native diagram supported” and “arbitrary image generation unsupported” clear.

### C. Retrieval / embedding injection

Document chat's hybrid path:
- lexical search uses LocalPassageIndex.search() over the committed full-document FTS index;
- semantic search uses LocalSemanticSearch.search() only when the verified embedding model is installed, the index is complete/current, and semantic retrieval is enabled;
- vector rows are scored in pages of 64, top-K is bounded, and winning passage text is loaded only after verifying the source hash/count again;
- GroundedRagPlanner.fuse() combines keyword and vector evidence before GroundedRagPlanner.build() creates the actual LLM context.

Vectors are not pasted into the LLM prompt. The query vector finds relevant passages; the selected passage text and citations are what the language model receives.

Study generation currently differs from ordinary chat:
- Smart Notes prefers SequentialDocumentDigest over the complete extracted document when eligible, then generates Notes and Diagram as separate sequential stages.
- Practice/Revision use representative indexed overview passages, or bounded preview chunks if the FTS index is unavailable.
- They do not currently use the semantic vector retrieval path to select task-specific passages.

Follow-up:
- Decide whether Practice/Revision should use semantic + lexical topic coverage or remain a deterministic whole-document overview. If changing this, preserve bounded memory, source numbering, page citations, no-cloud behavior and deterministic fallback.
- Add instrumentation/tests for exact evidence count and source IDs passed to each generation task. Do not expose private model reasoning.

### D. Indexing and deletion hardening

The current complete-index persistence path is sound enough that no replacement database or broad rewrite is justified. A second concrete mismatch was found and corrected in this continuation: ModelSetupGuide and DataCubeViewModel previously required EmbeddingGemma before importing documents on supported Android versions, even though the documented retrieval contract says BM25 remains usable without the semantic model. The import gate is now removed from all three import entry points, and the setup guide describes the search model as optional. Chat-model setup remains separate; document import/extraction/keyword indexing no longer depends on either generation or embedding model availability.

Remaining engineering risks to verify:
- Lexical indexing is atomic but not checkpoint-resumable; interruption restarts its transaction.
- Deletion cleanup is split between DataCubeViewModel.delete() and LocalDocumentRepository.delete(). The repository's own delete method does not independently cancel WorkManager or remove the FTS database rows; current UI deletion relies on the ViewModel orchestration. Future callers could bypass cleanup.
- Cancellation/deletion races need integration coverage: delete while extraction, FTS build, semantic staging and publication are active; verify no worker republishes rows or notifications after deletion.
- Startup recovery should be tested with complete, missing, stale, failed and partially staged indexes.
- Model-version changes, source changes, low-storage failures and interrupted staging should be covered by repeatable tests.
- Physical low-/mid-range Android acceptance remains required for large PDFs, memory/thermal pressure, restart/recovery and later-chapter retrieval.

## 5. Changes made in this continuation

Branch: fix/android-rag-generation-guardrails-v2, based on PR #229's exact head be03cfa5cf975634a6354ecedd6e75dfb19cac57.

- Hardened StudyGenerationPrompt.prepare(): student free text is explicitly bracketed as focus/preference data; the final application-enforced task contract appears after it. Practice cannot increase the selected 1–15 maximum or change the four-field schema. Fewer questions are allowed when evidence does not support the requested maximum.
- Hardened notesFromDigest() so focus text cannot change the Notes task.
- Hardened diagramFromSource() by delimiting source data and repeating the final TREE-only task boundary after source content.
- Removed the EmbeddingGemma import prerequisite from single, batch and collection import paths. Updated ModelSetupGuide readiness/copy so semantic search is optional and keyword search remains available without it.
- Added regression tests for conflicting student instructions requesting 10,000 questions, Notes task override attempts, delimited diagram source, and optional semantic-model setup/import UI.
- No indexing database, Room schema, source extraction, WorkManager policy, authentication, package ID, signing, billing, ads, production data or release behavior was changed.
- Parent PR #229's Native Android run 49156120478 failed in unit tests: 307 tests completed, one failed. The failure was in one stale test that still expected both a [TREE] Concept map and a parent id inside the Notes-stage prompt, while the implementation deliberately generates Notes and Diagram as separate stages and excludes diagram syntax from Notes. Both stale assertions were corrected on the parent branch and this continuation branch; the Notes test now verifies that no diagram syntax is included. Await exact-head reruns before claiming success.
- No physical-device result is claimed in this document. The repository's Native Android workflow is the current compile/test/emulator verification path; no redundant local Android build was run.

## 6. Next execution order

1. Review the exact diff and run the Android checks through the approved CircleCI pipeline for the exact PR head; keep the PR draft until checks and review are complete.
2. Verify the new prompt tests and check that all existing study prompt tests still reflect the updated delimiters.
3. Add a deterministic evidence-aware generation plan for Practice: app-selected maximum, bounded evidence coverage, actual generated count and honest “fewer supported” state. Do not let free text change the app-selected maximum.
4. Audit the exact GeneratedPracticeParser/Compose presentation path to ensure the user sees the actual valid question count, not only the requested count.
5. Add integration tests for deletion during extraction/FTS/semantic work and startup recovery; then decide whether to centralize deletion cleanup in the repository or keep a single enforced ViewModel entry point.
6. Evaluate semantic retrieval for Practice/Revision as a separate change; compare with whole-document overview and preserve low-RAM deterministic fallback.
7. Add malformed native visual tests and consider bounded schema-specific repair only after evidence and device cost are measured.
8. Confirm first-run UX with no embedding model installed: import, extraction, FTS indexing, keyword retrieval and reading must work; semantic retrieval should become available after the model is installed and its index is built.

## 7. Safety and scope

Do not merge or release without explicit owner approval and required review/CI. Do not change the Android package ID au.datacube.app, signing identity, authentication, existing local data, production database state, live ads, billing, cloud inference or release channels as incidental work. Do not claim completed physical-device tests, live provider delivery, or exact CI passes without evidence.

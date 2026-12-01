# Remaining lightweight model acquisition review — 2026-12-01

## Qwen2.5 0.5B Instruct

The official LiteRT community repository states that it has no .litertlm file. Its .task and .tflite exports are not interchangeable with the current AU LiteRT-LM container. Warped's community mirror describes the older .task artifact as its source, but the actual file, immutable digest and conversion process could not be independently inspected. Do not enable it.

Preferred path: convert the public Apache-2.0 Qwen/Qwen2.5-0.5B-Instruct checkpoint using Google's LiteRT CLI on a development machine, not the student's phone. Record the exact checkpoint revision, converter version and dependency lock. The CLI is still a preview. A candidate conversion must pass the production Android 0.18.1 runtime; a desktop success is insufficient. The script in scripts/models/convert-qwen25-small.sh is a proposed recipe, not a completed conversion. It expects a reviewed local checkpoint snapshot and a prepared converter environment.

Review sources:
- https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct
- https://huggingface.co/warped-community/Qwen2.5-0.5B-Instruct-litert-lm
- https://github.com/google-ai-edge/LiteRT-CLI

## Gemma 3 1B IT

A third-party public redistribution candidate has a pinned Git LFS pointer with the expected SHA-256 1325ae366d31950f137c9c357b9fa89448b176d76998180c08ceaca78bba98be and size 584417280 bytes, and includes terms and notice: prathameshchougale/saley-gemma-3-1b-it-litertlm, revision b8a15be0bb0c7eba428f7e5830a40ccb1b662751. Another independently documented copy corroborates the same digest. This is provenance evidence, not a completed legal or runtime review.

Gemma 3 remains import-only in AU. Third-party hosting does not remove the original terms. An authorized operator with legal capacity must review the current Gemma Terms, applicable use restrictions, recipient license and notice distribution, and eligibility for the intended educational audience before approving any distribution route. Do not use an alternate host to bypass access or eligibility restrictions. Do not embed credentials. Preserve the pinned checksum, keep the model experimental, and perform the per-model physical-device smoke test before release.

Review source: https://gemma.ai/resources/terms/

## Release gate

Both models must pass integrity checks, native model initialization, a short general question, grounded document retrieval, cancellation, warm latency and memory-pressure tests. No automatic recommendation until real device evidence supports it. Do not publish newly converted bytes or enable the mirror merely because ordinary CI passes.

## Implementation update
The separate official Qwen2 0.5B INT8 export is registered as experimental, not mislabeled as Qwen2.5. Its publisher file is approximately 647 MB, so it is not necessarily faster or smaller than the existing 614 MB Qwen3 0.6B. The scoped conversion workflow attempts the exact Qwen2.5 0.5B checkpoint using a pinned upstream revision and converter package; uploads a temporary review artifact and provenance only, never publishes it or modifies the app registry automatically. The nightly converter remains experimental and its resolved dependencies are recorded, not fully locked in advance. Gemma remains import-only pending authorized distribution review.

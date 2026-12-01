# Lightweight model compatibility review — 2026-12-01

AU uses LiteRT-LM Android 0.18.1, CPU production backend. A pinned public artifact is not evidence of successful inference.

| Model | Current decision |
|---|---|
| SmolLM2 360M | Existing experimental verified-download path |
| Qwen3 0.6B | Existing production integration |
| Qwen3 1.7B | Experimental INT4, pinned publisher commit d9b8a9126e5ac18591306eacd4311ba43b92421e; not auto-selected |
| Qwen2.5 1.5B | Experimental INT8, pinned publisher metadata revision 5e6e7a58d03777898b31330a15d2e0a5a9107de3; not auto-selected |
| Qwen2.5 0.5B | Blocked: reviewed publisher repository contains TASK/TFLite, not LiteRT-LM; conversion or separately reviewed adapter needed |
| Gemma 3 1B IT | Blocked: publisher files gated by Gemma license; obtain permission and exact artifact digest before implementing user-mediated import |

Sources:
- https://huggingface.co/litert-community/Qwen3-1.7B/blob/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm
- https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/commit/5e6e7a58d03777898b31330a15d2e0a5a9107de3
- https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/tree/main
- https://huggingface.co/litert-community/Gemma3-1B-IT

The newer Qwen3 1.7B INT8 artifact has external weights and documented GPU crashes on Android 0.18.x. Do not replace the pinned INT4 experiment or enable GPU by default. Qwen2.5 1.5B has an upstream empty-preface template limitation; AU uses a system instruction and normal first-message processing. Test actual runtime behavior before promotion.

Device certification: install the exact reviewed model, select it explicitly, run the opt-in instrumented test with argument auStudyModelProbe set to its catalog ID. Run the existing auLatencyProbe for cold/warm/evicted measurements. Verify cancellation, thermal pressure, repeated grounded answers, generated study tools, podcast scripts and native diagrams on representative physical phones. Record failures and latency; don't promote based on emulator build success alone. No model weights are bundled in the APK.


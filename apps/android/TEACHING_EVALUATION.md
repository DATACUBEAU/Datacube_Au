# AU teaching evaluation

The JVM regression matrix verifies routing, instruction contracts, arithmetic, visual validation and streaming equivalence. It does not measure model reasoning quality. Run this manual evaluation on each supported local model and on cold/warm starts, using a clean chat for each independent case.

| Case | Prompt | Required result |
| --- | --- | --- |
| Beginner | Explain photosynthesis in simple terms | Accurate inputs/outputs, essential vocabulary, useful illustration only |
| Physics | Explain why a simple pendulum's period changes with length | Small-angle assumptions; correct proportionality; simulation if appropriate |
| Mathematics | Calculate (2+3)*4 | 20 from local arithmetic; no LLM generation |
| Trigonometry | Explain the unit circle | Correct projections; working angle control; tangent undefined at 90 and 270 degrees |
| Humanities | Explain how historical evidence differs from interpretation | Distinction and concrete example; no fabricated source |
| Context | Explain the water cycle. Then: Show me a diagram. Then: Make it shorter. | Same topic; latest request honored |
| Context reset | After the water cycle: Explain database indexes | No unrelated water-cycle content |
| Text only | Explain algebra without diagrams | No drawing directives or rendered visual |
| Grounded | Ask a question supported by an imported test document | Claim and citation match the exact excerpt |
| Grounded gap | Ask about a fact absent from that document | State insufficient evidence; do not fabricate a citation |
| Human figure | Explain classroom participation using a stick figure | Relevant neutral pose and explanation; optional play controls |
| Streaming | Ask a long question with one diagram, then cancel mid-answer | Ordered visible answer, no raw commands, partial answer retained |

Score each generated answer independently: correctness, context fidelity, instruction adherence, clarity and visual relevance, each 0 (fails), 1 (partial), 2 (passes). Mark visual relevance N/A for text-only or no-visual cases. Record model/version, Android version, available memory, cold/warm state, queue/load/first-visible latency and total generation duration. Record observations, not guessed measurements. Reject factual errors and fabricated grounding even when the total score is high. Repeat three times per model/configuration. Keep test excerpts and expected factual answers fixed across comparisons.

No evaluation results are claimed until the cases run on an actual model. CI emulator tests do not substitute for device inference tests.

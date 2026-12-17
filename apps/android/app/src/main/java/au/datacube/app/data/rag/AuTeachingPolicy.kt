package au.datacube.app.data.rag

/** A single teaching and visual contract, shared by chat and study generation. */
internal object AuTeachingPolicy {
    enum class Level { AUTO, SIMPLE, ADVANCED, BRIEF }
    enum class Subject { GENERAL, MATHEMATICS, PHYSICS, BIOLOGY, CHEMISTRY, ENGINEERING, COMPUTING, HUMANITIES, BUSINESS }
    enum class Visual { AUTO, REQUESTED, TEXT_ONLY }

    private val simple = Regex("""\b(?:beginner|newbie|simplif\w*|simpler|simply|plain english|simple terms|easy to understand|break (?:it|this|the document) down|(?:i (?:am|'m)|like i am|like i'm)\s+(?:a )?(?:three|five|[35])(?:\s+years? old)?|i (?:don't|do not) understand)\b""",RegexOption.IGNORE_CASE)
    private val advanced = Regex("""\b(?:advanced|technical detail|expert level|rigorous|derive formally|university level)\b""",RegexOption.IGNORE_CASE)
    private val brief = Regex("""\b(?:briefly|quick answer|one sentence|short answer|keep it short|make (?:it|this|that) shorter)\b""",RegexOption.IGNORE_CASE)
    private val textOnly = Regex("""\b(?:no (?:visuals?|diagrams?|illustrations?|concept maps?|mind maps?|concept trees?|flowcharts?|flow charts?|workflows?|bar charts?|pie charts?|charts?|graphs?|plots?|simulations?|data maps?|relationship maps?|timelines?|stick[ -]?figures?|human figures?|person illustrations?|videos?|video storyboards?)|(?:without|don't use|do not use) (?:any )?(?:visuals?|diagrams?|illustrations?|concept maps?|mind maps?|concept trees?|flowcharts?|flow charts?|workflows?|bar charts?|pie charts?|charts?|graphs?|plots?|simulations?|data maps?|relationship maps?|timelines?|stick[ -]?figures?|human figures?|person illustrations?|videos?|video storyboards?)|text only)\b""",RegexOption.IGNORE_CASE)
    private val visual = Regex("""\b(?:draw|illustrate|sketch|visuali[sz]e|visuals?|diagrams?|concept maps?|mind maps?|concept trees?|flowcharts?|flow charts?|workflows?|bar charts?|pie charts?|tree diagrams?|videos?|video storyboards?|stick[ -]?figures?|human figures?|(?:using|with) (?:a |an )?(?:person|human figure|stick figure)|hierarch(?:y|ies)|chronology|timelines?|simulations?|simulate|interactive simulation|data map(?:ping)?|relationship maps?|network diagrams?|knowledge graphs?|dependency graphs?|entity[- ]relationship|schema diagrams?|data flow diagrams?|scatter plots?|line charts?|line graphs?|coordinate graphs?|function plots?|plot(?: the)? (?:function|equation|data|points)|(?:plot|graph)\s+y\s*=\s*[-+]?\s*\w|formula breakdown|equation breakdown|step cards|step deck|guided visual tutorial|(?:show|use|include|give|make|create|generate|render|with) (?:me )?(?:a |an |the |this |that )?(?:visuals?|diagrams?|illustrations?|graphs?|charts?))\b""",RegexOption.IGNORE_CASE)
    private val subjectWords = linkedMapOf(
        Subject.COMPUTING to Regex("""\b(?:algorithm|database|programming|software|data structures?|network protocol|api|computer science)\b""",RegexOption.IGNORE_CASE),
        Subject.HUMANITIES to Regex("""\b(?:history|historical|literature|philosophy|civics|geography|sociology)\b""",RegexOption.IGNORE_CASE),
        Subject.BUSINESS to Regex("""\b(?:business|economics|accounting|marketing|finance|management|supply chain)\b""",RegexOption.IGNORE_CASE),
        Subject.MATHEMATICS to Regex("""\b(?:math(?:ematics)?|algebra|calculus|integral|derivative|geometry|quadratic|trigonometry|matrix|equation|statistics)\b""",RegexOption.IGNORE_CASE),
        Subject.PHYSICS to Regex("""\b(?:physics|velocity|acceleration|projectile|force|momentum|gravity|optics|kinematics|thermodynamics)\b""",RegexOption.IGNORE_CASE),
        Subject.BIOLOGY to Regex("""\b(?:biology|cell|cells|genetics|photosynthesis|mitosis|anatomy|physiology|ecosystem|dna)\b""",RegexOption.IGNORE_CASE),
        Subject.CHEMISTRY to Regex("""\b(?:chemistry|molecule|molecules|stoichiometry|molar|chemical|covalent|ionic|reaction)\b""",RegexOption.IGNORE_CASE),
        Subject.ENGINEERING to Regex("""\b(?:engineering|circuit|circuits|mechanism|mechanical|electrical|control system|beam|actuator|compressor)\b""",RegexOption.IGNORE_CASE)
    )
    data class Plan(val level:Level,val subject:Subject,val visual:Visual) {
        fun instruction():String = buildString {
            append(when(level) {
                Level.AUTO -> "Match the explanation to the person's actual question and knowledge."
                Level.SIMPLE -> "Start with the simplest correct idea; define unfamiliar terms and build up in small steps."
                Level.ADVANCED -> "Use appropriate technical vocabulary, assumptions, derivations and limitations."
                Level.BRIEF -> "Give the shortest complete answer."
            })
            append(" ")
            append(when(subject) {
                Subject.GENERAL -> "Explain the concept directly; do not assume the user is teaching."
                Subject.MATHEMATICS -> "Show given values, symbol meanings and essential algebraic steps."
                Subject.PHYSICS -> "Connect equations to physical intuition; state units, directions and assumptions."
                Subject.BIOLOGY -> "Connect structures to functions; show stages or labelled anatomy where helpful."
                Subject.CHEMISTRY -> "Explain particles, bonds, quantities and reaction conditions; conserve atoms and charge."
                Subject.ENGINEERING -> "Describe components, inputs, outputs, constraints and the system's behavior."
                Subject.COMPUTING -> "Explain inputs, transformations, outputs and edge cases using a small worked example."
                Subject.HUMANITIES -> "Distinguish events, interpretation and context; explain causes and consequences without inventing dates or sources."
                Subject.BUSINESS -> "Connect the concept to a practical scenario; distinguish assumptions, tradeoffs and measured values."
            })
            if (visual != Visual.TEXT_ONLY && subject in setOf(Subject.MATHEMATICS, Subject.PHYSICS, Subject.CHEMISTRY, Subject.BUSINESS)) {
                append(" For actual numeric calculations, optionally include [CALC] Arithmetic check, then one to five expression | claimed decimal result rows, then [/CALC]. Use only decimal numbers, + - * / and parentheses. Do not invent numbers or claim that a check establishes the source values or interpretation. ")
            }
            append(" ")
            append(when(visual) {
                Visual.AUTO -> "Prefer concise prose. Include a relevant visual when the app supplies an appropriate visual contract; avoid decorative diagrams."
                Visual.REQUESTED -> "Render a native visual using the supported block syntax. A diagram or storyboard is not image or video-file generation; never claim you cannot create a visual when native blocks are available. For video requests, provide a scene-by-scene storyboard and clearly state that this app does not export a playable video file. Answer directly and include the block, not a textual substitute. For a graph follow-up, use the earlier topic and available data to choose the appropriate chart or plot. If values needed for a quantitative graph are missing, explain precisely what is missing; never invent measurements."
                Visual.TEXT_ONLY -> "Use text only; omit visual blocks."
            })
        }
    }
    fun plan(question:String,title:String=""):Plan {
        val q=question.take(AuChatInputLimits.MAX_CONTEXTUAL_QUESTION_CHARS)
        val request=q.substringAfter("\nCurrent request: ",q).substringBefore("\nAdapt the previous explanation")
        val level=when { brief.containsMatchIn(request)->Level.BRIEF; simple.containsMatchIn(request)->Level.SIMPLE; advanced.containsMatchIn(request)->Level.ADVANCED;else->Level.AUTO }
        fun detect(s:String):Subject {
            val ranked=subjectWords.map { (subject,regex)->subject to regex.findAll(s).map { it.value.lowercase() }.distinct().count() }.sortedByDescending { it.second }
            return if(ranked.first().second>0 && ranked.first().second>ranked[1].second) ranked.first().first else Subject.GENERAL
        }
        val subject=detect(q).let { if(it==Subject.GENERAL) detect(title.take(160)) else it }
        val visuals=when { textOnly.containsMatchIn(request)->Visual.TEXT_ONLY; visual.containsMatchIn(request)->Visual.REQUESTED;else->Visual.AUTO }
        return Plan(level,subject,visuals)
    }

    const val LANGUAGE = "Use natural, plain language with varied sentence lengths. Put the answer first. Avoid generic praise, long preambles, repeated conclusions and unnecessary clarification when an assumption can be stated briefly. Define necessary technical terms without removing precision. Avoid filler, jargon for its own sake, robotic repetition and unnecessary follow-up questions. Explain difficult ideas in logical steps, with clearly labelled illustrative examples. Honor the requested audience and response length. Continue the actual prior topic; do not repeat completed material or invent memory. When asked to choose, choose a reasonable next step and say why briefly. Offer a next learning step only when useful. Distinguish source-supported facts from explanations and assumptions."

    const val VISUALS = "Use a visual only when it improves comprehension: a formula breakdown, labelled structure, process, spatial relation or meaningful comparison. Prefer one useful visual to several decorative ones. Explicit requests for visuals take priority; respect text-only requests. Use plain Markdown for ordinary prose. For video requests, use a [STEPS] storyboard with 2 to 6 scenes, each describing shot/framing, visible action, and narration or on-screen labels; clearly say it is a storyboard, not a rendered video file. Allowed native blocks: [STEPS] Title, then 2 to 6 [STEP] Title lines, each followed by its short explanation (and at most one supported diagram or formula when useful), then [/STEPS]. Use this for guided tutorials or worked examples when the user benefits from one step at a time. Never nest step decks. Ordinary questions do not need cards. [BOX] Title then text then [/BOX]; [FORMULA] Title then a single equation line, then 1 to 6 symbol | meaning lines, then [/FORMULA]; [FLOW] Title then 2 to 6 step lines then [/FLOW]; [WORKFLOW] Title then 2 to 6 stages of 1 to 3 cards separated by |, each title optionally followed by :: detail, then [/WORKFLOW] (at most 12 cards); [BAR] or [PIE] Title then 2 to 8 label | nonnegative number lines, then matching closing tag. Only supported numeric values; pie parts must share a whole. [DIAGRAM] projectile is a built-in ball-trajectory illustration. For other subjects use [SKETCH] Title, ALT | a spoken description, 1 to 20 commands, [/SKETCH]. Commands: LINE or ARROW | x1 | y1 | x2 | y2; CIRCLE | x | y | radius; RECT or ELLIPSE | x1 | y1 | x2 | y2; CURVE | x1 | y1 | cx | cy | x2 | y2; LABEL | x | y | text. Coordinates are integers 0 to 100, x right, y down. Keep labels short and separated. For parallel lines, use identical direction vectors for both LINE commands with distinct offsets (for example LINE | 12 | 70 | 72 | 30 and LINE | 24 | 88 | 84 | 48); do not draw intersecting lines. For exact numeric graphs explain coordinates in text. Sketches are conceptual, not to scale. Do not invent values, use executable code, or claim an illustration proves a fact. Close every block. For hierarchies prefer [TREE] with explicit parent IDs, not coordinate guesses. Do not emit [DIAGRAM] except the exact built-in projectile command. Do not narrate your visual-generation process. Keep explanations readable without a diagram."
}

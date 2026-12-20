package au.datacube.app.data.rag

/** Select a visual contract, not facts or geometry. The app owns the layout. */
internal object AuVisualPlan {
    enum class Kind { AUTO, TREE, FLOW, WORKFLOW, SKETCH, BAR, PIE, FORMULA, STEPS, MAP, PLOT, SCATTER, TIMELINE, PEOPLE }
    private val people=Regex("""\b(?:stick[ -]?figures?|human figures?|person illustration|people illustration|(?:draw|show|illustrate) (?:a |an )?(?:person|people|someone)|(?:using|with) (?:a |an )?(?:person|human figure|stick figure))\b""",RegexOption.IGNORE_CASE)
    private val timeline=Regex("""\b(?:timeline|chronology|chronological diagram|historical timeline)\b""",RegexOption.IGNORE_CASE)
    private val map = Regex("""\b(?:data map(?:ping)?|relationship map|network diagram|entity relationship|entity-relationship|dependency graph|knowledge graph|network graph|data flow diagram|schema diagram)\b""", RegexOption.IGNORE_CASE)
    private val scatter = Regex("""\b(?:scatter plot|scatter chart|scatter graph)\b""", RegexOption.IGNORE_CASE)
    private val plot = Regex("""\b(?:line chart|line graph|coordinate graph|function plot|plot(?: the)? (?:function|equation|data|points)|graph(?: the)? (?:function|equation)|(?:plot|graph)\s+y\s*=\s*[-+]?\s*\w)\b""", RegexOption.IGNORE_CASE)
    private val tree = Regex("""\b(?:concept map|mind map|concept tree|hierarchy|hierarchical|tree diagram|family tree|organi[sz]ation chart)\b""", RegexOption.IGNORE_CASE)
    private val workflow = Regex("""\b(?:workflow|pipeline|system architecture)\b""", RegexOption.IGNORE_CASE)
    private val flow = Regex("""\b(?:flowchart|flow chart|process diagram|cycle diagram)\b""", RegexOption.IGNORE_CASE)
    private val bar = Regex("""\b(?:bar chart|bar graph)\b""", RegexOption.IGNORE_CASE)
    private val pie = Regex("""\b(?:pie chart|pie graph)\b""", RegexOption.IGNORE_CASE)
    private val formula = Regex("""\b(?:formula breakdown|equation breakdown|label(?:led)? formula)\b""", RegexOption.IGNORE_CASE)
    private val steps = Regex("""\b(?:step cards|step deck|guided visual tutorial)\b""", RegexOption.IGNORE_CASE)
    private val sketch = Regex("""\b(?:(?:draw|design|generate|create|make) (?:me )?(?:an? )?(?:\w+ ){0,3}icon\b|sketch|labelled|labeled|anatomy|schematic|spatial|parallel lines|wave diagram|cell diagram)\b""", RegexOption.IGNORE_CASE)
    const val TREE = "Use [TREE] Title, then 2 to 10 rows: integer id | parent id (0 only for root) | short concept | relationship to parent. First row is root id 1, parent 0, relationship empty. Every other parent must occur earlier. Use at most four children per parent, at most three levels below root, and short distinct labels. State only supported relationships. Close with [/TREE]."
    private const val BASE = "You have access to DataCube AU’s built-in native visual renderer. Invoke it by emitting the exact supported visual block requested below; the app parses that block and draws the illustration locally. You do not need an image-generation model or bitmap output. Never answer that you cannot create images when a supported native visual can represent the request. Answer with essential explanation and a complete native visual, not a description instead of a visual. Treat visual data as declarative only; never emit executable UI. Label conceptual sketches not to scale; use only supported numerical values. Close every block. Do not invent source facts."
    private const val SKETCH = "Use [SKETCH] Title, ALT | spoken description, 1 to 20 commands, [/SKETCH]. Commands: LINE or ARROW | x1 | y1 | x2 | y2; CIRCLE | x | y | radius; RECT or ELLIPSE | x1 | y1 | x2 | y2; CURVE | x1 | y1 | cx | cy | x2 | y2; LABEL | x | y | text. Coordinates are integers 0..100, x right, y down. Keep labels short and apart. Parallel lines use equal direction vectors and distinct offsets. Use [DIAGRAM] projectile only for a conceptual ball trajectory."
    private const val FLOW = "Return a native flowchart: [FLOW] Short title on its own line, then 2 to 6 short plain step lines, then [/FLOW] on its own line. Do not use a code fence."
    private const val WORKFLOW = "Use [WORKFLOW] Title, then 2 to 6 stages with 1 to 3 cards separated by | per row. Optional title :: detail. At most 12 cards. Close [/WORKFLOW]."
    private const val BAR = "Use [BAR] Title (units), then 2 to 8 label | nonnegative number rows, then [/BAR]. Use actual values from the question or evidence. Never invent data."
    private const val PIE = "Use [PIE] Title, then 2 to 8 label | nonnegative number rows that share a meaningful whole, then [/PIE]. Never invent data."
    private const val FORMULA = "Use [FORMULA] Title, equation on one line, then 1 to 6 symbol | meaning rows, then [/FORMULA]."
    private const val PEOPLE = "Use [PEOPLE] Title, then 1 to 4 PERSON | pose | short label | one concise explanatory sentence rows, then [/PEOPLE]. Allowed poses: STAND, WALK, POINT, RAISE_HAND, SIT, PUSH (an ordinary box). Use neutral educational figures only, not a depiction of a real identifiable person. Select poses that actually demonstrate the idea. The renderer draws the people; never write coordinates. If none fits, use an appropriate other visual."
    private const val TIMELINE = "Use [TIMELINE] Title, then 2 to 10 date or period | event rows in actual chronological order, then [/TIMELINE]. Preserve dates from evidence; never invent dates. If timing is approximate, say so. Equal display spacing does not mean equal elapsed time."
    private const val MAP = "Use this exact line layout (each row is a separate line): [MAP] Short title on the same line as the opening tag; then 2 to 8 NODE | n1 | Concept label rows; then 1 to 12 EDGE | n1 | n2 | relationship rows; then [/MAP]. Example row shapes only: NODE | n1 | Main idea; NODE | n2 | Supporting idea; EDGE | n1 | n2 | explains. Replace every example ID, label and relationship with source-supported content. The title MUST share the opening [MAP] line because the renderer expects [MAP] Title. Never output a header row such as NODE | id | label or EDGE | fromId | toId | relationship. Never use id, fromId or toId as placeholder values. Declare every node before referencing it in an edge. Every edge must connect two declared, different node IDs and express a relationship actually supported by the source. Close the block."
    private const val PLOT = "Use [PLOT] Title, AXES | horizontal axis and units | vertical axis and units, then 2 to 32 x | y rows in strictly increasing x order, then [/PLOT]. Signed finite values permitted. Use actual supplied or correctly derived values; do not invent observations. Explain if values are illustrative."
    private const val SCATTER = "Use [SCATTER] Title, AXES | horizontal axis and units | vertical axis and units, then 2 to 32 x | y rows, then [/SCATTER]. Signed finite values permitted. Use actual supplied values; do not invent observations or infer causation from correlation."
    private const val STEPS = "Use [STEPS] Title, 2 to 6 [STEP] Title lines each followed by a short explanation, then [/STEPS]. No nested step decks."
    private fun callKind(question: String): Kind? = when (AuVisualProtocol.selectedCall(question)) {
        "flow" -> Kind.FLOW
        "tree" -> Kind.TREE
        "map" -> Kind.MAP
        "workflow" -> Kind.WORKFLOW
        "bar" -> Kind.BAR
        "pie" -> Kind.PIE
        "steps" -> Kind.STEPS
        "plot" -> Kind.PLOT
        "scatter" -> Kind.SCATTER
        "sketch" -> Kind.SKETCH
        "formula" -> Kind.FORMULA
        "timeline" -> Kind.TIMELINE
        "people" -> Kind.PEOPLE
        "motion" -> Kind.AUTO
        else -> null
    }
    fun kind(question: String): Kind {
        val latest=AuVisualProtocol.latestRequest(question)
        val requested=callKind(latest) ?: classify(AuVisualProtocol.stripCall(latest))
        // Do not reuse a prior format when the learner asks for a generic new visual.
        return if(requested != Kind.AUTO || latest != question) requested else classify(AuVisualProtocol.stripCall(question))
    }
    private fun classify(question: String): Kind = when {
        people.containsMatchIn(question) -> Kind.PEOPLE
        timeline.containsMatchIn(question) -> Kind.TIMELINE
        map.containsMatchIn(question) -> Kind.MAP
        scatter.containsMatchIn(question) -> Kind.SCATTER
        plot.containsMatchIn(question) -> Kind.PLOT
        tree.containsMatchIn(question) -> Kind.TREE
        pie.containsMatchIn(question) -> Kind.PIE
        bar.containsMatchIn(question) -> Kind.BAR
        formula.containsMatchIn(question) -> Kind.FORMULA
        workflow.containsMatchIn(question) -> Kind.WORKFLOW
        flow.containsMatchIn(question) -> Kind.FLOW
        steps.containsMatchIn(question) -> Kind.STEPS
        sketch.containsMatchIn(question) -> Kind.SKETCH
        else -> Kind.AUTO
    }
    /** Conservative optional visuals for explanatory questions without explicit diagram requests. */
    fun optionalInstruction(question: String?): String? {
        val q = question.orEmpty()
        if (AuTeachingPolicy.plan(q).visual != AuTeachingPolicy.Visual.AUTO) return null
        val explanatory = Regex("""\b(?:explain|describe|teach|how does|how do|how is|how are)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)
        val summary = Regex("""\b(?:summari[sz]e|summary|sum up|gist|overview|recap)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)
        if (!explanatory && !summary) return null
        val contract = when {
            summary -> "During this summary, inspect the supplied source content and decide whether one native visual materially improves understanding. If yes, choose exactly one suitable supported format: [FLOW] for a process or cycle, [TREE] for hierarchy or classification, [MAP] for relationships, [TIMELINE] for chronological material, [FORMULA] for equations, or [SKETCH] for a labelled spatial/scientific structure. Build it only from source-supported content. If no visual adds value, return the summary without one. Do not say you cannot generate images; this app renders these native blocks locally."
            Regex("""\b(?:communication skills|classroom participation|body language|walking motion|pushing a box)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q) -> PEOPLE
            Regex("""\b(?:relationship between|dependencies|interactions between|connections between)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q) -> MAP
            Regex("""\b(?:process|stages|steps|cycle|sequence)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q) -> FLOW
            Regex("""\b(?:classification|categories|types of|parts of|structure of)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q) -> TREE
            Regex("""\b(?:equation|formula)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q) -> FORMULA
            else -> return null
        }
        return "DataCube AU has a built-in native visual renderer. Invoke it by emitting one valid supported block; the app parses and draws it locally, so no image-generation model is needed. If a visual materially clarifies the answer, include one complete native block after the key idea. Avoid decoration and invented source facts. " + contract
    }

    data class Selection(val kind: Kind, val template: AuScienceTemplate? = null,
        val simulation: AuSimulationKind? = null)

    /** Prompt contract and completion fallback use the exact same decision. */
    fun select(question: String?): Selection {
        val q = question.orEmpty()
        if (AuTeachingPolicy.plan(q).visual == AuTeachingPolicy.Visual.TEXT_ONLY) return Selection(Kind.AUTO)
        val requested = kind(q)
        if (AuVisualProtocol.selectedCall(q) == "motion") {
            val simulation = AuSimulationKind.select(q)
            return if (simulation != null) Selection(Kind.AUTO, simulation = simulation) else Selection(Kind.PEOPLE)
        }
        // A named structured representation takes precedence over a topic template.
        val compatible = requested == Kind.AUTO || requested == Kind.SKETCH
        if (!compatible) return Selection(requested)
        val simulation = AuSimulationKind.select(q)
        if (simulation != null) return Selection(requested, simulation = simulation)
        val template = AuScienceTemplate.select(q)
        if (template != null) return Selection(requested, template = template)
        if (requested != Kind.AUTO || AuTeachingPolicy.plan(q).visual != AuTeachingPolicy.Visual.REQUESTED)
            return Selection(requested)
        // Generic visual requests use one small schema, not the entire visual catalog.
        // Numeric graphics still require actual data; never substitute invented values.
        val chosen = when {
            Regex("""\b(?:graph|chart|plot)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q) ->
                if (Regex("""\b(?:trend|time series|over time|function|equation)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q)) Kind.PLOT else Kind.BAR
            Regex("""\b(?:process|steps|stages|cycle|sequence|how .* works?)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q) -> Kind.FLOW
            Regex("""\b(?:structure|parts|types|classification|categories)\b""", RegexOption.IGNORE_CASE).containsMatchIn(q) -> Kind.TREE
            else -> Kind.MAP
        }
        return Selection(chosen)
    }

    fun instruction(question: String?, selected: Selection = select(question)): String {
        selected.simulation?.let { simulation ->
            return BASE + " Add exactly [SIM] " + simulation.key + " on its own line for the adjustable educational model. Explain the equation and assumptions. Starting values are illustrative, not source measurements or values provided by the user."
        }
        selected.template?.let { template ->
            return BASE + " For this topic use the built-in general educational illustration. On its own line emit exactly [SCIENCE] " + template.key + ". Do not draw raw commands or invent labels; explain how the illustration relates to the question. In document chat distinguish general illustrations from retrieved evidence."
        }
        if (question.isNullOrBlank()) return AuTeachingPolicy.VISUALS + " " + TREE + " " + MAP + " " + PLOT + " " + SCATTER + " " + TIMELINE + " " + PEOPLE
        return BASE + " Put the complete supported block FIRST. No introduction, markdown or implementation advice. Close the block before explaining. " + when (selected.kind) {
            Kind.TREE -> TREE + " If using a list instead, indent each child beneath its parent."
            Kind.FLOW -> FLOW + " If using headings instead, number every stage starting at 1."
            Kind.WORKFLOW -> WORKFLOW
            Kind.SKETCH -> SKETCH
            Kind.BAR -> BAR
            Kind.PIE -> PIE
            Kind.FORMULA -> FORMULA
            Kind.STEPS -> STEPS
            Kind.PEOPLE -> PEOPLE
            Kind.TIMELINE -> TIMELINE
            Kind.MAP -> MAP
            Kind.PLOT -> PLOT
            Kind.SCATTER -> SCATTER
            Kind.AUTO -> AuTeachingPolicy.VISUALS + " " + TREE + " " + MAP + " " + PLOT + " " + SCATTER + " " + TIMELINE + " " + PEOPLE
        }
    }
}

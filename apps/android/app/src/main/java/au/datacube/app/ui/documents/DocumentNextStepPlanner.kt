package au.datacube.app.ui.documents

import au.datacube.app.data.rag.AuTeachingPolicy

/** One bounded, document-aware action shown after a completed grounded answer. */
internal data class DocumentNextStep(val label: String, val prompt: String)

internal object DocumentNextStepPlanner {
    private val visualBlock = Regex(
        """(?is)\[(?:TREE|FLOW|WORKFLOW|SKETCH|BAR|PIE|FORMULA|STEPS|MAP|PLOT|SCATTER|TIMELINE|PEOPLE)]"""
    )

    fun suggest(question: String, answer: String, overview: Boolean): DocumentNextStep? {
        if (answer.isBlank()) return null
        if (answer.contains("requested visual could not be rendered", ignoreCase = true) ||
            answer.contains("This visual could not be rendered", ignoreCase = true)) {
            return DocumentNextStep(
                "Try a simpler diagram",
                "Create a simple native flowchart of the main process in this document. Use only relationships and steps explicitly supported by the retrieved passages. Keep it to 3–6 clear steps and use the exact native FLOW format."
            )
        }
        if (visualBlock.containsMatchIn(answer)) {
            return DocumentNextStep(
                "Create practice questions",
                "Create practice questions from this document based on the key ideas in the answer above. Use only supported document evidence and include concise answer explanations."
            )
        }
        if (overview) {
            return DocumentNextStep(
                "Create a concept diagram",
                "Summarize the key concepts in this document and create a concept map showing only relationships supported by the source. Use the full uploaded document digest and only source-supported facts and relationships; do not add unrelated general knowledge."
            )
        }
        if (AuTeachingPolicy.plan(question).visual == AuTeachingPolicy.Visual.REQUESTED) {
            return DocumentNextStep(
                "Create practice questions",
                "Create practice questions from this document about the topic just explained. Use only supported document evidence and include concise answer explanations."
            )
        }
        val boundedQuestion = question.trim().take(180)
        if (boundedQuestion.isBlank()) return null
        return DocumentNextStep(
            "Show a visual explanation",
            "Create a useful native visual explanation of this question using the uploaded document: $boundedQuestion. Include only source-supported facts and use a valid native visual format."
        )
    }
}

package au.datacube.app.ui.common

import kotlin.math.max

/** View coordinates in pixels. The origin is the centre of the viewport. */
internal data class DiagramCamera(val scale: Float, val x: Float = 0f, val y: Float = 0f)

internal data class DiagramBounds(val width: Int, val height: Int, val paperWidth: Int, val paperHeight: Int) {
    init { require(minOf(width, height, paperWidth, paperHeight) > 0) }
    val fit = DiagramCamera(minOf(1f, width.toFloat() / paperWidth, height.toFloat() / paperHeight))
    val maxScale = 3f

    fun move(old: DiagramCamera, factor: Float, focusX: Float, focusY: Float,
             dx: Float = 0f, dy: Float = 0f): DiagramCamera {
        if (!factor.isFinite() || factor <= 0f || !focusX.isFinite() || !focusY.isFinite() ||
            !dx.isFinite() || !dy.isFinite()) return old
        val scale = (old.scale * factor).coerceIn(fit.scale, maxScale)
        if (scale <= fit.scale) return fit
        val ratio = scale / old.scale
        fun axis(offset: Float, focus: Float, pan: Float, frame: Int, paper: Int): Float {
            val limit = max(0f, (paper * scale - frame) / 2f)
            val anchor = focus - frame / 2f
            return if (limit == 0f) 0f else (anchor + (offset - anchor) * ratio + pan).coerceIn(-limit, limit)
        }
        return DiagramCamera(scale, axis(old.x, focusX, dx, width, paperWidth),
            axis(old.y, focusY, dy, height, paperHeight))
    }
}

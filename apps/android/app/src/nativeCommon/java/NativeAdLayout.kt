package au.datacube.app.monetization

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams as Size
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import kotlin.math.roundToInt

/** Layout only. The distribution SDK registers the actual asset views and owns ad clicks. */
internal class NativeAdLayout(context: Context) : LinearLayout(context) {
    private val header = LinearLayout(context)
    val icon = ImageView(context)
    val headline = TextView(context)
    val advertiser = TextView(context)
    val body = TextView(context)
    val action = TextView(context)
    val privacy = TextView(context)
    private var media: View? = null
    private var ratio = 1.91f

    init {
        orientation = VERTICAL
        header.gravity = Gravity.CENTER_VERTICAL
        addView(header, Size.MATCH_PARENT, Size.WRAP_CONTENT)
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        header.addView(icon, LayoutParams(context.dp(48), context.dp(48)).apply {
            marginEnd = context.dp(12)
        })
        val copy = LinearLayout(context).apply { orientation = VERTICAL }
        header.addView(copy, LayoutParams(0, Size.WRAP_CONTENT, 1f))
        headline.textSize = 17f
        headline.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        copy.addView(headline, Size.MATCH_PARENT, Size.WRAP_CONTENT)
        advertiser.textSize = 13f
        copy.addView(advertiser, Size.MATCH_PARENT, Size.WRAP_CONTENT)
        body.textSize = 14f
        addView(body, spaced())
        action.gravity = Gravity.CENTER
        action.textSize = 15f
        action.minimumHeight = context.dp(48)
        action.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        action.setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
        addView(action, spaced())
        privacy.visibility = GONE
        privacy.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        privacy.textSize = 13f
        privacy.minimumHeight = context.dp(48)
        addView(privacy, LayoutParams(Size.WRAP_CONTENT, Size.WRAP_CONTENT).apply { gravity = Gravity.END })
    }

    private fun spaced() = LayoutParams(Size.MATCH_PARENT, Size.WRAP_CONTENT).apply { topMargin = context.dp(12) }

    fun populate(title: String, brand: String?, description: String?, cta: String?) {
        headline.text = title
        icon.visibility = if (icon.drawable == null) GONE else VISIBLE
        fun optional(view: TextView, value: String?) {
            view.text = value
            view.visibility = if (value.isNullOrBlank()) GONE else VISIBLE
        }
        optional(advertiser, brand)
        optional(body, description)
        optional(action, cta)
    }

    fun reserveAdChoices() {
        header.setPaddingRelative(0, 0, context.dp(48), 0)
    }

    fun attachMedia(view: View, aspect: Float) {
        media = view
        if (aspect.isFinite() && aspect > 0f) ratio = aspect
        addView(view, indexOfChild(action), spaced().apply { height = context.dp(180) })
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = View.MeasureSpec.getSize(widthMeasureSpec)
        if (width > 0) media?.layoutParams?.height =
            (width / ratio).roundToInt().coerceIn(context.dp(120), context.dp(320))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    fun applyColors(colors: ColorScheme) {
        headline.setTextColor(colors.onSurface.toArgb())
        advertiser.setTextColor(colors.onSurfaceVariant.toArgb())
        body.setTextColor(colors.onSurfaceVariant.toArgb())
        privacy.setTextColor(colors.primary.toArgb())
        action.setTextColor(colors.onPrimary.toArgb())
        action.background = GradientDrawable().apply {
            cornerRadius = context.dp(14).toFloat()
            setColor(colors.primary.toArgb())
        }
    }
}

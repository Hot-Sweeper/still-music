package app.still.kit

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.constrainHeight

/** Short labels use cap or x-height; cover initials can use their complete ink bounds. */
@Composable
fun InkText(text: String, style: TextStyle, modifier: Modifier = Modifier, actualInk: Boolean = false) {
    val face = LocalFontFamilyResolver.current.resolve(style.fontFamily, style.fontWeight ?: FontWeight.Normal,
        style.fontStyle ?: FontStyle.Normal, style.fontSynthesis ?: FontSynthesis.All).value as Typeface
    val px = with(LocalDensity.current) { style.fontSize.toPx() }
    val bounds = remember(text, face, px, style.fontFeatureSettings, actualInk) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = px; fontFeatureSettings = style.fontFeatureSettings }
        Rect().also { r ->
            paint.getTextBounds(text, 0, text.length, r)
            if (!actualInk) {
                val reference = if (text.any { it.isUpperCase() || it.isDigit() }) "H" else "x"
                val vertical = Rect(); paint.getTextBounds(reference, 0, 1, vertical)
                r.top = vertical.top; r.bottom = 0
            }
        }
    }
    Layout(modifier = modifier, content = {
        BasicText(text, maxLines = 1, softWrap = false, style = style.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)))
    }) { children, constraints ->
        val textBox = children.single().measure(Constraints())
        layout(constraints.constrainWidth(if (actualInk) bounds.width().coerceAtLeast(1) else textBox.width), constraints.constrainHeight(bounds.height().coerceAtLeast(1))) {
            textBox.place((if (actualInk) 0 else (textBox.width - bounds.width()) / 2) - bounds.left, -textBox[FirstBaseline] - bounds.top)
        }
    }
}

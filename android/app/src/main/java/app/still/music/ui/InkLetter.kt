package app.still.music.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import app.still.kit.InkText

/** A cover initial includes its accents and uses its complete drawn bounds. */
@Composable
internal fun InkLetter(text: String, style: TextStyle, modifier: Modifier = Modifier) =
    InkText(text, style, modifier, actualInk = true)

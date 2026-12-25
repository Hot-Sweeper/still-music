package app.still.music.ui

import app.still.kit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.still.music.R
import app.still.music.Toasts
import app.still.music.Track

@Composable
internal fun EditDetails(ui: Ui, t: Track, back: () -> Unit) {
    val th = LocalStill.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var title by remember(t.id) { mutableStateOf(t.title) }
    var artist by remember(t.id) { mutableStateOf(t.artist) }
    var album by remember(t.id) { mutableStateOf(t.album) }
    val saved = stringResource(R.string.details_saved)
    fun save() {
        if (ui.library.saveDetails(t.id, title, artist, album)) Toasts.show(saved)
        keyboard?.hide()
        ui.menu = null
    }
    BackHandler(enabled = ui.menu != null, onBack = back)
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText(stringResource(R.string.edit_details), style = ThemeType.label.copy(color = th.c.text, fontSize = 17.sp))
        DetailField(stringResource(R.string.title), title, { title = it })
        DetailField(stringResource(R.string.artist), artist, { artist = it }, Modifier.focusRequester(focus))
        DetailField(stringResource(R.string.album), album, { album = it }, done = ::save)
        BasicText(stringResource(R.string.edit_note), style = ThemeType.small.copy(color = th.c.accent))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ActionPill(stringResource(R.string.cancel), back)
            Spacer(Modifier.width(8.dp))
            ActionPill(stringResource(R.string.save), ::save, filled = true)
        }
    }
}

@Composable
private fun DetailField(label: String, value: String, change: (String) -> Unit, modifier: Modifier = Modifier, done: (() -> Unit)? = null) {
    val th = LocalStill.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(th.c.text.copy(alpha = 0.07f), pillShape())
        .padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, Modifier.widthIn(min = 72.dp), style = ThemeType.small.copy(color = th.c.accent))
        BasicTextField(value, change, modifier.weight(1f).semantics { contentDescription = label }.padding(vertical = 12.dp),
            singleLine = true, textStyle = ThemeType.body.copy(color = th.c.text, fontSize = 16.sp), cursorBrush = SolidColor(th.c.text),
            keyboardOptions = KeyboardOptions(imeAction = if (done == null) ImeAction.Next else ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { done?.invoke() }))
    }
}

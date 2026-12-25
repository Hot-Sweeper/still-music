package app.still.music.ui

import app.still.kit.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import app.still.music.R

/** Lives on the playlist page, outside its lazy header. A late focus loss after Back must never save. */
internal class PlaylistTitle(private val rename: (String) -> Unit) {
    var draft by mutableStateOf<TextFieldValue?>(null)
    var field: LayoutCoordinates? = null
    var page: LayoutCoordinates? = null

    fun finish(save: Boolean) {
        val value = draft ?: return
        draft = null
        if (save) rename(value.text)
    }
}

internal val LocalPlaylistTitle = compositionLocalOf<PlaylistTitle?> { null }

@Composable
internal fun PlaylistTitleScope(id: String, content: @Composable () -> Unit) {
    val lib = LocalUi.current.library
    val editor = remember(id, lib) { PlaylistTitle { lib.renamePlaylist(id, it) } }
    val editing = editor.draft != null
    if (editing) BackHandler { editor.finish(false) }
    // Observe the release after the control it landed on. Back can cancel first, and a tap
    // elsewhere still reaches its target. A cursor or selection gesture stays in the field.
    val away = if (!editing) Modifier else Modifier.onGloballyPositioned { editor.page = it }.pointerInput(editor) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val page = editor.page ?: return@awaitEachGesture
            val field = editor.field ?: return@awaitEachGesture
            if (field.isAttached && page.localBoundingBoxOf(field).contains(down.position)) return@awaitEachGesture
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
            } while (event.changes.any { it.pressed })
            editor.finish(true)
        }
    }
    CompositionLocalProvider(LocalPlaylistTitle provides editor) {
        Box(Modifier.fillMaxSize().then(away)) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CollectionTitle(title: String, style: TextStyle, maxLines: Int) {
    val editor = LocalPlaylistTitle.current
    val value = editor?.draft
    if (editor == null || value == null) {
        val tap = if (editor == null) Modifier else Modifier.clickable(null, null, onClickLabel = stringResource(R.string.rename_playlist)) {
            editor.draft = TextFieldValue(title, TextRange(0, title.length))
        }
        BasicText(title, tap.semantics { heading() }, maxLines = maxLines, overflow = TextOverflow.Ellipsis, style = style)
        return
    }

    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
    // Android can consume the first Back to dismiss the IME before BackHandler sees it.
    val ime = WindowInsets.isImeVisible
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(ime) { if (ime) opened = true else if (opened) editor.finish(false) }
    val label = stringResource(R.string.rename_playlist)
    BasicTextField(
        value, { editor.draft = it },
        Modifier.fillMaxWidth().focusRequester(focus).onGloballyPositioned { editor.field = it }
            .onFocusChanged {
                if (focused && !it.isFocused) editor.finish(true)
                focused = it.isFocused
            }
            .onPreviewKeyEvent {
                when (it.key) {
                    Key.Enter, Key.NumPadEnter, Key.Escape, Key.Back -> {
                        if (it.type == KeyEventType.KeyDown) editor.finish(it.key == Key.Enter || it.key == Key.NumPadEnter)
                        true
                    }
                    else -> false
                }
            }.semantics { contentDescription = label },
        singleLine = true, textStyle = style, cursorBrush = SolidColor(style.color),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { editor.finish(true) }),
    )
}

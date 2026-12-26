/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * ---------------------------------------------------------------------------
 * Adapted from upstream Metrolist's `LyricsEditorScreen`: same editor UX
 * (timestamp rows, error underlining, shift-by-half-second, stamp-at-play-
 * back-position, undo/redo, import/export, autosaved drafts, revert), with
 * upstream's Koin repository replaced by caller-provided suspend callbacks
 * (this app's single lyrics row), shared resources replaced by this app's
 * strings/drawables, and playback position read from the player connection.
 * ---------------------------------------------------------------------------
 */

package com.metrolist.music.ui.component.lyrics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.metrolist.music.LocalPlayerConnection
import com.metrolist.music.R
import com.metrolist.music.lyrics.LyricsEditor
import com.metrolist.music.lyrics.LyricsEditorSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Debounced draft autosave, adapted from upstream's `LyricsEditorAutosave`:
 * valid text saves as the song's own lyrics, invalid text saves only as a
 * draft (the last valid recovery copy stays untouched in the row).
 */
internal class LyricsEditorAutosave(
    private val scope: CoroutineScope,
    private val save: suspend (lyrics: String, draft: String?) -> Unit,
    private val revert: suspend () -> Unit,
    private val onChanged: () -> Unit,
) {
    private val mutex = Mutex()
    private var timer: kotlinx.coroutines.Job? = null
    private var pending: LyricsEditorSnapshot? = null
    private var reverted = false
    private val _failed = MutableStateFlow(false)
    val failed = _failed.asStateFlow()

    fun changed(snapshot: LyricsEditorSnapshot) {
        pending = snapshot
        timer?.cancel()
        timer =
            scope.launch {
                delay(500)
                flush()
            }
    }

    suspend fun flush(): Boolean =
        withContext(NonCancellable) {
            mutex.withLock {
                val snapshot = pending ?: return@withLock true
                if (reverted) return@withLock true
                try {
                    val (lyrics, draft) =
                        withContext(Dispatchers.Default) {
                            snapshot.recoveryJson to snapshot.text.takeIf { !snapshot.isValid }
                        }
                    save(lyrics, draft)
                    if (pending === snapshot) pending = null
                    _failed.value = false
                    onChanged()
                    true
                } catch (_: Exception) {
                    _failed.value = true
                    false
                }
            }
        }

    suspend fun revert(): Boolean =
        withContext(NonCancellable) {
            timer?.cancel()
            mutex.withLock {
                try {
                    revert()
                    pending = null
                    reverted = true
                    _failed.value = false
                    onChanged()
                    true
                } catch (_: Exception) {
                    _failed.value = true
                    false
                }
            }
        }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LyricsEditorScreen(
    songId: String,
    songTitle: String,
    rawLyrics: String,
    loadDraft: suspend () -> String?,
    saveCustomLyrics: suspend (lyrics: String, draft: String?) -> Unit,
    revertCustomLyrics: suspend () -> Unit,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val playerConnection = LocalPlayerConnection.current
    val scope = remember(songId) { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
    val latestChanged by rememberUpdatedState(onChanged)
    val editor = remember(songId) { runCatching { LyricsEditor(rawLyrics) }.getOrElse { LyricsEditor("").apply { edit(rawLyrics, 0) } } }
    val autosave =
        remember(songId) {
            LyricsEditorAutosave(
                scope = scope,
                save = saveCustomLyrics,
                revert = revertCustomLyrics,
            ) { latestChanged() }
        }
    var revision by remember(songId) { mutableIntStateOf(0) }
    var ready by remember(songId) { mutableStateOf(false) }
    var busy by remember(songId) { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var reverting by remember { mutableStateOf(false) }
    val importText = remember { TextFieldState() }
    var rejectedImportText by remember { mutableStateOf<String?>(null) }
    val importError = rejectedImportText != null
    val textState = remember(songId) { LyricsEditorTextState(editor) }
    val textFieldState = textState.field
    val failed by autosave.failed.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(importText) {
        snapshotFlow { importText.text.toString() }.collect {
            if (importText.text.toString() != rejectedImportText) rejectedImportText = null
        }
    }

    fun syncInput() {
        val before = editor.current
        textState.syncInput()
        if (before != editor.current) revision++
        if (before.text != editor.current.text || before.document != editor.current.document) autosave.changed(editor.current)
    }

    LaunchedEffect(songId) {
        loadDraft()?.let { editor.edit(it, 0) }
        textState.resetInput()
        revision++
        ready = true
    }
    DisposableEffect(songId, lifecycle) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) {
                    syncInput()
                    scope.launch { autosave.flush() }
                }
            }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            syncInput()
            scope.launch {
                autosave.flush()
                scope.cancel()
            }
        }
    }

    fun update(action: () -> Unit) {
        syncInput()
        val before = editor.current
        action()
        textState.resetInput()
        revision++
        if (before.text != editor.current.text || before.document != editor.current.document) autosave.changed(editor.current)
    }

    fun close() {
        if (busy) return
        syncInput()
        busy = true
        scope.launch {
            if (autosave.flush()) onDismiss()
            busy = false
        }
    }

    // Reading revision makes model changes observable without putting Compose state in the parser.
    val current = remember(editor, revision) { editor.current }
    if (ready) {
        LaunchedEffect(textFieldState) {
            snapshotFlow { textFieldState.text.toString() to textFieldState.selection }.collect { syncInput() }
        }
    }
    val errors = current.errors
    val errorColor = MaterialTheme.colorScheme.error
    val invalidMessage = errors.firstOrNull()?.let { stringResource(R.string.lyrics_editor_invalid_timestamp, it + 1) }
    val outputTransformation =
        remember(errors, errorColor) {
            OutputTransformation {
                val text = asCharSequence().toString()
                var offset = 0
                text.split('\n').forEachIndexed { index, row ->
                    if (index in errors) {
                        addStyle(
                            SpanStyle(color = errorColor, textDecoration = TextDecoration.Underline),
                            offset,
                            offset + row.length,
                        )
                    }
                    offset += row.length + 1
                }
            }
        }
    Dialog(
        onDismissRequest = ::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Scaffold(
            modifier =
                Modifier.fillMaxSize().imePadding().onPreviewKeyEvent { event ->
                    if (!ready || busy || event.type != KeyEventType.KeyDown || event.key != Key.Z ||
                        !(event.isCtrlPressed || event.isMetaPressed)
                    ) {
                        false
                    } else {
                        update { if (event.isShiftPressed) editor.redo() else editor.undo() }
                        true
                    }
                },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            stringResource(R.string.lyrics_editor_title, songTitle),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = ::close,
                            enabled = !busy,
                        ) { Icon(painterResource(R.drawable.arrow_back), stringResource(R.string.back)) }
                    },
                )
            },
            bottomBar = {
                BottomAppBar {
                    TextButton(onClick = {
                        update { editor.shift(-500) }
                    }, enabled = ready && !busy && current.isValid) { Text(stringResource(R.string.lyrics_editor_earlier)) }
                    TextButton(onClick = {
                        update { editor.shift(500) }
                    }, enabled = ready && !busy && current.isValid) { Text(stringResource(R.string.lyrics_editor_later)) }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = {
                        update {
                            editor.deleteLines()
                        }
                    }, enabled = ready && !busy) {
                        Icon(
                            painterResource(R.drawable.delete),
                            stringResource(R.string.lyrics_editor_delete_line),
                        )
                    }
                    IconButton(onClick = {
                        update {
                            editor.undo()
                        }
                    }, enabled = ready && !busy && editor.canUndo) {
                        Icon(
                            painterResource(R.drawable.replay),
                            stringResource(R.string.lyrics_editor_undo),
                        )
                    }
                    IconButton(onClick = { update { editor.redo() } }, enabled = ready && !busy && editor.canRedo) {
                        Icon(
                            painterResource(R.drawable.replay),
                            stringResource(R.string.lyrics_editor_redo),
                            Modifier.graphicsLayer {
                                scaleX =
                                    -1f
                            },
                        )
                    }
                    Box {
                        IconButton(onClick = {
                            more = true
                        }, enabled = ready && !busy) {
                            Icon(
                                painterResource(R.drawable.more_vert),
                                stringResource(R.string.lyrics_editor_more),
                            )
                        }
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            DropdownMenuItem(text = {
                                Text(
                                    stringResource(R.string.lyrics_editor_shift_all_earlier),
                                )
                            }, enabled = current.isValid, onClick = {
                                more =
                                    false
                                ; update { editor.shift(-500, all = true) }
                            })
                            DropdownMenuItem(text = {
                                Text(
                                    stringResource(R.string.lyrics_editor_shift_all_later),
                                )
                            }, enabled = current.isValid, onClick = {
                                more =
                                    false
                                ; update { editor.shift(500, all = true) }
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.lyrics_editor_sync)) }, onClick = {
                                more = false
                                update { editor.timestamp(playerConnection?.player?.currentPosition?.toLong() ?: 0L) }
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.lyrics_editor_revert)) }, onClick = {
                                more = false
                                reverting =
                                    true
                            })
                            DropdownMenuItem(text = {
                                Text(
                                    stringResource(R.string.lyrics_editor_export),
                                )
                            }, enabled = current.isValid, onClick = {
                                more =
                                    false
                                ; syncInput()
                                exporting = true
                            })
                            DropdownMenuItem(text = {
                                Text(
                                    stringResource(R.string.lyrics_editor_import),
                                )
                            }, onClick = {
                                more = false
                                importing =
                                    true
                            })
                        }
                    }
                }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (!ready) {
                    CircularProgressIndicator()
                } else {
                    if (failed) {
                        Text(
                            stringResource(R.string.lyrics_editor_save_error),
                            color = errorColor,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        TextButton(onClick = {
                            syncInput()
                            scope.launch { autosave.flush() }
                        }) { Text(stringResource(R.string.lyrics_editor_retry)) }
                    }
                    if (current.exceedsLimits) {
                        Text(
                            stringResource(R.string.lyrics_editor_limit_error),
                            color = errorColor,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    if (invalidMessage != null) Text(invalidMessage, color = errorColor, modifier = Modifier.padding(horizontal = 16.dp))
                    BasicTextField(
                        state = textFieldState,
                        enabled = !busy,
                        textStyle =
                            MaterialTheme.typography.bodyLarge.copy(
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        outputTransformation = outputTransformation,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
                    )
                }
            }
        }
    }
    if (importing) {
        AlertDialog(
            onDismissRequest = { importing = false },
            title = { Text(stringResource(R.string.lyrics_editor_import)) },
            text = {
                Column {
                    OutlinedTextField(state = importText, modifier = Modifier.fillMaxWidth(), isError = importError)
                    if (importError) Text(stringResource(R.string.lyrics_editor_import_error), color = errorColor)
                }
            },
            confirmButton = {
                TextButton(enabled = importText.text.isNotBlank(), onClick = {
                    syncInput()
                    val before = editor.current
                    val submitted = importText.text.toString()
                    if (editor.import(submitted)) {
                        rejectedImportText = null
                        textState.resetInput()
                        revision++
                        if (before.text != editor.current.text ||
                            before.document != editor.current.document
                        ) {
                            autosave.changed(editor.current)
                        }
                        importing = false
                    } else {
                        rejectedImportText = submitted
                    }
                }) { Text(stringResource(R.string.lyrics_editor_import)) }
            },
            dismissButton = { TextButton(onClick = { importing = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (exporting) {
        val exportText = remember(current.json) { TextFieldState(current.json) }
        AlertDialog(
            onDismissRequest = { exporting = false },
            title = { Text(stringResource(R.string.lyrics_editor_export)) },
            text = { OutlinedTextField(state = exportText, readOnly = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(onClick = {
                    val clipboard =
                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("lyrics", current.json))
                    exporting = false
                }) { Text(stringResource(R.string.copy)) }
            },
            dismissButton = { TextButton(onClick = { exporting = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (reverting) {
        AlertDialog(
            onDismissRequest = { reverting = false },
            title = { Text(stringResource(R.string.lyrics_editor_revert)) },
            text = { Text(stringResource(R.string.lyrics_editor_revert_message)) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        if (autosave.revert()) {
                            reverting = false
                            onDismiss()
                        }
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { reverting = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

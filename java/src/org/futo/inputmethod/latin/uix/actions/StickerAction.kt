package org.futo.inputmethod.latin.uix.actions

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.Action
import org.futo.inputmethod.latin.uix.ActionWindow
import org.futo.inputmethod.latin.uix.DialogRequestItem
import org.futo.inputmethod.latin.uix.KeyboardManagerForAction
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import org.futo.inputmethod.latin.uix.stickers.LocalStickers
import org.futo.inputmethod.latin.uix.stickers.StickerImportActivity
import org.futo.inputmethod.latin.uix.stickers.StickerLimits
import org.futo.inputmethod.latin.uix.stickers.StickerRecord
import java.util.concurrent.atomic.AtomicBoolean

/** Append-only action registry entry; ST24 browses/previews, ST29 later owns URI delivery. */
val StickerAction = Action(
    icon = R.drawable.image,
    name = R.string.futox_sticker_title,
    canShowKeyboard = false,
    simplePressImpl = null,
    windowImpl = { manager, _ ->
        object : ActionWindow() {
            @Composable override fun windowName() = stringResource(R.string.futox_sticker_title)
            @Composable override fun WindowContents(keyboardShown: Boolean) { StickerPanel(manager) }
        }
    }
)

@Composable
private fun StickerPanel(manager: KeyboardManagerForAction) {
    val context = manager.getContext()
    val scope = rememberCoroutineScope()
    var records by remember { mutableStateOf<List<StickerRecord>>(emptyList()) }
    var selected by remember { mutableStateOf<StickerRecord?>(null) }
    val sessionOpen = remember { AtomicBoolean(true) }
    var revoked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val allowed = !revoked && !manager.isDeviceLocked() && LocalCollections.unlocked(context)

    DisposableEffect(context) {
        val observer = try {
            SequenceLockObserver(context) {
                sessionOpen.set(false); revoked = true; records = emptyList(); selected = null
                manager.closeActionWindow()
            }
        } catch (_: RuntimeException) { sessionOpen.set(false); revoked = true; null }
        onDispose { sessionOpen.set(false); observer?.close() }
    }
    LaunchedEffect(allowed, revision) {
        if (!allowed) { records = emptyList(); selected = null; return@LaunchedEffect }
        busy = true
        try {
            val loaded = withContext(Dispatchers.IO) { LocalStickers.get(context).list() }
            if (!revoked && LocalCollections.unlocked(context)) { records = loaded; error = false }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { records = emptyList(); selected = null; error = true }
        finally { busy = false }
    }
    if (!allowed) {
        Text(stringResource(R.string.action_clipboard_manager_error_device_locked_title), Modifier.padding(8.dp))
        return
    }
    Column(Modifier.fillMaxWidth()) {
        Row {
            TextButton(enabled = !busy, onClick = {
                try { StickerImportActivity.launch(context); manager.closeActionWindow() }
                catch (_: RuntimeException) { error = true }
            }) { Text(stringResource(R.string.resource_importer_import_button)) }
            TextButton(enabled = !busy, onClick = { revision++; selected = null }) { Text(stringResource(R.string.futox_seq_all)) }
        }
        if (error) Text(stringResource(R.string.settings_unknown_error_title), color = MaterialTheme.colorScheme.error)
        if (busy) CircularProgressIndicator(Modifier.size(24.dp))
        val record = selected
        if (record != null) {
            StickerPreview(manager, record, StickerLimits.PREVIEW_EDGE, Modifier.fillMaxWidth().weight(1f))
            Text(stickerDescription(record), Modifier.padding(horizontal = 8.dp))
            TextButton(enabled = !busy, onClick = {
                manager.requestDialog(context.getString(R.string.action_clipboard_manager_remove_item_confirm_dialog_image),
                    listOf(
                        DialogRequestItem(context.getString(android.R.string.cancel)) {},
                        DialogRequestItem(context.getString(R.string.user_dict_settings_context_menu_delete_title)) {
                            if (sessionOpen.get() && !busy && LocalCollections.unlocked(context)) {
                                busy = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { LocalStickers.get(context).delete(record, sessionOpen::get) }
                                        selected = null; revision++
                                    } catch (cancelled: CancellationException) { throw cancelled }
                                    catch (_: Exception) { selected = null; revision++; error = true }
                                    finally { busy = false }
                                }
                            }
                        }
                    ), {})
            }) { Text(stringResource(R.string.user_dict_settings_context_menu_delete_title)) }
        } else {
            if (!busy && records.isEmpty()) Text(stringResource(R.string.action_emoji_search_no_results_found), Modifier.padding(8.dp))
            LazyVerticalGrid(columns = GridCells.Adaptive(76.dp), modifier = Modifier.fillMaxWidth().weight(1f)) {
                items(records, key = { it.id }) { item ->
                    Surface(onClick = { if (!busy && !revoked && LocalCollections.unlocked(context)) selected = item }, modifier = Modifier.padding(3.dp)) {
                        StickerPreview(manager, item, StickerLimits.THUMBNAIL_EDGE, Modifier.fillMaxWidth().heightIn(min = 76.dp, max = 96.dp))
                    }
                }
            }
        }
    }
}

private fun stickerDescription(record: StickerRecord) = "${record.media.format.name} · ${record.media.width} × ${record.media.height}" +
    if (record.media.animated) " · ${record.media.frames}" else ""

@Composable
private fun StickerPreview(manager: KeyboardManagerForAction, record: StickerRecord, edge: Int, modifier: Modifier = Modifier) {
    val context = manager.getContext()
    var bitmap by remember(record, edge) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(record, edge) { mutableStateOf(false) }
    LaunchedEffect(context, record, edge) {
        try {
            val loaded = withContext(Dispatchers.IO) { LocalStickers.preview(context, record, edge) }
            if (LocalCollections.unlocked(context)) bitmap = loaded else loaded.recycle()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) Image(image.asImageBitmap(), contentDescription = "${stringResource(R.string.futox_sticker_title)}: ${stickerDescription(record)}", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else if (failed) Text(stringResource(R.string.settings_unknown_error_title))
        else CircularProgressIndicator(Modifier.size(20.dp))
    }
}

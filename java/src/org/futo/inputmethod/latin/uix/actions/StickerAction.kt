package org.futo.inputmethod.latin.uix.actions

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Build
import android.net.Uri
import android.text.InputFilter
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import org.futo.inputmethod.latin.uix.ActionTextEditor
import org.futo.inputmethod.latin.uix.stickers.StickerCatalog
import org.futo.inputmethod.latin.uix.stickers.StickerFilter
import org.futo.inputmethod.latin.uix.stickers.StickerSort
import org.futo.inputmethod.latin.uix.stickers.StickerLibrary
import org.futo.inputmethod.latin.uix.stickers.StickerTarget
import org.futo.inputmethod.latin.uix.stickers.StickerDeliveryResult
import org.futo.inputmethod.latin.uix.stickers.StickerDeliveryPolicy
import org.futo.inputmethod.latin.uix.stickers.StickerAnimationPlan
import org.futo.inputmethod.latin.uix.stickers.StickerAnimationView
import org.futo.inputmethod.latin.uix.stickers.StickerShareProvider
import org.futo.inputmethod.latin.uix.stickers.StickerManagerActivity
import org.futo.inputmethod.latin.uix.stickers.label
import java.util.concurrent.atomic.AtomicReference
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

/** Stable registry entry; explicit original-media or separately selected native-sticker delivery. */
val StickerAction = Action(
    icon = R.drawable.image,
    name = R.string.futox_sticker_title,
    canShowKeyboard = false,
    simplePressImpl = null,
    windowImpl = { manager, _ ->
        object : ActionWindow() {
            private val target = manager.captureStickerTarget()
            @Composable override fun windowName() = stringResource(R.string.futox_sticker_title)
            @Composable override fun WindowContents(keyboardShown: Boolean) { StickerPanel(manager, target) }
        }
    }
)

@Composable
private fun StickerPanel(manager: KeyboardManagerForAction, target: StickerTarget?) {
    val context = manager.getContext()
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<StickerCatalog?>(null) }
    var selected by remember { mutableStateOf<StickerRecord?>(null) }
    var filter by remember { mutableStateOf(StickerFilter.ALL) }
    var collection by remember { mutableStateOf<String?>(null) }
    var sort by remember { mutableStateOf(StickerSort.DEFAULT) }
    val search = remember { mutableStateOf("") }
    var editingSearch by remember { mutableStateOf(false) }
    val sessionOpen = remember { AtomicBoolean(true) }
    var revoked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val allowed = !revoked && !manager.isDeviceLocked() && LocalCollections.unlocked(context)

    DisposableEffect(context) {
        val observer = try {
            SequenceLockObserver(context) {
                sessionOpen.set(false); revoked = true; catalog = null; selected = null
                manager.closeActionWindow()
            }
        } catch (_: RuntimeException) { sessionOpen.set(false); revoked = true; null }
        onDispose { sessionOpen.set(false); observer?.close() }
    }
    LaunchedEffect(allowed, revision) {
        if (!allowed) { catalog = null; selected = null; return@LaunchedEffect }
        busy = true
        try {
            val loaded = withContext(Dispatchers.IO) { StickerLibrary.catalog(context) }
            if (sessionOpen.get() && LocalCollections.unlocked(context)) {
                catalog = loaded; selected = selected?.takeIf { it in loaded.records }; error = false
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { catalog = null; selected = null; error = true }
        finally { busy = false }
    }
    fun manage(record: StickerRecord? = null) {
        try { StickerManagerActivity.launch(context, record, collection); manager.closeActionWindow() }
        catch (_: Exception) { error = true }
    }
    fun send(record: StickerRecord, native: Boolean = false) {
        if (target == null || busy || editingSearch || !sessionOpen.get() || !manager.isStickerTargetCurrent(target)) return
        if (native) {
            if (!target.acceptsNative(record) || manager.captureStickerTarget()?.let(target::matchesNative) != true) return
        } else if (!target.accepts(record.media.format.mime, record.media.animated)) return
        busy = true
        scope.launch {
            val capability = AtomicReference<Uri?>(null)
            var accepted = false
            try {
                val uri = withContext(Dispatchers.IO) {
                    StickerShareProvider.prepare(context, record, target.capability, sessionOpen::get, native).also(capability::set)
                }
                if (!sessionOpen.get() || !manager.isStickerTargetCurrent(target)) { error = true; return@launch }
                val result = if (native) manager.deliverNativeSticker(target, uri, record.media.animated)
                    else manager.deliverSticker(target, uri, record.media.animated)
                accepted = result == StickerDeliveryResult.ACCEPTED_BY_EDITOR
                if (accepted && !native && target.recordRecent && manager.captureStickerTarget()?.let { target.matches(it) && it.recordRecent } == true) {
                    // History is optional; failure after editor acceptance must not trigger another send.
                    try {
                        withContext(Dispatchers.IO) { StickerLibrary.edit(context, record, sessionOpen::get) { it.recordStickerUse(record.id) } }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* Accepted content remains accepted. */ }
                }
                if (sessionOpen.get()) {
                    val message = if (accepted) R.string.futox_sticker_editor_accepted else R.string.futox_sticker_editor_unconfirmed
                    // Native acceptance is processing only; the companion owns queue/refusal feedback.
                    val feedback = if (native) "Instagram · ${context.getString(R.string.futox_sticker_title)}: ${context.getString(message)}"
                        else context.getString(message)
                    Toast.makeText(context, feedback, Toast.LENGTH_LONG).show()
                    manager.closeActionWindow()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = true }
            finally { if (!accepted) capability.get()?.let { StickerShareProvider.revoke(context, it) }; busy = false }
        }
    }
    if (!allowed) {
        Text(stringResource(R.string.action_clipboard_manager_error_device_locked_title), Modifier.padding(8.dp))
        return
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(enabled = !busy && !editingSearch, onClick = {
                try { StickerImportActivity.launch(context, collection); manager.closeActionWindow() }
                catch (_: RuntimeException) { error = true }
            }) { Text(stringResource(R.string.resource_importer_import_button)) }
            TextButton(enabled = !busy && !editingSearch, onClick = { manage(selected) }) { Text(stringResource(R.string.futox_seq_manage)) }
            TextButton(enabled = !busy, onClick = { editingSearch = !editingSearch; selected = null }) { Text(stringResource(R.string.settings_search_menu_title)) }
            TextButton(enabled = !busy, onClick = { sort = StickerSort.entries[(sort.ordinal + 1) % StickerSort.entries.size] }) { Text(stringResource(sort.label())) }
        }
        if (editingSearch) ActionTextEditor(text = search, modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp, max = 48.dp),
            inputFilters = arrayOf(InputFilter.LengthFilter(120)), privateText = true, onEnter = { editingSearch = false })
        val data = catalog
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { filter = StickerFilter.ALL; collection = null; selected = null }) { Text((if (filter == StickerFilter.ALL) "✓ " else "") + stringResource(R.string.futox_seq_all)) }
            TextButton(onClick = { filter = StickerFilter.FAVORITES; collection = null; selected = null }) { Text((if (filter == StickerFilter.FAVORITES) "✓ " else "") + stringResource(R.string.futox_seq_favorites)) }
            TextButton(onClick = { filter = StickerFilter.RECENT; collection = null; selected = null }) { Text((if (filter == StickerFilter.RECENT) "✓ " else "") + stringResource(R.string.action_emoji_category_most_recently_used)) }
            data?.library?.collections.orEmpty().forEach { group ->
                TextButton(onClick = { filter = StickerFilter.COLLECTION; collection = group.id; selected = null }) {
                    Text((if (collection == group.id) "✓ " else "") + group.name, maxLines = 1)
                }
            }
        }
        if (error) Text(stringResource(R.string.settings_unknown_error_title), color = MaterialTheme.colorScheme.error)
        if (busy) CircularProgressIndicator(Modifier.size(24.dp))
        val record = selected
        if (record != null) {
            StickerPreview(manager, record, StickerLimits.PREVIEW_EDGE, Modifier.fillMaxWidth().weight(1f), animationControls = true)
            Text(data?.details(record.id)?.label.orEmpty().ifBlank { stickerDescription(record) }, Modifier.padding(horizontal = 8.dp))
            val supported = !editingSearch && target != null && manager.isStickerTargetCurrent(target) && target.accepts(record.media.format.mime, record.media.animated)
            if (!supported) {
                val compatibility = target?.takeIf { !editingSearch && manager.isStickerTargetCurrent(it) }
                    ?.compatibility(record.media.format.mime, record.media.animated)
                val message = when (compatibility) {
                    StickerDeliveryPolicy.Compatibility.PROFILE_UNSUPPORTED,
                    StickerDeliveryPolicy.Compatibility.EXACT_MIME_REQUIRED ->
                        stringResource(R.string.action_clipboard_manager_error_app_image_insertion_unsupported) + " · " + record.media.format.mime
                    StickerDeliveryPolicy.Compatibility.API_UNSUPPORTED,
                    StickerDeliveryPolicy.Compatibility.FORMAT_UNSUPPORTED,
                    StickerDeliveryPolicy.Compatibility.MIME_UNSUPPORTED ->
                        if (!record.media.animated && record.media.format.mime != "image/gif")
                            stringResource(R.string.futox_sticker_unsupported)
                        else stringResource(R.string.action_clipboard_manager_error_app_image_insertion_unsupported)
                    else -> stringResource(R.string.action_clipboard_manager_error_app_image_insertion_unsupported)
                }
                Text(message, Modifier.padding(horizontal = 8.dp))
            }
            val instagram = target?.packageName == StickerDeliveryPolicy.INSTAGRAM_PACKAGE
            val nativeSupported = instagram && !editingSearch && target != null && target.acceptsNative(record) &&
                manager.captureStickerTarget()?.let(target::matchesNative) == true
            if (instagram && !nativeSupported) {
                Text("Instagram · ${stringResource(R.string.futox_sticker_title)} · ${stringResource(R.string.language_settings_resource_unsupported_indicator)}",
                    Modifier.padding(horizontal = 8.dp))
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (instagram) TextButton(enabled = nativeSupported && !busy, onClick = { send(record, native = true) }) {
                    Text("${stringResource(R.string.label_send_key)} · Instagram · ${stringResource(R.string.futox_sticker_title)}")
                }
                TextButton(enabled = supported && !busy, onClick = { send(record) }) {
                    Text(stringResource(R.string.futox_sticker_send) + if (record.media.animated || record.media.format.mime == "image/gif")
                        " · ${record.media.format.name}" else "")
                }
                TextButton(enabled = !busy && !editingSearch, onClick = { manage(record) }) { Text(stringResource(R.string.futox_seq_manage)) }
                TextButton(enabled = !busy, onClick = { selected = null }) { Text(stringResource(R.string.futox_seq_all)) }
                TextButton(enabled = !busy && !editingSearch, onClick = {
                    manager.requestDialog(context.getString(R.string.action_clipboard_manager_remove_item_confirm_dialog_image),
                        listOf(DialogRequestItem(context.getString(android.R.string.cancel)) {},
                            DialogRequestItem(context.getString(R.string.user_dict_settings_context_menu_delete_title)) {
                                if (sessionOpen.get() && !busy && LocalCollections.unlocked(context)) {
                                    busy = true
                                    scope.launch {
                                        try { withContext(Dispatchers.IO) { StickerLibrary.delete(context, record, sessionOpen::get) }; selected = null; revision++ }
                                        catch (cancelled: CancellationException) { throw cancelled }
                                        catch (_: Exception) { selected = null; revision++; error = true }
                                        finally { busy = false }
                                    }
                                }
                            }), {})
                }) { Text(stringResource(R.string.user_dict_settings_context_menu_delete_title)) }
            }
        } else {
            val term = search.value
            val records = remember(data, filter, collection, term, sort) { data?.query(filter, collection, term, sort).orEmpty() }
            if (!busy && records.isEmpty()) Text(stringResource(R.string.action_emoji_search_no_results_found), Modifier.padding(8.dp))
            LazyVerticalGrid(columns = GridCells.Adaptive(76.dp), modifier = Modifier.fillMaxWidth().weight(1f)) {
                items(records, key = { it.id }) { item ->
                    Surface(onClick = { if (!busy && !revoked && LocalCollections.unlocked(context)) selected = item }, modifier = Modifier.padding(3.dp)) {
                        Column {
                            StickerPreview(manager, item, StickerLimits.THUMBNAIL_EDGE, Modifier.fillMaxWidth().heightIn(min = 76.dp, max = 96.dp))
                            val detail = data?.details(item.id)
                            Text((if (detail?.favorite == true) "★ " else "") + detail?.label.orEmpty().ifBlank { stickerDescription(item) },
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun stickerDescription(record: StickerRecord) = "${record.media.format.name} · ${record.media.width} × ${record.media.height}" +
    if (record.media.animated) " · ${record.media.frames}" else ""

@Composable
private fun StickerPreview(manager: KeyboardManagerForAction, record: StickerRecord, edge: Int, modifier: Modifier = Modifier,
                           animationControls: Boolean = false) {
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
    var playing by remember(record, edge) { mutableStateOf(false) }
    var animation by remember(record, edge) { mutableStateOf<Drawable?>(null) }
    var animationFailed by remember(record, edge) { mutableStateOf(false) }
    val canPlay = animationControls && StickerAnimationPlan.available(Build.VERSION.SDK_INT, record.media)
    val description = "${stringResource(R.string.futox_sticker_title)}: ${stickerDescription(record)}"
    LaunchedEffect(record, edge, playing) {
        if (!playing) { animation = null; return@LaunchedEffect }
        try {
            val loaded = withContext(Dispatchers.IO) { LocalStickers.animatedPreview(context, record, edge) }
            if (!LocalCollections.unlocked(context)) { playing = false; return@LaunchedEffect }
            animation = loaded
            delay(StickerAnimationPlan.MAX_PLAYBACK_MS)
            playing = false
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { animationFailed = true; playing = false }
        finally { animation = null }
    }
    Column(modifier) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val drawable = animation
            val image = bitmap
            if (playing && drawable != null) AndroidView(factory = { StickerAnimationView(it) },
                modifier = Modifier.fillMaxSize(), update = { it.contentDescription = description; it.show(drawable) })
            else if (image != null) Image(image.asImageBitmap(), contentDescription = description, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else if (failed) Text(stringResource(R.string.settings_unknown_error_title))
            else CircularProgressIndicator(Modifier.size(20.dp))
        }
        if (animationControls && record.media.animated) {
            if (canPlay) TextButton(onClick = { animationFailed = false; playing = !playing }) {
                Text((if (playing) "■ " else "▶ ") + stringResource(R.string.voice_input_settings_animate_bubble))
            } else Text(stringResource(R.string.voice_input_settings_animate_bubble) + " " +
                stringResource(R.string.language_settings_resource_unsupported_indicator))
            if (animationFailed) Text(stringResource(R.string.settings_unknown_error_title), color = MaterialTheme.colorScheme.error)
        }
    }
}

package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.ui.CollectionTextButton
import org.futo.inputmethod.latin.uix.collections.ui.CollectionSpacing
import org.futo.inputmethod.latin.uix.collections.ui.CollectionHeading
import org.futo.inputmethod.latin.uix.collections.ui.CollectionPreviewSurface
import org.futo.inputmethod.latin.uix.collections.ui.CollectionOutlinedCard
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import org.futo.inputmethod.latin.uix.collections.ui.CollectionViewport
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.CollectionEntry
import org.futo.inputmethod.latin.uix.collections.CollectionKind
import org.futo.inputmethod.latin.uix.collections.KeyboardCollection
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.ui.CollectionAction
import org.futo.inputmethod.latin.uix.collections.ui.CollectionNotice
import org.futo.inputmethod.latin.uix.collections.ui.CollectionScreen
import org.futo.inputmethod.latin.uix.collections.ui.CollectionStatus

@Composable
internal fun StickerDetailsScreen(record: StickerRecord, catalog: StickerCatalog, busy: Boolean,
                                  onBack: () -> Unit, onFavorite: () -> Unit, onManage: () -> Unit,
                                  onMembership: () -> Unit, onEditLabel: () -> Unit, onEditTags: () -> Unit,
                                  onRemovePack: (KeyboardCollection) -> Unit, authorized: () -> Boolean) {
    val info = catalog.details(record.id)
    val mediaDescription = stringResource(R.string.futox_sticker_media_info, record.media.format.name, record.media.width,
        record.media.height, record.size, record.media.frames)
    val previewDescription = info.label.takeIf { it.isNotBlank() }?.let { "$it · $mediaDescription" } ?: mediaDescription
    val entry = CollectionEntry(CollectionKind.STICKER, record.id)
    val packs = catalog.library.collections.filter { entry in it.entries }
    val context = LocalContext.current
    var playing by remember(record) { mutableStateOf(false) }
    var animation by remember(record) { mutableStateOf<Drawable?>(null) }
    var failed by remember(record) { mutableStateOf(false) }
    val canPlay = StickerAnimationPlan.available(Build.VERSION.SDK_INT, record.media)
    LaunchedEffect(record, playing, busy) {
        animation = null
        if (!playing || busy) { playing = false; return@LaunchedEffect }
        try {
            val next = withContext(Dispatchers.IO) { LocalStickers.animatedPreview(context, record, StickerLimits.PREVIEW_EDGE) }
            if (LocalCollections.unlocked(context)) {
                animation = next
                delay(StickerAnimationPlan.MAX_PLAYBACK_MS)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
        finally { animation = null }
        playing = false
    }
    CollectionScreen(stringResource(R.string.futox_sticker_details), onBack) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
            CollectionViewport(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(12.dp)) { geometry ->
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            CollectionPreviewSurface(Modifier.size(geometry.previewEdge(360f).dp)) {
                                Box(Modifier.padding(12.dp), contentAlignment = Alignment.Center) {
                                    val drawable = animation
                                    if (playing && drawable != null && !busy) key(drawable) {
                                        DisposableEffect(drawable) {
                                            onDispose { if (animation === drawable) playing = false }
                                        }
                                        AndroidView(factory = { StickerAnimationView(it).apply { contentDescription = previewDescription } },
                                            update = { it.contentDescription = previewDescription; it.show(drawable) }, modifier = Modifier.fillMaxSize())
                                    } else ManagerThumbnail(record, previewDescription, Modifier.fillMaxSize(), StickerLimits.PREVIEW_EDGE, authorized)
                                }
                            }
                        }
                    }
                    if (record.media.animated) item {
                        if (canPlay) CollectionAction(stringResource(if (playing) R.string.futox_sticker_stop else R.string.futox_sticker_play),
                            enabled = !busy, onClick = { failed = false; playing = !playing })
                        else CollectionNotice(stringResource(R.string.futox_sticker_animation_unavailable))
                        if (failed) CollectionNotice(stringResource(R.string.settings_unknown_error_title))
                    }
                    item {
                        Text(info.label.ifBlank { record.media.format.name }, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                        Text(stringResource(R.string.futox_sticker_media_info, record.media.format.name, record.media.width,
                            record.media.height, record.size, record.media.frames), style = MaterialTheme.typography.bodyMedium)
                        CollectionAction(stringResource(R.string.futox_seq_label), enabled = !busy, onClick = onEditLabel)
                    }
                    item {
                        if (info.tags.isNotEmpty()) Text(info.tags.joinToString(", "))
                        CollectionAction(stringResource(R.string.futox_sticker_tags), enabled = !busy, onClick = onEditTags)
                    }
                    item {
                        CollectionHeading(stringResource(R.string.futox_seq_collections))
                        packs.forEach { pack ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(pack.name, Modifier.weight(1f))
                                CollectionTextButton(onClick = { onRemovePack(pack) }, enabled = !busy) {
                                    Text(stringResource(R.string.language_settings_resource_remove_button))
                                }
                            }
                        }
                        CollectionAction(stringResource(R.string.futox_sticker_batch_add), enabled = !busy, onClick = onMembership)
                    }
                    item { CollectionAction(stringResource(if (info.favorite) R.string.futox_sticker_batch_unfavorite else R.string.futox_sticker_batch_favorite), enabled = !busy, onClick = onFavorite) }
                    item { CollectionAction(stringResource(R.string.futox_seq_manage), enabled = !busy, primary = true, onClick = onManage) }
                }
            }
        }
    }
}

@Composable
internal fun StickerPacksScreen(catalog: StickerCatalog?, busy: Boolean, onBack: () -> Unit,
                                onCreate: () -> Unit, onOpen: (KeyboardCollection) -> Unit, onManage: (KeyboardCollection) -> Unit) {
    val live = remember(catalog) { catalog?.records?.map { it.id }?.toSet().orEmpty() }
    CollectionScreen(stringResource(R.string.futox_seq_collections), onBack) {
        CollectionAction(stringResource(R.string.futox_seq_new), enabled = !busy && catalog != null, primary = true,
            modifier = Modifier.padding(12.dp), onClick = onCreate)
        if (catalog == null) CollectionStatus(stringResource(R.string.futox_backup_working), busy = true)
        else LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(12.dp), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
            items(catalog.library.collections, key = { it.id }) { pack ->
                CollectionOutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(pack.name, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.futox_sticker_pack_count, pack.entries.count { it.kind == CollectionKind.STICKER && it.id in live }))
                        Row(horizontalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
                            CollectionTextButton(onClick = { onOpen(pack) }, enabled = !busy) { Text(stringResource(R.string.futox_sticker_title)) }
                            CollectionTextButton(onClick = { onManage(pack) }, enabled = !busy) { Text(stringResource(R.string.futox_seq_manage)) }
                        }
                    }
                }
            }
        }
    }
}

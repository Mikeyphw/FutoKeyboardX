package org.futo.inputmethod.latin.uix.stickers

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** Shared lifecycle for visible still previews. The cache and renderers can hold the same bitmap;
 * neither cancellation nor eviction may recycle it while another renderer is using it. */
@Composable
internal fun rememberStickerPreview(context: Context, record: StickerRecord, edge: Int,
                                   authorized: () -> Boolean): Pair<Bitmap?, Boolean> {
    var bitmap by remember(context, record, edge) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(context, record, edge) { mutableStateOf(false) }
    val currentAuthorization by rememberUpdatedState(authorized)
    LaunchedEffect(context, record, edge) {
        try {
            val job = currentCoroutineContext()
            val permitted = { job.isActive && currentAuthorization() }
            if (!LocalStickers.preview(context, record, edge, permitted) { bitmap = it }) failed = true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
    }
    return bitmap to failed
}

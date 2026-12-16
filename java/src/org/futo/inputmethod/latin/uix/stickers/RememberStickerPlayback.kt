package org.futo.inputmethod.latin.uix.stickers

import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** UI state is main-thread owned; worker authorization reads only the captured ticket and
 * the caller's authorization. Stop is synchronous on the UI thread, including view cleanup. */
internal class StickerPlayback(private val owner: Any, private val record: StickerRecord,
                               private val edge: Int, private val context: Context,
                               private val scope: CoroutineScope, private val allowed: () -> Boolean,
                               private val authorized: () -> Boolean) {
    private val main = Handler(Looper.getMainLooper())
    private var request: StickerPlaybackRequests.Request? = null
    private var decoder: Job? = null
    private var deadline: Job? = null
    private var view: StickerAnimationView? = null
    var drawable by mutableStateOf<Drawable?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var previewVisible by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    fun toggle() {
        if (playing) { stop(); return }
        if (!previewVisible || !allowed() || !authorized()) {
            android.util.Log.i("FutoXPlayback", "toggle denied visible=$previewVisible enabled=${allowed()} authorized=${authorized()}")
            return
        }
        android.util.Log.i("FutoXPlayback", "toggle admitted")
        failed = false
        val ticket = LocalStickers.playbackRequests.begin(owner, record.id) { revoked ->
            if (Looper.myLooper() == Looper.getMainLooper()) finish(revoked)
            else main.post { finish(revoked) }
        }
        request = ticket
        playing = true
        val permitted = { LocalStickers.playbackRequests.current(ticket) && authorized() }
        deadline = scope.launch {
            delay(StickerAnimationPlan.MAX_PLAYBACK_MS)
            LocalStickers.playbackRequests.stop(ticket)
        }
        decoder = scope.launch {
            try {
                val result = LocalStickers.animatedPreview(context, record, edge, permitted)
                android.util.Log.i("FutoXPlayback", "decode complete")
                if (request === ticket && permitted() && allowed() && previewVisible) drawable = result
                else LocalStickers.playbackRequests.stop(ticket)
            } catch (cancelled: CancellationException) {
                LocalStickers.playbackRequests.stop(ticket)
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.i("FutoXPlayback", "decode failed type=${failure.javaClass.simpleName}")
                if (request === ticket && permitted()) failed = true
                LocalStickers.playbackRequests.stop(ticket)
            }
        }
    }

    fun bind(target: StickerAnimationView, next: Drawable) {
        val ticket = request ?: return
        if (drawable !== next || !LocalStickers.playbackRequests.current(ticket) || !allowed() || !authorized() || !previewVisible) {
            LocalStickers.playbackRequests.stop(ticket); return
        }
        android.util.Log.i("FutoXPlayback", "view bound")
        view = target
        target.show(next, { LocalStickers.playbackRequests.current(ticket) && authorized() }) {
            LocalStickers.playbackRequests.stop(ticket)
        }
    }

    fun updatePreviewVisibility(visible: Boolean) {
        if (previewVisible == visible) return
        previewVisible = visible
        if (!visible) stop()
    }

    fun stop() { request?.let { LocalStickers.playbackRequests.stop(it); finish(it) } }

    private fun finish(ticket: StickerPlaybackRequests.Request) {
        if (request !== ticket) return
        request = null
        decoder?.cancel(); decoder = null
        deadline?.cancel(); deadline = null
        try { view?.releasePlayback() }
        finally { view = null; drawable = null; playing = false }
    }
}

@Composable
internal fun rememberStickerPlayback(context: Context, owner: Any, record: StickerRecord, edge: Int,
                                     enabled: Boolean, authorized: () -> Boolean): StickerPlayback {
    val scope = rememberCoroutineScope()
    val canPlay = enabled && StickerAnimationPlan.available(Build.VERSION.SDK_INT, record.media)
    val currentEnabled by rememberUpdatedState(canPlay)
    val currentAuthorization by rememberUpdatedState(authorized)
    val playback = remember(context, owner, record, edge) {
        StickerPlayback(owner, record, edge, context, scope, { currentEnabled }, { currentAuthorization() })
    }
    DisposableEffect(playback) { onDispose { playback.stop() } }
    LaunchedEffect(playback, canPlay) { if (!canPlay) playback.stop() }
    return playback
}

/** Lazy layouts may retain an offscreen item. Stop on clipped bounds becoming empty as well
 * as composition disposal; do not infer visibility only from an AndroidView's window flag. */
@Composable
internal fun Modifier.stickerPlaybackVisibility(playback: StickerPlayback): Modifier {
    DisposableEffect(playback) { onDispose { playback.updatePreviewVisibility(false) } }
    return onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInWindow()
        playback.updatePreviewVisibility(coordinates.isAttached && bounds.width > 0f && bounds.height > 0f)
    }
}

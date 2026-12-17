package org.futo.inputmethod.latin.uix.collections.ui

import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.withTimeoutOrNull

/** Caller owns lifetime and authorization. Never save this state to a Bundle or SaveableStateRegistry. */
internal class CollectionRestoration {
    var pending by mutableStateOf<RecordRestorationRequest?>(null)
        private set
    fun request(id: String) { pending = RecordRestorationRequest(id) }
    fun clear() { pending = null }
    fun consume(expected: RecordRestorationRequest) { pending = consumeRestoration(expected, pending) }
}

/** Preserve an already visible anchor; otherwise locate it in the current ordered result set. */
@Composable
internal fun restoreCollectionRecord(state: CollectionRestoration, ids: List<String>, headerCount: Int,
                                     enabled: Boolean, authorized: () -> Boolean,
                                     visible: (String, Int) -> Boolean, scrollTo: suspend (Int) -> Unit): RecordRestorationRequest? {
    val request = state.pending
    val canRestore by rememberUpdatedState(authorized)
    val isVisible by rememberUpdatedState(visible)
    val scroll by rememberUpdatedState(scrollTo)
    var ready by remember(request, ids, headerCount, enabled) { mutableStateOf<RecordRestorationRequest?>(null) }
    LaunchedEffect(request, ids, headerCount, enabled) {
        if (request == null) return@LaunchedEffect
        if (!canRestore()) { state.consume(request); return@LaunchedEffect }
        if (!enabled) return@LaunchedEffect
        val index = restorationIndex(request, state.pending, ids, headerCount, canRestore())
        if (index == null) { state.consume(request); return@LaunchedEffect }
        // The old detail composition may have left cached layout information on the browse state.
        withFrameNanos { }
        if (state.pending !== request || !canRestore()) { state.consume(request); return@LaunchedEffect }
        // A zero-sized viewport or detached lazy child cannot leave a ticket armed indefinitely.
        withTimeoutOrNull(5000L) {
            // The retained state may refer to a detached list while the new screen
            // is mounting. Retry the actual current index, never a different record.
            var lastScroll = 0L
            while (!isVisible(request.recordId, index)) {
                if (state.pending !== request || !canRestore()) return@withTimeoutOrNull
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastScroll >= 250L) {
                    scroll(index)
                    lastScroll = now
                }
                withFrameNanos { }
            }
            android.util.Log.i("FutoXCollectionScenario", "restoration stage=laid-out")
            ready = request
            while (state.pending === request && canRestore()) withFrameNanos { }
        }
        state.consume(request)
    }
    return ready
}

/** Attach to the actual clickable child, not to an enclosing card or decorative image.
 * This restores keyboard/input focus; accessibility focus is owned by Android/TalkBack. */
@Composable
internal fun Modifier.collectionRecordFocus(state: CollectionRestoration, ready: RecordRestorationRequest?,
                                   id: String, enabled: Boolean, authorized: () -> Boolean, requireWindowFocus: Boolean = true): Modifier {
    val request = ready?.takeIf { it.recordId == id && enabled }
    val canRestore by rememberUpdatedState(authorized)
    val requester = remember { FocusRequester() }
    val view = LocalView.current
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(request) {
        if (request == null) return@LaunchedEffect
        // Give a just-dismissed dialog time to hand the window back. Never force accessibility focus.
        withTimeoutOrNull(3500L) {
            while (state.pending === request && canRestore()) {
                withFrameNanos { }
                if (state.pending !== request || !canRestore()) break
                if (view.isAttachedToWindow && (!requireWindowFocus || view.hasWindowFocus())) {
                    if (focused) break
                    try { requester.requestFocus() } catch (_: IllegalStateException) { /* retry until attached or timed out */ }
                    if (focused) break
                }
            }
        }
        android.util.Log.i("FutoXCollectionScenario", "restoration stage=focus acquired=$focused")
        state.consume(request)
    }
    // Keep the focus target stable after consuming a return ticket, including in touch mode.
    return this.focusRequester(requester).onFocusChanged { focused = it.isFocused }
        .focusProperties { canFocus = enabled }
}

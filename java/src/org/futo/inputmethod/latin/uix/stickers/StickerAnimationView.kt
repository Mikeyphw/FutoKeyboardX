package org.futo.inputmethod.latin.uix.stickers

import android.content.Context
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.appcompat.widget.AppCompatImageView
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import java.lang.ref.WeakReference

/** One explicitly chosen preview. No animation runs in the grid or survives detach/lock. */
internal class StickerAnimationView(context: Context) : AppCompatImageView(context) {
    private var last: WeakReference<Drawable>? = null
    private var started = false
    private var observer: SequenceLockObserver? = null
    private val timer = Handler(Looper.getMainLooper())
    private val expire = Runnable { stopPlayback() }
    private var revoked = false

    init { scaleType = ScaleType.FIT_CENTER; isSaveEnabled = false }

    fun show(next: Drawable) {
        if (revoked || last?.get() === next) return
        stopPlayback()
        last = WeakReference(next)
        started = false
        if (!LocalCollections.unlocked(context)) { revoked = true; return }
        require(next is Animatable)
        setImageDrawable(next)
        startIfVisible()
    }

    private fun startIfVisible() {
        if (started || !isAttachedToWindow || windowVisibility != View.VISIBLE || revoked || observer == null || !LocalCollections.unlocked(context)) return
        val animation = drawable as? Animatable ?: return
        started = true
        animation.start()
        timer.removeCallbacks(expire)
        if (!timer.postDelayed(expire, StickerAnimationPlan.MAX_PLAYBACK_MS)) stopPlayback()
    }

    private fun stopPlayback() {
        timer.removeCallbacks(expire)
        (drawable as? Animatable)?.stop()
        setImageDrawable(null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            observer = SequenceLockObserver(context) { revoked = true; stopPlayback() }
            if (!LocalCollections.unlocked(context)) { revoked = true; stopPlayback() }
            else startIfVisible()
        } catch (_: RuntimeException) { revoked = true; stopPlayback() }
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (!isAttachedToWindow) return
        if (visibility != View.VISIBLE) {
            if (started) { revoked = true; stopPlayback() }
        } else startIfVisible()
    }
    override fun onDetachedFromWindow() {
        revoked = true; stopPlayback(); last = null
        try { observer?.close() }
        finally { observer = null; super.onDetachedFromWindow() }
    }
}

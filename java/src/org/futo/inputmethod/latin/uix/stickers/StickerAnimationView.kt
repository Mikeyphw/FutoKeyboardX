package org.futo.inputmethod.latin.uix.stickers

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Animatable
import android.graphics.drawable.Animatable2
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.appcompat.widget.AppCompatImageView
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver

/** Only an explicitly requested, attached preview can play. Completion and visibility loss
 * terminate the original request; release never calls a successor's completion callback. */
internal class StickerAnimationView(context: Context) : AppCompatImageView(context) {
    private var started = false
    private var observer: SequenceLockObserver? = null
    private val timer = Handler(Looper.getMainLooper())
    private val expire = Runnable { finish() }
    private var completion: (() -> Unit)? = null
    private var permitted: (() -> Boolean)? = null
    private var endCallback: Animatable2.AnimationCallback? = null
    private var revoked = false

    init { scaleType = ScaleType.FIT_CENTER; isSaveEnabled = false }

    fun show(next: Drawable, authorized: () -> Boolean, onEnd: () -> Unit) {
        if (revoked) { onEnd(); return }
        if (drawable === next) return
        releasePlayback()
        completion = onEnd; permitted = authorized
        if (!authorized() || !LocalCollections.unlocked(context)) { finish(); return }
        require(next is Animatable)
        setImageDrawable(next)
        startIfVisible()
    }

    private fun startIfVisible() {
        if (started || !isAttachedToWindow || windowVisibility != View.VISIBLE || !isShown || width <= 0 || height <= 0 || revoked || observer == null) return
        val animation = drawable as? Animatable ?: return
        if (permitted?.invoke() != true || !LocalCollections.unlocked(context)) { finish(); return }
        if (animation is Animatable2) {
            val callback = object : Animatable2.AnimationCallback() {
                override fun onAnimationEnd(drawable: Drawable) {
                    if (this@StickerAnimationView.drawable === drawable) finish()
                }
            }
            endCallback = callback
            animation.registerAnimationCallback(callback)
        }
        started = true
        try {
            animation.start()
            android.util.Log.i("FutoXPlayback", "view start running=${animation.isRunning}")
        } catch (failure: RuntimeException) {
            android.util.Log.i("FutoXPlayback", "view start failed type=${failure.javaClass.simpleName}")
            finish(); return
        }
        if (!started || drawable !== animation) return
        timer.removeCallbacks(expire)
        if (!timer.postDelayed(expire, StickerAnimationPlan.MAX_PLAYBACK_MS)) finish()
    }

    private fun finish() {
        val notify = completion
        revoked = true
        releasePlayback()
        notify?.invoke()
    }

    fun releasePlayback() {
        timer.removeCallbacks(expire)
        completion = null; permitted = null
        val animation = drawable
        try {
            endCallback?.let { (animation as? Animatable2)?.unregisterAnimationCallback(it) }
        } finally {
            endCallback = null
            try { (animation as? Animatable)?.stop() }
            finally { setImageDrawable(null); started = false }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (drawable != null && permitted?.invoke() != true) finish()
        // AndroidView may bind before the first measured, visible layout.
        startIfVisible()
        super.onDraw(canvas)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            observer = SequenceLockObserver(context) { finish() }
            if (!LocalCollections.unlocked(context)) finish() else startIfVisible()
        } catch (_: RuntimeException) { finish() }
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (!isAttachedToWindow) return
        // AndroidView can report its initial hidden layout before update binds
        // a playback ticket. Only loss of visibility of a bound request revokes it.
        if (visibility != View.VISIBLE) { if (started && completion != null) finish() } else startIfVisible()
    }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isAttachedToWindow) return
        if (!isVisible) { if (started && completion != null) finish() } else startIfVisible()
    }
    override fun onDetachedFromWindow() {
        finish()
        try { observer?.close() }
        finally { observer = null; super.onDetachedFromWindow() }
    }
}

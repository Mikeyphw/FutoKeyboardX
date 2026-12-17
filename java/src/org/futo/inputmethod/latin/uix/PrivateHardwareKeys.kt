package org.futo.inputmethod.latin.uix

import java.lang.ref.WeakReference

/** Physical key sequences belong to the editor that received their initial down event.
 * Main-thread only. Keep an outstanding key across revocation so its repeat/up cannot
 * escape to a recipient or a replacement private editor. Never store entered text. */
internal class PrivateHardwareKeys<T : Any> {
    data class Key(val device: Int, val code: Int)
    data class Route<T>(val consumed: Boolean, val target: T? = null)
    private data class Press<T>(val downTime: Long, val owner: WeakReference<T>)
    private val pressed = mutableMapOf<Key, Press<T>>()

    fun down(key: Key, downTime: Long, repeat: Boolean, current: T?): Route<T> {
        val old = pressed[key]
        if (repeat) {
            if (old != null && old.downTime == downTime) {
                return Route(true, current?.takeIf { it === old.owner.get() })
            }
            // A repeat that started outside this private session is not its text.
            return Route(current != null)
        }
        pressed.remove(key)
        if (current == null) return Route(false)
        pressed[key] = Press(downTime, WeakReference(current))
        return Route(true, current)
    }

    fun up(key: Key, downTime: Long, current: T?): Route<T> {
        val old = pressed[key]
        if (old != null && old.downTime == downTime) {
            pressed.remove(key)
            return Route(true, current?.takeIf { it === old.owner.get() })
        }
        // Do not pass an unmatched key-up through a private input boundary.
        return Route(current != null)
    }
}

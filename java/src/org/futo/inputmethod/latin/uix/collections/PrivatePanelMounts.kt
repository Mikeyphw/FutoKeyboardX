package org.futo.inputmethod.latin.uix.collections

/** In-memory identity for one rendering of a private action. An old child cannot
 * acquire authority again after replacement. An interrupted non-repeatable
 * operation makes the entire action unusable, rather than enabling a retry. */
internal class PrivatePanelMounts {
    class Mount internal constructor()
    private var current: Mount? = null
    private var operation: Mount? = null
    private var closed = false

    @Synchronized fun attach(): Mount? {
        if (closed) return null
        if (operation != null) { close(); return null }
        return Mount().also { current = it }
    }
    @Synchronized fun isCurrent(mount: Mount?): Boolean = !closed && mount != null && current === mount
    @Synchronized fun beginOperation(mount: Mount?): Boolean {
        if (!isCurrent(mount) || operation != null) return false
        operation = mount
        return true
    }
    @Synchronized fun finishOperation(mount: Mount?) {
        if (isCurrent(mount) && operation === mount) operation = null
    }
    @Synchronized fun detach(mount: Mount?) {
        if (!isCurrent(mount)) return
        if (operation === mount) close() else current = null
    }
    @Synchronized fun close() { closed = true; current = null; operation = null }
}

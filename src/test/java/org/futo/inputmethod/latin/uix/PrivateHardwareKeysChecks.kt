package org.futo.inputmethod.latin.uix

internal object PrivateHardwareKeysChecks {
    fun pairedEventsStayWithOwner() {
        val routes = PrivateHardwareKeys<Any>()
        val key = PrivateHardwareKeys.Key(1, 29)
        val owner = Any()
        val successor = Any()
        check(routes.down(key, 10, false, owner).target === owner)
        check(routes.down(key, 10, true, owner).target === owner)
        check(routes.down(key, 10, true, successor).let { it.consumed && it.target == null })
        check(routes.up(key, 10, null).let { it.consumed && it.target == null })
        check(!routes.down(key, 20, false, null).consumed)
        check(!routes.up(key, 20, null).consumed)
        check(routes.down(key, 30, false, successor).target === successor)
        check(routes.up(key, 30, successor).target === successor)
    }

    fun unmatchedAndOverlappingEvents() {
        val routes = PrivateHardwareKeys<Any>()
        val key = PrivateHardwareKeys.Key(1, 29)
        val otherDevice = PrivateHardwareKeys.Key(2, 29)
        val owner = Any()
        val successor = Any()
        check(routes.down(key, 1, true, owner).let { it.consumed && it.target == null })
        check(routes.up(key, 1, owner).let { it.consumed && it.target == null })
        check(routes.down(key, 2, false, owner).target === owner)
        check(routes.down(otherDevice, 2, false, successor).target === successor)
        check(routes.up(otherDevice, 2, successor).target === successor)
        check(routes.up(key, 2, successor).let { it.consumed && it.target == null })
    }
}

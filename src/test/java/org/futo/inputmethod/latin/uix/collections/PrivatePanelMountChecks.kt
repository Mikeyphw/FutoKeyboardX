package org.futo.inputmethod.latin.uix.collections

internal object PrivatePanelMountChecks {
    fun replacedMountCannotMutateOrRetireSuccessor() {
        val mounts = PrivatePanelMounts()
        val first = checkNotNull(mounts.attach())
        val next = checkNotNull(mounts.attach())
        check(!mounts.isCurrent(first)); check(mounts.isCurrent(next))
        mounts.detach(first); mounts.finishOperation(first)
        check(mounts.isCurrent(next)); check(!mounts.beginOperation(first))
        mounts.detach(next); check(!mounts.isCurrent(next))
        check(mounts.isCurrent(mounts.attach()))
    }
    fun interruptedOperationsCannotBeReplayed() {
        for (detachFirst in listOf(true, false)) {
            val mounts = PrivatePanelMounts()
            val first = checkNotNull(mounts.attach())
            check(mounts.beginOperation(first)); check(!mounts.beginOperation(first))
            if (detachFirst) mounts.detach(first)
            check(mounts.attach() == null)
            mounts.finishOperation(first); mounts.detach(first)
            check(mounts.attach() == null); check(!mounts.isCurrent(first))
        }
    }
    fun completedOperationsAndParentClose() {
        val mounts = PrivatePanelMounts()
        val first = checkNotNull(mounts.attach())
        check(mounts.beginOperation(first)); mounts.finishOperation(first)
        val next = checkNotNull(mounts.attach())
        check(mounts.beginOperation(next)); mounts.finishOperation(first)
        check(!mounts.beginOperation(next))
        mounts.close(); mounts.finishOperation(next)
        check(!mounts.isCurrent(next)); check(mounts.attach() == null)
    }
}

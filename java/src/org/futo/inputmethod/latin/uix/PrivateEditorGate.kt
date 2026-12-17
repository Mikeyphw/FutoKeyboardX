package org.futo.inputmethod.latin.uix

/** A connection may outlive its view in Android or in the engine. All wrappers for a
 * private view share this gate. Revocation is irreversible and waits for any in-flight
 * synchronous operation to finish before returning. */
internal class PrivateEditorGate {
    private var active = true
    @Synchronized fun <T> access(refused: T, operation: () -> T): T =
        if (active) operation() else refused
    @Synchronized fun revoke(): Boolean {
        if (!active) return false
        active = false
        return true
    }
    @Synchronized fun isActive(): Boolean = active
}

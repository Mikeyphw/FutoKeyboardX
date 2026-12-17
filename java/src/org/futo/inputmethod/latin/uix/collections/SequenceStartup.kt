package org.futo.inputmethod.latin.uix.collections

internal enum class SequenceStartupStage { LOAD, PREPARE, ATTACH }
internal data class SequenceStartupFailure(val stage: SequenceStartupStage, val cause: Exception)

/** Read-only, ordered startup. No automatic replay or fallback to an empty library.
 * The caller must revoke any partially attached content on failure. */
internal fun <T> runSequenceStartup(
    authorized: () -> Boolean,
    load: () -> T,
    prepare: (T) -> Unit,
    attach: () -> Unit
): SequenceStartupFailure? {
    val snapshot = try {
        check(authorized())
        load()
    } catch (failure: Exception) {
        return SequenceStartupFailure(SequenceStartupStage.LOAD, failure)
    }
    try {
        check(authorized())
        prepare(snapshot)
    } catch (failure: Exception) {
        return SequenceStartupFailure(SequenceStartupStage.PREPARE, failure)
    }
    return try {
        check(authorized())
        attach()
        check(authorized())
        null
    } catch (failure: Exception) {
        SequenceStartupFailure(SequenceStartupStage.ATTACH, failure)
    }
}

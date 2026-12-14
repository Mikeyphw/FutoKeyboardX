package org.futo.inputmethod.latin.uix.collections

import android.os.Build
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection

/** Captured when the user opens the sequence category; never transferred across editor sessions. */
class SequenceTarget private constructor(
    internal val editor: EditorInfo,
    internal val connection: InputConnection,
    private val epoch: Long
) {
    // Older editors cannot advertise the platform privacy flag. Fail closed for recents.
    val recordRecent: Boolean = if (Build.VERSION.SDK_INT >= 26)
        editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0 else false

    fun matches(editor: EditorInfo?, connection: InputConnection?, epoch: Long): Boolean =
        this.epoch == epoch && this.editor === editor && this.connection === connection && eligible(editor)

    companion object {
        private fun eligible(editor: EditorInfo?): Boolean {
            if (editor == null || editor.packageName.isNullOrBlank()) return false
            if ((editor.inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
            return when (editor.inputType and InputType.TYPE_MASK_VARIATION) {
                InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> false
                else -> true
            }
        }
        fun capture(editor: EditorInfo?, connection: InputConnection?, epoch: Long): SequenceTarget? {
            if (Looper.myLooper() != Looper.getMainLooper() || !eligible(editor) || connection == null) return null
            return SequenceTarget(requireNotNull(editor), connection, epoch)
        }
    }
}

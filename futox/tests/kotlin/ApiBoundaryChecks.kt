package org.futo.inputmethod.latin.uix.stickers

import android.os.Build
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import org.futo.inputmethod.latin.uix.collections.SequenceTarget
import java.lang.reflect.Proxy

/** JVM linkage fixture, not a device emulator. The API-24 class deliberately lacks contentMimeTypes. */
fun main() {
    val api = Build.VERSION.SDK_INT
    check(api in 24..26)
    val editor = EditorInfo().apply {
        packageName = "com.example.editor"
        inputType = InputType.TYPE_CLASS_TEXT
        imeOptions = 0
    }
    val mimeField = EditorInfo::class.java.fields.singleOrNull { it.name == "contentMimeTypes" }
    check((mimeField != null) == (api >= 25))
    mimeField?.set(editor, arrayOf("image/png", "image/gif"))
    val connection = Proxy.newProxyInstance(InputConnection::class.java.classLoader,
        arrayOf(InputConnection::class.java)) { _, _, _ -> null } as InputConnection
    val sticker = requireNotNull(StickerDelivery.capture(editor, connection, 10))
    check(!sticker.nativeStickerAvailable && sticker.packageName == editor.packageName)
    check(sticker.recordRecent == (api >= 26))
    check(sticker.matches(requireNotNull(StickerDelivery.capture(editor, connection, 10))))
    check(!sticker.matches(requireNotNull(StickerDelivery.capture(editor, connection, 11))))
    check(StickerDeliveryPolicy.accepts(editor.packageName, api, listOf("image/png"), "image/png", false) == (api >= 25))
    check(sticker.accepts("image/gif", true) == (api >= 25))
    check(!sticker.accepts("image/webp", true))
    mimeField?.set(editor, arrayOf("image/*"))
    val current = requireNotNull(StickerDelivery.capture(editor, connection, 10))
    check(sticker.matches(current) && !current.accepts("image/gif", true))
    val sequence = requireNotNull(SequenceTarget.capture(editor, connection, 10))
    check(sequence.recordRecent == (api >= 26))
    check(sequence.matches(editor, connection, 10) && !sequence.matches(editor, connection, 11))
    editor.imeOptions = 0x01000000 // EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING on API 26+
    check(!requireNotNull(SequenceTarget.capture(editor, connection, 10)).recordRecent)
    editor.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    check(SequenceTarget.capture(editor, connection, 10) == null)
    check(StickerDelivery.capture(editor, connection, 10) == null)
    println("PASS actual target linkage and privacy policy at API $api (synthetic framework surface)")
}

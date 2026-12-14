package org.futo.inputmethod.latin.uix.stickers

import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import org.futo.inputmethod.latin.uix.collections.SequenceTarget
import java.lang.reflect.Proxy

/** JVM linkage fixture, not a device emulator. The API-24 class deliberately lacks contentMimeTypes. */
fun main() {
    val api = Build.VERSION.SDK_INT
    check(api in setOf(24, 25, 26, 33, 35))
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
    if (api >= 33) {
        val p = StickerDeliveryPolicy
        val token = "01234567-89ab-4cde-8fab-0123456789ab"
        val rotated = "01234567-89ab-4cde-8fab-0123456789ac"
        val instagram = EditorInfo().apply {
            packageName = p.INSTAGRAM_PACKAGE
            inputType = InputType.TYPE_CLASS_TEXT
            extras = Bundle().apply { putString(p.NATIVE_TOKEN, token) }
        }
        requireNotNull(mimeField).set(instagram, arrayOf(p.NATIVE_MIME))
        // A live advertisement alone cannot authorize native without installed identity evidence.
        check(!requireNotNull(StickerDelivery.capture(instagram, connection, 20)).nativeStickerAvailable)
        // Inject the review result only in this synthetic fixture.
        val target = StickerTarget(instagram, connection, 20, token, true)
        check(target.nativeStickerAvailable && target.matchesNative(StickerTarget(instagram, connection, 20, token, true)))
        check(!target.matchesNative(StickerTarget(instagram, connection, 20, rotated, true)))
        check(!target.matchesNative(StickerTarget(instagram, connection, 21, token, true)))
        check(!target.matchesNative(StickerTarget(instagram, connection, 20, token, false)))
        mimeField.set(instagram, arrayOf("image/*"))
        check(!target.matchesNative(StickerTarget(instagram, connection, 20, token, true)))
        check(target.consume() && !target.consume())
    }
    println("PASS actual target linkage and privacy policy at API $api (synthetic framework surface)")
}

package org.futo.inputmethod.latin.uix.collections

import android.content.Intent
import android.graphics.Bitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.stickers.StickerLibrary
import org.futo.inputmethod.latin.uix.stickers.StickerManagerActivity
import org.futo.inputmethod.latin.uix.stickers.StickerRecord
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.UUID
import kotlin.math.roundToInt

/** Runs on an unlocked test device with ordinary collection activities, not a mock Compose tree.
 * Only uniquely created fixture entries and packs are removed. Input focus is not TalkBack focus. */
@RunWith(AndroidJUnit4::class)
class CollectionReturnNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val store get() = LocalCollections.get(context)

    private fun node(selector: BySelector): UiObject2 = requireNotNull(device.wait(Until.findObject(selector), 5000L)) {
        "Required collection control did not appear"
    }

    private fun visibleCard(label: String): UiObject2 {
        val selector = By.textContains(label).clickable(true)
        // Start from the current viewport, then search both directions. The previous
        // anchor may have been removed while the viewport is at the end of the list.
        for (forward in listOf(false, true)) repeat(12) {
            device.wait(Until.findObject(selector), 300L)?.let { return it }
            val width = device.displayWidth
            val height = device.displayHeight
            val low = height * 4 / 5
            val high = height / 3
            device.swipe(width / 2, if (forward) low else high,
                width / 2, if (forward) high else low, 20)
        }
        return node(selector)
    }

    private fun assertTouchTarget(control: UiObject2) {
        val minimum = (48 * context.resources.displayMetrics.density).roundToInt()
        assertTrue("Action target is clickable", control.isClickable)
        val bounds = control.visibleBounds
        assertTrue("Action target width", bounds.width() >= minimum)
        assertTrue("Action target height", bounds.height() >= minimum)
    }

    @Test fun sequenceEditorReturnAfterReorderAndDeletion() {
        assertTrue("Test device must be unlocked", LocalCollections.unlocked(context))
        val token = UUID.randomUUID().toString().take(8)
        val group = store.create("Return test $token")
        val created = mutableListOf<SequenceRecord>()
        try {
            val first = store.createSequence("First $token", "first value", group).also { created.add(it) }
            val second = store.createSequence("Second $token", "second value", group).also { created.add(it) }
            // Move the original anchor beyond one viewport, not just to its neighbor.
            repeat(12) { i ->
                created.add(store.createSequence("Extra $token $i", "fixture $i", group))
            }
            val intent = Intent(context, SequenceManagerActivity::class.java)
                .putExtra(SequenceManagerActivity.EXTRA_COLLECTION, group)
            ActivityScenario.launch<SequenceManagerActivity>(intent).use {
                val action = visibleCard(first.label)
                assertTouchTarget(action)
                assertTouchTarget(node(By.descContains("${context.getString(R.string.futox_seq_manage)}: ${first.label}")))
                action.click()
                node(By.text(context.getString(R.string.user_dict_settings_context_menu_edit_title)))
                store.reorderEntry(group, first.entry, created.lastIndex)
                check(store.library().query(SequenceFilter.COLLECTION, group).last().id == first.id)
                device.pressBack()
                node(By.textContains(first.label).clickable(true).focused(true))
                visibleCard(first.label).click()
                node(By.text(context.getString(R.string.user_dict_settings_context_menu_edit_title)))
                store.deleteSequence(first)
                device.pressBack()
                visibleCard(second.label)
                assertFalse(device.hasObject(By.textContains(first.label)))
                assertFalse(store.library().query(SequenceFilter.COLLECTION, group).any { it.id == first.id })
            }
        } finally {
            created.forEach { record -> store.library().sequences.firstOrNull { it.id == record.id }?.let(store::deleteSequence) }
            store.delete(group)
        }
    }

    @Test fun stickerDetailsReturnAndIndependentActions() {
        assertTrue("Test device must be unlocked", LocalCollections.unlocked(context))
        val token = UUID.randomUUID().toString().take(8)
        val group = store.create("Sticker return $token")
        var record: StickerRecord? = null
        try {
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            val bytes = try {
                val random = SecureRandom()
                bitmap.setPixels(IntArray(1024) { random.nextInt() or 0xff000000.toInt() }, 0, 32, 0, 0, 32, 32)
                ByteArrayOutputStream().use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); output.toByteArray()
                }
            } finally { bitmap.recycle() }
            // Import without a pack first: a duplicate must never mutate a preexisting fixture or user record.
            val imported = StickerLibrary.importSticker(context, bytes.inputStream(), "image/png", { true })
            assertFalse("Fixture collided with an existing original", imported.duplicate)
            record = imported.record
            val label = "Sticker $token"
            StickerLibrary.edit(context, imported.record, { true }) {
                it.labelSticker(imported.record.id, label)
                it.add(group, CollectionEntry(CollectionKind.STICKER, imported.record.id))
            }
            ActivityScenario.launch<StickerManagerActivity>(Intent(context, StickerManagerActivity::class.java)
                .putExtra("sticker_group", group)).use {
                val primary = visibleCard(label)
                assertTouchTarget(primary)
                val select = node(By.descContains("${context.getString(R.string.futox_sticker_select)}: $label"))
                assertTouchTarget(select)
                val favorite = node(By.descContains("${context.getString(R.string.futox_sticker_batch_favorite)}: $label"))
                assertTouchTarget(favorite)
                val manage = node(By.descContains("${context.getString(R.string.futox_seq_manage)}: $label"))
                assertTouchTarget(manage)
                // Independent actions must not accidentally invoke the primary preview.
                favorite.click()
                val unfavorite = node(By.descContains("${context.getString(R.string.futox_sticker_batch_unfavorite)}: $label"))
                assertTrue("Favorite state is exposed", unfavorite.isCheckable && unfavorite.isChecked)
                unfavorite.click()
                node(By.descContains("${context.getString(R.string.futox_sticker_batch_favorite)}: $label"))
                val checkbox = node(By.descContains("${context.getString(R.string.futox_sticker_select)}: $label"))
                assertTrue("Selection is independently checkable", checkbox.isCheckable && !checkbox.isChecked)
                checkbox.click()
                node(By.descContains("${context.getString(R.string.futox_sticker_select)}: $label").checked(true)).click()
                visibleCard(label).click()
                node(By.text(context.getString(R.string.futox_sticker_details)))
                device.pressBack()
                node(By.textContains(label).clickable(true).focused(true))
            }
        } finally {
            record?.let { StickerLibrary.delete(context, it, { true }) }
            store.delete(group)
        }
    }
}

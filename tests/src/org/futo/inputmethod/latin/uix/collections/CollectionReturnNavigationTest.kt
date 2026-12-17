package org.futo.inputmethod.latin.uix.collections

import android.content.Intent
import android.app.KeyguardManager
import android.os.PowerManager
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.KeyEvent
import android.provider.Settings
import android.graphics.Rect
import org.futo.inputmethod.latin.HideKeyboardWhenHardKeyboardConnected
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import org.futo.inputmethod.latin.uix.ActionBarExpanded
import org.futo.inputmethod.latin.uix.ActionBarScrollIndexSetting
import org.futo.inputmethod.latin.uix.ActionBarScrollOffsetSetting
import org.futo.inputmethod.latin.uix.ActionEditTextInputConnection
import org.futo.inputmethod.latin.uix.collections.ui.CollectionContrast
import org.futo.inputmethod.latin.uix.DebugOnly
import org.futo.inputmethod.latin.uix.UixManagerInstanceForDebug
import android.view.inputmethod.InputConnection
import android.view.inputmethod.EditorInfo
import org.futo.inputmethod.latin.uix.actions.FavoriteActions
import org.futo.inputmethod.latin.uix.actions.PinnedActions
import org.futo.inputmethod.latin.uix.getSettingBlocking
import org.futo.inputmethod.latin.uix.setSettingBlocking
import org.futo.inputmethod.latin.uix.settings.SettingsActivity
import org.futo.inputmethod.latin.uix.settings.pages.ActionBarDisplayedSetting
import android.graphics.Bitmap
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click as nativeClick
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withHint
import org.hamcrest.Matchers.allOf
import org.junit.Rule
import org.junit.rules.TestRule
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
import org.futo.inputmethod.latin.uix.stickers.LocalStickers
import org.futo.inputmethod.latin.uix.stickers.StickerLimits
import org.futo.inputmethod.latin.uix.stickers.StickerAnimationView
import org.futo.inputmethod.latin.uix.stickers.StickerAnimationPlan
import android.graphics.drawable.Animatable
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import android.app.Application
import android.content.ComponentCallbacks2
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.Before
import org.junit.After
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
    private fun privateActivityIntent(activity: Class<out android.app.Activity>) =
        org.futo.inputmethod.latin.uix.collections.ui.PrivateCollectionActivity.preparePrivateLaunch(Intent(context, activity))

    // The empty rule observes the admitted production ActivityScenario, never a
    // synthetic setContent tree. Leave Compose synchronization off IME-only,
    // hardware, real accessibility-focus and wall-clock animation scenarios.
    private val compose by lazy { createEmptyComposeRule() }
    private val composeScenarios = setOf(
        "privateActivityRecreationDiscardsDraft", "sequenceDraftSurvivesLiveRotation",
        "collectionFilterSelectionSemantics", "sequenceCreateEntryPoints",
        "collectionEditorSelectionAndDisabledSave", "sequenceEditorReturnAfterReorderAndDeletion",
        "stickerDetailsReturnAndIndependentActions"
    )
    @get:Rule val composeScope = TestRule { base, description ->
        if (description.methodName in composeScenarios) compose.apply(base, description) else base
    }

    @OptIn(ExperimentalTestApi::class)
    private fun composeNode(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        // Refuse absent or ambiguous targets; never fall back to a different control.
        compose.waitUntil(15000L) {
            compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
        return compose.onNode(matcher)
    }

    private fun composeButton(resource: Int) =
        composeNode(hasText(context.getString(resource)) and hasClickAction())

    private fun composeField(resource: Int): SemanticsNodeInteraction {
        val label = hasText(context.getString(resource))
        return composeNode(hasSetTextAction() and (label or hasAnyDescendant(label)))
    }

    private fun replacePayload(text: String) {
        composeField(R.string.futox_seq_text).performScrollTo().assertIsDisplayed()
            .assertIsEnabled().performTextReplacement(text)
        if (text.isNotEmpty()) {
            composeNode(hasSetTextAction() and hasText(text)).assertIsDisplayed()
        }
    }

    private var originalAutomationFlags: Int? = null
    private val hostedEmulator get() =
        InstrumentationRegistry.getArguments().getString("futoxHostedEmulator") == "true"

    private fun foregroundReady(): Boolean {
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val keyguard = requireNotNull(context.getSystemService(KeyguardManager::class.java))
        return power.isInteractive && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked &&
            LocalCollections.unlocked(context)
    }

    @Before fun prepareInteractiveTest() {
        // Only the explicitly selected disposable hosted emulator may be woken or
        // have system UI dismissed. Never unlock a physical user's device.
        if (hostedEmulator) {
            check(device.executeShellCommand("getprop ro.kernel.qemu").trim() == "1")
            check(device.executeShellCommand("id -u").trim() == "2000")
            device.wakeUp()
            device.executeShellCommand("wm dismiss-keyguard")
            device.executeShellCommand("cmd statusbar collapse")
        }
        val deadline = android.os.SystemClock.uptimeMillis() + 10000L
        while (!foregroundReady() && android.os.SystemClock.uptimeMillis() < deadline) {
            android.os.SystemClock.sleep(100)
        }
        check(foregroundReady()) { "Test device is not interactive and unlocked; " + windowSummary() }
        if (hostedEmulator) {
            val profile = requireNotNull(InstrumentationRegistry.getArguments().getString("futoxCompatibilityProfile"))
            val api = when (profile) {
                "api35", "compact-large" -> 35
                "api36", "landscape" -> 36
                else -> error("Unknown hosted compatibility profile")
            }
            check(android.os.Build.VERSION.SDK_INT == api)
            val compact = profile == "compact-large"
            val expectedOrientation = if (profile == "landscape")
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
            else android.content.res.Configuration.ORIENTATION_PORTRAIT
            fun configurationMatches(): Boolean {
                val config = context.resources.configuration
                return config.orientation == expectedOrientation &&
                    config.densityDpi == (if (compact) 320 else 420)
            }
            val configDeadline = android.os.SystemClock.uptimeMillis() + 10000L
            while ((!configurationMatches() ||
                    kotlin.math.abs(context.resources.configuration.fontScale - (if (compact) 1.5f else 1f)) >= 0.01f) &&
                android.os.SystemClock.uptimeMillis() < configDeadline) {
                android.os.SystemClock.sleep(100)
            }
            val observed = context.resources.configuration
            check(configurationMatches()) { "Compatibility orientation or density not applied" }
            check(kotlin.math.abs(observed.fontScale - (if (compact) 1.5f else 1f)) < 0.01f)
            if (compact) check(observed.smallestScreenWidthDp in 1..360)
        }
        // Enable multi-window observation consistently, before any ActivityScenario
        // launch, including tests using UiDevice rather than windowNode.
        val automation = instrumentation.uiAutomation
        val info = requireNotNull(automation.serviceInfo)
        originalAutomationFlags = info.flags
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = info
        check((automation.serviceInfo.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS) != 0)
    }

    @After fun restoreInteractiveTest() {
        originalAutomationFlags?.let { flags ->
            val automation = instrumentation.uiAutomation
            val info = requireNotNull(automation.serviceInfo)
            info.flags = flags
            automation.serviceInfo = info
        }
        originalAutomationFlags = null
    }

    // Report structural state only: never dump editor text, collection labels or screenshots.
    private fun windowSummary(): String = runCatching {
        val automation = instrumentation.uiAutomation
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        val keyguard = requireNotNull(context.getSystemService(KeyguardManager::class.java))
        val activeRootIsTarget = automation.rootInActiveWindow?.packageName?.toString() == context.packageName
        val state = "interactive=${power.isInteractive}/keyguardLocked=${keyguard.isKeyguardLocked}" +
            "/deviceLocked=${keyguard.isDeviceLocked}/activeRootIsTarget=$activeRootIsTarget" +
            "/automationFlags=${automation.serviceInfo.flags}"
        state + ";" + automation.windows.joinToString(",") { window ->
            val root = window.root
            val nodes = root?.let { tree(it).toList() }.orEmpty()
            val own = nodes.filter { it.packageName?.toString() == context.packageName }
            "type=${window.type}/active=${window.isActive}/focused=${window.isFocused}" +
                "/rootIsTarget=${root?.packageName?.toString() == context.packageName}" +
                "/targetNodes=${own.size}/visible=${own.count { it.isVisibleToUser }}" +
                "/editable=${own.count { it.isEditable }}/clickable=${own.count { it.isClickable }}"
        }
    }.getOrDefault("window structure unavailable")

    private fun node(selector: BySelector): UiObject2 =
        requireNotNull(device.wait(Until.findObject(selector), 15000L)) {
            "Required collection control did not appear; " + windowSummary()
        }

    private fun visibleCard(label: String, recordPrimary: Boolean = false): UiObject2 {
        // Compose may merge the label into a clickable semantics node or expose
        // it as a child of that node. Keep the actual labeled action requirement.
        val selector = By.textContains(label).pkg(context.packageName)
        fun findCard(): UiObject2? {
            if (recordPrimary) {
                // A stable, non-record-specific identity distinguishes the primary
                // action from favorite, selection, and overflow actions.
                val owners = device.findObjects(By.res("FutoxRecordPrimary").pkg(context.packageName))
                    .filter { candidate ->
                        try {
                            candidate.isEnabled && candidate.isClickable && !candidate.visibleBounds.isEmpty &&
                                (candidate.text?.contains(label) == true ||
                                    candidate.contentDescription?.contains(label) == true ||
                                    candidate.findObject(selector) != null)
                        } catch (_: androidx.test.uiautomator.StaleObjectException) { false }
                    }
                return owners.singleOrNull()
            }
            for (match in device.findObjects(selector)) {
                try {
                    var current: UiObject2? = match
                    repeat(6) {
                        val candidate = current ?: return@repeat
                        if (candidate.applicationPackage != context.packageName) {
                            current = null
                            return@repeat
                        }
                        if (candidate.isClickable && !candidate.visibleBounds.isEmpty) return candidate
                        current = candidate.parent
                    }
                } catch (_: androidx.test.uiautomator.StaleObjectException) {
                    // The list may recompose while querying. Search the next fresh node.
                }
            }
            return null
        }
        // Let initial composition/layout settle before scrolling; do not accept a
        // different card or an unrelated clickable node to satisfy the test.
        val initialDeadline = android.os.SystemClock.uptimeMillis() + 5000L
        do {
            findCard()?.let { return it }
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.uptimeMillis() < initialDeadline)
        for (forward in listOf(false, true)) repeat(12) {
            findCard()?.let { return it }
            if (recordPrimary) {
                val grid = windowNodes(AccessibilityWindowInfo.TYPE_APPLICATION)
                    .filter { it.viewIdResourceName?.substringAfterLast('/') == "FutoxManagerResults" }.singleOrNull()
                if (grid != null) {
                    val scroll = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    grid.performAction(scroll)
                    android.os.SystemClock.sleep(150)
                }
            } else {
                val width = device.displayWidth
                val height = device.displayHeight
                val low = height * 4 / 5
                val high = height / 3
                device.swipe(width / 2, if (forward) low else high, width / 2, if (forward) high else low, 20)
            }
        }
        return requireNotNull(findCard()) { "Required labeled clickable card missing; " + windowSummary() }
    }

    private fun assertTouchTarget(control: UiObject2) {
        val minimum = (48 * context.resources.displayMetrics.density).roundToInt()
        assertTrue("Action target is clickable", control.isClickable)
        val bounds = control.visibleBounds
        assertTrue("Action target width", bounds.width() >= minimum)
        assertTrue("Action target height", bounds.height() >= minimum)
    }

    @Test fun sharedStickerPreviewCacheIntegrityAndRevocation() {
        // Synthetic fixture, large enough to request distinct sampled sizes.
        val source = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        val bytes = try {
            val random = SecureRandom()
            source.setPixels(IntArray(192 * 192) { random.nextInt() or 0xff000000.toInt() }, 0, 192, 0, 0, 192, 192)
            ByteArrayOutputStream().use { out -> check(source.compress(Bitmap.CompressFormat.PNG, 100, out)); out.toByteArray() }
        } finally { source.recycle() }
        val imported = StickerLibrary.importSticker(context, bytes.inputStream(), "image/png", { true })
        assertFalse(imported.duplicate)
        val record = imported.record
        val original = File(context.noBackupFilesDir, "futox-stickers-v1/${record.id}/original")
        suspend fun load(edge: Int): Bitmap {
            var result: Bitmap? = null
            check(LocalStickers.preview(context, record, edge, { true }) { result = it })
            return requireNotNull(result)
        }
        fun assertEmpty() {
            val snapshot = LocalStickers.previewCacheSnapshot()
            check(snapshot.entries == 0 && snapshot.bytes == 0L)
        }
        try {
            LocalStickers.clearPreviewCache()
            val retained = runBlocking {
                withTimeout(20_000L) {
                    val a = async { load(StickerLimits.THUMBNAIL_EDGE) }
                    val b = async { load(StickerLimits.THUMBNAIL_EDGE) }
                    val first = a.await()
                    check(first === b.await()) // same actual Bitmap, not duplicate decode
                    val detail = load(StickerLimits.PREVIEW_EDGE)
                    check(detail !== first && detail.width > first.width)
                    check(first.width <= StickerLimits.THUMBNAIL_EDGE)
                    val snapshot = LocalStickers.previewCacheSnapshot()
                    check(snapshot.entries == 2 && snapshot.bytes == first.allocationByteCount.toLong() + detail.allocationByteCount)
                    check(snapshot.bytes <= 8L * 1024 * 1024)
                    check(original.readBytes().contentEquals(bytes))
                    // Same length, different bytes: an existing cache hit must not bypass verification.
                    try {
                        original.writeBytes(bytes.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() })
                        check(runCatching { load(StickerLimits.THUMBNAIL_EDGE) }.isFailure)
                    } finally { original.writeBytes(bytes) }
                    check(!first.isRecycled && load(StickerLimits.THUMBNAIL_EDGE) === first)
                    var delivered = false
                    check(runCatching { LocalStickers.preview(context, record, StickerLimits.THUMBNAIL_EDGE, { false }) { delivered = true } }.isFailure)
                    check(!delivered)
                    first
                }
            }
            // Application-level callbacks must clear the shared cache even without an active panel.
            instrumentation.runOnMainSync {
                (context.applicationContext as Application).onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            }
            check(LocalStickers.previewCacheSnapshot().entries == 2)
            instrumentation.runOnMainSync {
                (context.applicationContext as Application).onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            }
            assertEmpty(); check(!retained.isRecycled)
            runBlocking { check(load(StickerLimits.THUMBNAIL_EDGE) !== retained) }
            try {
                device.sleep()
                val deadline = android.os.SystemClock.uptimeMillis() + 5000L
                while (LocalStickers.previewCacheSnapshot().entries != 0 && android.os.SystemClock.uptimeMillis() < deadline) {
                    android.os.SystemClock.sleep(50)
                }
                assertEmpty()
                runBlocking { check(runCatching { load(StickerLimits.THUMBNAIL_EDGE) }.isFailure) }
            } finally { device.wakeUp(); device.executeShellCommand("wm dismiss-keyguard") }
            val deadline = android.os.SystemClock.uptimeMillis() + 5000L
            while (!LocalCollections.unlocked(context) && android.os.SystemClock.uptimeMillis() < deadline) android.os.SystemClock.sleep(50)
            val afterWake = runBlocking { load(StickerLimits.THUMBNAIL_EDGE) }
            check(afterWake !== retained && !afterWake.isRecycled)
            StickerLibrary.delete(context, record, { true })
            assertEmpty()
            runBlocking { check(runCatching { load(StickerLimits.THUMBNAIL_EDGE) }.isFailure) }
            check(!afterWake.isRecycled && !original.exists())
        } finally {
            if (original.exists()) {
                original.writeBytes(bytes)
                StickerLibrary.delete(context, record, { true })
            }
            LocalStickers.clearPreviewCache()
        }
    }

    @Test fun sharedStickerPreviewCacheAcrossSurfaces() {
        val token = "cache" + UUID.randomUUID().toString().replace("-", "").take(8)
        val group = store.create(token)
        var record: StickerRecord? = null
        try {
            val source = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            val bytes = try {
                val random = SecureRandom()
                source.setPixels(IntArray(4096) { random.nextInt() or 0xff000000.toInt() }, 0, 64, 0, 0, 64, 64)
                ByteArrayOutputStream().use { out -> check(source.compress(Bitmap.CompressFormat.PNG, 100, out)); out.toByteArray() }
            } finally { source.recycle() }
            val imported = StickerLibrary.importSticker(context, bytes.inputStream(), "image/png", { true })
            assertFalse(imported.duplicate); record = imported.record
            StickerLibrary.edit(context, imported.record, { true }) {
                it.labelSticker(imported.record.id, token + "a")
                it.add(group, CollectionEntry(CollectionKind.STICKER, imported.record.id))
            }
            LocalStickers.clearPreviewCache()
            fun entry() = LocalStickers.previewCacheEntry(imported.record, StickerLimits.THUMBNAIL_EDGE)
            ActivityScenario.launch<StickerManagerActivity>(privateActivityIntent(StickerManagerActivity::class.java)
                .putExtra("sticker_group", group)).use {
                visibleCard(token + "a", recordPrimary = true)
                val deadline = android.os.SystemClock.uptimeMillis() + 10_000L
                while (entry() == null && android.os.SystemClock.uptimeMillis() < deadline) android.os.SystemClock.sleep(50)
                val managerEntry = requireNotNull(entry())
                withImeEditor {
                    openCollectionSearch(true)
                    searchWithRealKey(token)
                    tap(imeAction(R.string.futox_sticker_panel_done))
                    imeResult { it.isEnabled && it.isClickable && label(it).contains(token + "a") }
                    val limit = android.os.SystemClock.uptimeMillis() + 10_000L
                    while ((entry()?.hits ?: -1) <= managerEntry.hits && android.os.SystemClock.uptimeMillis() < limit) android.os.SystemClock.sleep(50)
                    val keyboardEntry = requireNotNull(entry())
                    check(keyboardEntry.identity === managerEntry.identity && keyboardEntry.hits > managerEntry.hits)
                    check(hostText() == "recipient sentinel ")
                }
            }
        } finally {
            record?.let { StickerLibrary.delete(context, it, { true }) }
            store.delete(group)
            LocalStickers.clearPreviewCache()
        }
    }

    // Existing two-frame GIF fixture with unique comment and explicit frame timing.
    private fun animationFixture(delayCs: Int, cycles: Int = 1): ByteArray {
        require(cycles in 1..16 && delayCs in 1..1200)
        val raw = android.util.Base64.decode("R0lGODlhIAAQAIEAAAD/AAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQBBQABACwAAAAAIAAQAAAIKAADABhIsKDBgwgTKlzIsKHDhxAjSpxIsaLFixgzatzIsaPHjyAhBgQAIfkEAQoAAQAsAAAAACAAEACB/wAAAAAAAAAAAAAACCcAAQgcSLCgwYMIEypcyLChw4cQI0qcSLGixYsYM2rcyLGjx48QAwIAOw==", android.util.Base64.DEFAULT)
        var frames = 0
        for (i in 0 until raw.size - 7) if (raw[i] == 0x21.toByte() && raw[i+1] == 0xf9.toByte() && raw[i+2] == 4.toByte()) {
            raw[i+4] = delayCs.toByte(); raw[i+5] = (delayCs shr 8).toByte(); frames++
        }
        check(frames == 2 && raw.last() == 0x3b.toByte())
        val firstFrame = (0 until raw.size - 2).first { index ->
            raw[index] == 0x21.toByte() && raw[index + 1] == 0xf9.toByte() && raw[index + 2] == 4.toByte()
        }
        val framePair = raw.copyOfRange(firstFrame, raw.size - 1)
        val comment = UUID.randomUUID().toString().toByteArray(Charsets.US_ASCII)
        return ByteArrayOutputStream().use { output ->
            output.write(raw, 0, firstFrame)
            repeat(cycles) { output.write(framePair) }
            output.write(byteArrayOf(0x21, 0xfe.toByte(), comment.size.toByte()))
            output.write(comment)
            output.write(byteArrayOf(0, 0x3b))
            output.toByteArray()
        }
    }

    private fun waitPlayback(timeout: Long = 10_000L, condition: () -> Boolean) {
        val deadline = android.os.SystemClock.uptimeMillis() + timeout
        do {
            if (condition()) return
            android.os.SystemClock.sleep(50)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        error("Playback condition did not become true")
    }

    private fun findAnimation(view: View): Animatable? {
        if (view is StickerAnimationView) return view.drawable as? Animatable
        if (view is ViewGroup) for (index in 0 until view.childCount) findAnimation(view.getChildAt(index))?.let { return it }
        return null
    }

    @Test fun stickerManagerAnimationLifecycle() {
        val short = animationFixture(300)
        val long = animationFixture(100, cycles = 12) // 24 real frames, 24 seconds: longer than the hard playback deadline
        val records = mutableListOf<StickerRecord>()
        fun import(bytes: ByteArray): StickerRecord = StickerLibrary.importSticker(context, bytes.inputStream(), "image/gif", { true }).also {
            check(!it.duplicate); records.add(it.record)
        }.record
        fun play() {
            val owner = appAction(R.string.futox_sticker_play)
            check(owner.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        fun activityRoot(scenario: ActivityScenario<StickerManagerActivity>): View {
            var value: View? = null
            scenario.onActivity { value = it.window.decorView }
            return requireNotNull(value)
        }
        fun running(root: View): Animatable {
            var found: Animatable? = null
            // ActivityScenario.onActivity and UiAutomator click can wait for idle
            // until a finite drawable has already completed. Observe the live view
            // on the main thread without an idle barrier.
            waitPlayback {
                instrumentation.runOnMainSync { found = findAnimation(root)?.takeIf { it.isRunning } }
                found != null
            }
            return requireNotNull(found)
        }
        fun stopped(root: View, record: StickerRecord, previous: Animatable, timeout: Long = 10_000L) {
            waitPlayback(timeout) {
                var released = false
                instrumentation.runOnMainSync { released = !previous.isRunning && findAnimation(root) == null }
                released && !LocalStickers.playbackRequests.hasRequest(record.id)
            }
        }
        try {
            val fast = import(short)
            ActivityScenario.launch<StickerManagerActivity>(privateActivityIntent(StickerManagerActivity::class.java).putExtra("sticker_record", fast.id)).use { scenario ->
                val root = activityRoot(scenario)
                play(); val animation = running(root)
                stopped(root, fast, animation, 9000L) // natural completion, not the 15-second timer
                check(LocalStickers.get(context).read(fast) { it.readBytes() }.contentEquals(short))
            }
            val slow = import(long)
            ActivityScenario.launch<StickerManagerActivity>(privateActivityIntent(StickerManagerActivity::class.java).putExtra("sticker_record", slow.id)).use { scenario ->
                val root = activityRoot(scenario)
                play(); val first = running(root)
                check(appAction(R.string.futox_sticker_stop).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                stopped(root, slow, first)
                play(); val second = running(root); check(first !== second)
                scenario.moveToState(Lifecycle.State.STARTED)
                stopped(root, slow, second)
                scenario.moveToState(Lifecycle.State.RESUMED)
                val started = android.os.SystemClock.uptimeMillis()
                play(); val timed = running(root)
                stopped(root, slow, timed, StickerAnimationPlan.MAX_PLAYBACK_MS + 4000L)
                check(android.os.SystemClock.uptimeMillis() - started in 13_000L..19_000L)
                check(LocalStickers.get(context).read(slow) { it.readBytes() }.contentEquals(long))
            }
        } finally { records.forEach { StickerLibrary.delete(context, it, { true }) } }
    }

    @OptIn(DebugOnly::class)
    @Test fun stickerImeAnimationLifecycle() {
        val token = "animate" + UUID.randomUUID().toString().replace("-", "").take(8)
        val bytes = animationFixture(100, cycles = 12)
        val imported = StickerLibrary.importSticker(context, bytes.inputStream(), "image/gif", { true })
        check(!imported.duplicate)
        val record = imported.record
        try {
            StickerLibrary.edit(context, record, { true }) { it.labelSticker(record.id, token + "a") }
            withImeEditor {
                openCollectionSearch(true)
                searchWithRealKey(token)
                tap(imeAction(R.string.futox_sticker_panel_done))
                fun openPreview() { tap(imeResult { it.isEnabled && it.isClickable && label(it).contains(token + "a") }) }
                fun currentAnimation(): Animatable? {
                    var found: Animatable? = null
                    instrumentation.runOnMainSync {
                        UixManagerInstanceForDebug?.debugLatinIME()?.window?.window?.decorView?.let { found = findAnimation(it) }
                    }
                    return found
                }
                fun play(): Animatable {
                    check(imeAction(R.string.futox_sticker_panel_play).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    var found: Animatable? = null
                    waitPlayback {
                        instrumentation.runOnMainSync {
                            found = UixManagerInstanceForDebug?.debugLatinIME()?.window?.window?.decorView?.let(::findAnimation)?.takeIf { it.isRunning }
                        }
                        found != null
                    }
                    check(LocalStickers.playbackRequests.hasRequest(record.id))
                    imeAction(R.string.futox_sticker_panel_stop)
                    return requireNotNull(found)
                }
                fun stopped(previous: Animatable) {
                    waitPlayback {
                        var running = true
                        instrumentation.runOnMainSync { running = previous.isRunning }
                        !running && currentAnimation() == null && !LocalStickers.playbackRequests.hasRequest(record.id)
                    }
                    check(hostText() == "recipient sentinel ")
                }
                openPreview(); val first = play()
                tap(imeAction(R.string.futox_sticker_panel_stop)); stopped(first)
                val second = play(); check(first !== second)
                tap(imeAction(R.string.futox_sticker_panel_back)); stopped(second)
                openPreview(); val third = play()
                // Switching the actual recipient terminates the private action before a successor can play.
                val recipient = awaitEditor { it.privateConnection == null }
                check(withNativeRecipient("multi lines send") { other -> other.requestFocus() })
                check(withNativeRecipient("multi lines send") { other -> other.isFocused })
                awaitEditor { it.epoch != recipient.epoch && it.privateConnection == null }
                stopped(third)
                check(hostText() == "recipient sentinel ")
                check(LocalStickers.get(context).read(record) { it.readBytes() }.contentEquals(bytes))
            }
        } finally { StickerLibrary.delete(context, record, { true }) }
    }

    @OptIn(DebugOnly::class)
    @Test fun stickerDocumentPickerRejectsObsoleteResult() {
        fun choose() = appAction(R.string.futox_import_choose)
        val before = StickerLibrary.catalog(context).records.map { it.id }
        ActivityScenario.launch<org.futo.inputmethod.latin.uix.stickers.StickerImportActivity>(
            privateActivityIntent(org.futo.inputmethod.latin.uix.stickers.StickerImportActivity::class.java)).use { scenario ->
            fun pendingCode(): Int {
                var code: Int? = null
                repeat(40) {
                    scenario.onActivity { code = it.debugPendingDocumentCode() }
                    code?.let { return it }
                    Thread.sleep(100)
                }
                error("Real picker request was not admitted")
            }
            tap(choose())
            val first = pendingCode()
            fun awaitExternalPicker() {
                repeat(50) {
                    device.waitForIdle()
                    val foreground = device.currentPackageName
                    if (foreground != null && foreground != context.packageName) return
                    Thread.sleep(100)
                }
                error("External picker did not appear")
            }
            awaitExternalPicker()
            device.pressBack() // actual framework cancellation, not an injected result
            tap(choose())
            val second = pendingCode()
            check(first != second)
            awaitExternalPicker()
            scenario.onActivity { activity ->
                // Explicit fault injection: simulate a stale successful callback while the
                // second real picker is pending. No URI must be read or review opened.
                activity.debugDeliverDocumentResult(first, android.app.Activity.RESULT_OK,
                    Intent().setData(android.net.Uri.parse("content://obsolete.invalid/never-read")))
                check(activity.debugPendingDocumentCode() == second)
            }
            device.pressBack()
            choose() // Observe the enabled action owner after framework cancellation.
            scenario.onActivity { check(it.debugPendingDocumentCode() == null) }
            assertTrue(StickerLibrary.catalog(context).records.map { it.id } == before)
        }
    }

    private fun awaitDocumentPicker() {
        repeat(50) {
            device.waitForIdle()
            val foreground = device.currentPackageName
            if (foreground != null && foreground != context.packageName) return
            Thread.sleep(100)
        }
        error("External picker did not appear")
    }

    @OptIn(DebugOnly::class)
    @Test fun sequenceDocumentPickerCancellationAndStaleResults() {
        val fixture = store.createSequence("Picker fixture", "Picker " + UUID.randomUUID(), null)
        val before = store.library()
        try {
            ActivityScenario.launch<SequenceManagerActivity>(privateActivityIntent(SequenceManagerActivity::class.java)).use { scenario ->
                fun code(): Int {
                    repeat(40) {
                        var value: Int? = null
                        scenario.onActivity { value = it.debugPendingDocumentCode() }
                        value?.let { return it }; Thread.sleep(100)
                    }
                    error("Sequence picker not admitted")
                }
                fun openMenu() { node(By.desc(context.getString(R.string.futox_seq_manage)).enabled(true)).click() }
                openMenu()
                node(By.text(context.getString(R.string.resource_importer_import_button))).click()
                node(By.text("TXT · " + context.getString(R.string.language_settings_import_resource_from_file))).click()
                val first = code(); awaitDocumentPicker(); device.pressBack()
                openMenu()
                node(By.textStartsWith(context.getString(R.string.futox_seq_export) + " (")).click()
                node(By.text("JSON")).click()
                val second = code(); check(first != second); awaitDocumentPicker()
                scenario.onActivity {
                    it.debugDeliverDocumentResult(first, android.app.Activity.RESULT_OK,
                        Intent().setData(android.net.Uri.parse("content://obsolete.invalid/never-read")))
                    check(it.debugPendingDocumentCode() == second)
                }
                device.pressBack()
                node(By.desc(context.getString(R.string.futox_seq_manage)))
                scenario.onActivity { check(it.debugPendingDocumentCode() == null) }
                check(store.library() == before)
            }
        } finally {
            store.library().sequences.firstOrNull { it.id == fixture.id }?.let { store.deleteSequence(it) }
        }
    }

    @OptIn(DebugOnly::class)
    @Test fun backupDocumentPickerCancellationAndStaleResults() {
        val before = store.library()
        ActivityScenario.launch<org.futo.inputmethod.latin.uix.stickers.CollectionBackupActivity>(
            privateActivityIntent(org.futo.inputmethod.latin.uix.stickers.CollectionBackupActivity::class.java)).use { scenario ->
            fun code(): Int {
                repeat(40) {
                    var value: Int? = null
                    scenario.onActivity { value = it.debugPendingDocumentCode() }
                    value?.let { return it }; Thread.sleep(100)
                }
                error("Backup picker not admitted")
            }
            fun enabledAction(resource: Int): AccessibilityNodeInfo {
                val text = context.getString(resource)
                visibleCard(text) // bring the action into the viewport before waiting for admission
                return appAction(resource)
            }
            tap(enabledAction(R.string.futox_backup_restore_action))
            val first = code(); awaitDocumentPicker(); device.pressBack()
            tap(enabledAction(R.string.futox_seq_export))
            withInteractiveWindows {
                val app = AccessibilityWindowInfo.TYPE_APPLICATION
                val confirm = appAction(R.string.futox_seq_export)
                check(confirm.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            val second = code(); check(first != second); awaitDocumentPicker()
            scenario.onActivity {
                it.debugDeliverDocumentResult(first, android.app.Activity.RESULT_OK,
                    Intent().setData(android.net.Uri.parse("content://obsolete.invalid/never-read")))
                check(it.debugPendingDocumentCode() == second)
            }
            device.pressBack()
            visibleCard(context.getString(R.string.futox_backup_restore_action))
            scenario.onActivity { check(it.debugPendingDocumentCode() == null) }
            check(store.library() == before)
        }
    }

    @Test fun privateDocumentProviderTransfersAndRevocation() {
        val resolver = context.contentResolver
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        val root = android.net.Uri.parse("content://" + LifecycleDocumentFixtureProvider.AUTHORITY)
        val tokens = mutableListOf<String>()
        fun newToken() = UUID.randomUUID().toString().also { tokens.add(it) }
        fun uri(token: String, kind: String) = root.buildUpon().appendPath(token).appendPath(kind).build()
        fun status(token: String, method: String = "status") = requireNotNull(resolver.call(root, method, token, null))
        fun await(predicate: () -> Boolean) {
            for (attempt in 0 until 100) { if (predicate()) return; Thread.sleep(50) }
            error("Provider fixture did not reach the expected state")
        }
        try {
            val normal = newToken(); val io = PrivateDocumentIO()
            val bytes = io.read(resolver, uri(normal, "read"), { true }) { it.readBytes() }
            check(bytes.contentEquals(LifecycleDocumentFixtureProvider.FIXTURE))
            io.write(resolver, uri(normal, "write"), { true }) { it.write(bytes); it.flush() }
            check(io.read(resolver, uri(normal, "readback"), { true }) { it.readBytes() }.contentEquals(bytes))
            io.revoke()
            for (kind in listOf("open-block", "read-block", "write-block")) {
                val token = newToken(); val scope = PrivateDocumentIO()
                val live = java.util.concurrent.atomic.AtomicBoolean(true)
                val entered = java.util.concurrent.CountDownLatch(1)
                val operation = executor.submit<Boolean> {
                    runCatching {
                        if (kind == "write-block") scope.write(resolver, uri(token, kind), live::get) {
                            entered.countDown(); it.write(ByteArray(1024 * 1024)); it.flush()
                        } else scope.read(resolver, uri(token, kind), live::get) {
                            entered.countDown(); it.read()
                        }
                    }.isFailure
                }
                try {
                    await { status(token).getBoolean("opened") }
                    if (kind != "open-block") check(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    check(!operation.isDone)
                    instrumentation.runOnMainSync { live.set(false); scope.revoke() }
                    if (kind == "open-block") await { status(token).getBoolean("cancelled") }
                    // Descriptor close/cancellation may not interrupt an already executing platform pipe syscall.
                    // Release the synthetic peer after revocation and require rejection of the late result.
                    status(token, "release")
                    check(operation.get(10, java.util.concurrent.TimeUnit.SECONDS))
                    check(runCatching { scope.read(resolver, uri(token, "read"), { true }) { it.read() } }.isFailure)
                } finally { live.set(false); scope.revoke(); status(token, "release"); operation.cancel(true) }
            }
        } finally {
            executor.shutdownNow()
            tokens.forEach { runCatching { status(it, "cleanup") } }
        }
    }

    @Test fun privateActivityRecreationDiscardsDraft() {
        val marker = "Recreation fixture " + UUID.randomUUID().toString().take(8)
        val before = store.library()
        val intent = privateActivityIntent(SequenceManagerActivity::class.java)
            .putExtra(SequenceManagerActivity.EXTRA_MODE, SequenceManagerActivity.MODE_NEW)
        ActivityScenario.launch<SequenceManagerActivity>(intent).use { scenario ->
            var original: SequenceManagerActivity? = null
            scenario.onActivity { original = it }
            withInteractiveWindows {
                val app = AccessibilityWindowInfo.TYPE_APPLICATION
                replacePayload(marker)
                windowNode(app) { it.isEditable && it.text?.contains(marker) == true }
            }
            val monitor = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
            val destroyed = java.util.concurrent.CountDownLatch(1)
            val successor = java.util.concurrent.atomic.AtomicReference<android.app.Activity?>()
            val callback = androidx.test.runner.lifecycle.ActivityLifecycleCallback { activity, stage ->
                if (activity is SequenceManagerActivity && activity !== original) {
                    if (stage == androidx.test.runner.lifecycle.Stage.CREATED) successor.set(activity)
                    if (stage == androidx.test.runner.lifecycle.Stage.DESTROYED && successor.get() === activity) destroyed.countDown()
                }
            }
            instrumentation.runOnMainSync { monitor.addLifecycleCallback(callback); requireNotNull(original).recreate() }
            try {
                check(destroyed.await(15, java.util.concurrent.TimeUnit.SECONDS)) { "Recreated private activity did not fail closed" }
                check(successor.get() != null && successor.get() !== original)
                check(store.library() == before)
                check(device.findObject(By.textContains(marker)) == null)
            } finally { instrumentation.runOnMainSync { monitor.removeLifecycleCallback(callback) } }
        }
    }

    @Test fun sequenceDraftSurvivesLiveRotation() {
        val marker = "Rotation fixture " + UUID.randomUUID().toString().take(8)
        val before = store.library().sequences.map { it.id }.toSet()
        val intent = privateActivityIntent(SequenceManagerActivity::class.java)
            .putExtra(SequenceManagerActivity.EXTRA_MODE, SequenceManagerActivity.MODE_NEW)
        try {
            device.setOrientationNatural()
            ActivityScenario.launch<SequenceManagerActivity>(intent).use { scenario ->
                var original: SequenceManagerActivity? = null
                var orientation = 0
                scenario.onActivity { original = it; orientation = it.resources.configuration.orientation }
                withInteractiveWindows {
                    val app = AccessibilityWindowInfo.TYPE_APPLICATION
                    replacePayload(marker)
                    windowNode(app) { it.isEditable && it.text?.contains(marker) == true }
                    device.setOrientationLeft()
                    var changed = false
                    for (attempt in 0 until 50) {
                        scenario.onActivity {
                            check(it === original) { "Geometry-only rotation recreated private activity" }
                            changed = it.resources.configuration.orientation != orientation
                        }
                        if (changed) break
                        Thread.sleep(100)
                    }
                    check(changed) { "Rotation did not change the actual activity configuration" }
                    windowNode(app) { it.isEditable && it.text?.contains(marker) == true }
                    assertTrue(store.library().sequences.map { it.id }.toSet() == before)
                }
            }
        } finally { device.setOrientationNatural(); device.unfreezeRotation() }
    }

    @Test fun collectionFilterSelectionSemantics() {
        val app = AccessibilityWindowInfo.TYPE_APPLICATION
        ActivityScenario.launch<SequenceManagerActivity>(privateActivityIntent(SequenceManagerActivity::class.java)).use {
            withInteractiveWindows {
                fun filter(resource: Int, selected: Boolean) =
                    labeledOwner(app, "filter resource $resource",
                        { exactLabel(it, context.getString(resource)) },
                        { node -> if (node.isCheckable) node.isChecked == selected else node.isSelected == selected })
                composeButton(R.string.futox_seq_all).assertIsDisplayed().assertIsSelected()
                filter(R.string.futox_seq_all, true)
                val favorites = filter(R.string.futox_seq_favorites, false)
                val bounds = Rect().also { favorites.getBoundsInScreen(it) }
                assertTrue("Shared filter target height", bounds.height() >= (48 * context.resources.displayMetrics.density).roundToInt())
                composeButton(R.string.futox_seq_favorites).assertIsDisplayed().assertIsEnabled()
                    .assertIsNotSelected().assertHeightIsAtLeast(48.dp).performClick()
                composeButton(R.string.futox_seq_favorites).assertIsSelected()
                filter(R.string.futox_seq_favorites, true)
                filter(R.string.futox_seq_all, false)
                composeButton(R.string.futox_seq_all).assertIsNotSelected().performClick()
                composeButton(R.string.futox_seq_all).assertIsSelected()
                filter(R.string.futox_seq_all, true)
            }
        }
    }

    @Test fun sequenceCreateEntryPoints() {
        val token = "Create fixture " + UUID.randomUUID().toString().take(8)
        val group = store.create(token)
        val app = AccessibilityWindowInfo.TYPE_APPLICATION
        try {
            for (direct in listOf(true, false)) {
                val before = store.library()
                val intent = privateActivityIntent(SequenceManagerActivity::class.java)
                    .putExtra(SequenceManagerActivity.EXTRA_COLLECTION, group)
                if (direct) intent.putExtra(SequenceManagerActivity.EXTRA_MODE, SequenceManagerActivity.MODE_NEW)
                ActivityScenario.launch<SequenceManagerActivity>(intent).use {
                    withInteractiveWindows {
                        if (!direct) composeButton(R.string.futox_seq_new).assertIsDisplayed()
                            .assertIsEnabled().performClick()
                        replacePayload("$token $direct")
                        windowNode(app) { n -> n.isEditable && n.text?.contains("$token $direct") == true }
                        // Opening or editing a draft must not implicitly persist it.
                        check(store.library() == before)
                        // Scroll to the actual Save/Cancel controls even on a compact screen.
                        val action = if (direct) R.string.futox_editor_save else android.R.string.cancel
                        composeButton(action).performScrollTo().assertIsDisplayed()
                            .assertIsEnabled().performClick()
                        composeNode(hasText(context.getString(R.string.futox_seq_title))).assertIsDisplayed()
                        if (direct) {
                            val created = store.library().sequences.single { it.text == "$token true" }
                            check(store.library().collections.single { it.id == group }.entries.contains(created.entry))
                        } else check(store.library() == before)
                    }
                }
            }
        } finally {
            store.library().sequences.filter { it.text == "$token true" || it.text == "$token false" }
                .forEach { store.deleteSequence(it) }
            store.delete(group)
        }
    }

    @Test fun collectionEditorSelectionAndDisabledSave() {
        val app = AccessibilityWindowInfo.TYPE_APPLICATION
        val marker = "Visual fixture " + UUID.randomUUID().toString().take(8)
        val before = store.library().sequences.map { it.id }.toSet()
        val intent = privateActivityIntent(SequenceManagerActivity::class.java)
            .putExtra(SequenceManagerActivity.EXTRA_MODE, SequenceManagerActivity.MODE_NEW)
        ActivityScenario.launch<SequenceManagerActivity>(intent).use {
            withInteractiveWindows {
                fun save(enabled: Boolean): SemanticsNodeInteraction {
                    val control = composeButton(R.string.futox_editor_save).performScrollTo().assertIsDisplayed()
                    return if (enabled) control.assertIsEnabled() else control.assertIsNotEnabled()
                }
                save(false).performTouchInput { click() } // Real tap must not dispatch a disabled callback.
                save(false)
                assertTrue(store.library().sequences.map { it.id }.toSet() == before)
                replacePayload(marker)
                val filled = windowNode(app) { it.isEditable && it.text?.contains(marker) == true }
                assertTrue(filled.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, android.os.Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, marker.length)
                }))
                windowNode(app) { it.isEditable && it.text?.contains(marker) == true &&
                    it.textSelectionStart == 0 && it.textSelectionEnd == marker.length }
                save(true)
                replacePayload("")
                save(false)
                assertTrue(store.library().sequences.map { it.id }.toSet() == before)
            }
        }
    }

    @OptIn(DebugOnly::class)
    @Test fun collectionLocalizedResourceFormatting() {
        val tags = listOf("af", "am", "ar", "as", "az", "be", "bg", "bn", "bs", "ca", "cs", "da",
            "de", "el", "es", "es-AR", "es-ES", "es-MX", "es-US", "et", "eu", "fa", "fi", "fr",
            "fr-CA", "gl", "gu", "he", "hi", "hr", "hu", "hy", "id", "is", "it", "ja",
            "ka", "kk", "km", "kn", "ko", "ky", "lo", "lt", "lv", "mk", "ml", "mn",
            "mr", "ms", "my", "nb", "nb-NO", "ne", "nl", "nn-NO", "or", "pa", "pl", "pt",
            "pt-BR", "pt-PT", "ro", "ru", "si", "sk", "sl", "sq", "sr", "sr-Latn", "sv", "sv-SE",
            "sw", "ta", "te", "th", "tl", "tr", "uk", "ur", "uz", "vi", "zh-CN", "zh-HK",
            "zh-TW", "zu")
        val priorityWarnings = intArrayOf(R.string.futox_backup_busy_notice,
            R.string.futox_backup_warning,
            R.string.futox_ig_status_no_fallback,
            R.string.futox_ig_status_result_native_accepted,
            R.string.futox_sticker_batch_delete_confirm,
            R.string.futox_sticker_batch_remove_confirm,
            R.string.futox_sticker_panel_native_note)
        val remainingWarnings = intArrayOf(R.string.futox_backup_cleanup_confirm,
            R.string.futox_backup_export_uncertain,
            R.string.futox_backup_failed,
            R.string.futox_backup_restore_confirm,
            R.string.futox_backup_restore_uncertain,
            R.string.futox_backup_review_notice,
            R.string.futox_ig_status_prepare_failed,
            R.string.futox_ig_status_requirements,
            R.string.futox_ig_status_result_error,
            R.string.futox_ig_status_result_invalid,
            R.string.futox_ig_status_result_rejected,
            R.string.futox_import_review_notice,
            R.string.futox_import_share_notice,
            R.string.futox_import_uncertain_notice,
            R.string.futox_panel_clear_confirm,
            R.string.futox_panel_no_history,
            R.string.futox_sticker_batch_partial,
            R.string.futox_sticker_editor_accepted,
            R.string.futox_sticker_editor_unconfirmed,
            R.string.futox_sticker_pack_delete)
        val allResourceIds = intArrayOf(
            R.string.futox_backup_archive_contents,
            R.string.futox_backup_busy_notice,
            R.string.futox_backup_byte_limit,
            R.string.futox_backup_cleaning,
            R.string.futox_backup_cleanup,
            R.string.futox_backup_cleanup_confirm,
            R.string.futox_backup_counts,
            R.string.futox_backup_discarding,
            R.string.futox_backup_done,
            R.string.futox_backup_export_done,
            R.string.futox_backup_export_uncertain,
            R.string.futox_backup_failed,
            R.string.futox_backup_item_limit,
            R.string.futox_backup_maintenance_title,
            R.string.futox_backup_missing_counts,
            R.string.futox_backup_overview_loading,
            R.string.futox_backup_overview_unavailable,
            R.string.futox_backup_preparing,
            R.string.futox_backup_refresh,
            R.string.futox_backup_restore_action,
            R.string.futox_backup_restore_confirm,
            R.string.futox_backup_restore_uncertain,
            R.string.futox_backup_restoring,
            R.string.futox_backup_review_bytes,
            R.string.futox_backup_review_existing,
            R.string.futox_backup_review_new,
            R.string.futox_backup_review_notice,
            R.string.futox_backup_review_title,
            R.string.futox_backup_storage_scope,
            R.string.futox_backup_storage_title,
            R.string.futox_backup_summary_bytes,
            R.string.futox_backup_summary_counts,
            R.string.futox_backup_title,
            R.string.futox_backup_transfer,
            R.string.futox_backup_transfer_title,
            R.string.futox_backup_verifying,
            R.string.futox_backup_warning,
            R.string.futox_backup_working,
            R.string.futox_backup_writing,
            R.string.futox_editor_invalid,
            R.string.futox_editor_preview,
            R.string.futox_editor_save,
            R.string.futox_ig_status_api,
            R.string.futox_ig_status_build,
            R.string.futox_ig_status_details,
            R.string.futox_ig_status_hide,
            R.string.futox_ig_status_invalid_session,
            R.string.futox_ig_status_media_animated,
            R.string.futox_ig_status_media_dimensions,
            R.string.futox_ig_status_media_format,
            R.string.futox_ig_status_media_ready,
            R.string.futox_ig_status_media_size,
            R.string.futox_ig_status_no_fallback,
            R.string.futox_ig_status_not_advertised,
            R.string.futox_ig_status_not_instagram,
            R.string.futox_ig_status_prepare_failed,
            R.string.futox_ig_status_ready,
            R.string.futox_ig_status_requirements,
            R.string.futox_ig_status_result_error,
            R.string.futox_ig_status_result_invalid,
            R.string.futox_ig_status_result_native_accepted,
            R.string.futox_ig_status_result_rejected,
            R.string.futox_ig_status_result_unsupported,
            R.string.futox_ig_status_reviewed_version,
            R.string.futox_ig_status_stale,
            R.string.futox_ig_status_standard_api,
            R.string.futox_ig_status_standard_editor,
            R.string.futox_ig_status_standard_exact,
            R.string.futox_ig_status_standard_format,
            R.string.futox_ig_status_standard_mime,
            R.string.futox_ig_status_standard_profile,
            R.string.futox_ig_status_title,
            R.string.futox_import_choose,
            R.string.futox_import_choose_notice,
            R.string.futox_import_confirm,
            R.string.futox_import_destination,
            R.string.futox_import_existing,
            R.string.futox_import_missing_pack,
            R.string.futox_import_no_pack,
            R.string.futox_import_not_attempted,
            R.string.futox_import_progress,
            R.string.futox_import_remaining,
            R.string.futox_import_result,
            R.string.futox_import_review,
            R.string.futox_import_review_notice,
            R.string.futox_import_running,
            R.string.futox_import_share_notice,
            R.string.futox_import_share_title,
            R.string.futox_import_stop,
            R.string.futox_import_stopping,
            R.string.futox_import_title,
            R.string.futox_import_uncertain_notice,
            R.string.futox_import_unconfirmed,
            R.string.futox_panel_clear_confirm,
            R.string.futox_panel_clear_search,
            R.string.futox_panel_empty,
            R.string.futox_panel_finish_search,
            R.string.futox_panel_history_failed,
            R.string.futox_panel_insert,
            R.string.futox_panel_no_history,
            R.string.futox_panel_results,
            R.string.futox_panel_retry,
            R.string.futox_panel_unavailable,
            R.string.futox_seq_all,
            R.string.futox_seq_collections,
            R.string.futox_seq_duplicate,
            R.string.futox_seq_export,
            R.string.futox_seq_favorites,
            R.string.futox_seq_label,
            R.string.futox_seq_manage,
            R.string.futox_seq_move,
            R.string.futox_seq_new,
            R.string.futox_seq_share,
            R.string.futox_seq_text,
            R.string.futox_seq_title,
            R.string.futox_sticker_animation_unavailable,
            R.string.futox_sticker_batch_actions,
            R.string.futox_sticker_batch_add,
            R.string.futox_sticker_batch_delete_confirm,
            R.string.futox_sticker_batch_favorite,
            R.string.futox_sticker_batch_partial,
            R.string.futox_sticker_batch_remove,
            R.string.futox_sticker_batch_remove_confirm,
            R.string.futox_sticker_batch_unfavorite,
            R.string.futox_sticker_details,
            R.string.futox_sticker_editor_accepted,
            R.string.futox_sticker_editor_unconfirmed,
            R.string.futox_sticker_media_info,
            R.string.futox_sticker_order_default,
            R.string.futox_sticker_order_format,
            R.string.futox_sticker_order_size,
            R.string.futox_sticker_pack_count,
            R.string.futox_sticker_pack_delete,
            R.string.futox_sticker_panel_animated,
            R.string.futox_sticker_panel_back,
            R.string.futox_sticker_panel_clear,
            R.string.futox_sticker_panel_count,
            R.string.futox_sticker_panel_done,
            R.string.futox_sticker_panel_empty,
            R.string.futox_sticker_panel_finish_search,
            R.string.futox_sticker_panel_native_note,
            R.string.futox_sticker_panel_native_ready,
            R.string.futox_sticker_panel_native_send,
            R.string.futox_sticker_panel_native_unavailable,
            R.string.futox_sticker_panel_no_editor,
            R.string.futox_sticker_panel_play,
            R.string.futox_sticker_panel_preview,
            R.string.futox_sticker_panel_standard_ready,
            R.string.futox_sticker_panel_standard_unavailable,
            R.string.futox_sticker_panel_stop,
            R.string.futox_sticker_play,
            R.string.futox_sticker_select,
            R.string.futox_sticker_select_all,
            R.string.futox_sticker_selected,
            R.string.futox_sticker_send,
            R.string.futox_sticker_sort,
            R.string.futox_sticker_stop,
            R.string.futox_sticker_tags,
            R.string.futox_sticker_title,
            R.string.futox_sticker_unsupported,
        )
        // Exact accepted shared words, not blanket exceptions to fallback detection.
        val sharedTerms = mapOf(
            "az" to mapOf(
                R.string.futox_sticker_order_format to "Format",
            ),
            "sr-Latn" to mapOf(
                R.string.futox_sticker_order_format to "Format",
            ),
            "bs" to mapOf(
                R.string.futox_sticker_order_format to "Format",
            ),
            "ca" to mapOf(
                R.string.futox_seq_text to "Text",
                R.string.futox_sticker_order_format to "Format",
            ),
            "cs" to mapOf(
                R.string.futox_seq_text to "Text",
            ),
            "da" to mapOf(
                R.string.futox_import_destination to "Destination: %1\$s",
                R.string.futox_sticker_order_format to "Format",
            ),
            "de" to mapOf(
                R.string.futox_seq_text to "Text",
                R.string.futox_sticker_order_format to "Format",
            ),
            "es" to mapOf(
                R.string.futox_sticker_pack_count to "Stickers: %1\$d",
                R.string.futox_sticker_panel_count to "Stickers: %1\$d",
                R.string.futox_sticker_title to "Stickers",
            ),
            "es-AR" to mapOf(
                R.string.futox_sticker_pack_count to "Stickers: %1\$d",
                R.string.futox_sticker_panel_count to "Stickers: %1\$d",
                R.string.futox_sticker_title to "Stickers",
            ),
            "es-ES" to mapOf(
                R.string.futox_sticker_pack_count to "Stickers: %1\$d",
                R.string.futox_sticker_panel_count to "Stickers: %1\$d",
                R.string.futox_sticker_title to "Stickers",
            ),
            "es-MX" to mapOf(
                R.string.futox_sticker_pack_count to "Stickers: %1\$d",
                R.string.futox_sticker_panel_count to "Stickers: %1\$d",
                R.string.futox_sticker_title to "Stickers",
            ),
            "es-US" to mapOf(
                R.string.futox_sticker_pack_count to "Stickers: %1\$d",
                R.string.futox_sticker_panel_count to "Stickers: %1\$d",
                R.string.futox_sticker_title to "Stickers",
            ),
            "fr" to mapOf(
                R.string.futox_seq_collections to "Collections",
                R.string.futox_sticker_order_format to "Format",
            ),
            "fr-CA" to mapOf(
                R.string.futox_seq_collections to "Collections",
                R.string.futox_sticker_order_format to "Format",
            ),
            "hr" to mapOf(
                R.string.futox_sticker_order_format to "Format",
            ),
            "id" to mapOf(
                R.string.futox_seq_label to "Label",
                R.string.futox_sticker_order_format to "Format",
            ),
            "ms" to mapOf(
                R.string.futox_seq_label to "Label",
                R.string.futox_sticker_order_format to "Format",
            ),
            "nb" to mapOf(
                R.string.futox_sticker_order_format to "Format",
            ),
            "nb-NO" to mapOf(
                R.string.futox_sticker_order_format to "Format",
            ),
            "nl" to mapOf(
                R.string.futox_seq_label to "Label",
                R.string.futox_sticker_pack_count to "Stickers: %1\$d",
                R.string.futox_sticker_panel_count to "Stickers: %1\$d",
                R.string.futox_sticker_title to "Stickers",
            ),
            "nn-NO" to mapOf(
                R.string.futox_sticker_order_format to "Format",
            ),
            "pl" to mapOf(
                R.string.futox_sticker_order_format to "Format",
            ),
            "ro" to mapOf(
                R.string.futox_seq_text to "Text",
                R.string.futox_sticker_order_format to "Format",
            ),
            "sk" to mapOf(
                R.string.futox_seq_text to "Text",
            ),
            "sv" to mapOf(
                R.string.futox_import_destination to "Destination: %1\$s",
                R.string.futox_seq_text to "Text",
                R.string.futox_sticker_order_format to "Format",
            ),
            "sv-SE" to mapOf(
                R.string.futox_import_destination to "Destination: %1\$s",
                R.string.futox_seq_text to "Text",
                R.string.futox_sticker_order_format to "Format",
            ),
            "tl" to mapOf(
                R.string.futox_seq_label to "Label",
                R.string.futox_sticker_order_format to "Format",
            ),
            "uz" to mapOf(
                R.string.futox_sticker_order_format to "Format",
            ),
        )
        // Every formatted key is exercised with distinguishable values of the correct type.
        val formatArgs = mapOf(
            R.string.futox_backup_byte_limit to arrayOf<Any>("sample-1-ملف_😀", "sample-2-ملف_😀"),
            R.string.futox_backup_counts to arrayOf<Any>(123, 456, 789, 2048),
            R.string.futox_backup_item_limit to arrayOf<Any>(123, 456),
            R.string.futox_backup_missing_counts to arrayOf<Any>(123, 456, 789),
            R.string.futox_backup_review_bytes to arrayOf<Any>("sample-1-ملف_😀"),
            R.string.futox_backup_review_existing to arrayOf<Any>(123),
            R.string.futox_backup_review_new to arrayOf<Any>(123, 456, 789),
            R.string.futox_backup_summary_bytes to arrayOf<Any>("sample-1-ملف_😀"),
            R.string.futox_backup_summary_counts to arrayOf<Any>(123, 456, 789),
            R.string.futox_backup_transfer to arrayOf<Any>("sample-1-ملف_😀", "sample-2-ملف_😀"),
            R.string.futox_ig_status_reviewed_version to arrayOf<Any>("sample-1-ملف_😀"),
            R.string.futox_import_confirm to arrayOf<Any>(123),
            R.string.futox_import_destination to arrayOf<Any>("sample-1-ملف_😀"),
            R.string.futox_import_progress to arrayOf<Any>(123, 456),
            R.string.futox_import_review to arrayOf<Any>(123),
            R.string.futox_panel_results to arrayOf<Any>(123),
            R.string.futox_sticker_batch_delete_confirm to arrayOf<Any>(123),
            R.string.futox_sticker_batch_partial to arrayOf<Any>(123, 456),
            R.string.futox_sticker_batch_remove_confirm to arrayOf<Any>(123),
            R.string.futox_sticker_media_info to arrayOf<Any>("sample-1-ملف_😀", 456, 789, 2048, 1011),
            R.string.futox_sticker_pack_count to arrayOf<Any>(123),
            R.string.futox_sticker_panel_count to arrayOf<Any>(123),
            R.string.futox_sticker_selected to arrayOf<Any>(123),
        )
        val english = context.createConfigurationContext(android.content.res.Configuration(context.resources.configuration).apply {
            setLocale(java.util.Locale.ENGLISH)
        })
        for (tag in tags) {
            val locale = java.util.Locale.forLanguageTag(tag)
            val localized = context.createConfigurationContext(android.content.res.Configuration(context.resources.configuration).apply { setLocale(locale) })
            val rtl = tag in listOf("ar", "he", "fa", "ur")
            assertTrue("Layout direction for $tag", localized.resources.configuration.layoutDirection == if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
            assertTrue("Exact collection resource roster", allResourceIds.size == 160 && allResourceIds.toSet().size == 160)
            val shared = sharedTerms[tag].orEmpty()
            for (id in allResourceIds) {
                val raw = localized.getText(id).toString()
                val source = english.getText(id).toString()
                val sharedValue = shared[id]
                assertTrue("Non-empty resource $id for $tag", raw.isNotBlank())
                if (sharedValue != null) {
                    assertTrue("Exact shared term $id for $tag", raw == sharedValue && source == sharedValue)
                } else {
                    assertTrue("Localized resource $id for $tag", raw != source)
                }
            }
            for ((id, args) in formatArgs) {
                val formatted = localized.getString(id, *args)
                for (arg in args) {
                    val expected = if (arg is Int) String.format(locale, "%d", arg) else arg.toString()
                    assertTrue("Argument retained for $tag / $id / $expected", formatted.contains(expected))
                }
            }
            val expectedWarnings = priorityWarnings + remainingWarnings
            for (id in expectedWarnings) {
                assertTrue("Localized warning $id for $tag",
                    localized.getString(id) != english.getString(id))
            }
            for (count in listOf(0, 1, 2, 2048)) {
                for (id in intArrayOf(R.string.futox_sticker_batch_delete_confirm, R.string.futox_sticker_batch_remove_confirm)) {
                    val formatted = localized.getString(id, count)
                    assertTrue("Count retained for $tag / $id / $count", formatted.contains(String.format(locale, "%d", count)))
                }
            }
            val detail = localized.getString(R.string.futox_sticker_media_info, "PNG", 123, 456, 789, 1)
            assertTrue("Dimensions are directionally isolated for $tag", detail.contains('\u2066') && detail.contains('\u2069') && detail.indexOf('\u2066') < detail.indexOf('×') && detail.indexOf('×') < detail.indexOf('\u2069'))
            val destination = "Test-ملف_123.png 😀"
            assertTrue(localized.getString(R.string.futox_import_destination, destination).contains(destination))
        }
    }

    @OptIn(DebugOnly::class)
    @Test fun privateSearchRtlDirectionAndQueryIntegrity() {
        // Exercise the production UI-locale update entrypoint on the installed IME.
        // This does not claim physical subtype switching or TalkBack qualification.
        for ((tag, sticker) in listOf("ar" to true, "he" to false, "fa" to true, "ur" to false)) withImeEditor {
            var previous: java.util.Locale? = null
            val locale = java.util.Locale.forLanguageTag(tag)
            fun labelFor(resource: Int): String {
                var value: String? = null
                instrumentation.runOnMainSync {
                    val ime = requireNotNull(UixManagerInstanceForDebug).debugLatinIME()
                    val config = android.content.res.Configuration(ime.resources.configuration).apply { setLocale(locale) }
                    value = ime.createConfigurationContext(config).getString(resource)
                }
                return requireNotNull(value)
            }
            fun action(resource: Int): AccessibilityNodeInfo = imeAction(resource, labelFor(resource))
            try {
                android.util.Log.i("FutoXCollectionScenario", "rtl=$tag stage=configure")
                instrumentation.runOnMainSync {
                    val manager = requireNotNull(UixManagerInstanceForDebug)
                    previous = manager.debugLatinIME().resources.configuration.locales[0]
                    manager.updateLocale(locale)
                }
                android.util.Log.i("FutoXCollectionScenario", "rtl=$tag stage=open")
                val resource = if (sticker) R.string.futox_sticker_title else R.string.action_emoji_title
                openAction(resource, ::labelFor)
                if (!sticker) tap(action(R.string.futox_seq_title))
                tap(action(if (sticker) R.string.settings_search_menu_title else R.string.label_search_key))
                android.util.Log.i("FutoXCollectionScenario", "rtl=$tag stage=editor")
                val hint = labelFor(R.string.settings_search_menu_title)
                val field = imeNode { it.isEditable && it.isFocused && it.hintText?.toString() == hint }
                val owner = awaitEditor { it.privateConnection is ActionEditTextInputConnection }
                var direction: Pair<Int, Int>? = null
                instrumentation.runOnMainSync { direction = (owner.privateConnection as ActionEditTextInputConnection).debugPrivateFieldDirection() }
                assertTrue("Native editor uses RTL and first-strong for $tag", direction == Pair(View.LAYOUT_DIRECTION_RTL, View.TEXT_DIRECTION_FIRST_STRONG))
                val mixed = when (tag) { "ar" -> "ملف"; "he" -> "קובץ"; "fa" -> "پرونده"; else -> "فائل" } + " PNG-123 😀"
                setNodeText(field, mixed)
                assertPrivateQuery(mixed)
                val back = action(R.string.keyboard_actionbar_return_from_action_window_talkback)
                val backBounds = Rect().also(back::getBoundsInScreen)
                val fieldBounds = Rect().also(field::getBoundsInScreen)
                assertTrue("Collection back is on the RTL side", backBounds.centerX() > fieldBounds.centerX())
                tap(action(if (sticker) R.string.futox_sticker_panel_done else R.string.label_done_key))
                awaitEditor { it.privateConnection == null }
                assertRevoked(requireNotNull(owner.privateConnection))
                assertTrue(hostText() == "recipient sentinel ")
                android.util.Log.i("FutoXCollectionScenario", "rtl=$tag stage=verified")
            } finally {
                instrumentation.runOnMainSync {
                    UixManagerInstanceForDebug?.let { manager -> manager.closeActionWindow(); previous?.let { manager.updateLocale(it) } }
                }
            }
        }
    }

    @OptIn(DebugOnly::class)
    @Test fun privateSearchAppliedSelectionPalette() {
        for (sticker in listOf(false, true)) withImeEditor {
            openCollectionSearch(sticker)
            val owner = awaitEditor { it.privateConnection is ActionEditTextInputConnection }
            setNodeText(searchField(), "visual fixture")
            assertTrue(searchField().performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, android.os.Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, 6)
            }))
            imeNode { it.isEditable && it.textSelectionStart == 0 && it.textSelectionEnd == 6 }
            var applied: Triple<Int, Int, Int>? = null
            instrumentation.runOnMainSync {
                applied = (owner.privateConnection as ActionEditTextInputConnection).debugPrivateFieldColors()
            }
            val (fill, ink, highlight) = requireNotNull(applied)
            assertTrue(CollectionContrast.ratio(ink, fill) >= 4.5)
            assertTrue(CollectionContrast.ratio(ink, highlight) >= 4.5)
            assertTrue(CollectionContrast.ratio(highlight, fill) >= 3.0)
            assertTrue(hostText() == "recipient sentinel ")
        }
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
            val intent = privateActivityIntent(SequenceManagerActivity::class.java)
                .putExtra(SequenceManagerActivity.EXTRA_COLLECTION, group)
            ActivityScenario.launch<SequenceManagerActivity>(intent).use {
                val action = visibleCard(first.label, recordPrimary = true)
                assertTouchTarget(action)
                assertTouchTarget(describedOwner("${context.getString(R.string.futox_seq_manage)}: ${first.label}"))
                composeNode(hasText(first.label) and hasClickAction()).assertIsDisplayed()
                    .assertIsEnabled().performClick()
                composeNode(hasText(context.getString(R.string.user_dict_settings_context_menu_edit_title))).assertIsDisplayed()
                store.reorderEntry(group, first.entry, created.lastIndex)
                check(store.library().query(SequenceFilter.COLLECTION, group).last().id == first.id)
                val hadKeyboard = windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).isNotEmpty()
                device.pressBack()
                completeBackIfKeyboardDismissed(hadKeyboard, R.string.user_dict_settings_context_menu_edit_title)
                recordOwner(first.label) { it.isFocused }
                visibleCard(first.label, recordPrimary = true)
                composeNode(hasText(first.label) and hasClickAction()).assertIsDisplayed().performClick()
                composeNode(hasText(context.getString(R.string.user_dict_settings_context_menu_edit_title))).assertIsDisplayed()
                store.deleteSequence(first)
                val hadSecondKeyboard = windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).isNotEmpty()
                device.pressBack()
                completeBackIfKeyboardDismissed(hadSecondKeyboard, R.string.user_dict_settings_context_menu_edit_title)
                visibleCard(second.label, recordPrimary = true)
                assertFalse(device.hasObject(By.textContains(first.label)))
                assertFalse(store.library().query(SequenceFilter.COLLECTION, group).any { it.id == first.id })
            }
        } finally {
            created.forEach { record -> store.library().sequences.firstOrNull { it.id == record.id }?.let(store::deleteSequence) }
            store.delete(group)
        }
    }

    private fun withInteractiveWindows(block: () -> Unit) {
        val automation = instrumentation.uiAutomation
        val info = requireNotNull(automation.serviceInfo)
        val flags = info.flags
        try {
            info.flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            automation.serviceInfo = info
            block()
        } finally {
            info.flags = flags
            automation.serviceInfo = info
        }
    }

    private fun withTouchExploration(block: () -> Unit) {
        val automation = instrumentation.uiAutomation
        val info = requireNotNull(automation.serviceInfo)
        val flags = info.flags
        val manager = requireNotNull(context.getSystemService(android.view.accessibility.AccessibilityManager::class.java))
        val previous = manager.isTouchExplorationEnabled
        fun awaitMode(enabled: Boolean) {
            val deadline = android.os.SystemClock.uptimeMillis() + 5000L
            do {
                if (manager.isTouchExplorationEnabled == enabled) return
                android.os.SystemClock.sleep(50)
            } while (android.os.SystemClock.uptimeMillis() < deadline)
            error("Accessibility touch-exploration mode did not settle")
        }
        try {
            info.flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE
            automation.serviceInfo = info
            // Compose's accessibility-focus action requires a real touch-exploration
            // client. Window retrieval alone is not a screen-reader configuration.
            awaitMode(true)
            block()
        } finally {
            info.flags = flags
            automation.serviceInfo = info
            awaitMode(previous)
        }
    }

    // A first system Back can dismiss the IME rather than the editor activity's
    // detail screen. Allow exactly one further Back only after observing that transition.
    // This never scrolls or requests input/accessibility focus after navigation.
    private fun completeBackIfKeyboardDismissed(wasVisible: Boolean, detailTitle: Int) {
        val title = context.getString(detailTitle)
        fun detailVisible() = windowNodes(AccessibilityWindowInfo.TYPE_APPLICATION).any {
            it.viewIdResourceName?.substringAfterLast('/') == "FutoxCollectionTitle" &&
                tree(it).any { child -> exactLabel(child, title) }
        }
        val deadline = android.os.SystemClock.uptimeMillis() + 2500L
        var retried = false
        do {
            if (!detailVisible()) {
                android.os.SystemClock.sleep(150)
                if (!detailVisible()) return
            }
            if (wasVisible && windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).isEmpty() && !retried) {
                check(device.pressBack())
                retried = true
            }
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        // Restoration cases exercise the visible screen's real return action if
        // Back was consumed elsewhere. The dedicated hardware case stays strict.
        if (detailVisible()) {
            val back = labeledOwner(AccessibilityWindowInfo.TYPE_APPLICATION, "collection back", {
                it.viewIdResourceName?.substringAfterLast('/') == "FutoxCollectionBack" &&
                    exactLabel(it, context.getString(R.string.action_keyboard_modes_go_back))
            })
            tap(back)
        }
    }

    private fun assertManagerAutomaticReturn(recordLabel: String, detailTitle: Int, duringDetails: () -> Unit = {}) {
        visibleCard(recordLabel, recordPrimary = true)
        withTouchExploration {
            val card = recordOwner(recordLabel)
            if (!card.isAccessibilityFocused) check(card.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS))
            val focused = recordOwner(recordLabel) { it.isAccessibilityFocused }
            check(focused.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            node(By.text(context.getString(detailTitle)))
            duringDetails()
            val hadKeyboard = windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).isNotEmpty()
            device.pressBack()
            completeBackIfKeyboardDismissed(hadKeyboard, detailTitle)
            // Never force screen-reader focus after navigation. Both observations must succeed.
            recordOwner(recordLabel) { it.isFocused }
            recordOwner(recordLabel) { it.isAccessibilityFocused }
        }
    }

    @Test fun sequenceManagerAutomaticAccessibilityFocusReturn() {
        val token = UUID.randomUUID().toString().take(8)
        val group = store.create("Accessibility return $token")
        val record = store.createSequence("Accessibility $token", "fixture value", group)
        val other = store.createSequence("Other $token", "another value", group)
        try {
            withInteractiveWindows {
                ActivityScenario.launch<SequenceManagerActivity>(privateActivityIntent(SequenceManagerActivity::class.java)
                    .putExtra(SequenceManagerActivity.EXTRA_COLLECTION, group)).use {
                    assertManagerAutomaticReturn(record.label, R.string.user_dict_settings_context_menu_edit_title) {
                        store.reorderEntry(group, record.entry, 1)
                        check(store.library().query(SequenceFilter.COLLECTION, group).last().id == record.id)
                    }
                }
            }
        } finally {
            for (entry in listOf(record, other)) store.library().sequences.firstOrNull { it.id == entry.id }?.let(store::deleteSequence)
            store.delete(group)
        }
    }

    @Test fun stickerManagerAutomaticAccessibilityFocusReturn() {
        val token = "Accessibility " + UUID.randomUUID().toString().take(8)
        val group = store.create(token)
        var record: StickerRecord? = null
        try {
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            val bytes = try {
                val random = SecureRandom()
                bitmap.setPixels(IntArray(1024) { random.nextInt() or 0xff000000.toInt() }, 0, 32, 0, 0, 32, 32)
                ByteArrayOutputStream().use { output -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); output.toByteArray() }
            } finally { bitmap.recycle() }
            val imported = StickerLibrary.importSticker(context, bytes.inputStream(), "image/png", { true })
            assertFalse(imported.duplicate)
            record = imported.record
            StickerLibrary.edit(context, imported.record, { true }) {
                it.labelSticker(imported.record.id, token)
                it.add(group, CollectionEntry(CollectionKind.STICKER, imported.record.id))
            }
            withInteractiveWindows {
                ActivityScenario.launch<StickerManagerActivity>(privateActivityIntent(StickerManagerActivity::class.java)
                    .putExtra("sticker_group", group)).use {
                    assertManagerAutomaticReturn(token, R.string.futox_sticker_details)
                }
            }
        } finally {
            record?.let { StickerLibrary.delete(context, it, { true }) }
            store.delete(group)
        }
    }

    @Test fun sequenceManagerHardwareNavigationAfterReturn() {
        val token = UUID.randomUUID().toString().take(8)
        val group = store.create("Hardware return $token")
        val record = store.createSequence("Hardware $token", "hardware fixture", group)
        try {
            ActivityScenario.launch<SequenceManagerActivity>(privateActivityIntent(SequenceManagerActivity::class.java)
                .putExtra(SequenceManagerActivity.EXTRA_COLLECTION, group)).use {
                visibleCard(record.label, recordPrimary = true).click()
                node(By.text(context.getString(R.string.user_dict_settings_context_menu_edit_title)))
                val hadKeyboard = windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).isNotEmpty()
                device.pressBack()
                if (hadKeyboard && windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).isEmpty() &&
                    windowNodes(AccessibilityWindowInfo.TYPE_APPLICATION).any {
                        exactLabel(it, context.getString(R.string.user_dict_settings_context_menu_edit_title))
                    }) check(device.pressBack())
                recordOwner(record.label) { it.isFocused }
                val favorite = "${context.getString(R.string.futox_sticker_batch_favorite)}: ${record.label}"
                val unfavorite = "${context.getString(R.string.futox_sticker_batch_unfavorite)}: ${record.label}"
                val manage = "${context.getString(R.string.futox_seq_manage)}: ${record.label}"
                check(device.pressKeyCode(KeyEvent.KEYCODE_TAB))
                describedOwner(favorite) { it.isFocused }
                check(device.pressKeyCode(KeyEvent.KEYCODE_ENTER))
                describedOwner(unfavorite) { it.isCheckable && it.isChecked }
                assertTrue(store.library().sequences.single { it.id == record.id }.favorite)
                check(device.pressKeyCode(KeyEvent.KEYCODE_TAB))
                describedOwner(manage) { it.isFocused }
                check(device.pressKeyCode(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON))
                describedOwner(unfavorite) { it.isFocused }
                check(device.pressKeyCode(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON))
                recordOwner(record.label) { it.isFocused }
            }
        } finally {
            store.library().sequences.firstOrNull { it.id == record.id }?.let(store::deleteSequence)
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
            ActivityScenario.launch<StickerManagerActivity>(privateActivityIntent(StickerManagerActivity::class.java)
                .putExtra("sticker_group", group)).use {
                val primary = visibleCard(label, recordPrimary = true)
                assertTouchTarget(primary)
                val select = describedOwner("${context.getString(R.string.futox_sticker_select)}: $label")
                assertTouchTarget(select)
                val favorite = describedOwner("${context.getString(R.string.futox_sticker_batch_favorite)}: $label")
                assertTouchTarget(favorite)
                val manage = describedOwner("${context.getString(R.string.futox_seq_manage)}: $label")
                assertTouchTarget(manage)
                // Independent actions must not accidentally invoke the primary preview.
                composeNode(hasContentDescription("${context.getString(R.string.futox_sticker_batch_favorite)}: $label") and hasClickAction())
                    .assertIsDisplayed().assertIsEnabled().performClick()
                // Wait for the independently committed favorite mutation before reading the refreshed card.
                waitPlayback { store.library().stickers.details[imported.record.id]?.favorite == true }
                visibleCard(label, recordPrimary = true)
                val unfavorite = describedOwner("${context.getString(R.string.futox_sticker_batch_unfavorite)}: $label")
                assertTrue("Favorite state is exposed", unfavorite.isCheckable && unfavorite.isChecked)
                composeNode(hasContentDescription("${context.getString(R.string.futox_sticker_batch_unfavorite)}: $label") and hasClickAction())
                    .assertIsDisplayed().performClick()
                waitPlayback { store.library().stickers.details[imported.record.id]?.favorite != true }
                visibleCard(label, recordPrimary = true)
                node(By.descContains("${context.getString(R.string.futox_sticker_batch_favorite)}: $label"))
                val checkbox = describedOwner("${context.getString(R.string.futox_sticker_select)}: $label")
                assertTrue("Selection is independently checkable", checkbox.isCheckable && !checkbox.isChecked)
                val selectMatcher = hasContentDescription("${context.getString(R.string.futox_sticker_select)}: $label") and hasClickAction()
                composeNode(selectMatcher).assertIsDisplayed().performClick()
                describedOwner("${context.getString(R.string.futox_sticker_select)}: $label") { it.isCheckable && it.isChecked }
                composeNode(selectMatcher).assertIsDisplayed().performClick()
                visibleCard(label, recordPrimary = true)
                composeNode(hasText(label) and hasClickAction()).assertIsDisplayed().performClick()
                composeNode(hasText(context.getString(R.string.futox_sticker_details))).assertIsDisplayed()
                device.pressBack()
                recordOwner(label) { it.isFocused }
            }
        } finally {
            record?.let { StickerLibrary.delete(context, it, { true }) }
            store.delete(group)
        }
    }
    /** Exercise the real installed IME against a production settings text editor. The
     * disposable emulator gate selects this IME; restore settings even on assertion failure. */
    private var recipientScenario: ActivityScenario<SettingsActivity>? = null

    private fun withImeEditor(block: () -> Unit) {
        val imm = requireNotNull(context.getSystemService(android.view.inputmethod.InputMethodManager::class.java))
        val ime = imm.inputMethodList.single { it.packageName == context.packageName }.id
        val previous = android.provider.Settings.Secure.getString(context.contentResolver,
            android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)
        require(!previous.isNullOrBlank()) { "No previous IME to restore" }
        val wasEnabled = imm.enabledInputMethodList.any { it.id == ime }
        val favorites = context.getSettingBlocking(FavoriteActions)
        val pinned = context.getSettingBlocking(PinnedActions)
        val scrollIndex = context.getSettingBlocking(ActionBarScrollIndexSetting)
        val scrollOffset = context.getSettingBlocking(ActionBarScrollOffsetSetting)
        val expanded = context.getSettingBlocking(ActionBarExpanded)
        val displayed = context.getSettingBlocking(ActionBarDisplayedSetting)
        val hideWithHardware = context.getSettingBlocking(HideKeyboardWhenHardKeyboardConnected)
        val automation = instrumentation.uiAutomation
        val info = requireNotNull(automation.serviceInfo)
        val previousFlags = info.flags
        try {
            info.flags = previousFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            automation.serviceInfo = info
            context.setSettingBlocking(FavoriteActions.key, "stickers,emoji")
            // Avoid duplicate action bar owners and a persisted offscreen LazyRow.
            context.setSettingBlocking(PinnedActions.key, "")
            context.setSettingBlocking(ActionBarScrollIndexSetting.key, 0)
            context.setSettingBlocking(ActionBarScrollOffsetSetting.key, 0)
            context.setSettingBlocking(ActionBarExpanded.key, true)
            context.setSettingBlocking(ActionBarDisplayedSetting.key, true)
            context.setSettingBlocking(HideKeyboardWhenHardKeyboardConnected.key, false)
            device.executeShellCommand("ime enable $ime")
            device.executeShellCommand("ime set $ime")
            check(android.provider.Settings.Secure.getString(context.contentResolver,
                android.provider.Settings.Secure.DEFAULT_INPUT_METHOD) == ime)
            ActivityScenario.launch<SettingsActivity>(Intent(context, SettingsActivity::class.java)
                .putExtra("navDest", "devtextedit")).use { scenario ->
                // Only fixture initialization uses Espresso. All keyboard actions and
                // recipient continuity assertions below still exercise the real IME.
                onView(allOf(isAssignableFrom(EditText::class.java), withHint("multi lines none"), isDisplayed()))
                    .perform(nativeClick(), replaceText("recipient sentinel "))
                windowNode(AccessibilityWindowInfo.TYPE_APPLICATION) { it.isEditable && it.text?.toString() == "recipient sentinel " }
                // The recipient is the real native EditText on the existing dev
                // settings route. Cursor placement is fixture setup, not the
                // private editor behavior under test. Android 15 may reject the
                // accessibility selection action on this interop node.
                scenario.onActivity { activity ->
                    val editor = requireNotNull(activity.currentFocus as? EditText) {
                        "Recipient fixture did not acquire native editor focus"
                    }
                    check(editor.hint?.toString() == "multi lines none")
                    check(editor.text.toString() == "recipient sentinel ")
                    editor.setSelection(editor.text.length)
                    check(editor.selectionStart == editor.text.length && editor.selectionEnd == editor.text.length)
                }
                windowNode(AccessibilityWindowInfo.TYPE_APPLICATION) {
                    it.isEditable && it.isFocused && it.text?.toString() == "recipient sentinel "
                }
                windowNode(AccessibilityWindowInfo.TYPE_INPUT_METHOD) { it.isVisibleToUser }
                check(recipientScenario == null)
                recipientScenario = scenario
                try { block() } finally { recipientScenario = null }
            }
        } finally {
            device.executeShellCommand("ime set $previous")
            if (!wasEnabled) device.executeShellCommand("ime disable $ime")
            context.setSettingBlocking(FavoriteActions.key, favorites)
            context.setSettingBlocking(PinnedActions.key, pinned)
            context.setSettingBlocking(ActionBarScrollIndexSetting.key, scrollIndex)
            context.setSettingBlocking(ActionBarScrollOffsetSetting.key, scrollOffset)
            context.setSettingBlocking(ActionBarExpanded.key, expanded)
            context.setSettingBlocking(ActionBarDisplayedSetting.key, displayed)
            context.setSettingBlocking(HideKeyboardWhenHardKeyboardConnected.key, hideWithHardware)
            info.flags = previousFlags
            automation.serviceInfo = info
        }
    }

    private fun tree(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (index in 0 until node.childCount) node.getChild(index)?.let { yieldAll(tree(it)) }
    }

    private fun windowNodes(type: Int): List<AccessibilityNodeInfo> =
        instrumentation.uiAutomation.windows.filter { it.type == type }.flatMap { window ->
            window.root?.let { tree(it).filter { n -> n.packageName?.toString() == context.packageName && n.isVisibleToUser }.toList() }.orEmpty()
        }

    private fun windowNode(type: Int, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val deadline = android.os.SystemClock.uptimeMillis() + 30000L
        do {
            windowNodes(type).firstOrNull(predicate)?.let { return it }
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        error("Required visible node missing from window type $type; " + windowSummary())
    }

    private fun imeNode(predicate: (AccessibilityNodeInfo) -> Boolean) = windowNode(AccessibilityWindowInfo.TYPE_INPUT_METHOD, predicate)

    // Scroll only the real results grid, and only for initial discovery.
    // Automatic return/focus assertions deliberately continue using imeNode.
    private fun imeResult(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val type = AccessibilityWindowInfo.TYPE_INPUT_METHOD
        val deadline = android.os.SystemClock.uptimeMillis() + 20000L
        var nextScroll = android.os.SystemClock.uptimeMillis() + 1200L
        var backwards = false
        var attempts = 0
        do {
            val nodes = windowNodes(type)
            val primary = nodes.filter { it.viewIdResourceName?.substringAfterLast('/') == "FutoxImeRecordPrimary" &&
                it.isClickable && it.isEnabled && predicate(it) }
            if (primary.size == 1) return primary.single()
            val now = android.os.SystemClock.uptimeMillis()
            if (now >= nextScroll && attempts < 12) {
                val grid = nodes.filter { it.viewIdResourceName?.substringAfterLast('/') == "FutoxImeResults" }.singleOrNull()
                if (grid != null) {
                    val action = if (backwards) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    if (!grid.performAction(action)) backwards = true
                    attempts++
                }
                nextScroll = now + 650L
            }
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        val remaining = windowNodes(type)
        val grids = remaining.count { it.viewIdResourceName?.substringAfterLast('/') == "FutoxImeResults" }
        val primaries = remaining.count { it.viewIdResourceName?.substringAfterLast('/') == "FutoxImeRecordPrimary" }
        error("Required visible result missing from the private collection grid; grids=$grids primaryActions=$primaries scrollAttempts=$attempts; " + windowSummary())
    }
    // The installed IME can cover every accessibility-visible host node. Read
    // the actual, current native recipient by fixture identity, not by its
    // expected contents or visibility, including after activity recreation.
    private fun hostText(): String = withNativeRecipient("multi lines none") { editor -> editor.text.toString() }

    private fun <T : Any> withNativeRecipient(hint: String, action: (EditText) -> T): T {
        val scenario = requireNotNull(recipientScenario) { "No admitted recipient activity" }
        var result: T? = null
        scenario.onActivity { activity ->
            fun descendants(view: View): Sequence<View> = sequence {
                yield(view)
                if (view is ViewGroup) for (index in 0 until view.childCount) {
                    yieldAll(descendants(view.getChildAt(index)))
                }
            }
            val editor = descendants(activity.window.decorView).filterIsInstance<EditText>()
                .filter { it.hint?.toString() == hint }.single()
            check(editor.isAttachedToWindow)
            result = action(editor)
        }
        return requireNotNull(result)
    }

    private fun awaitRecipientText(expected: String) {
        val deadline = android.os.SystemClock.uptimeMillis() + 10000L
        do {
            if (hostText() == expected) return
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        error("Native recipient did not receive the expected insertion")
    }
    private fun label(node: AccessibilityNodeInfo): String {
        val primary = node.viewIdResourceName?.substringAfterLast('/') in setOf("FutoxImeRecordPrimary", "FutoxRecordPrimary")
        val nodes = if (primary) tree(node).filter { it.windowId == node.windowId && it.packageName == node.packageName } else sequenceOf(node)
        return nodes.flatMap { sequenceOf(it.text, it.contentDescription).filterNotNull() }.joinToString(" ")
    }
    private fun favoriteSelected(node: AccessibilityNodeInfo) =
        node.viewIdResourceName?.substringAfterLast('/') == "FutoxImeFilter_FAVORITES" &&
            (node.isSelected || (node.isCheckable && node.isChecked))

    private fun awaitFavoritesSelected() {
        val type = AccessibilityWindowInfo.TYPE_INPUT_METHOD
        val deadline = android.os.SystemClock.uptimeMillis() + 10000L
        var scrolled = false
        do {
            val nodes = windowNodes(type)
            if (nodes.any(::favoriteSelected)) return
            // A filtered result set can move the header offscreen. Inspect only
            // the real grid; the selected state itself is still mandatory.
            if (!scrolled && nodes.none { it.viewIdResourceName?.substringAfterLast('/') == "FutoxImeFilter_FAVORITES" }) {
                val grid = nodes.filter { it.viewIdResourceName?.substringAfterLast('/') == "FutoxImeResults" }.singleOrNull()
                if (grid != null) { grid.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD); scrolled = true }
            }
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        imeNode { favoriteSelected(it) }
    }

    private fun selectFavorites() {
        val owner = labeledOwner(AccessibilityWindowInfo.TYPE_INPUT_METHOD, "favorite filter",
            { it.viewIdResourceName?.substringAfterLast('/') == "FutoxImeFilter_FAVORITES" })
        tap(owner)
        awaitFavoritesSelected()
    }
    // Compose may expose the icon/text as a separate virtual child. Resolve only
    // the nearest enabled clickable owner in the same target package/window;
    // never substitute a sibling, a container with another action, or coordinates
    // guessed from the keyboard layout.
    private fun labeledOwners(type: Int, matches: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> =
        windowNodes(type).filter(matches).mapNotNull { source ->
            var current: AccessibilityNodeInfo? = source
            var owner: AccessibilityNodeInfo? = null
            for (depth in 0..6) {
                val candidate = current ?: break
                if (candidate.packageName?.toString() != context.packageName ||
                    candidate.windowId != source.windowId || !candidate.isVisibleToUser || !candidate.isEnabled) break
                if (candidate.isClickable && candidate.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }) {
                    owner = candidate
                    break
                }
                current = candidate.parent
            }
            owner
        }.distinct()

    private fun labeledOwner(type: Int, description: String,
                             matches: (AccessibilityNodeInfo) -> Boolean,
                             state: (AccessibilityNodeInfo) -> Boolean = { true }): AccessibilityNodeInfo {
        val deadline = android.os.SystemClock.uptimeMillis() + 15000L
        var last = "no samples"
        do {
            val owners = labeledOwners(type, matches)
            if (owners.size == 1) {
                val owner = owners.single()
                if (owner.refresh() && state(owner)) return owner
                // Compose virtual nodes may reject refresh during a layout change.
                // Re-query the actual window and require the same unique owner.
                val fresh = labeledOwners(type, matches).singleOrNull()
                if (fresh != null && fresh == owner && state(fresh)) return fresh
            }
            // Structural diagnostics only: never emit a private record label or payload.
            val primaryTags = windowNodes(type).count { it.viewIdResourceName?.substringAfterLast('/') == "FutoxRecordPrimary" }
            last = "owners=${owners.size}/inputFocused=${owners.count { it.isFocused }}" +
                "/accessibilityFocused=${owners.count { it.isAccessibilityFocused }}/primaryTags=$primaryTags"
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        error("Required unique enabled action or state missing ($description); $last; " + windowSummary())
    }

    private fun withoutBidiControls(value: CharSequence?): String? =
        value?.toString()?.filterNot { it in "\u200e\u200f\u202a\u202b\u202c\u202d\u202e\u2066\u2067\u2068\u2069" }

    private fun exactLabel(node: AccessibilityNodeInfo, expected: String) =
        withoutBidiControls(node.text) == withoutBidiControls(expected) ||
            withoutBidiControls(node.contentDescription) == withoutBidiControls(expected)

    private fun imeAction(resource: Int, expected: String = context.getString(resource)): AccessibilityNodeInfo {
        // Detail actions may be below a clipped preview in a compact IME window.
        // Scroll only the explicitly identified collection grid, not the host.
        val type = AccessibilityWindowInfo.TYPE_INPUT_METHOD
        val matches: (AccessibilityNodeInfo) -> Boolean = { exactLabel(it, expected) }
        if (resource == R.string.futox_sticker_panel_play || resource == R.string.futox_sticker_panel_stop) {
            val limit = android.os.SystemClock.uptimeMillis() + 12000L
            var attempts = 0
            do {
                labeledOwners(type, matches).singleOrNull()?.let { return it }
                val grid = windowNodes(type).filter {
                    it.viewIdResourceName?.substringAfterLast('/') == "FutoxImeResults"
                }.singleOrNull()
                if (grid != null && attempts++ < 6) grid.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                android.os.SystemClock.sleep(200)
            } while (android.os.SystemClock.uptimeMillis() < limit)
        }
        return labeledOwner(type, "IME resource $resource", matches)
    }

    private fun appAction(resource: Int) =
        labeledOwner(AccessibilityWindowInfo.TYPE_APPLICATION, "application resource $resource",
            { exactLabel(it, context.getString(resource)) })

    private fun recordOwner(recordLabel: String, state: (AccessibilityNodeInfo) -> Boolean = { true }) =
        labeledOwner(AccessibilityWindowInfo.TYPE_APPLICATION, "record primary action",
            { owner ->
                owner.viewIdResourceName?.substringAfterLast('/') == "FutoxRecordPrimary" &&
                    tree(owner).any { child ->
                        child.packageName?.toString() == context.packageName && child.windowId == owner.windowId &&
                            (child.text?.contains(recordLabel) == true || child.contentDescription?.contains(recordLabel) == true)
                    }
            }, state)

    private fun describedOwner(description: String, state: (AccessibilityNodeInfo) -> Boolean = { true }) =
        labeledOwner(AccessibilityWindowInfo.TYPE_APPLICATION, "described action",
            { withoutBidiControls(it.contentDescription) == withoutBidiControls(description) }, state)

    private fun assertTouchTarget(control: AccessibilityNodeInfo) {
        val minimum = (48 * context.resources.displayMetrics.density).roundToInt()
        val bounds = Rect().also(control::getBoundsInScreen)
        assertTrue("Action target is clickable", control.isClickable && control.isEnabled)
        assertTrue("Action target width", bounds.width() >= minimum)
        assertTrue("Action target height", bounds.height() >= minimum)
    }
    private fun tap(node: AccessibilityNodeInfo) {
        val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
        check(!bounds.isEmpty)
        check(device.click(bounds.centerX(), bounds.centerY()))
    }
    private fun setNodeText(node: AccessibilityNodeInfo, text: String) {
        check(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }))
    }
    private fun openAction(resource: Int, resolve: (Int) -> String = { context.getString(it) }) {
        val type = AccessibilityWindowInfo.TYPE_INPUT_METHOD
        val expected = resolve(resource)
        val expand = resolve(R.string.keyboard_actionbar_expand_actions_talkback)
        val deadline = android.os.SystemClock.uptimeMillis() + 15000L
        var expanded = false
        do {
            val owners = labeledOwners(type) { owner ->
                owner.viewIdResourceName?.substringAfterLast('/') == "FutoxAction_$resource" &&
                    tree(owner).any { child ->
                        child.packageName?.toString() == context.packageName && child.windowId == owner.windowId &&
                            exactLabel(child, expected)
                    }
            }
            if (owners.size == 1) {
                tap(owners.single())
                return
            }
            val expansion = labeledOwners(type) { exactLabel(it, expand) }
            if (!expanded && owners.isEmpty() && expansion.size == 1) {
                tap(expansion.single())
                expanded = true
            }
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        error("Required action bar resource $resource missing or ambiguous; " + windowSummary())
    }
    private fun searchField() = imeNode { it.isEditable && it.isFocused &&
        it.hintText?.toString() == context.getString(R.string.settings_search_menu_title) }
    private fun searchWithRealKey(prefix: String, expectedRecipient: String = "recipient sentinel ") {
        val before = hostText()
        assertTrue("Recipient fixture must be unchanged before private input", before == expectedRecipient)
        setNodeText(searchField(), prefix)
        assertTrue("Private text replacement must not reach recipient", hostText() == before)
        // Use the real keyboard key's accessibility bounds, not injected recipient text.
        val key = imeNode { it.className?.toString() == "android.inputmethodservice.Keyboard\$Key" &&
            it.contentDescription?.toString()?.equals("a", ignoreCase = true) == true }
        tap(key)
        imeNode { it.isEditable && it.isFocused && it.text?.toString()?.equals(prefix + "a", ignoreCase = true) == true }
        assertTrue("Search key must not reach recipient", hostText() == before)
    }
    private fun assertImeActionTarget(node: AccessibilityNodeInfo) {
        val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
        val minimum = (48 * context.resources.displayMetrics.density).roundToInt()
        assertTrue(node.isClickable && node.isEnabled && bounds.width() >= minimum && bounds.height() >= minimum)
    }
    private fun assertAccessibilityFocus(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean) {
        // A real accessibility action and observed focus, not a synthesized event or TalkBack claim.
        val limit = android.os.SystemClock.uptimeMillis() + 5000L
        do {
            if (node.refresh() && node.isAccessibilityFocused && predicate(node)) return
            val current = windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).filter {
                it.windowId == node.windowId && it == node && predicate(it)
            }.singleOrNull()
            if (current != null && !current.isAccessibilityFocused) {
                current.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
            }
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.uptimeMillis() < limit)
        imeNode { it == node && it.isAccessibilityFocused && predicate(it) }
    }

    private fun assertTraversalPair(first: AccessibilityNodeInfo, next: AccessibilityNodeInfo) {
        // Accessibility delegates may insert intermediate heading/text nodes.
        // Verify actual directed platform links, not just source modifiers.
        fun reaches(start: AccessibilityNodeInfo, target: AccessibilityNodeInfo, forward: Boolean): Boolean {
            val seen = mutableSetOf<AccessibilityNodeInfo>()
            var current: AccessibilityNodeInfo? = start
            repeat(32) {
                val node = current ?: return false
                if (node == target) return true
                if (node.windowId != start.windowId || !seen.add(node)) return false
                current = if (forward) node.traversalBefore else node.traversalAfter
            }
            return false
        }
        assertTrue("Platform traversal must order primary before its independent secondary action",
            reaches(first, next, true) || reaches(next, first, false))
    }

    private data class EditorSnapshot(val epoch: Long, val base: InputConnection?, val editor: EditorInfo?,
                                      val privateConnection: InputConnection?, val orientation: Int,
                                      val fontScale: Float)

    @OptIn(DebugOnly::class)
    private fun editorSnapshot(): EditorSnapshot? {
        var snapshot: EditorSnapshot? = null
        instrumentation.runOnMainSync {
            val ime = UixManagerInstanceForDebug?.debugLatinIME() ?: return@runOnMainSync
            snapshot = EditorSnapshot(ime.sequenceEditorEpoch, ime.getBaseInputConnection(), ime.getBaseInputEditorInfo(),
                ime.currentInputConnection.takeIf { ime.isInputConnectionOverridden }, ime.resources.configuration.orientation,
                ime.resources.configuration.fontScale)
        }
        return snapshot
    }

    private fun awaitEditor(predicate: (EditorSnapshot) -> Boolean): EditorSnapshot {
        val deadline = android.os.SystemClock.uptimeMillis() + 10000L
        do {
            val snapshot = editorSnapshot()
            if (snapshot != null && predicate(snapshot)) return snapshot
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        error("Required IME ownership transition did not occur")
    }

    private fun assertRevoked(connection: InputConnection) {
        instrumentation.runOnMainSync {
            assertFalse("Released editor must reject stale mutations", connection.commitText("stale private operation", 1))
            assertFalse(connection.setComposingText("stale composition", 1))
            assertFalse(connection.setSelection(0, 0))
            assertTrue("Released editor must not expose its query", connection.getTextBeforeCursor(100, 0) == null)
            assertTrue(connection.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) == null)
        }
    }

    /** Deliberate composition-remount fault injection on the actual installed IME.
     * This is not a substitute for Android's configuration-change lifecycle. */
    @OptIn(DebugOnly::class)
    private fun remountImeComposition() {
        instrumentation.runOnMainSync {
            val view = requireNotNull(requireNotNull(UixManagerInstanceForDebug).composeView)
            check(view.isAttachedToWindow)
            view.disposeComposition()
            view.createComposition()
        }
    }

    @Test fun sequenceImeRemountRetainsFilterAndQuery() {
        val token = "remount" + UUID.randomUUID().toString().take(8)
        val record = store.createSequence(token + "a", "retained sequence")
        try {
            store.favoriteSequence(record, true)
            withImeEditor {
                openAction(R.string.action_emoji_title)
                tap(imeAction(R.string.futox_seq_title))
                selectFavorites()
                awaitFavoritesSelected()
                tap(imeAction(R.string.label_search_key))
                searchWithRealKey(token)
                val before = awaitEditor { it.privateConnection != null }
                remountImeComposition()
                val after = awaitEditor { it.privateConnection != null && it.privateConnection !== before.privateConnection }
                check(after.epoch == before.epoch && after.base === before.base)
                assertRevoked(requireNotNull(before.privateConnection))
                imeNode { it.isEditable && it.isFocused && it.text?.toString()?.equals(token + "a", true) == true }
                tap(imeAction(R.string.label_done_key))
                awaitFavoritesSelected()
                imeResult { it.isClickable && label(it).contains(record.label) }
                check(hostText() == "recipient sentinel ")
            }
        } finally { store.library().sequences.firstOrNull { it.id == record.id }?.let(store::deleteSequence) }
    }

    @Test fun stickerImeRemountRetainsFilterAndPreview() {
        val token = "remount" + UUID.randomUUID().toString().take(8)
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val bytes = try {
            val random = SecureRandom()
            bitmap.setPixels(IntArray(1024) { random.nextInt() or 0xff000000.toInt() }, 0, 32, 0, 0, 32, 32)
            ByteArrayOutputStream().use { output -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); output.toByteArray() }
        } finally { bitmap.recycle() }
        val imported = StickerLibrary.importSticker(context, bytes.inputStream(), "image/png", { true })
        check(!imported.duplicate)
        val record = imported.record
        try {
            StickerLibrary.edit(context, record, { true }) { it.labelSticker(record.id, token + "a"); it.favoriteSticker(record.id, true) }
            withImeEditor {
                openAction(R.string.futox_sticker_title)
                selectFavorites()
                tap(imeAction(R.string.settings_search_menu_title))
                searchWithRealKey(token)
                tap(imeAction(R.string.futox_sticker_panel_done))
                tap(imeResult { it.isEnabled && it.isClickable && label(it).contains(token + "a") })
                imeNode { it.isHeading && label(it).contains(token + "a") }
                val before = awaitEditor { it.privateConnection == null }
                remountImeComposition()
                imeNode { it.isHeading && label(it).contains(token + "a") }
                val after = awaitEditor { it.privateConnection == null }
                check(after.epoch == before.epoch && after.base === before.base)
                tap(imeAction(R.string.futox_sticker_panel_back))
                awaitFavoritesSelected()
                tap(imeAction(R.string.settings_search_menu_title))
                imeNode { it.isEditable && it.isFocused && it.text?.toString()?.equals(token + "a", true) == true }
                check(hostText() == "recipient sentinel ")
            }
        } finally { StickerLibrary.delete(context, record, { true }) }
    }

    @Test fun privateSearchReleaseRejectsStaleConnections() {
        withImeEditor {
            openAction(R.string.action_emoji_title)
            tap(imeAction(R.string.futox_seq_title))
            tap(imeAction(R.string.label_search_key))
            searchWithRealKey("lease")
            val first = awaitEditor { it.privateConnection != null }
            tap(imeAction(R.string.label_done_key))
            val released = awaitEditor { it.privateConnection == null }
            assertTrue(first.base === released.base && first.epoch == released.epoch)
            assertRevoked(requireNotNull(first.privateConnection))
            tap(imeAction(R.string.label_search_key))
            imeNode { it.isEditable && it.isFocused && it.text?.toString()?.equals("leasea", true) == true }
            val second = awaitEditor { it.privateConnection != null }
            assertTrue(first.privateConnection !== second.privateConnection)
            assertRevoked(requireNotNull(first.privateConnection))
            assertTrue(editorSnapshot()?.privateConnection === second.privateConnection)
            check(withNativeRecipient("multi lines send") { other -> other.requestFocus() })
            check(withNativeRecipient("multi lines send") { other -> other.isFocused })
            awaitEditor { it.epoch != second.epoch && it.privateConnection == null }
            assertRevoked(requireNotNull(second.privateConnection))
            assertTrue(hostText() == "recipient sentinel ")
        }
    }

    @Test fun privateSearchConfigurationAndScreenOff() {
        try {
            device.setOrientationNatural()
            withImeEditor {
                openAction(R.string.futox_sticker_title)
                tap(imeAction(R.string.settings_search_menu_title))
                searchWithRealKey("rotate")
                val before = awaitEditor { it.privateConnection != null }
                device.setOrientationLeft()
                val after = awaitEditor { it.orientation != before.orientation }
                // Framework restart or changed recipient identity invalidates the private session.
                // Geometry-only changes must retain the query and a functioning private editor.
                if (after.epoch == before.epoch && after.base === before.base && after.editor === before.editor) {
                    imeNode { it.isEditable && it.isFocused && it.text?.toString()?.equals("rotatea", true) == true }
                    val retained = awaitEditor { it.privateConnection != null }
                    if (retained.privateConnection !== before.privateConnection) assertRevoked(requireNotNull(before.privateConnection))
                    searchWithRealKey("retained")
                    val active = awaitEditor { it.privateConnection != null }
                    try {
                        device.sleep()
                        awaitEditor { it.privateConnection == null }
                        assertRevoked(requireNotNull(active.privateConnection))
                    } finally { device.wakeUp(); device.executeShellCommand("wm dismiss-keyguard") }
                } else {
                    awaitEditor { it.privateConnection == null }
                    assertRevoked(requireNotNull(before.privateConnection))
                    assertFalse(windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).any { it.isEditable && label(it).contains("rotatea") })
                }
            }
        } finally { device.setOrientationNatural(); device.unfreezeRotation() }
        // Screen-off coverage is mandatory even when the configuration change restarted the editor.
        withImeEditor {
            openAction(R.string.action_emoji_title)
            tap(imeAction(R.string.futox_seq_title))
            tap(imeAction(R.string.label_search_key))
            searchWithRealKey("lock")
            val active = awaitEditor { it.privateConnection != null }
            try {
                device.sleep()
                awaitEditor { it.privateConnection == null }
                assertRevoked(requireNotNull(active.privateConnection))
            } finally { device.wakeUp(); device.executeShellCommand("wm dismiss-keyguard") }
        }
    }

    private fun openCollectionSearch(sticker: Boolean) {
        if (sticker) {
            openAction(R.string.futox_sticker_title)
            tap(imeAction(R.string.settings_search_menu_title))
        } else {
            openAction(R.string.action_emoji_title)
            tap(imeAction(R.string.futox_seq_title))
            tap(imeAction(R.string.label_search_key))
        }
        searchField()
    }

    private fun assertPrivateQuery(expected: String) {
        imeNode { it.isEditable && it.isFocused && it.text?.toString() == expected }
        assertTrue("Recipient must remain unchanged", hostText() == "recipient sentinel ")
    }

    @Test fun privateSearchHardwareKeysAndNavigation() {
        // InputDispatcher key events (not InputConnection.commitText or direct view invocation).
        for (sticker in listOf(false, true)) withImeEditor {
            openCollectionSearch(sticker)
            val owner = awaitEditor { it.privateConnection != null }
            setNodeText(searchField(), "abc")
            android.util.Log.i("FutoXCollectionScenario", "hardware stage=selection")
            val field = searchField()
            if (field.textSelectionStart != 3 || field.textSelectionEnd != 3) {
                instrumentation.runOnMainSync {
                    check(requireNotNull(owner.privateConnection).setSelection(3, 3))
                }
            }
            imeNode { it.isEditable && it.isFocused && it.textSelectionStart == 3 && it.textSelectionEnd == 3 }
            android.util.Log.i("FutoXCollectionScenario", "hardware stage=left")
            check(device.pressKeyCode(KeyEvent.KEYCODE_DPAD_LEFT))
            imeNode { it.isEditable && it.isFocused && it.textSelectionStart == 2 && it.textSelectionEnd == 2 }
            check(device.pressKeyCode(KeyEvent.KEYCODE_DEL))
            assertPrivateQuery("ac")
            check(device.pressKeyCode(KeyEvent.KEYCODE_B))
            assertPrivateQuery("abc")
            val restored = searchField()
            if (restored.textSelectionStart != 3 || restored.textSelectionEnd != 3) {
                check(device.pressKeyCode(KeyEvent.KEYCODE_MOVE_END))
            }
            imeNode { it.isEditable && it.isFocused && it.textSelectionStart == 3 && it.textSelectionEnd == 3 }
            // Real modifier down/up, not a meta bit without its key lifecycle.
            android.util.Log.i("FutoXCollectionScenario", "hardware stage=shift")
            check(device.executeShellCommand("input keycombination ${KeyEvent.KEYCODE_SHIFT_LEFT} ${KeyEvent.KEYCODE_DPAD_LEFT}").isBlank())
            imeNode { it.isEditable && it.isFocused && minOf(it.textSelectionStart, it.textSelectionEnd) == 2 &&
                maxOf(it.textSelectionStart, it.textSelectionEnd) == 3 }
            check(device.pressKeyCode(KeyEvent.KEYCODE_D))
            assertPrivateQuery("abd")
            check(device.pressKeyCode(KeyEvent.KEYCODE_TAB))
            assertPrivateQuery("abd")
            android.util.Log.i("FutoXCollectionScenario", "hardware stage=enter")
            check(device.pressKeyCode(KeyEvent.KEYCODE_ENTER))
            awaitEditor { it.privateConnection == null }
            assertRevoked(requireNotNull(owner.privateConnection))
            assertTrue(hostText() == "recipient sentinel ")
        }
    }

    @Test fun privateSearchLargeFontConfiguration() {
        val original = Settings.System.getString(context.contentResolver, Settings.System.FONT_SCALE)
        fun setFontScale(value: String?) {
            val command = if (value == null) "settings delete system font_scale" else {
                require(value.toFloatOrNull()?.let { it.isFinite() && it > 0f } == true)
                "settings put system font_scale $value"
            }
            device.executeShellCommand(command)
        }
        try {
            for ((sticker, scale) in listOf(false to 3f, true to 4f)) {
                setFontScale("1.0")
                withImeEditor {
                    awaitEditor { kotlin.math.abs(it.fontScale - 1f) < 0.01f }
                    openCollectionSearch(sticker)
                    searchWithRealKey("font")
                    val before = awaitEditor { it.privateConnection != null }
                    val priorRecipient = withNativeRecipient("multi lines none") { it }
                    val priorBounds = Rect().also(searchField()::getBoundsInScreen)
                    android.util.Log.i("FutoXCollectionScenario", "font stage=change")
                    setFontScale(scale.toString())
                    val after = awaitEditor { kotlin.math.abs(it.fontScale - scale) < 0.01f }
                    val retained = after.epoch == before.epoch && after.base === before.base && after.editor === before.editor
                    // The debug settings fixture may be recreated by Android for a font change.
                    // Verify its actual new baseline without writing/resetting either recipient.
                    android.util.Log.i("FutoXCollectionScenario", "font stage=recipient")
                    val currentRecipient = withNativeRecipient("multi lines none") { it }
                    val recipientBaseline = hostText()
                    if (currentRecipient === priorRecipient || retained) {
                        assertTrue(recipientBaseline == "recipient sentinel ")
                    } else {
                        assertTrue(recipientBaseline.isEmpty() || recipientBaseline == "recipient sentinel ")
                    }
                    if (retained) {
                        assertPrivateQuery("fonta")
                        val bounds = Rect().also(searchField()::getBoundsInScreen)
                        assertTrue("Native search remains measurable at large font", bounds.height() >= priorBounds.height() && bounds.width() > 0)
                        val active = awaitEditor { it.privateConnection != null }
                        if (active.privateConnection !== before.privateConnection) assertRevoked(requireNotNull(before.privateConnection))
                        searchWithRealKey("scaled")
                        val done = imeAction(if (sticker) R.string.futox_sticker_panel_done else R.string.label_done_key)
                        tap(done)
                        awaitEditor { it.privateConnection == null }
                        assertRevoked(requireNotNull(active.privateConnection))
                    } else {
                        awaitEditor { it.privateConnection == null }
                        assertRevoked(requireNotNull(before.privateConnection))
                        assertFalse(windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).any { it.isEditable && label(it).contains("fonta") })
                        // A configuration restart may hide the real IME while retaining the host.
                        if (windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).isEmpty()) {
                            withNativeRecipient("multi lines none") { editor ->
                                check(editor.requestFocus())
                                val imm = requireNotNull(editor.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java))
                                imm.showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                            }
                            imeNode { it.isVisibleToUser }
                        }
                        // Re-enter at the *new* font scale; a fresh session must be usable and empty.
                        android.util.Log.i("FutoXCollectionScenario", "font stage=reopen")
                        openCollectionSearch(sticker)
                        val fresh = searchField()
                        assertTrue(fresh.text.isNullOrEmpty() || fresh.text?.toString() == fresh.hintText?.toString())
                        searchWithRealKey("fresh", recipientBaseline)
                        tap(imeAction(if (sticker) R.string.futox_sticker_panel_done else R.string.label_done_key))
                        awaitEditor { it.privateConnection == null }
                    }
                    assertTrue(hostText() == recipientBaseline)
                }
            }
        } finally { setFontScale(original) }
    }

    @Test fun stickerImeAutomaticAccessibilityFocusReturn() {
        val token = "focus" + UUID.randomUUID().toString().replace("-", "").take(8)
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val bytes = try {
            val random = SecureRandom()
            bitmap.setPixels(IntArray(1024) { random.nextInt() or 0xff000000.toInt() }, 0, 32, 0, 0, 32, 32)
            ByteArrayOutputStream().use { output -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); output.toByteArray() }
        } finally { bitmap.recycle() }
        val imported = StickerLibrary.importSticker(context, bytes.inputStream(), "image/png", { true })
        assertFalse(imported.duplicate)
        try {
            StickerLibrary.edit(context, imported.record, { true }) { it.labelSticker(imported.record.id, token + "a") }
            withImeEditor {
                openCollectionSearch(true)
                searchWithRealKey(token)
                tap(imeAction(R.string.futox_sticker_panel_done))
                withTouchExploration {
                    val card = imeResult { it.isEnabled && it.isClickable && label(it).contains(token + "a") }
                    assertAccessibilityFocus(card) { label(it).contains(token + "a") }
                    check(card.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    imeNode { it.isHeading && label(it).contains(token + "a") }
                    val back = imeAction(R.string.futox_sticker_panel_back)
                    assertAccessibilityFocus(back) { label(it) == context.getString(R.string.futox_sticker_panel_back) }
                    check(back.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    // No accessibility-focus request after return. Observe actual platform behavior;
                    // the input-focus assertion alone must NOT satisfy the accessibility requirement.
                    imeNode { it.isEnabled && it.isClickable && it.isFocused && label(it).contains(token + "a") }
                    imeNode { it.isEnabled && it.isClickable && it.isAccessibilityFocused && label(it).contains(token + "a") }
                    assertTrue(hostText() == "recipient sentinel ")
                }
            }
        } finally { StickerLibrary.delete(context, imported.record, { true }) }
    }

    @Test fun sequenceImePrivateSearchAndRecipientContinuity() {
        val token = "seq" + UUID.randomUUID().toString().replace("-", "").take(8)
        val record = store.createSequence(token + "a", "fixture insertion")
        try {
            withImeEditor {
                openAction(R.string.action_emoji_title)
                tap(imeAction(R.string.futox_seq_title))
                tap(imeAction(R.string.label_search_key))
                searchWithRealKey(token)
                assertFalse(windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).any {
                    it.isClickable && it.isEnabled && label(it).contains(record.label) && label(it).contains("fixture insertion")
                })
                tap(imeAction(R.string.label_done_key))
                val recordNode = imeResult { it.isEnabled && it.isClickable && label(it).contains(record.label) && label(it).contains("fixture insertion") }
                val manage = labeledOwner(AccessibilityWindowInfo.TYPE_INPUT_METHOD, "sequence manage action", {
                    it.viewIdResourceName?.substringAfterLast('/') == "FutoxImeRecordManage" &&
                        exactLabel(it, "${context.getString(R.string.futox_seq_manage)}: ${record.label}")
                })
                assertImeActionTarget(recordNode)
                assertImeActionTarget(manage)
                assertTraversalPair(recordNode, manage)
                assertTrue(recordNode.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK &&
                    it.label?.toString() == context.getString(R.string.futox_panel_insert) })
                withTouchExploration {
                    val currentRecord = imeResult { it.isEnabled && it.isClickable && label(it).contains(record.label) && label(it).contains("fixture insertion") }
                    val currentManage = labeledOwner(AccessibilityWindowInfo.TYPE_INPUT_METHOD, "sequence manage action", {
                        it.viewIdResourceName?.substringAfterLast('/') == "FutoxImeRecordManage" &&
                            exactLabel(it, "${context.getString(R.string.futox_seq_manage)}: ${record.label}")
                    })
                    assertAccessibilityFocus(currentRecord) { label(it).contains(record.label) && label(it).contains("fixture insertion") }
                    assertAccessibilityFocus(currentManage) { it.contentDescription?.toString() == currentManage.contentDescription?.toString() }
                    assertTrue("Traversal targets must be distinct", currentRecord != currentManage)
                    assertFalse(windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).any {
                        it.isAccessibilityFocused && label(it).contains(record.label) && label(it).contains("fixture insertion")
                    })
                }
                imeNode { it.isHeading && it.liveRegion == android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE &&
                    label(it).contains(context.getString(R.string.futox_panel_results, 1)) }
                // Reopen search: the existing private query is retained, never copied to the host.
                tap(imeAction(R.string.label_search_key))
                imeNode { it.isEditable && it.isFocused && it.text?.toString()?.equals(token + "a", true) == true }
                tap(imeAction(R.string.label_done_key))
                tap(imeResult { it.isEnabled && it.isClickable && label(it).contains(record.label) && label(it).contains("fixture insertion") })
                awaitRecipientText("recipient sentinel fixture insertion")
            }
        } finally { store.library().sequences.firstOrNull { it.id == record.id }?.let(store::deleteSequence) }
    }

    @Test fun stickerImePrivateSearchAndPreviewReturn() {
        val token = "sticker" + UUID.randomUUID().toString().replace("-", "").take(8)
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val bytes = try {
            val random = SecureRandom()
            bitmap.setPixels(IntArray(1024) { random.nextInt() or 0xff000000.toInt() }, 0, 32, 0, 0, 32, 32)
            ByteArrayOutputStream().use { output -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); output.toByteArray() }
        } finally { bitmap.recycle() }
        val imported = StickerLibrary.importSticker(context, bytes.inputStream(), "image/png", { true })
        assertFalse(imported.duplicate)
        try {
            StickerLibrary.edit(context, imported.record, { true }) { it.labelSticker(imported.record.id, token + "a") }
            withImeEditor {
                openAction(R.string.futox_sticker_title)
                tap(imeAction(R.string.settings_search_menu_title))
                searchWithRealKey(token)
                tap(imeAction(R.string.futox_sticker_panel_done))
                val card = imeResult { it.isEnabled && it.isClickable && label(it).contains(token + "a") }
                assertImeActionTarget(card)
                assertTrue(card.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK &&
                    it.label?.toString() == context.getString(R.string.futox_sticker_panel_preview) })
                withTouchExploration {
                    val current = imeResult { it.isEnabled && it.isClickable && label(it).contains(token + "a") }
                    assertAccessibilityFocus(current) { label(it).contains(token + "a") }
                }
                tap(imeResult { it.isEnabled && it.isClickable && label(it).contains(token + "a") })
                imeNode { it.isHeading && label(it).contains(token + "a") }
                tap(imeAction(R.string.futox_sticker_panel_back))
                imeNode { it.isEnabled && it.isClickable && it.isFocused && label(it).contains(token + "a") }
                tap(imeAction(R.string.settings_search_menu_title))
                imeNode { it.isEditable && it.isFocused && it.text?.toString()?.equals(token + "a", true) == true }
                tap(imeAction(R.string.futox_sticker_panel_done))
                assertTrue(hostText() == "recipient sentinel ")
                // A different host editor invalidates the captured recipient even while search owns input.
                tap(imeAction(R.string.settings_search_menu_title))
                imeNode { it.isEditable && it.isFocused && it.text?.toString()?.equals(token + "a", true) == true }
                // A full-height private IME can obscure the entire recipient.
                // Request focus through the real host View API, not an IME hook or
                // a synthetic replacement connection. Android must route the change.
                check(withNativeRecipient("multi lines send") { other -> other.requestFocus() })
                check(withNativeRecipient("multi lines send") { other -> other.isFocused })
                imeNode { it.isClickable && it.contentDescription?.toString() == context.getString(R.string.futox_sticker_title) }
                assertFalse(windowNodes(AccessibilityWindowInfo.TYPE_INPUT_METHOD).any { it.isEditable || label(it).contains(token + "a") })
                openAction(R.string.futox_sticker_title)
                tap(imeAction(R.string.settings_search_menu_title))
                imeNode { it.isEditable && it.isFocused && (it.text.isNullOrEmpty() || it.text?.toString() == context.getString(R.string.settings_search_menu_title)) }
                assertTrue(hostText() == "recipient sentinel ")
            }
        } finally { StickerLibrary.delete(context, imported.record, { true }) }
    }
}

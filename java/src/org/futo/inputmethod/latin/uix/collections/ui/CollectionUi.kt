package org.futo.inputmethod.latin.uix.collections.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.PrivateActivityAdmissions
import org.futo.inputmethod.latin.uix.settings.DataStoreCacheProvider
import org.futo.inputmethod.latin.uix.settings.SharedPrefsCacheProvider
import org.futo.inputmethod.latin.uix.theme.UixThemeAuto

/** Shared host for private collection screens. Authorization and revocation remain with each caller. */
abstract class PrivateCollectionActivity : ComponentActivity() {
    private var uiRevoked = false

    // Do not pass a restored hierarchy or SavedStateRegistry payload to ComponentActivity.
    // Concrete entrypoints still receive the original non-null bundle and revoke before reading intents.
    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(null)
        window.decorView.isSaveEnabled = false
        window.decorView.isSaveFromParentEnabled = false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Keep a non-null recreation marker, not private view, activity-result or registry data.
        outState.clear()
        outState.putBoolean("futox.private.recreated", true)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(Bundle())
    }

    protected fun consumePrivateLaunch(): Boolean = runCatching {
        val ticket = intent.getStringExtra(EXTRA_PRIVATE_LAUNCH)
        intent.removeExtra(EXTRA_PRIVATE_LAUNCH)
        admissions.consume(ticket, javaClass.name)
    }.getOrDefault(false)

    companion object {
        private const val EXTRA_PRIVATE_LAUNCH = "futox.private.launch"
        private val admissions = PrivateActivityAdmissions(SystemClock::elapsedRealtime)

        // Also used by the connected tests to exercise the real internal launch boundary.
        internal fun preparePrivateLaunch(intent: Intent): Intent {
            val component = requireNotNull(intent.component).className
            return intent.putExtra(EXTRA_PRIVATE_LAUNCH, admissions.issue(component))
        }

        internal fun launchPrivate(context: Context, intent: Intent) {
            check(LocalCollections.unlocked(context))
            val admitted = preparePrivateLaunch(intent)
            try { check(LocalCollections.unlocked(context)); context.startActivity(admitted) }
            catch (failure: RuntimeException) {
                admissions.cancel(admitted.getStringExtra(EXTRA_PRIVATE_LAUNCH))
                throw failure
            }
        }
    }

    protected abstract fun onPrivateConfigurationInvalidated()

    override fun onConfigurationChanged(newConfig: Configuration) {
        // Geometry-only changes are handled in this live instance. Do not restore or
        // serialize private state. Lock/finish invalidation precedes UI configuration dispatch.
        if (!uiRevoked && (!LocalCollections.unlocked(this) || isFinishing || isDestroyed)) {
            onPrivateConfigurationInvalidated()
        }
        super.onConfigurationChanged(newConfig)
    }

    protected fun setCollectionContent(content: @Composable () -> Unit) {
        check(!uiRevoked && !isFinishing && !isDestroyed)
        check((window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0)
        // Do not offer private collection text to autofill or Android content-capture services.
        if (Build.VERSION.SDK_INT >= 26) {
            window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.decorView.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        enableEdgeToEdge()
        setContent {
            // No private drafts, previews, URI choices or dialog state in saved-instance state.
            CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
                DataStoreCacheProvider {
                    SharedPrefsCacheProvider {
                        UixThemeAuto {
                            CollectionVisualTheme {
                                val light = MaterialTheme.colorScheme.background.luminance() > 0.179f
                                LaunchedEffect(light) {
                                    // Dark navigation scrim on older APIs that lack dark navigation icons.
                                    val style = if (light) SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.BLACK)
                                    else SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                                    enableEdgeToEdge(style, style)
                                }
                                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                                    Box(Modifier.safeDrawingPadding()) { CollectionLayoutDirection(content) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Remove the composition immediately, not after a recomposition containing private data. */
    protected fun revokeCollectionContent() {
        uiRevoked = true
        // Release the activity-owned reference to an incoming share or launch payload.
        intent = Intent()
        if (!isDestroyed) setContentView(FrameLayout(this).apply {
            isSaveEnabled = false
            isSaveFromParentEnabled = false
        })
    }
}

/** A fixed, accessible heading and back action; child screens choose their own scrolling strategy. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CollectionScreen(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    CollectionViewport(modifier.fillMaxSize()) { geometry ->
        Column(Modifier.fillMaxSize()) {
            Surface(Modifier.heightIn(max = geometry.headingLimit.dp), color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = geometry.spacing.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    val backLabel = stringResource(R.string.action_keyboard_modes_go_back)
                    CollectionIconButton(onClick = onBack, modifier = Modifier.semantics {
                        contentDescription = backLabel
                        testTag = "FutoxCollectionBack"; testTagsAsResourceId = true
                    }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                    }
                    Text(title, Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp)
                        .semantics { heading(); testTag = "FutoxCollectionTitle"; testTagsAsResourceId = true }, style = MaterialTheme.typography.titleLarge)
                }
            }
            Column(Modifier.fillMaxWidth().weight(1f), content = content)
        }
    }
}

/** Narrow phones use the full width; tablets and landscape keep a readable maximum width. */
@Composable
fun CollectionBody(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        CollectionViewport(Modifier.widthIn(max = 680.dp).fillMaxSize()) { geometry ->
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(minOf(16f, geometry.spacing * 2f).dp),
                verticalArrangement = Arrangement.spacedBy(geometry.spacing.dp),
                content = content
            )
        }
    }
}

@Composable
fun CollectionNotice(message: String, modifier: Modifier = Modifier) {
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Text(message, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun CollectionAction(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, primary: Boolean = false, onClick: () -> Unit) {
    val actionModifier = modifier.fillMaxWidth().heightIn(min = 48.dp)
    if (primary) CollectionButton(onClick = onClick, modifier = actionModifier, enabled = enabled) { Text(label) }
    else CollectionOutlinedButton(onClick = onClick, modifier = actionModifier, enabled = enabled) { Text(label) }
}

@Composable
fun CollectionStatus(message: String, busy: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (busy) CircularProgressIndicator()
        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Secure dialog window, explicit confirmation, and a single caller-owned cancellation path. */
@Composable
fun CollectionConfirmation(title: String, message: String, confirmLabel: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(title) },
        text = { PrivateDialogBody { Text(message, Modifier.verticalScroll(rememberScrollState())) } },
        confirmButton = { CollectionTextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) { Text(confirmLabel) } },
        dismissButton = { CollectionTextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(android.R.string.cancel)) } }
    )
}

/** Apply the same private, emoji-capable IME policy to search, labels and payloads. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun PrivateCollectionInput(content: @Composable () -> Unit) {
    InterceptPlatformTextInput(interceptor = { request, nextHandler ->
        nextHandler.startInputMethod(object : PlatformTextInputMethodRequest {
            override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                val connection = request.createInputConnection(outAttributes)
                outAttributes.inputType = outAttributes.inputType or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                if (Build.VERSION.SDK_INT >= 26) {
                    outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                }
                return connection
            }
        })
    }) {
        content()
    }
}

/** Compose dialogs have their own window. Explicitly exclude their content from system capture too. */
@Composable
internal fun PrivateDialogBody(content: @Composable () -> Unit) {
    val view = LocalView.current
    SideEffect {
        if (Build.VERSION.SDK_INT >= 26) view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (Build.VERSION.SDK_INT >= 30) view.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
    }
    CompositionLocalProvider(LocalSaveableStateRegistry provides null) { content() }
}

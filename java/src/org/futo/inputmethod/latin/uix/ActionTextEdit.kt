package org.futo.inputmethod.latin.uix

import org.futo.inputmethod.latin.uix.collections.ui.CollectionContrast
import android.content.Context
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.text.InputFilter
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.HandwritingGesture
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.PreviewableHandwritingGesture
import android.view.inputmethod.SurroundingText
import android.view.inputmethod.TextAttribute
import android.view.inputmethod.TextBoundsInfoResult
import android.view.inputmethod.TextSnapshot
import androidx.annotation.RequiresApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.ATLCompat
import java.util.concurrent.Executor
import java.util.function.Consumer
import java.util.function.IntConsumer

/** Default InputConnection will not handle key events properly because the view technically is not
 * focused, so this wrapper will make sure KeyEvents get sent properly */
class ActionEditTextInputConnection(private val ic: InputConnection, private val view: ActionEditText) : InputConnection {
    override fun sendKeyEvent(event: KeyEvent?): Boolean {
        return view.connectionGate.access(false) { view.dispatchKeyEvent(event) }
    }

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? = view.connectionGate.access(null) { ic.getTextBeforeCursor(n, flags) }
    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? = view.connectionGate.access(null) { ic.getTextAfterCursor(n, flags) }
    override fun getSelectedText(flags: Int): CharSequence? = view.connectionGate.access(null) { ic.getSelectedText(flags) }
    override fun getCursorCapsMode(reqModes: Int): Int = view.connectionGate.access(0) { ic.getCursorCapsMode(reqModes) }
    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? = view.connectionGate.access(null) { ic.getExtractedText(request, flags) }
    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean = view.connectionGate.access(false) { ic.deleteSurroundingText(beforeLength, afterLength) }
    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean = view.connectionGate.access(false) { ic.deleteSurroundingTextInCodePoints(beforeLength, afterLength) }
    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean = view.connectionGate.access(false) { ic.setComposingText(text, newCursorPosition) }
    override fun setComposingRegion(start: Int, end: Int): Boolean = view.connectionGate.access(false) { ic.setComposingRegion(start, end) }
    override fun finishComposingText(): Boolean = view.connectionGate.access(false) { ic.finishComposingText() }
    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean = view.connectionGate.access(false) { ic.commitText(text, newCursorPosition) }
    override fun commitCompletion(text: CompletionInfo?): Boolean = view.connectionGate.access(false) { ic.commitCompletion(text) }
    override fun commitCorrection(correctionInfo: CorrectionInfo?): Boolean = view.connectionGate.access(false) { ic.commitCorrection(correctionInfo) }
    override fun setSelection(start: Int, end: Int): Boolean = view.connectionGate.access(false) { ic.setSelection(start, end) }
    override fun performEditorAction(editorAction: Int): Boolean = view.connectionGate.access(false) { ic.performEditorAction(editorAction) }
    override fun performContextMenuAction(id: Int): Boolean = view.connectionGate.access(false) { ic.performContextMenuAction(id) }
    override fun beginBatchEdit(): Boolean = view.connectionGate.access(false) { ic.beginBatchEdit() }
    override fun endBatchEdit(): Boolean = view.connectionGate.access(false) { ic.endBatchEdit() }
    override fun clearMetaKeyStates(states: Int): Boolean = view.connectionGate.access(false) { ic.clearMetaKeyStates(states) }
    override fun reportFullscreenMode(enabled: Boolean): Boolean = view.connectionGate.access(false) { ic.reportFullscreenMode(enabled) }
    override fun performPrivateCommand(action: String?, data: Bundle?): Boolean = view.connectionGate.access(false) { ic.performPrivateCommand(action, data) }
    override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean = view.connectionGate.access(false) { ic.requestCursorUpdates(cursorUpdateMode) }
    override fun getHandler(): Handler? = view.connectionGate.access(null) { ic.getHandler() }
    override fun closeConnection() = view.connectionGate.access(Unit) { ic.closeConnection() }

    @RequiresApi(Build.VERSION_CODES.S)
    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? = view.connectionGate.access(null) { ic.getSurroundingText(beforeLength, afterLength, flags) }
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun performHandwritingGesture(gesture: HandwritingGesture, executor: Executor?, consumer: IntConsumer?) {
        if (view.privateEditor) {
            // This editor accepts normal committed text, not asynchronous platform edit gestures
            // which could mutate the detached native view after its lease ends.
            if (executor != null && consumer != null) executor.execute {
                consumer.accept(InputConnection.HANDWRITING_GESTURE_RESULT_UNSUPPORTED)
            }
        } else ic.performHandwritingGesture(gesture, executor, consumer)
    }
    @RequiresApi(Build.VERSION_CODES.S)
    override fun performSpellCheck(): Boolean = view.connectionGate.access(false) { ic.performSpellCheck() }
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun previewHandwritingGesture(gesture: PreviewableHandwritingGesture, cancellationSignal: CancellationSignal?): Boolean = view.connectionGate.access(false) { !view.privateEditor && ic.previewHandwritingGesture(gesture, cancellationSignal) }
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun replaceText(start: Int, end: Int, text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean = view.connectionGate.access(false) { ic.replaceText(start, end, text, newCursorPosition, textAttribute) }
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun requestCursorUpdates(cursorUpdateMode: Int, cursorUpdateFilter: Int): Boolean = view.connectionGate.access(false) { ic.requestCursorUpdates(cursorUpdateMode, cursorUpdateFilter) }
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    override fun requestTextBoundsInfo(bounds: RectF, executor: Executor, consumer: Consumer<TextBoundsInfoResult?>) {
        if (view.privateEditor) executor.execute { consumer.accept(TextBoundsInfoResult(TextBoundsInfoResult.CODE_UNSUPPORTED)) }
        else ic.requestTextBoundsInfo(bounds, executor, consumer)
    }
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun setComposingRegion(start: Int, end: Int, textAttribute: TextAttribute?): Boolean = view.connectionGate.access(false) { ic.setComposingRegion(start, end, textAttribute) }
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun setComposingText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean = view.connectionGate.access(false) { ic.setComposingText(text, newCursorPosition, textAttribute) }
    @RequiresApi(Build.VERSION_CODES.S)
    override fun setImeConsumesInput(imeConsumesInput: Boolean): Boolean = view.connectionGate.access(false) { ic.setImeConsumesInput(imeConsumesInput) }
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun takeSnapshot(): TextSnapshot? = view.connectionGate.access(null) { ic.takeSnapshot() }
    @RequiresApi(Build.VERSION_CODES.N_MR1)
    override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?): Boolean = view.connectionGate.access(false) { ic.commitContent(inputContentInfo, flags, opts) }
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun commitText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean = view.connectionGate.access(false) { ic.commitText(text, newCursorPosition, textAttribute) }

    // Only the active private editor owner may snapshot its live query before release.
    // Never expose it after revocation or from a background thread.
    internal fun snapshotPrivateQuery(): String? = view.connectionGate.access(null) {
        if (view.privateEditor && android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) view.text?.toString() else null
    }

    internal fun revokePrivateEditor() {
        if (view.revokePrivateEditor()) runCatching { ic.closeConnection() }
    }
    @DebugOnly
    internal fun debugPrivateFieldColors(): Triple<Int, Int, Int>? = view.connectionGate.access(null) {
        if (!view.privateEditor) return@access null
        val fill = (view.background?.current as? GradientDrawable)?.color?.defaultColor ?: return@access null
        Triple(fill, view.currentTextColor, view.highlightColor)
    }
    @DebugOnly
    internal fun debugPrivateFieldDirection(): Pair<Int, Int>? = view.connectionGate.access(null) {
        if (!view.privateEditor) return@access null
        Pair(view.layoutDirection, view.textDirection)
    }
    internal val isPrivateEditor: Boolean get() = view.privateEditor
}

class ActionEditText(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle,
    val inspection: Boolean = false,
    internal val privateEditor: Boolean = false
) :
    androidx.appcompat.widget.AppCompatEditText(context, attrs, defStyleAttr) {
    internal val connectionGate = PrivateEditorGate()
    internal fun revokePrivateEditor(): Boolean {
        if (!privateEditor || !connectionGate.revoke()) return false
        setTextChangeCallback { }
        isEnabled = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        clearFocus()
        text?.clear()
        inputConnection = null
        return true
    }

    var inputConnection: InputConnection? = null
        private set

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if(inspection || !connectionGate.isActive()) return null
        inputConnection = super.onCreateInputConnection(outAttrs)?.let {
            ActionEditTextInputConnection(it, this)
        }

        return inputConnection
    }

    private var textChanged: (String) -> Unit = { }
    fun setTextChangeCallback(
        textChanged: (String) -> Unit
    ) {
        this.textChanged = textChanged
    }

    override fun onTextChanged(
        text: CharSequence?,
        start: Int,
        lengthBefore: Int,
        lengthAfter: Int
    ) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)

        // For some strange reason this IS null sometimes, even though it
        // shouldn't be
        if(textChanged != null) {
            textChanged(text?.toString() ?: "")
        }
    }
}


@Composable
private fun GenericEditTextCompose(
    text: MutableState<String>,
    multiline: Boolean,
    textSize: TextUnit,
    placeholder: String?,
    autocorrect: Boolean,
    typeface: Typeface? = null,
    modifier: Modifier = Modifier,
    onOverride: ((InputConnection, EditorInfo) -> Unit)? = null,
    onUnoverride: (() -> Unit)? = null,
    ownsOverride: (() -> Boolean)? = null,
    onEnter: (() -> Unit)? = null,
    autofocus: Boolean = false,
    forceQwerty: Boolean = false,
    forcedLayout: String? = null,
    inputFilters: Array<InputFilter>? = null,
    privateText: Boolean = false,
) {
    val context = LocalContext.current

    val height = with(LocalDensity.current) { 48.dp.toPx() }

    val inputType = if(multiline) {
        EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE
    } else {
        EditorInfo.TYPE_CLASS_TEXT
    } or if(autocorrect && !privateText) {
        EditorInfo.TYPE_TEXT_FLAG_AUTO_CORRECT
    } else {
        EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }

    val color = LocalContentColor.current
    val textSizeToUse = with(LocalDensity.current) { textSize.toPx() }
    val typefaceToUse = typeface
    val inspection = LocalInspectionMode.current
    val privateLayoutDirection = LocalConfiguration.current.layoutDirection
    val currentOnEnter = rememberUpdatedState(onEnter)
    val editText = remember {
        ActionEditText(context, inspection = inspection, privateEditor = privateText).apply {
            this.inputType = inputType
            if (privateText) {
                isSaveEnabled = false
                layoutDirection = privateLayoutDirection
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                if (Build.VERSION.SDK_INT >= 26) {
                    imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                }
            }

            setTextChangeCallback { if (!privateText || ownsOverride?.invoke() == true) text.value = it }

            if(inputFilters != null) filters = inputFilters

            setText(text.value)
            setSelection(text.value.length)
            setTextColor(color.toArgb())
            placeholder?.let { setHint(it) }

            setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizeToUse)
            typefaceToUse?.let { setTypeface(it) }

            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )

            privateImeOptions = StringBuilder().apply {
                if(!autocorrect || privateText) append("org.futo.inputmethod.latin.NoSuggestions=1,")
                if(forceQwerty) append("org.futo.inputmethod.latin.ForceLayout=qwerty,org.futo.inputmethod.latin.ForceLocale=zz,")
                if(forcedLayout != null) append(forcedLayout)
            }.toString()

            if (privateText) minimumHeight = height.toInt() else setHeight(height.toInt())

            if(onOverride != null) {
                val editorInfo = EditorInfo().apply {
                    this.inputType = inputType
                    this.packageName = context.packageName
                }
                onCreateInputConnection(editorInfo)

                if(!ATLCompat.IsATL) onOverride.invoke(inputConnection!!, editorInfo)
            }

            // Remove underline and padding
            background = null
            setPadding(0, 0, 0, 0)

            if(!multiline) {
                setOnEditorActionListener { view, actionId, ev ->
                    if (!privateText || ownsOverride?.invoke() == true) currentOnEnter.value?.invoke()
                    return@setOnEditorActionListener true
                }
            }

            if(autofocus) requestFocus()
        }
    }

    LaunchedEffect(text.value) {
        if(editText.connectionGate.isActive() && text.value != editText.getText().toString()) {
            editText.setText(text.value)
        }
    }

    AndroidView(
        factory = { editText },
        modifier = modifier,
        update = { view ->
            if (privateText) {
                if (view.layoutDirection != privateLayoutDirection) view.layoutDirection = privateLayoutDirection
                if (view.hint?.toString() != placeholder) view.hint = placeholder
                if (view.textSize != textSizeToUse) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizeToUse)
                val metrics = view.paint.fontMetricsInt
                val minimum = maxOf(height.toInt(), metrics.bottom - metrics.top + view.compoundPaddingTop + view.compoundPaddingBottom)
                if (view.minimumHeight != minimum) view.minimumHeight = minimum
            }
        },
        onRelease = { view ->
            // Release only the connection captured by this composition. Never clear the successor.
            try { onUnoverride?.invoke() } finally {
                if (privateText) {
                    val connection = view.inputConnection as? ActionEditTextInputConnection
                    if (connection != null) connection.revokePrivateEditor() else view.revokePrivateEditor()
                }
            }
        }
    )

    val fgColor = LocalContentColor.current
    val primaryColor = MaterialTheme.colorScheme.primary

    val editorSurface = MaterialTheme.colorScheme.surface
    val outlineColor = MaterialTheme.colorScheme.outline
    val density = LocalDensity.current.density
    LaunchedEffect(fgColor, primaryColor, editorSurface, outlineColor, density, privateText) {
        val highlight = primaryColor.copy(alpha = 0.7f).toArgb()
        val palette = if (privateText) CollectionContrast.fieldPalette(editorSurface.toArgb(), fgColor.toArgb(), highlight,
            primaryColor.toArgb(), editorSurface.toArgb()) else null
        val ink = palette?.ink ?: fgColor.toArgb()
        val cursor = palette?.outline ?: primaryColor.toArgb()
        editText.setTextColor(ink)
        editText.setHintTextColor(palette?.ink ?: fgColor.copy(alpha = 0.7f).toArgb())
        editText.highlightColor = palette?.selection ?: highlight
        if (palette != null) {
            fun background(strokeWidth: Int, strokeColor: Int) = GradientDrawable().apply {
                setColor(palette.background)
                cornerRadius = 6 * density
                setStroke(strokeWidth, strokeColor)
            }
            val focusedStroke = (2 * density).toInt().coerceAtLeast(2)
            val idleStroke = density.toInt().coerceAtLeast(1)
            val idleColor = CollectionContrast.foreground(outlineColor.toArgb(), listOf(palette.background), 3.0)
            editText.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), background(focusedStroke, cursor))
                addState(intArrayOf(), background(idleStroke, idleColor))
            }
            val pad = (8 * density).toInt().coerceAtLeast(focusedStroke)
            editText.setPadding(pad, pad, pad, pad)
            val metrics = editText.paint.fontMetricsInt
            editText.minimumHeight = maxOf(height.toInt(), metrics.bottom - metrics.top + editText.compoundPaddingTop + editText.compoundPaddingBottom)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            editText.textCursorDrawable?.setTint(cursor)
            editText.textSelectHandle?.setTint(cursor)
            editText.textSelectHandleLeft?.setTint(cursor)
            editText.textSelectHandleRight?.setTint(cursor)
        }
    }

    val token = LocalView.current.windowToken
    val scope = LocalLifecycleOwner.current
    DisposableEffect(autofocus, token) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        var disposed = false
        fun focusOwnedEditor() {
            if (!disposed && editText.connectionGate.isActive() && (!privateText || (editText.isAttachedToWindow && ownsOverride?.invoke() == true))) {
                editText.requestFocus()
                if (!privateText) imm.showSoftInput(editText, 0)
            }
        }
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                focusOwnedEditor()
            }
            override fun onViewDetachedFromWindow(v: View) = Unit
        }
        val focusJob = if (autofocus) scope.lifecycleScope.launch(Dispatchers.Main) {
            if (privateText && !editText.isAttachedToWindow && !disposed) editText.addOnAttachStateChangeListener(attachListener)
            else focusOwnedEditor()
        } else null

        onDispose {
            disposed = true
            editText.removeOnAttachStateChangeListener(attachListener)
            focusJob?.cancel()
            // Private action editors use the host IME. A stale disposal must not hide it.
            if (!privateText) imm.hideSoftInputFromWindow(token, 0)
        }
    }
}

@Composable
fun ActionTextEditor(
    text: MutableState<String>,
    multiline: Boolean = false,
    textSize: TextUnit = 16.sp,
    typeface: Typeface? = null,
    autocorrect: Boolean = false,
    modifier: Modifier = Modifier.fillMaxSize(),
    afterOverride: (() -> Unit)? = null,
    onConnectionAcquired: ((InputConnection) -> Unit)? = null,
    mayAcquirePrivateConnection: (() -> Boolean)? = null,
    afterUnOverride: ((Boolean) -> Unit)? = null,
    onEnter: (() -> Unit)? = null,
    autofocus: Boolean = true,
    inputFilters: Array<InputFilter>? = null,
    placeholder: String? = null,
    privateText: Boolean = false
) {
    val manager = if(!LocalInspectionMode.current) LocalManager.current else null
    val owned = remember(manager) { arrayOfNulls<InputConnection>(1) }
    GenericEditTextCompose(
        text = text,
        multiline = multiline,
        textSize = textSize,
        typeface = typeface,
        autocorrect = autocorrect,
        placeholder = placeholder,
        modifier = modifier,
        autofocus = autofocus,
        onEnter = onEnter,
        onOverride = { ic, ed ->
            if (privateText && mayAcquirePrivateConnection?.invoke() == false) {
                (ic as? ActionEditTextInputConnection)?.revokePrivateEditor()
            } else {
                manager!!.overrideInputConnection(ic, ed)
                owned[0] = ic
                onConnectionAcquired?.invoke(ic)
                afterOverride?.invoke()
            }
        },
        onUnoverride = {
            val connection = owned[0]
            owned[0] = null
            val result = connection?.let { manager!!.unsetInputConnection(it) } ?: false
            afterUnOverride?.invoke(result)
        },
        ownsOverride = { owned[0]?.let { manager?.ownsInputConnection(it) } == true &&
            (!privateText || mayAcquirePrivateConnection?.invoke() != false) },
        inputFilters = inputFilters,
        privateText = privateText,
    )
}

@Composable
fun SettingsTextEdit(
    text: MutableState<String>,
    multiline: Boolean = false,
    placeholder: String? = null,
    textSize: TextUnit = 16.sp,
    icon: (@Composable () -> Unit)? = null,
    autocorrect: Boolean = true,
    autofocus: Boolean = false,
    forceQwerty: Boolean = false,
    forcedLayout: String? = null,
    error: Boolean = false,
) {
    Surface(
        color = if(error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, if(error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(8.dp, 0.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            icon?.let {
                it.invoke()
                Spacer(modifier = Modifier.width(8.dp))
            }

            GenericEditTextCompose(
                text = text,
                multiline = multiline,
                textSize = textSize,
                placeholder = placeholder,
                autocorrect = autocorrect,
                autofocus = autofocus,
                forceQwerty = forceQwerty,
                forcedLayout = forcedLayout
            )
        }
    }
}

@Composable
fun ActionHeaderSearch(searchText: MutableState<String>, modifier: Modifier = Modifier, placeholder: String? = null, privateText: Boolean = false) {
    Surface(
        color = LocalKeyboardScheme.current.keyboardContainer,
        contentColor = LocalKeyboardScheme.current.onKeyboardContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .padding(2.dp)
    ) {
        Box(
            modifier = Modifier.padding(8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            ActionTextEditor(text = searchText, placeholder = placeholder, privateText = privateText)
        }
    }
}

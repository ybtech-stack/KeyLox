package io.github.theonionsarewatching.nova.ui

import android.content.Context
import android.provider.Settings
import android.text.Selection
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.theonionsarewatching.nova.util.Prefs

class KeypadEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle
) : AppCompatEditText(context, attrs, defStyleAttr) {
    var preImeKeyHandler: ((KeyEvent) -> Boolean)? = null

    private var downPressTime = Long.MIN_VALUE
    private var downPressEventTime = Long.MIN_VALUE
    private var imeOwnsDownPress = false
    private var centerPressTime = Long.MIN_VALUE
    private var centerPressEventTime = Long.MIN_VALUE
    private var imeOwnsCenterPress = false

    /** Keep the editor as the last focus stop; Enter still inserts a newline. */
    internal fun handleComposeKey(event: KeyEvent, onSend: () -> Unit): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (deferDownToIme(event)) return false
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val content = text
                    val lines = layout
                    if (content != null && lines != null) {
                        if (event.isShiftPressed) Selection.extendDown(content, lines)
                        else Selection.moveDown(content, lines)
                    }
                }
                // At the last line Down stays here, without letting the IME
                // convert it into a newline or Android move focus to a label.
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER -> {
                trackCenterPress(event)
                // Selection owns the entire press, including repeats/release
                // delivered after the keyboard removes its composing spans.
                if (imeOwnsCenterPress) return false
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) onSend()
                return true
            }
        }
        return false
    }

    private companion object {
        /** Standard and CTS (smart-t9-cts.apk) builds. */
        val SMART_T9_PACKAGES = setOf("com.flipphoneguy.t9", "com.android.cts.smartt9")
    }

    /** Decide once per physical press whether the keyboard owns OK. */
    private fun trackCenterPress(event: KeyEvent) {
        val newPress = event.downTime != centerPressTime ||
            (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                event.eventTime != centerPressEventTime)
        if (newPress) {
            centerPressTime = event.downTime
            centerPressEventTime = event.eventTime
            imeOwnsCenterPress = hasImeComposingText()
        }
    }

    internal fun deferDownToIme(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_DPAD_DOWN) return false
        val newPress = event.downTime != downPressTime ||
            (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
                event.eventTime != downPressEventTime)
        if (newPress) {
            downPressTime = event.downTime
            downPressEventTime = event.eventTime
            // Kyocera's expanded word choices occupy the IME inset. Inline
            // composing text alone must not disable our no-newline Down path.
            imeOwnsDownPress = hasImeComposingText() &&
                ViewCompat.getRootWindowInsets(this)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        // Keep the same owner through pre-IME/Activity dispatch, repeats and
        // key-up, even if the IME changes its panel while handling the press.
        return imeOwnsDownPress
    }

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
        val smartT9 = isSmartT9Active()
        if (smartT9 && keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            // Record before the keyboard can commit a word and hand the same
            // press back with its composing span already cleared.
            trackCenterPress(event)
        } else if (smartT9 && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            // A Down the keyboard hands back stays in the editor.
            downPressTime = event.downTime
            downPressEventTime = event.eventTime
            imeOwnsDownPress = false
        } else if (preImeKeyHandler?.invoke(event) == true) {
            return true
        }
        if (smartT9) requestImeForKeypadTyping(event)
        return super.onKeyPreIme(keyCode, event)
    }

    /** Smart T9 drives its menus with OK and Down, even with no word being
     *  composed, so it gets those keys first on any phone. Other keyboards keep
     *  the pre-IME path (Kyocera Mediumkey turns Down into a newline). */
    private fun isSmartT9Active(): Boolean =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/') in SMART_T9_PACKAGES

    /** Smart T9 opens its own window on a keypress without the system having
     *  asked for it, which on Android 11+ can leave it below the screen. Ask
     *  for it when typing starts and it is not shown. Touch mode is left to
     *  tap-to-show. */
    private fun requestImeForKeypadTyping(event: KeyEvent) {
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return
        val typingKey = event.keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 ||
            event.keyCode == KeyEvent.KEYCODE_STAR || event.keyCode == KeyEvent.KEYCODE_POUND
        if (!typingKey || Prefs.get(context).touchMode) return
        if (ViewCompat.getRootWindowInsets(this)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        ) return
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(this, 0)
    }
}

internal fun EditText.hasImeComposingText(): Boolean {
    val editable = text ?: return false
    return BaseInputConnection.getComposingSpanStart(editable) >= 0 &&
        BaseInputConnection.getComposingSpanEnd(editable) >= 0
}

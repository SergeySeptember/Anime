package local.animesources

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

internal fun Activity.searchTitles(
    initial: String, title: Int = R.string.search, confirm: Int = R.string.find, numeric: Boolean = false, search: (String) -> Unit
) {
    var hideKeyboard: () -> Unit = {}
    val input = object : EditText(this) {
        override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
            if (keyCode == KeyEvent.KEYCODE_BACK && hasFocus()) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) hideKeyboard()
                return true
            }
            return super.onKeyPreIme(keyCode, event)
        }
    }.apply {
        setSingleLine()
        inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
        imeOptions = (if (confirm == R.string.find) EditorInfo.IME_ACTION_SEARCH else EditorInfo.IME_ACTION_DONE) or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI
        filters = arrayOf(InputFilter.LengthFilter(150))
        setText(if (numeric) "" else initial)
        if (numeric) hint = getString(R.string.episode_number_hint)
        setSelectAllOnFocus(true)
        if (!numeric) selectAll()
    }
    val dialog = AlertDialog.Builder(this).setTitle(title).setView(input)
        .setPositiveButton(confirm, null)
        .setNegativeButton(android.R.string.cancel, null)
        .create()
    val imm = getSystemService(InputMethodManager::class.java)
    hideKeyboard = {
        imm.hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
    }
    var submitted = false
    fun submit() {
        if (submitted) return
        submitted = true
        val query = input.text.toString().trim()
        hideKeyboard()
        dialog.dismiss()
        search(query)
    }
    input.setOnEditorActionListener { _, action, event ->
        val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER || event?.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
        when {
            enter -> {
                if (event?.action == KeyEvent.ACTION_UP && !event.isCanceled) submit()
                true
            }
            action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_DONE -> {
                submit()
                true
            }
            else -> false
        }
    }
    dialog.setOnKeyListener { _, code, event ->
        if (!input.hasFocus()) return@setOnKeyListener false
        when (code) {
            KeyEvent.KEYCODE_BACK -> {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) hideKeyboard()
                true
            }
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) submit()
                true
            }
            else -> false
        }
    }
    input.requestFocus()
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
}

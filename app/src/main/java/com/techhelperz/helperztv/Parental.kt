package com.techhelperz.helperztv

import android.app.Activity
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

/**
 * Parental PIN prompts. The PIN itself lives in [Store] (hashed there);
 * this object only handles the dialogs. All calls are UI-thread.
 */
object Parental {

    /**
     * Runs [onOk] immediately when no PIN is set; otherwise asks for the
     * PIN first. A wrong PIN shows a toast and keeps the dialog open so
     * the user can retry or cancel.
     */
    fun requirePin(activity: Activity, title: String, onOk: () -> Unit) {
        if (!Store.hasPin) {
            onOk()
            return
        }
        pinDialog(activity, title, "Enter your parental PIN.", "Unlock") { pin ->
            if (Store.checkPin(pin)) {
                onOk()
                true
            } else {
                Toast.makeText(activity, "Wrong PIN", Toast.LENGTH_SHORT).show()
                false
            }
        }
    }

    /** Guards a locked entry/category item behind the PIN, if one is set. */
    fun guardEntry(activity: Activity, entry: Entry, onOk: () -> Unit) {
        if (Store.hasPin && Store.isEntryLocked(entry)) {
            requirePin(activity, "Locked — enter PIN", onOk)
        } else {
            onOk()
        }
    }

    /**
     * Sets a new PIN (4–8 digits, entered twice). When a PIN already
     * exists the current one must be entered first, so this doubles as
     * "change PIN".
     */
    fun promptSetPin(activity: Activity, onDone: () -> Unit) {
        if (Store.hasPin) {
            requirePin(activity, "Enter current PIN") {
                promptNewPin(activity, onDone)
            }
        } else {
            promptNewPin(activity, onDone)
        }
    }

    /** Same as [promptSetPin]; it verifies the current PIN first. */
    fun promptChangePin(activity: Activity, onDone: () -> Unit) =
        promptSetPin(activity, onDone)

    /** Removes the PIN after verifying the current one. */
    fun promptRemovePin(activity: Activity, onDone: () -> Unit) {
        if (!Store.hasPin) {
            onDone()
            return
        }
        requirePin(activity, "Enter PIN to remove it") {
            Store.clearPin()
            Toast.makeText(activity, "Parental PIN removed", Toast.LENGTH_SHORT).show()
            onDone()
        }
    }

    // ---- Internals -----------------------------------------------------------

    private fun promptNewPin(activity: Activity, onDone: () -> Unit) {
        pinDialog(
            activity,
            "Set parental PIN",
            "Choose a PIN of 4 to 8 digits. Adult categories and locked " +
                "items will ask for it.",
            "Continue"
        ) { newPin ->
            if (!isValidPin(newPin)) {
                Toast.makeText(
                    activity,
                    "PIN must be 4 to 8 digits",
                    Toast.LENGTH_SHORT
                ).show()
                false
            } else {
                promptConfirmPin(activity, newPin, onDone)
                true
            }
        }
    }

    private fun promptConfirmPin(
        activity: Activity,
        newPin: String,
        onDone: () -> Unit
    ) {
        pinDialog(
            activity,
            "Confirm PIN",
            "Enter the same PIN again.",
            "Set PIN"
        ) { confirm ->
            if (confirm == newPin) {
                Store.setPin(newPin)
                Toast.makeText(
                    activity,
                    "Parental PIN set",
                    Toast.LENGTH_SHORT
                ).show()
                onDone()
                true
            } else {
                Toast.makeText(
                    activity,
                    "PINs do not match, try again",
                    Toast.LENGTH_SHORT
                ).show()
                false
            }
        }
    }

    private fun isValidPin(pin: String): Boolean =
        pin.length in 4..8 && pin.all { it.isDigit() }

    /**
     * Numeric password dialog. [onPin] returns true to dismiss, false to
     * keep the dialog open (wrong PIN / invalid input) with the field
     * cleared for another try.
     */
    private fun pinDialog(
        activity: Activity,
        title: String,
        message: String,
        positiveText: String,
        onPin: (String) -> Boolean
    ) {
        if (activity.isFinishing || activity.isDestroyed) return

        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or
                InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(8))
            hint = "PIN"
            gravity = Gravity.CENTER
            textSize = 22f
            setSingleLine(true)
            // TV keyboard Done / remote Enter submits the PIN.
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * activity.resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(
                input,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setView(container)
            .setPositiveButton(positiveText, null)
            .setNegativeButton("Cancel", null)
            .create()

        // Override the positive button after showing so a wrong PIN keeps
        // the dialog open instead of dismissing it.
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                    .performClick()
                true
            } else {
                false
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pin = input.text.toString().trim()
                if (onPin(pin)) {
                    dialog.dismiss()
                } else {
                    input.text.clear()
                    input.requestFocus()
                }
            }
            input.requestFocus()
        }
        dialog.show()
    }
}

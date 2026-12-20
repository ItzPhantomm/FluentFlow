package com.fluentflow.app.overlay

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

enum class InjectResult {
    INSERTED,
    PASTED,
    COPIED_ONLY_TERMUX,
    COPIED_ONLY
}

class FluentAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isNotBlank() && pkg != packageName) {
            lastAppPackage = pkg
        }

        val isTermux = lastAppPackage == TERMUX_PKG
        val focusedEditable = findEditableFocus()
        val inTextField = focusedEditable != null || isTermux
        isTextFieldFocused = inTextField
        onFocusChanged?.invoke(inTextField, lastAppPackage)
    }

    private fun findEditableFocus(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) return focused
        return findEditableRecursive(root)
    }

    private fun findAnyFocusableNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { return it }
        root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.let { return it }
        return root
    }

    private fun findEditableRecursive(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        node ?: return null
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val found = findEditableRecursive(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    fun injectText(text: String): InjectResult {
        if (text.isBlank()) return InjectResult.COPIED_ONLY

        // Always keep clipboard synced as safety net (also required for Termux paste).
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("FluentFlow", text))

        val isTermux = lastAppPackage == TERMUX_PKG
        val target = findEditableFocus()

        if (target != null) {
            // Never treat placeholder/hint text (e.g. Discord's "Message @user") as existing typed text.
            val rawCurrent = target.text?.toString().orEmpty()
            val hintText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                target.hintText?.toString().orEmpty()
            } else ""
            val isHint = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && target.isShowingHintText) ||
                (hintText.isNotEmpty() && rawCurrent == hintText)
            val current = if (isHint) "" else rawCurrent

            val selStart = if (current.isEmpty()) 0 else target.textSelectionStart.coerceIn(0, current.length)
            val selEnd = if (current.isEmpty()) 0 else target.textSelectionEnd.coerceIn(selStart, current.length)
            val merged = if (current.isEmpty()) {
                text
            } else {
                val prefix = current.substring(0, selStart)
                val suffix = current.substring(selEnd)
                val spacer = if (prefix.isNotEmpty() && !prefix.endsWith(" ") && !prefix.endsWith("\n")) " " else ""
                "$prefix$spacer$text$suffix"
            }

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, merged)
            }
            if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                val cursor = (if (current.isEmpty()) text.length else selStart + text.length + 1)
                    .coerceAtMost(merged.length)
                target.performAction(
                    AccessibilityNodeInfo.ACTION_SET_SELECTION,
                    Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
                    }
                )
                return InjectResult.INSERTED
            }

            if (target.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                return InjectResult.PASTED
            }
        }

        // Termux uses a custom Canvas TerminalView instead of an EditText.
        // Attempt ACTION_PASTE on the active focused/terminal node first.
        val fallbackNode = findAnyFocusableNode()
        if (fallbackNode != null && fallbackNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            return InjectResult.PASTED
        }

        return if (isTermux) InjectResult.COPIED_ONLY_TERMUX else InjectResult.COPIED_ONLY
    }

    companion object {
        const val TERMUX_PKG = "com.termux"

        @Volatile
        var instance: FluentAccessibilityService? = null

        @Volatile
        var lastAppPackage: String = ""

        @Volatile
        var isTextFieldFocused: Boolean = false

        var onFocusChanged: ((Boolean, String) -> Unit)? = null

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val enabled = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            return enabled.contains("${context.packageName}/${FluentAccessibilityService::class.java.name}")
        }
    }
}

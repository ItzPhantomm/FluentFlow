package com.fluentflow.app.overlay

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

enum class InjectResult {
    INSERTED,
    PASTED,
    PASSWORD_PROTECTED,
    COPIED_ONLY_TERMUX,
    SAVED_NO_COPY,
    COPIED_ONLY
}

class FluentAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        lastConnectedMs = System.currentTimeMillis()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
    }

    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == packageName || isIgnoredSystemOrVoicePkg(pkg)) {
            return
        }
        lastAppPackage = pkg

        val isTermux = pkg == TERMUX_PKG
        val focusedEditable = findEditableFocus()
        val inTextField = focusedEditable != null || isTermux
        isTextFieldFocused = inTextField
        onFocusChanged?.invoke(inTextField, lastAppPackage)
    }

    private fun isIgnoredSystemOrVoicePkg(pkg: String): Boolean {
        val p = pkg.lowercase()
        return p.contains("inputmethod") ||
            p.contains("honeyboard") ||
            p.contains("swiftkey") ||
            p.contains("gboard") ||
            p.contains("googlequicksearchbox") ||
            p.contains("android.tts") ||
            p.contains("systemui") ||
            p.contains("speechservices") ||
            p.contains("voiceaccess")
    }

    /** Returns roots for real app windows (skipping our own overlay, IMEs & system bars), top layer first. */
    private fun candidateWindowRoots(): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        // Always try rootInActiveWindow first — it's the most accurate node tree for typing.
        val active = rootInActiveWindow
        if (active != null) {
            val pkg = active.packageName?.toString().orEmpty()
            if (pkg != packageName && !isIgnoredSystemOrVoicePkg(pkg)) {
                roots.add(active)
            }
        }
        runCatching {
            val winList = windows
                ?.filter { w -> w.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?.sortedByDescending { if (it.isActive || it.isFocused) 1000 + it.layer else it.layer }
                .orEmpty()
            for (w in winList) {
                val r = w.root ?: continue
                val pkg = r.packageName?.toString().orEmpty()
                if (pkg != packageName && !isIgnoredSystemOrVoicePkg(pkg) && roots.none { it == r }) {
                    roots.add(r)
                }
            }
        }
        return roots
    }

    private fun findEditableFocus(): AccessibilityNodeInfo? {
        for (root in candidateWindowRoots()) {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null && !focused.isPassword && isEditableLike(focused)) return focused
            findEditableRecursive(root, requireFocused = true)?.let { return it }
        }
        // React Native / Jetpack Compose (Discord, ChatGPT) sometimes drops FOCUS_INPUT when
        // the user taps an overlay pill — fall back to the visible editable box in the top app window.
        for (root in candidateWindowRoots()) {
            findEditableRecursive(root, requireFocused = false)?.let { return it }
        }
        return null
    }

    private fun findTerminalNode(): AccessibilityNodeInfo? {
        for (root in candidateWindowRoots()) {
            if (root.packageName?.toString() != TERMUX_PKG) continue
            val found = findByClassRecursive(root, "TerminalView")
            if (found != null) return found
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { return it }
            return root
        }
        return null
    }

    private fun findByClassRecursive(node: AccessibilityNodeInfo?, target: String): AccessibilityNodeInfo? {
        node ?: return null
        if (node.className?.toString()?.contains(target, ignoreCase = true) == true) return node
        for (i in 0 until node.childCount) {
            findByClassRecursive(node.getChild(i), target)?.let { return it }
        }
        return null
    }

    private fun isEditableLike(node: AccessibilityNodeInfo): Boolean {
        if (node.isEditable) return true
        val cls = node.className?.toString().orEmpty()
        if (cls.contains("EditText", ignoreCase = true) ||
            cls.contains("TextInput", ignoreCase = true) ||
            cls.contains("AutoComplete", ignoreCase = true)
        ) {
            return true
        }
        return node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }
    }

    private fun findEditableRecursive(
        node: AccessibilityNodeInfo?,
        requireFocused: Boolean
    ): AccessibilityNodeInfo? {
        node ?: return null
        if (node.isVisibleToUser && !node.isPassword && isEditableLike(node)) {
            if (!requireFocused || node.isFocused || node.isAccessibilityFocused) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findEditableRecursive(node.getChild(i), requireFocused)
            if (found != null) return found
        }
        return null
    }

    private fun isPasswordFocused(): Boolean {
        for (root in candidateWindowRoots()) {
            val f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (f != null && f.isPassword) return true
        }
        return false
    }

    private fun pasteWithClipboardPolicy(
        node: AccessibilityNodeInfo,
        text: String,
        allowClipboardCopy: Boolean
    ): Boolean {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val previousClip: ClipData? = if (!allowClipboardCopy) {
            runCatching { cm.primaryClip }.getOrNull()
        } else null

        cm.setPrimaryClip(ClipData.newPlainText("FluentFlow", text))
        val pasted = runCatching { node.performAction(AccessibilityNodeInfo.ACTION_PASTE) }.getOrDefault(false)

        if (!allowClipboardCopy) {
            // Wait long enough for the target app to actually consume the pasted text before restoring clipboard.
            handler.postDelayed({
                runCatching {
                    if (previousClip != null) cm.setPrimaryClip(previousClip)
                    else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cm.clearPrimaryClip()
                }
            }, 1_200L)
        }
        return pasted
    }

    private fun setTextOnNode(target: AccessibilityNodeInfo, text: String): Boolean {
        val rawCurrent = target.text?.toString().orEmpty()
        val hintText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            target.hintText?.toString().orEmpty()
        } else ""
        val isHint = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && target.isShowingHintText) ||
            (hintText.isNotEmpty() && rawCurrent == hintText) ||
            rawCurrent.startsWith("Message @") ||
            rawCurrent.startsWith("Message #") ||
            rawCurrent.equals("Message ChatGPT", ignoreCase = true) ||
            rawCurrent.equals("Ask anything", ignoreCase = true)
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
            return true
        }
        return false
    }

    fun injectText(text: String, allowClipboardCopy: Boolean = true): InjectResult {
        if (text.isBlank()) return InjectResult.SAVED_NO_COPY
        if (isPasswordFocused()) return InjectResult.PASSWORD_PROTECTED

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val isTermux = lastAppPackage == TERMUX_PKG

        // 1. Termux explicit paste attempt on TerminalView
        if (isTermux) {
            val termNode = findTerminalNode()
            if (termNode != null) {
                termNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                if (pasteWithClipboardPolicy(termNode, text, allowClipboardCopy)) {
                    return InjectResult.PASTED
                }
            }
            if (allowClipboardCopy) {
                cm.setPrimaryClip(ClipData.newPlainText("FluentFlow", text))
                return InjectResult.COPIED_ONLY_TERMUX
            }
            return InjectResult.SAVED_NO_COPY
        }

        // 2. Normal apps (WhatsApp, Discord, Gmail, ChatGPT, Compose, WebView)
        val target = findEditableFocus()
        if (target != null) {
            val targetSupportsSetText = target.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT } || target.isEditable
            if (targetSupportsSetText && setTextOnNode(target, text)) {
                if (allowClipboardCopy) cm.setPrimaryClip(ClipData.newPlainText("FluentFlow", text))
                return InjectResult.INSERTED
            }
            // Retry after explicitly requesting focus (fixes Compose / ChatGPT inputs)
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (setTextOnNode(target, text)) {
                if (allowClipboardCopy) cm.setPrimaryClip(ClipData.newPlainText("FluentFlow", text))
                return InjectResult.INSERTED
            }
            // Fallback to ACTION_PASTE (restores clipboard after 1.2s if autoCopy is OFF)
            if (pasteWithClipboardPolicy(target, text, allowClipboardCopy)) {
                return InjectResult.PASTED
            }
        }

        // 3. Last resort: paste on any focused node in top app window
        val fallback = candidateWindowRoots().firstOrNull()?.let { root ->
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
                ?: root
        }
        if (fallback != null && pasteWithClipboardPolicy(fallback, text, allowClipboardCopy)) {
            return InjectResult.PASTED
        }

        if (allowClipboardCopy) {
            cm.setPrimaryClip(ClipData.newPlainText("FluentFlow", text))
            return InjectResult.COPIED_ONLY
        }
        return InjectResult.SAVED_NO_COPY
    }

    fun runGlobalAction(action: Int): Boolean = runCatching {
        performGlobalAction(action)
    }.getOrDefault(false)

    fun captureScreenText(maxChars: Int = 2000): String {
        val root = candidateWindowRoots().firstOrNull() ?: return ""
        val sb = StringBuilder()
        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null || sb.length >= maxChars) return
            val t = node.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && !node.isPassword) {
                sb.append(t).append(' ')
            }
            for (i in 0 until node.childCount) {
                collect(node.getChild(i))
            }
        }
        collect(root)
        return sb.toString().trim().take(maxChars)
    }

    companion object {
        const val TERMUX_PKG = "com.termux"

        @Volatile
        var instance: FluentAccessibilityService? = null

        @Volatile
        var lastConnectedMs: Long = 0L

        @Volatile
        var lastAppPackage: String = ""

        @Volatile
        var isTextFieldFocused: Boolean = false

        var onFocusChanged: ((Boolean, String) -> Unit)? = null

        fun isEnabledInSettings(context: Context): Boolean {
            val enabled = android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            return enabled.contains("${context.packageName}/${FluentAccessibilityService::class.java.name}")
        }

        fun isLive(): Boolean = instance != null

        /** Detects Android's "ON in Settings, silently killed/unbound" glitch. */
        fun isStuckOff(context: Context): Boolean =
            isEnabledInSettings(context) && instance == null

        fun isEnabled(context: Context): Boolean = isLive() || isEnabledInSettings(context)
    }
}

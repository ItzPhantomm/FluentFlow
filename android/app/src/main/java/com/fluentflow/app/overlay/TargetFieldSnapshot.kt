package com.fluentflow.app.overlay

/**
 * Immutable snapshot of the active text field captured the moment dictation starts.
 * Used to (a) lock insertion to the original field so switching apps never dumps text
 * into the wrong chat, (b) power Edit Mode on highlighted text, and (c) pass opt-in
 * nearby spelling context to cleanup (never captured for password fields).
 */
data class TargetFieldSnapshot(
    val packageName: String,
    val windowId: Int,
    val viewId: String,
    val className: String,
    val originalText: String,
    val selStart: Int,
    val selEnd: Int,
    val selectedText: String,
    val nearbyContext: String,
    val capturedAtMs: Long = System.currentTimeMillis()
) {
    val hasSelection: Boolean get() = selectedText.isNotBlank() && selEnd > selStart

    /**
     * Checks whether the current field still matches this snapshot when Original-Field Lock is ON.
     * Allows empty-to-empty or unchanged text; rejects if the user switched apps or edited heavily.
     */
    fun matches(currentPkg: String, currentWindowId: Int, currentText: String): Boolean {
        if (packageName.isNotBlank() && currentPkg.isNotBlank() && currentPkg != packageName) {
            return false
        }
        if (windowId != -1 && currentWindowId != -1 && currentWindowId != windowId) {
            return false
        }
        return currentText == originalText
    }
}

enum class WriteClassification {
    INSERTED,
    NOT_INSERTED,
    UNVERIFIED
}

/**
 * Read-back verification modeled after notype's AppTextInsertionCore:
 * only NOT_INSERTED is safe for automatic ACTION_PASTE fallback (prevents duplicate inserts).
 */
object WriteVerifier {
    fun classify(
        originalValue: String,
        expectedValue: String,
        writeSucceeded: Boolean,
        observedValue: String?
    ): WriteClassification {
        if (observedValue != null && observedValue == expectedValue) {
            return WriteClassification.INSERTED
        }
        if (!writeSucceeded && observedValue != null && observedValue == originalValue) {
            return WriteClassification.NOT_INSERTED
        }
        return WriteClassification.UNVERIFIED
    }
}

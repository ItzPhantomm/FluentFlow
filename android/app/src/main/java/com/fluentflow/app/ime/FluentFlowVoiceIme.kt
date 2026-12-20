package com.fluentflow.app.ime

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.fluentflow.app.audio.SpeechController
import com.fluentflow.app.core.NativeBridge
import com.fluentflow.app.data.AppRepository

/**
 * Lightweight voice keyboard (InputMethodService).
 * Works directly inside Termux, SSH clients, and any canvas terminal where Accessibility cannot inject text.
 */
class FluentFlowVoiceIme : InputMethodService() {

    private lateinit var repo: AppRepository
    private lateinit var speech: SpeechController
    private var statusView: TextView? = null
    private var micButton: Button? = null
    private var listening = false

    override fun onCreate() {
        super.onCreate()
        repo = AppRepository(this)
        speech = SpeechController(
            context = this,
            onPartial = { partial -> statusView?.text = partial.takeLast(48) },
            onFinal = { raw ->
                val prefs = repo.loadPrefs()
                val terms = repo.loadTerms()
                val pkg = currentInputEditorInfo?.packageName.orEmpty()
                val polished = NativeBridge.polish(
                    rawText = raw,
                    styleId = prefs.activeStyle,
                    fillerLevel = prefs.fillerLevel,
                    terms = terms,
                    appPackage = pkg
                ).polishedText
                if (polished.isNotBlank()) {
                    currentInputConnection?.commitText(polished, 1)
                    statusView?.text = "Inserted ✓"
                } else {
                    statusView?.text = "Tap mic to speak"
                }
            },
            onAmplitude = { amp ->
                val scale = 1f + (amp * 0.14f)
                micButton?.animate()?.scaleX(scale)?.scaleY(scale)?.setDuration(70)?.start()
            },
            onState = { active ->
                listening = active
                micButton?.text = if (active) "Stop" else "Speak"
                micButton?.background = pillBg(if (active) "#E11D48" else "#1B6EF3")
                if (!active) {
                    micButton?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(120)?.start()
                }
            },
            onError = { err -> statusView?.text = err }
        )
    }

    override fun onDestroy() {
        speech.stop()
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }

        val status = TextView(this).apply {
            text = "FluentFlow Voice · Tap Speak (works in Termux)"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 13f
            gravity = Gravity.CENTER
            maxLines = 2
            setPadding(dp(8), 0, dp(8), dp(10))
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val switchBtn = Button(this).apply {
            text = "Keyboard"
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = pillBg("#334155")
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                speech.stop()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }
        }

        val mic = Button(this).apply {
            text = "Speak"
            setTextColor(Color.WHITE)
            isAllCaps = false
            textSize = 16f
            background = pillBg("#1B6EF3")
            val lp = LinearLayout.LayoutParams(dp(156), dp(50)).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
            }
            layoutParams = lp
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (listening) {
                    speech.stop()
                } else {
                    val prefs = repo.loadPrefs()
                    val terms = repo.loadTerms().map { it.replacement }
                    status.text = "Listening…"
                    speech.start(prefs.offlineOnly, prefs.pauseSeconds, prefs.speechLanguage, terms)
                }
            }
        }

        val spaceBtn = Button(this).apply {
            text = "Enter"
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = pillBg("#334155")
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                currentInputConnection?.commitText("\n", 1)
            }
        }

        row.addView(switchBtn)
        row.addView(mic)
        row.addView(spaceBtn)

        root.addView(status)
        root.addView(row)

        statusView = status
        micButton = mic
        return root
    }

    private fun pillBg(hex: String) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(99).toFloat()
        setColor(Color.parseColor(hex))
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()
}

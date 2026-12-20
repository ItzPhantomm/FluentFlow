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
import com.fluentflow.app.audio.CloudWhisperController
import com.fluentflow.app.audio.RemoteSttProvider
import com.fluentflow.app.audio.SpeechController
import com.fluentflow.app.audio.WhisperController
import com.fluentflow.app.core.NativeBridge
import com.fluentflow.app.data.AppRepository
import com.fluentflow.app.model.ModelInstaller

/**
 * Lightweight FluentFlow Voice Keyboard (InputMethodService).
 * Commits text directly into Termux, SSH clients, and any canvas terminal via InputConnection.commitText().
 */
class FluentFlowVoiceIme : InputMethodService() {

    private lateinit var repo: AppRepository
    private lateinit var installer: ModelInstaller
    private lateinit var speech: SpeechController
    private lateinit var whisper: WhisperController
    private lateinit var cloudStt: CloudWhisperController
    private var statusView: TextView? = null
    private var micButton: Button? = null
    private var listening = false

    override fun onCreate() {
        super.onCreate()
        repo = AppRepository(this)
        installer = ModelInstaller(this)

        val onPartialCb: (String) -> Unit = { partial -> statusView?.text = partial.takeLast(56) }
        val onFinalCb: (String) -> Unit = { raw ->
            val prefs = repo.loadPrefs()
            val terms = repo.loadTerms()
            val pkg = currentInputEditorInfo?.packageName.orEmpty()
            val effectiveStyle = NativeBridge.resolveEffectiveStyle(prefs.activeStyle, pkg, prefs.perAppStyles)
            val out = NativeBridge.polish(
                rawText = raw,
                styleId = effectiveStyle,
                fillerLevel = prefs.fillerLevel,
                terms = terms,
                appPackage = pkg
            )
            val polished = out.polishedText
            if (polished.isNotBlank()) {
                currentInputConnection?.commitText(polished, 1)
                repo.recordDictationStat(out.wordCountPolished, out.fillersRemoved, out.latencyMicros)
                statusView?.text = "Inserted ✓ (${out.styleId})"
            } else {
                statusView?.text = "Tap Speak to dictate"
            }
        }
        val onAmpCb: (Float) -> Unit = { amp ->
            val scale = 1f + (amp * 0.14f)
            micButton?.animate()?.scaleX(scale)?.scaleY(scale)?.setDuration(70)?.start()
        }
        val onStateCb: (Boolean) -> Unit = { active ->
            listening = active
            micButton?.text = if (active) "Stop" else "Speak"
            micButton?.background = pillBg(if (active) "#E11D48" else "#1B6EF3")
            if (!active) {
                micButton?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(120)?.start()
            }
        }
        val onErrCb: (String) -> Unit = { err -> statusView?.text = err }
        val onCloudErrCb: (String) -> Unit = { err ->
            val prefs = repo.loadPrefs()
            if (prefs.autoFallbackEngine && !err.contains("No speech", ignoreCase = true)) {
                statusView?.text = "Fallback → local ($err)"
                val terms = repo.loadTerms().map { it.replacement }
                val model = NativeBridge.models().find { it.id == prefs.activeWhisperModelId && it.category == "stt" }
                val file = model?.let { installer.modelFile(it) }
                if (model != null && file != null && installer.isInstalled(model)) {
                    whisper.start(file, prefs.pauseSeconds, prefs.speechLanguage)
                } else {
                    speech.start(prefs.offlineOnly, prefs.pauseSeconds, prefs.speechLanguage, terms)
                }
            } else {
                statusView?.text = err
            }
        }

        speech = SpeechController(this, onPartialCb, onFinalCb, onAmpCb, onStateCb, onErrCb)
        whisper = WhisperController(this, onPartialCb, onFinalCb, onAmpCb, onStateCb, onErrCb)
        cloudStt = CloudWhisperController(this, onPartialCb, onFinalCb, onAmpCb, onStateCb, onCloudErrCb)
    }

    override fun onDestroy() {
        speech.stop()
        whisper.release()
        cloudStt.stop()
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#070B14")) // FluentFlow Brand Obsidian
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }

        val status = TextView(this).apply {
            text = "FluentFlow Voice · Ready (Direct Termux typing)"
            setTextColor(Color.parseColor("#9FB0C9"))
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
            setTextColor(Color.parseColor("#E2E8F0"))
            isAllCaps = false
            background = pillBg("#17233B")
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                stopAll()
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
                    stopAll()
                } else {
                    startActiveEngine(status)
                }
            }
        }

        val enterBtn = Button(this).apply {
            text = "Enter"
            setTextColor(Color.parseColor("#E2E8F0"))
            isAllCaps = false
            background = pillBg("#17233B")
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                currentInputConnection?.commitText("\n", 1)
            }
        }

        row.addView(switchBtn)
        row.addView(mic)
        row.addView(enterBtn)
        root.addView(status)
        root.addView(row)

        statusView = status
        micButton = mic
        return root
    }

    private fun stopAll() {
        speech.stop()
        whisper.stop()
        cloudStt.stop()
    }

    private fun startActiveEngine(status: TextView) {
        val prefs = repo.loadPrefs()
        val terms = repo.loadTerms().map { it.replacement }
        status.text = "Listening…"
        when (prefs.speechEngine) {
            "vps" -> cloudStt.start(RemoteSttProvider.VPS, prefs.vpsEndpointUrl, prefs.apiKey, prefs.pauseSeconds, prefs.speechLanguage)
            "cloudflare" -> cloudStt.start(RemoteSttProvider.CLOUDFLARE, prefs.cloudflareWorkerUrl, prefs.apiKey, prefs.pauseSeconds, prefs.speechLanguage)
            "groq" -> cloudStt.start(RemoteSttProvider.GROQ, "", prefs.groqApiKey, prefs.pauseSeconds, prefs.speechLanguage)
            "whisper" -> {
                val model = NativeBridge.models().find { it.id == prefs.activeWhisperModelId && it.category == "stt" }
                val file = model?.let { installer.modelFile(it) }
                if (model != null && file != null && installer.isInstalled(model)) {
                    whisper.start(file, prefs.pauseSeconds, prefs.speechLanguage)
                } else {
                    speech.start(prefs.offlineOnly, prefs.pauseSeconds, prefs.speechLanguage, terms)
                }
            }
            else -> speech.start(prefs.offlineOnly, prefs.pauseSeconds, prefs.speechLanguage, terms)
        }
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

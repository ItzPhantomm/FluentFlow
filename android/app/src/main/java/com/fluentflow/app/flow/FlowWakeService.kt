package com.fluentflow.app.flow

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.fluentflow.app.MainActivity
import com.fluentflow.app.core.NativeBridge
import com.fluentflow.app.data.AppRepository
import com.fluentflow.app.model.ModelInstaller
import kotlin.concurrent.thread
import kotlin.math.sin

/**
 * System-wide "Hey Flow" wake-word service.
 * Draws the 1:1 Flow assistant deck matching the reference design:
 * pure black rising into a deep cobalt bottom glow, hollow luminous blue/cyan ribbon orb,
 * muted "Hello Flow" greeting, bold white headline, and frosted "Ask anything…" pill with 5-bar waveform.
 */
class FlowWakeService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private lateinit var repo: AppRepository
    private lateinit var executor: FlowActionExecutor
    private lateinit var brain: FlowBrain
    private lateinit var speaker: FlowSpeaker
    private lateinit var wm: WindowManager
    private var overlayView: View? = null
    private var greetingLabel: TextView? = null
    private var headlineLabel: TextView? = null
    private var orbView: EnergyRibbonOrbView? = null
    private var waveGlyph: FiveBarGlyphView? = null
    private var awaitingCommand = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        repo = AppRepository(this)
        executor = FlowActionExecutor(this, repo)
        brain = FlowBrain(this, ModelInstaller(this))
        speaker = FlowSpeaker(this)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        active = true
        isRunning = true
        startForeground(NOTIF_ID, buildNotification())
        scheduleListen(200L)
    }

    override fun onDestroy() {
        active = false
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        dismissAssistantPopup()
        runCatching { recognizer?.destroy() }
        recognizer = null
        speaker.release()
        super.onDestroy()
    }

    private fun scheduleListen(delayMs: Long) {
        if (!active) return
        handler.removeCallbacks(listenRunnable)
        handler.postDelayed(listenRunnable, delayMs)
    }

    private val listenRunnable = Runnable {
        if (!active || !SpeechRecognizer.isRecognitionAvailable(this)) return@Runnable
        runCatching { recognizer?.destroy() }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) {
                    if (awaitingCommand) {
                        val norm = ((rmsdB + 2f) / 10f).coerceIn(0.2f, 1f)
                        waveGlyph?.setEnergy(norm)
                        orbView?.setEnergy(norm)
                    }
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) {
                    if (awaitingCommand) {
                        awaitingCommand = false
                        orbView?.setMode(OrbMode.IDLE)
                        waveGlyph?.setActive(false)
                        updatePopup("Hello Flow", "Didn't catch that.")
                        handler.postDelayed({ dismissAssistantPopup() }, 1_800L)
                    }
                    // Back off longer when another voice-to-speech app owns the microphone.
                    val micBusy = error == SpeechRecognizer.ERROR_AUDIO ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                        error == SpeechRecognizer.ERROR_CLIENT
                    scheduleListen(if (micBusy) 5_000L else 950L)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val first = list.firstOrNull().orEmpty()
                    if (awaitingCommand && first.isNotBlank()) {
                        updatePopup("Listening…", first)
                    } else if (!awaitingCommand) {
                        handleWakeHit(list, isFinal = false)
                    }
                }
                override fun onResults(results: Bundle?) {
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    if (awaitingCommand) {
                        awaitingCommand = false
                        val cmd = list.firstOrNull().orEmpty().trim()
                        if (cmd.isNotBlank()) runAssistantCommand(cmd)
                        else dismissAssistantPopup()
                        scheduleListen(2_800L)
                    } else if (!handleWakeHit(list, isFinal = true)) {
                        scheduleListen(400L)
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            startListening(intent)
        }
    }

    private fun handleWakeHit(candidates: List<String>, isFinal: Boolean): Boolean {
        val fp = repo.loadFlowPrefs()
        val kw = fp.wakeKeyword.trim().lowercase().ifBlank { "hey flow" }
        val aliases = if (kw == "hey flow") listOf("hey flow", "hey flo", "a flow", "hey blow", "hey low") else listOf(kw)

        for (heard in candidates) {
            val h = heard.lowercase()
            val matchedKw = aliases.firstOrNull { h.contains(it) } ?: continue
            val idx = h.indexOf(matchedKw)
            val tail = heard.substring((idx + matchedKw.length).coerceAtMost(heard.length)).trim().trimStart(',', ' ', '.')

            if (tail.isNotEmpty() && isFinal) {
                runCatching { recognizer?.cancel() }
                showAssistantPopup("Hello Flow", tail)
                runAssistantCommand(tail)
                scheduleListen(3_200L)
                return true
            }

            if (tail.isEmpty() && isFinal) {
                runCatching { recognizer?.cancel() }
                awaitingCommand = true
                showAssistantPopup("Hello Flow", "How can I help\nyou today?")
                orbView?.setMode(OrbMode.LISTENING)
                waveGlyph?.setActive(true)
                scheduleListen(200L)
                return true
            }
        }
        return false
    }

    private fun runAssistantCommand(command: String) {
        val fp = repo.loadFlowPrefs()
        val ap = repo.loadPrefs()
        orbView?.setMode(OrbMode.THINKING)
        waveGlyph?.setActive(false)
        updatePopup("Thinking…", command)

        val instant = NativeBridge.parseIntent(command)
        if (instant.matched && instant.actions.isNotEmpty()) {
            val first = instant.actions.first()
            if (first.requiresConfirm && fp.confirmSensitive) {
                orbView?.setMode(OrbMode.IDLE)
                updatePopup("Confirm in Flow", first.speak)
                handler.postDelayed({ dismissAssistantPopup() }, 3_500L)
                return
            }
            var lastTitle = "Done"
            var lastDetail = ""
            var lastSpeak = ""
            for (act in instant.actions) {
                val r = executor.execute(act)
                lastTitle = r.title
                lastDetail = r.detail
                lastSpeak = r.speak
            }
            orbView?.setMode(OrbMode.IDLE)
            updatePopup(lastTitle, lastDetail)
            if (fp.ttsEnabled && lastSpeak.isNotBlank()) speaker.speak(lastSpeak)
            handler.postDelayed({ dismissAssistantPopup() }, 2_800L)
            return
        }

        thread(name = "flow-wake-ai", start = true) {
            val res = brain.ask(command, fp, ap, NativeBridge.models(), repo.loadFlowMemory())
            handler.post {
                orbView?.setMode(OrbMode.IDLE)
                res.onSuccess { resp ->
                    val label = if (resp.thinkingMs > 0) "${resp.providerUsed} · ${resp.thinkingMs} ms" else resp.providerUsed
                    updatePopup(label, stripLightMarkdown(resp.reply.take(220)))
                    if (fp.ttsEnabled && resp.reply.isNotBlank()) speaker.speak(resp.reply)
                    resp.actions.filterNot { it.requiresConfirm && fp.confirmSensitive }.forEach {
                        executor.execute(it)
                    }
                    handler.postDelayed({ dismissAssistantPopup() }, 5_000L)
                }.onFailure { err ->
                    updatePopup("Flow", err.message?.take(160) ?: "AI request failed.")
                    handler.postDelayed({ dismissAssistantPopup() }, 4_500L)
                }
            }
        }
    }

    private fun stripLightMarkdown(text: String): String =
        text.replace("**", "").replace("`", "").replace(Regex("^#+\\s*", RegexOption.MULTILINE), "").trim()

    private fun showAssistantPopup(greeting: String, headline: String) {
        if (!Settings.canDrawOverlays(this)) return
        if (overlayView != null) {
            updatePopup(greeting, headline)
            return
        }

        // Exact 1:1 vertical card: pure #000000 rising into rich cobalt glow at bottom
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(28), dp(20), dp(22))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#FF000000"),
                    Color.parseColor("#FF000000"),
                    Color.parseColor("#FF04142E"),
                    Color.parseColor("#FF0B3B82"),
                    Color.parseColor("#FF1A5FB4")
                )
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(
                    dp(32).toFloat(), dp(32).toFloat(),
                    dp(32).toFloat(), dp(32).toFloat(),
                    0f, 0f, 0f, 0f
                )
                setStroke(dp(1f), Color.parseColor("#2A3B5C"))
            }
            elevation = dp(20).toFloat()
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }

        // Centered hollow luminous blue/cyan ribbon orb
        val orb = EnergyRibbonOrbView(this).apply {
            val s = dp(138)
            layoutParams = LinearLayout.LayoutParams(s, s)
        }
        card.addView(orb)

        // Muted greeting line ("Hello Flow")
        val gView = TextView(this).apply {
            text = greeting
            setTextColor(Color.parseColor("#9AA3B2"))
            textSize = 14f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        }
        card.addView(gView)

        // Bold crisp white headline ("How can I help\nyou today?")
        val hView = TextView(this).apply {
            text = headline
            setTextColor(Color.WHITE)
            textSize = 24f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1.0f)
            maxLines = 4
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(26)
            }
        }
        card.addView(hView)

        // Frosted glass "Ask anything…" pill bar + 5-bar waveform
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(58)
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#521C3E73"),
                    Color.parseColor("#663B6BA8"),
                    Color.parseColor("#888AB8EB")
                )
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(29).toFloat()
                setStroke(dp(1f), Color.parseColor("#88B8D4F5"))
            }
        }

        val askText = TextView(this).apply {
            text = "Ask anything…"
            setTextColor(Color.parseColor("#DCE8F8"))
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                dismissAssistantPopup()
                runCatching {
                    startActivity(
                        Intent(this@FlowWakeService, FlowOverlayActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                    )
                }
            }
        }
        val wave = FiveBarGlyphView(this).apply {
            val s = dp(24)
            layoutParams = LinearLayout.LayoutParams(s, s)
            setOnClickListener {
                runCatching { recognizer?.cancel() }
                awaitingCommand = true
                orb.setMode(OrbMode.LISTENING)
                setActive(true)
                updatePopup("Listening…", "Speak your command…")
                scheduleListen(180L)
            }
        }
        pill.addView(askText)
        pill.addView(wave)
        card.addView(pill)

        val backdrop = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#66000000"))
            setOnClickListener {
                awaitingCommand = false
                dismissAssistantPopup()
            }
            addView(
                card,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM
                )
            )
        }
        card.setOnClickListener { /* consume tap inside card */ }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM }

        card.translationY = dp(120).toFloat()
        backdrop.alpha = 0f
        wm.addView(backdrop, lp)
        backdrop.animate().alpha(1f).setDuration(180).start()
        card.animate()
            .translationY(0f)
            .setDuration(260)
            .setInterpolator(PathInterpolator(0.2f, 0f, 0f, 1f))
            .start()

        overlayView = backdrop
        greetingLabel = gView
        headlineLabel = hView
        orbView = orb
        waveGlyph = wave
        orb.setMode(OrbMode.LISTENING)
        wave.setActive(true)
    }

    private fun updatePopup(greeting: String, headline: String) {
        if (overlayView == null) {
            showAssistantPopup(greeting, headline)
            return
        }
        greetingLabel?.text = greeting
        headlineLabel?.text = headline
    }

    private fun dismissAssistantPopup() {
        val v = overlayView ?: return
        orbView?.stop()
        waveGlyph?.stop()
        overlayView = null
        greetingLabel = null
        headlineLabel = null
        orbView = null
        waveGlyph = null
        v.animate().alpha(0f).setDuration(160).withEndAction {
            runCatching { wm.removeView(v) }
        }.start()
    }

    private enum class OrbMode { IDLE, LISTENING, THINKING }

    private class EnergyRibbonOrbView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#557DD3FC")
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val rect = RectF()
        private var rot = 0f
        private var mode = OrbMode.IDLE
        private var energy = 0.4f
        private var running = true

        private val ticker = object : Runnable {
            override fun run() {
                if (!running) return
                rot += when (mode) {
                    OrbMode.THINKING -> 4.2f
                    OrbMode.LISTENING -> 2.4f
                    OrbMode.IDLE -> 0.9f
                }
                invalidate()
                postDelayed(this, 16L)
            }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; removeCallbacks(ticker); post(ticker) }
        override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }
        fun setMode(m: OrbMode) { mode = m }
        fun setEnergy(e: Float) { energy = e }
        fun stop() { running = false; removeCallbacks(ticker) }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) * 0.41f * (1f + if (mode == OrbMode.LISTENING) energy * 0.06f else 0f)

            glowPaint.shader = RadialGradient(
                cx, cy, r * 1.28f,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#2A1B6EF3"), Color.parseColor("#1800B4D8"), Color.TRANSPARENT),
                floatArrayOf(0f, 0.72f, 0.94f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r * 1.28f, glowPaint)

            corePaint.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(Color.parseColor("#FF000207"), Color.parseColor("#FF020B1C"), Color.parseColor("#FF0D2D66")),
                floatArrayOf(0f, 0.82f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, corePaint)

            val layers = listOf(
                Triple(0f, 1.0f, 0.92f),
                Triple(120f, 0.93f, 0.58f),
                Triple(235f, 0.96f, 0.74f)
            )
            layers.forEachIndexed { idx, (off, rm, _) ->
                val arcR = r * rm
                rect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
                arcPaint.strokeWidth = if (idx == 0) r * 0.1f else r * 0.055f
                val shader = SweepGradient(
                    cx, cy,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.parseColor("#FF1B4F9C"),
                        Color.parseColor("#FF38BDF8"),
                        Color.parseColor("#FFE0F2FE"),
                        Color.parseColor("#FF2563EB"),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.28f, 0.55f, 0.68f, 0.82f, 1f)
                )
                val m = android.graphics.Matrix()
                m.postRotate(rot * (if (idx % 2 == 0) 1f else -0.65f) + off, cx, cy)
                shader.setLocalMatrix(m)
                arcPaint.shader = shader
                canvas.drawArc(rect, rot + off, 210f, false, arcPaint)
            }

            canvas.drawCircle(cx, cy, r, rimPaint)
            paint.reset()
        }
    }

    private class FiveBarGlyphView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val rect = RectF()
        private var phase = 0.0
        private var active = false
        private var energy = 0.7f
        private var running = true
        private val heights = floatArrayOf(0.32f, 0.62f, 1.0f, 0.62f, 0.32f)

        private val ticker = object : Runnable {
            override fun run() {
                if (!running) return
                if (active) {
                    phase += 0.28
                    invalidate()
                }
                postDelayed(this, 32L)
            }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; removeCallbacks(ticker); post(ticker) }
        override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }
        fun setActive(a: Boolean) { active = a; invalidate() }
        fun setEnergy(e: Float) { energy = e }
        fun stop() { running = false; removeCallbacks(ticker) }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val barW = w / 9f
            val cy = h / 2f
            for (i in 0 until 5) {
                val mult = if (active) (0.55f + energy * 0.5f) * (sin(phase + i * 1.1).toFloat() * 0.35f + 0.65f) else 1f
                val bh = (h * heights[i] * mult).coerceIn(barW, h)
                val x = i * barW * 2f
                rect.set(x, cy - bh / 2f, x + barW, cy + bh / 2f)
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
            }
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
    ).toInt()

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics
    ).toInt()

    private fun buildNotification(): Notification {
        val channelId = "fluentflow_wake"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "Flow Wake Word", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val kw = repo.loadFlowPrefs().wakeKeyword.ifBlank { "Hey Flow" }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, channelId)
        else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setContentTitle("Flow wake word active")
            .setContentText("Say \"$kw\" over any app to summon Flow.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val NOTIF_ID = 4409
        const val EXTRA_AUTO_LISTEN = "flow_auto_listen"

        @Volatile
        var isRunning: Boolean = false

        fun start(context: Context) {
            val intent = Intent(context, FlowWakeService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FlowWakeService::class.java))
        }
    }
}

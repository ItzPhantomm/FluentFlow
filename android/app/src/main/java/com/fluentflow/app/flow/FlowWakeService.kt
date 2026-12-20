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
import android.graphics.RectF
import android.graphics.Shader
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
 * System-wide "Hey Flow" wake-word service with a refined, Pixel-Gemini-inspired
 * floating bottom assistant sheet drawn directly via WindowManager.TYPE_APPLICATION_OVERLAY.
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
    private var statusLabel: TextView? = null
    private var titleLabel: TextView? = null
    private var waveBar: FlowAuroraWave? = null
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
                        waveBar?.setEnergy(norm)
                    }
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) {
                    if (awaitingCommand) {
                        awaitingCommand = false
                        waveBar?.setMode(WaveMode.IDLE)
                        updatePopup("FLOW", "Didn't catch that. Tap mic or say your wake word.")
                        handler.postDelayed({ dismissAssistantPopup() }, 2_000L)
                    }
                    scheduleListen(850L)
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val first = list.firstOrNull().orEmpty()
                    if (awaitingCommand && first.isNotBlank()) {
                        updatePopup("LISTENING", first)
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
                showAssistantPopup("FLOW", tail)
                runAssistantCommand(tail)
                scheduleListen(3_200L)
                return true
            }

            if (tail.isEmpty() && isFinal) {
                runCatching { recognizer?.cancel() }
                awaitingCommand = true
                showAssistantPopup("LISTENING", "How can I help?")
                waveBar?.setMode(WaveMode.LISTENING)
                scheduleListen(200L)
                return true
            }
        }
        return false
    }

    private fun runAssistantCommand(command: String) {
        val fp = repo.loadFlowPrefs()
        val ap = repo.loadPrefs()
        waveBar?.setMode(WaveMode.THINKING)
        updatePopup("THINKING", command)

        val instant = NativeBridge.parseIntent(command)
        if (instant.matched && instant.actions.isNotEmpty()) {
            val first = instant.actions.first()
            if (first.requiresConfirm && fp.confirmSensitive) {
                waveBar?.setMode(WaveMode.IDLE)
                updatePopup("CONFIRM IN FLOW", first.speak)
                handler.postDelayed({ dismissAssistantPopup() }, 3_500L)
                return
            }
            var lastTitle = "DONE"
            var lastDetail = ""
            var lastSpeak = ""
            for (act in instant.actions) {
                val r = executor.execute(act)
                lastTitle = r.title.uppercase()
                lastDetail = r.detail
                lastSpeak = r.speak
            }
            waveBar?.setMode(WaveMode.IDLE)
            updatePopup(lastTitle, lastDetail)
            if (fp.ttsEnabled && lastSpeak.isNotBlank()) speaker.speak(lastSpeak)
            handler.postDelayed({ dismissAssistantPopup() }, 2_800L)
            return
        }

        thread(name = "flow-wake-ai", start = true) {
            val res = brain.ask(command, fp, ap, NativeBridge.models(), repo.loadFlowMemory())
            handler.post {
                waveBar?.setMode(WaveMode.IDLE)
                res.onSuccess { resp ->
                    updatePopup(resp.providerUsed.uppercase(), resp.reply.take(220))
                    if (fp.ttsEnabled && resp.reply.isNotBlank()) speaker.speak(resp.reply)
                    resp.actions.filterNot { it.requiresConfirm && fp.confirmSensitive }.forEach {
                        executor.execute(it)
                    }
                    handler.postDelayed({ dismissAssistantPopup() }, 5_000L)
                }.onFailure { err ->
                    updatePopup("FLOW · ERROR", err.message?.take(160) ?: "AI request failed.")
                    handler.postDelayed({ dismissAssistantPopup() }, 4_500L)
                }
            }
        }
    }

    private fun showAssistantPopup(title: String, subtitle: String) {
        if (!Settings.canDrawOverlays(this)) return
        if (overlayView != null) {
            updatePopup(title, subtitle)
            return
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(Color.parseColor("#F20A0F1D"))
                setStroke(dp(1f), Color.parseColor("#4438BDF8"))
            }
            elevation = dp(16).toFloat()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }

        // Top handle pill
        val handle = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(2).toFloat()
                setColor(Color.parseColor("#3D94A3B8"))
            }
        }
        card.addView(handle)

        // Header row: status micro-label + sleek action pills
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val tView = TextView(this).apply {
            text = title.uppercase()
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 11f
            letterSpacing = 0.12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(tView)

        val micPill = iconPill(GlyphKind.MIC) {
            runCatching { recognizer?.cancel() }
            awaitingCommand = true
            waveBar?.setMode(WaveMode.LISTENING)
            updatePopup("LISTENING", "Speak your command…")
            scheduleListen(180L)
        }
        val expandPill = iconPill(GlyphKind.EXPAND) {
            dismissAssistantPopup()
            runCatching {
                startActivity(
                    Intent(this, FlowOverlayActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                )
            }
        }
        val closePill = iconPill(GlyphKind.CLOSE) {
            awaitingCommand = false
            dismissAssistantPopup()
        }

        header.addView(micPill)
        header.addView(expandPill)
        header.addView(closePill)
        card.addView(header)

        // Main clean response/prompt text
        val sView = TextView(this).apply {
            text = subtitle
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 16f
            setLineSpacing(dp(2).toFloat(), 1.0f)
            maxLines = 4
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(12)
            }
        }
        card.addView(sView)

        // Smooth 60 FPS luminous aurora waveform bar
        val wave = FlowAuroraWave(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(18)
            )
        }
        card.addView(wave)

        val wrapper = FrameLayout(this).apply {
            setPadding(dp(12), dp(4), dp(12), dp(20))
            addView(
                card,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL }

        wrapper.translationY = dp(90).toFloat()
        wrapper.alpha = 0f
        wm.addView(wrapper, lp)
        wrapper.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(280)
            .setInterpolator(PathInterpolator(0.2f, 0f, 0f, 1f))
            .start()

        overlayView = wrapper
        titleLabel = tView
        statusLabel = sView
        waveBar = wave
        wave.setMode(WaveMode.LISTENING)
    }

    private fun iconPill(kind: GlyphKind, onClick: () -> Unit): View =
        GlyphButton(this, kind).apply {
            val s = dp(32)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginStart = dp(6) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1AFFFFFF"))
                setStroke(dp(1f), Color.parseColor("#24FFFFFF"))
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }

    private fun updatePopup(title: String, subtitle: String) {
        if (overlayView == null) {
            showAssistantPopup(title, subtitle)
            return
        }
        titleLabel?.text = title.uppercase()
        statusLabel?.text = subtitle
    }

    private fun dismissAssistantPopup() {
        val v = overlayView ?: return
        waveBar?.stop()
        overlayView = null
        titleLabel = null
        statusLabel = null
        waveBar = null
        v.animate()
            .translationY(dp(72).toFloat())
            .alpha(0f)
            .setDuration(200)
            .setInterpolator(PathInterpolator(0.4f, 0f, 1f, 1f))
            .withEndAction { runCatching { wm.removeView(v) } }
            .start()
    }

    private enum class WaveMode { IDLE, LISTENING, THINKING }
    private enum class GlyphKind { MIC, EXPAND, CLOSE }

    private class GlyphButton(context: Context, private val kind: GlyphKind) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            strokeWidth = context.resources.displayMetrics.density * 1.7f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val u = width * 0.16f
            when (kind) {
                GlyphKind.CLOSE -> {
                    canvas.drawLine(cx - u, cy - u, cx + u, cy + u, paint)
                    canvas.drawLine(cx + u, cy - u, cx - u, cy + u, paint)
                }
                GlyphKind.EXPAND -> {
                    canvas.drawLine(cx - u, cy + u, cx + u, cy - u, paint)
                    canvas.drawLine(cx, cy - u, cx + u, cy - u, paint)
                    canvas.drawLine(cx + u, cy - u, cx + u, cy, paint)
                }
                GlyphKind.MIC -> {
                    val r = RectF(cx - u * 0.55f, cy - u * 1.05f, cx + u * 0.55f, cy + u * 0.15f)
                    canvas.drawRoundRect(r, u * 0.55f, u * 0.55f, paint)
                    canvas.drawArc(
                        RectF(cx - u * 0.95f, cy - u * 0.35f, cx + u * 0.95f, cy + u * 0.7f),
                        0f, 180f, false, paint
                    )
                    canvas.drawLine(cx, cy + u * 0.7f, cx, cy + u * 1.15f, paint)
                }
            }
        }
    }

    private class FlowAuroraWave(context: Context) : View(context) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val rect = RectF()
        private var phase = 0.0
        private var energy = 0.35f
        private var targetEnergy = 0.35f
        private var mode = WaveMode.IDLE
        private var running = true

        private val ticker = object : Runnable {
            override fun run() {
                if (!running) return
                val speed = when (mode) {
                    WaveMode.THINKING -> 0.42
                    WaveMode.LISTENING -> 0.28
                    WaveMode.IDLE -> 0.10
                }
                phase += speed
                energy += (targetEnergy - energy) * 0.22f
                invalidate()
                postDelayed(this, 16L)
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            running = true
            removeCallbacks(ticker)
            post(ticker)
        }

        override fun onDetachedFromWindow() {
            stop()
            super.onDetachedFromWindow()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0) {
                barPaint.shader = LinearGradient(
                    0f, 0f, w.toFloat(), 0f,
                    intArrayOf(
                        Color.parseColor("#1B6EF3"),
                        Color.parseColor("#00B4D8"),
                        Color.parseColor("#38BDF8"),
                        Color.parseColor("#00B4D8"),
                        Color.parseColor("#1B6EF3")
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
            }
        }

        fun setMode(m: WaveMode) {
            mode = m
            targetEnergy = when (m) {
                WaveMode.THINKING -> 0.72f
                WaveMode.LISTENING -> 0.52f
                WaveMode.IDLE -> 0.22f
            }
        }

        fun setEnergy(e: Float) {
            targetEnergy = e.coerceIn(0.22f, 1f)
        }

        fun stop() {
            running = false
            removeCallbacks(ticker)
        }

        override fun onDraw(canvas: Canvas) {
            val count = 19
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val step = w / count
            val barW = (step * 0.42f).coerceAtLeast(3f)
            val cy = h / 2f
            for (i in 0 until count) {
                val norm = (i.toFloat() / (count - 1)) * 2f - 1f
                val env = (1f - norm * norm * 0.75f).coerceIn(0.2f, 1f)
                val wave = (sin(phase + i * 0.52).toFloat() * 0.4f + 0.6f)
                val barH = (h * energy * env * wave).coerceIn(barW * 0.8f, h * 0.92f)
                val cx = i * step + step / 2f
                rect.set(cx - barW / 2f, cy - barH / 2f, cx + barW / 2f, cy + barH / 2f)
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, barPaint)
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

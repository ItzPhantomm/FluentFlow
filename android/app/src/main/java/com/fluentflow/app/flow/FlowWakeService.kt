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
import android.graphics.Path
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

/**
 * System-wide "Hey Flow" wake-word service with a crisp, real Google Assistant-inspired
 * bottom command deck: pure obsidian surface, sweeping 3dp Cobalt/Cyan edge light beam,
 * sharp 4-point Flow spark mark, high-contrast prompt text, and vector glyph controls.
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
    private var bodyLabel: TextView? = null
    private var lightBeam: AssistantEdgeBeam? = null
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
                        val norm = ((rmsdB + 2f) / 10f).coerceIn(0.25f, 1f)
                        lightBeam?.setBoost(norm)
                    }
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) {
                    if (awaitingCommand) {
                        awaitingCommand = false
                        lightBeam?.setMode(BeamMode.IDLE)
                        updatePopup("FLOW", "Didn't catch that.")
                        handler.postDelayed({ dismissAssistantPopup() }, 1_800L)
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
                showAssistantPopup("LISTENING", "Hi, how can I help?")
                lightBeam?.setMode(BeamMode.LISTENING)
                scheduleListen(200L)
                return true
            }
        }
        return false
    }

    private fun runAssistantCommand(command: String) {
        val fp = repo.loadFlowPrefs()
        val ap = repo.loadPrefs()
        lightBeam?.setMode(BeamMode.THINKING)
        updatePopup("WORKING", command)

        val instant = NativeBridge.parseIntent(command)
        if (instant.matched && instant.actions.isNotEmpty()) {
            val first = instant.actions.first()
            if (first.requiresConfirm && fp.confirmSensitive) {
                lightBeam?.setMode(BeamMode.IDLE)
                updatePopup("CONFIRM", first.speak)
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
            lightBeam?.setMode(BeamMode.IDLE)
            updatePopup(lastTitle, lastDetail)
            if (fp.ttsEnabled && lastSpeak.isNotBlank()) speaker.speak(lastSpeak)
            handler.postDelayed({ dismissAssistantPopup() }, 2_800L)
            return
        }

        thread(name = "flow-wake-ai", start = true) {
            val res = brain.ask(command, fp, ap, NativeBridge.models(), repo.loadFlowMemory())
            handler.post {
                lightBeam?.setMode(BeamMode.IDLE)
                res.onSuccess { resp ->
                    val tag = if (resp.thinkingMs > 0) "${resp.providerUsed} · ${resp.thinkingMs}ms" else resp.providerUsed
                    updatePopup(tag.uppercase(), resp.reply.take(220))
                    if (fp.ttsEnabled && resp.reply.isNotBlank()) speaker.speak(resp.reply)
                    resp.actions.filterNot { it.requiresConfirm && fp.confirmSensitive }.forEach {
                        executor.execute(it)
                    }
                    handler.postDelayed({ dismissAssistantPopup() }, 5_000L)
                }.onFailure { err ->
                    updatePopup("ERROR", err.message?.take(160) ?: "AI request failed.")
                    handler.postDelayed({ dismissAssistantPopup() }, 4_500L)
                }
            }
        }
    }

    private fun showAssistantPopup(status: String, body: String) {
        if (!Settings.canDrawOverlays(this)) return
        if (overlayView != null) {
            updatePopup(status, body)
            return
        }

        val deck = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(
                    dp(24).toFloat(), dp(24).toFloat(),
                    dp(24).toFloat(), dp(24).toFloat(),
                    0f, 0f, 0f, 0f
                )
                setColor(Color.parseColor("#FF050811"))
            }
            elevation = dp(20).toFloat()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }

        // Real Google Assistant-style sweeping light beam anchored flush at top edge
        val beam = AssistantEdgeBeam(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
        }
        deck.addView(beam)

        // Tight horizontal command row
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(14), dp(18))
        }

        // Crisp 4-point Flow Spark mark
        val spark = FlowSparkMark(this).apply {
            val s = dp(30)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = dp(14) }
        }
        row.addView(spark)

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sLabel = TextView(this).apply {
            text = status.uppercase()
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 10.5f
            letterSpacing = 0.14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val bLabel = TextView(this).apply {
            text = body
            setTextColor(Color.WHITE)
            textSize = 16.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(), 1.0f)
            maxLines = 4
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        }
        textCol.addView(sLabel)
        textCol.addView(bLabel)
        textCol.setOnClickListener {
            dismissAssistantPopup()
            runCatching {
                startActivity(
                    Intent(this, FlowOverlayActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                )
            }
        }
        row.addView(textCol)

        row.addView(iconPill(GlyphKind.MIC) {
            runCatching { recognizer?.cancel() }
            awaitingCommand = true
            lightBeam?.setMode(BeamMode.LISTENING)
            updatePopup("LISTENING", "Speak your command…")
            scheduleListen(180L)
        })
        row.addView(iconPill(GlyphKind.CLOSE) {
            awaitingCommand = false
            dismissAssistantPopup()
        })

        deck.addView(row)

        val container = FrameLayout(this).apply {
            addView(deck, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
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

        container.translationY = dp(96).toFloat()
        container.alpha = 0f
        wm.addView(container, lp)
        container.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(220)
            .setInterpolator(PathInterpolator(0.2f, 0f, 0f, 1f))
            .start()

        overlayView = container
        statusLabel = sLabel
        bodyLabel = bLabel
        lightBeam = beam
        beam.setMode(BeamMode.LISTENING)
    }

    private fun iconPill(kind: GlyphKind, onClick: () -> Unit): View =
        GlyphButton(this, kind).apply {
            val s = dp(34)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginStart = dp(8) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#14FFFFFF"))
                setStroke(dp(1f), Color.parseColor("#29FFFFFF"))
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onClick()
            }
        }

    private fun updatePopup(status: String, body: String) {
        if (overlayView == null) {
            showAssistantPopup(status, body)
            return
        }
        statusLabel?.text = status.uppercase()
        bodyLabel?.text = body
    }

    private fun dismissAssistantPopup() {
        val v = overlayView ?: return
        lightBeam?.stop()
        overlayView = null
        statusLabel = null
        bodyLabel = null
        lightBeam = null
        v.animate()
            .translationY(dp(80).toFloat())
            .alpha(0f)
            .setDuration(170)
            .setInterpolator(PathInterpolator(0.4f, 0f, 1f, 1f))
            .withEndAction { runCatching { wm.removeView(v) } }
            .start()
    }

    private enum class BeamMode { IDLE, LISTENING, THINKING }
    private enum class GlyphKind { MIC, CLOSE }

    private class AssistantEdgeBeam(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var offset = 0f
        private var mode = BeamMode.IDLE
        private var boost = 0.6f
        private var running = true
        private val ticker = object : Runnable {
            override fun run() {
                if (!running) return
                offset += when (mode) {
                    BeamMode.THINKING -> 26f
                    BeamMode.LISTENING -> 14f * boost
                    BeamMode.IDLE -> 4f
                }
                invalidate()
                postDelayed(this, 16L)
            }
        }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; removeCallbacks(ticker); post(ticker) }
        override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }
        fun setMode(m: BeamMode) { mode = m }
        fun setBoost(b: Float) { boost = b }
        fun stop() { running = false; removeCallbacks(ticker) }
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f) return
            val shift = offset % w
            paint.shader = LinearGradient(
                shift - w, 0f, shift + w, 0f,
                intArrayOf(
                    Color.parseColor("#1B6EF3"),
                    Color.parseColor("#00B4D8"),
                    Color.parseColor("#67E8F9"),
                    Color.parseColor("#1B6EF3"),
                    Color.parseColor("#00B4D8")
                ),
                null,
                Shader.TileMode.REPEAT
            )
            canvas.drawRect(0f, 0f, w, h, paint)
        }
    }

    private class FlowSparkMark(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f
            val r = minOf(w, h) * 0.46f
            val k = r * 0.24f
            path.reset()
            path.moveTo(cx, cy - r)
            path.quadTo(cx + k, cy - k, cx + r, cy)
            path.quadTo(cx + k, cy + k, cx, cy + r)
            path.quadTo(cx - k, cy + k, cx - r, cy)
            path.quadTo(cx - k, cy - k, cx, cy - r)
            path.close()
            paint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.parseColor("#1B6EF3"), Color.parseColor("#00B4D8"), Color.parseColor("#67E8F9")),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawPath(path, paint)
        }
    }

    private class GlyphButton(context: Context, private val kind: GlyphKind) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = context.resources.displayMetrics.density * 1.8f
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

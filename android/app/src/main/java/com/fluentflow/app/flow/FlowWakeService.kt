package com.fluentflow.app.flow

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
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
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.fluentflow.app.MainActivity
import com.fluentflow.app.core.NativeBridge
import com.fluentflow.app.data.AppRepository
import com.fluentflow.app.model.ModelInstaller
import kotlin.concurrent.thread

/**
 * System-wide "Hey Flow" wake-word service with a custom Google Assistant / Gemini-style
 * floating bottom overlay drawn directly via WindowManager.TYPE_APPLICATION_OVERLAY
 * (bypasses Android 10-15 Background Activity Launch restrictions so it works OUTSIDE the app!).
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
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) {
                    if (awaitingCommand) {
                        awaitingCommand = false
                        updatePopup("Flow", "Didn't catch that — say your wake word again.")
                        handler.postDelayed({ dismissAssistantPopup() }, 1_800L)
                    }
                    scheduleListen(850L)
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

            // If user said "Hey Flow open YouTube" in one breath, execute immediately once final!
            if (tail.isNotEmpty() && isFinal) {
                runCatching { recognizer?.cancel() }
                showAssistantPopup("Flow", "\"$tail\"")
                runAssistantCommand(tail)
                scheduleListen(3_200L)
                return true
            }

            // Just "Hey Flow" -> pop up the custom Gemini/Assistant bottom bar and listen for command.
            if (tail.isEmpty() && isFinal) {
                runCatching { recognizer?.cancel() }
                awaitingCommand = true
                showAssistantPopup("Flow · Listening…", "Say a command, e.g. \"open YouTube\"")
                scheduleListen(220L)
                return true
            }
        }
        return false
    }

    private fun runAssistantCommand(command: String) {
        val fp = repo.loadFlowPrefs()
        val ap = repo.loadPrefs()
        updatePopup("Flow · Thinking…", command)

        val instant = NativeBridge.parseIntent(command)
        if (instant.matched && instant.actions.isNotEmpty()) {
            val first = instant.actions.first()
            if (first.requiresConfirm && fp.confirmSensitive) {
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
            updatePopup(lastTitle, lastDetail)
            if (fp.ttsEnabled && lastSpeak.isNotBlank()) speaker.speak(lastSpeak)
            handler.postDelayed({ dismissAssistantPopup() }, 2_800L)
            return
        }

        thread(name = "flow-wake-ai", start = true) {
            val res = brain.ask(command, fp, ap, NativeBridge.models(), repo.loadFlowMemory())
            handler.post {
                res.onSuccess { resp ->
                    updatePopup("Flow · ${resp.providerUsed}", resp.reply.take(180))
                    if (fp.ttsEnabled && resp.reply.isNotBlank()) speaker.speak(resp.reply)
                    resp.actions.filterNot { it.requiresConfirm && fp.confirmSensitive }.forEach {
                        executor.execute(it)
                    }
                    handler.postDelayed({ dismissAssistantPopup() }, 4_500L)
                }.onFailure { err ->
                    updatePopup("Flow", err.message?.take(140) ?: "AI request failed.")
                    handler.postDelayed({ dismissAssistantPopup() }, 4_000L)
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
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(Color.parseColor("#F50F172A"))
                setStroke(dp(1.5f), Color.parseColor("#CC00B4D8"))
            }
            elevation = dp(12).toFloat()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }

        // Signature glowing Cobalt/Cyan orb dot
        val orb = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(12) }
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#1B6EF3"), Color.parseColor("#00B4D8"))
            ).apply { shape = GradientDrawable.OVAL }
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tView = TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#22D3EE"))
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val sView = TextView(this).apply {
            text = subtitle
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 14f
            maxLines = 3
        }
        col.addView(tView)
        col.addView(sView)

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#9FB0C9"))
            textSize = 16f
            setPadding(dp(12), dp(6), dp(8), dp(6))
            setOnClickListener {
                awaitingCommand = false
                dismissAssistantPopup()
            }
        }

        card.addView(orb)
        card.addView(col)
        card.addView(closeBtn)

        val wrapper = FrameLayout(this).apply {
            setPadding(dp(14), dp(4), dp(14), dp(22))
            addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }

        wrapper.translationY = dp(80).toFloat()
        wrapper.alpha = 0f
        wm.addView(wrapper, lp)
        wrapper.animate()
            .translationY(0f)
            .alpha(1f)
            .setDuration(260)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()

        // Tap card to expand into full FlowOverlayActivity
        col.setOnClickListener {
            dismissAssistantPopup()
            runCatching {
                startActivity(
                    Intent(this, FlowOverlayActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                )
            }
        }

        overlayView = wrapper
        titleLabel = tView
        statusLabel = sView
    }

    private fun updatePopup(title: String, subtitle: String) {
        if (overlayView == null) {
            showAssistantPopup(title, subtitle)
            return
        }
        titleLabel?.text = title
        statusLabel?.text = subtitle
    }

    private fun dismissAssistantPopup() {
        val v = overlayView ?: return
        overlayView = null
        titleLabel = null
        statusLabel = null
        v.animate().translationY(dp(60).toFloat()).alpha(0f).setDuration(180).withEndAction {
            runCatching { wm.removeView(v) }
        }.start()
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

package com.fluentflow.app.flow

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.fluentflow.app.MainActivity
import com.fluentflow.app.data.AppRepository

/**
 * Optional low-overhead wake-word foreground service ("Hey Flow" or custom keyword).
 * Only runs when explicitly enabled inside Flow Settings.
 */
class FlowWakeService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private lateinit var repo: AppRepository

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        repo = AppRepository(this)
        active = true
        isRunning = true
        startForeground(NOTIF_ID, buildNotification())
        scheduleListen(200L)
    }

    override fun onDestroy() {
        active = false
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        runCatching { recognizer?.destroy() }
        recognizer = null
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
                override fun onError(error: Int) = scheduleListen(900L)
                override fun onPartialResults(partialResults: Bundle?) {
                    checkMatches(partialResults)
                }
                override fun onResults(results: Bundle?) {
                    if (!checkMatches(results)) scheduleListen(450L)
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

    private fun checkMatches(bundle: Bundle?): Boolean {
        val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        val fp = repo.loadFlowPrefs()
        val kw = fp.wakeKeyword.trim().lowercase().ifBlank { "hey flow" }
        val hit = list.any { heard ->
            val h = heard.lowercase()
            h.contains(kw) || (kw == "hey flow" && (h.contains("hey flo") || h.contains("a flow")))
        }
        if (hit) {
            runCatching { recognizer?.cancel() }
            startActivity(
                Intent(this, FlowOverlayActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(EXTRA_AUTO_LISTEN, true)
                }
            )
            scheduleListen(3_200L)
            return true
        }
        return false
    }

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
            .setContentText("Say \"$kw\" anytime to summon Flow.")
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

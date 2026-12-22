package com.fluentflow.app.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import com.fluentflow.app.MainActivity
import com.fluentflow.app.R
import com.fluentflow.app.audio.CloudWhisperController
import com.fluentflow.app.audio.RemoteSttProvider
import com.fluentflow.app.audio.SpeechController
import com.fluentflow.app.audio.WhisperController
import com.fluentflow.app.core.NativeBridge
import com.fluentflow.app.data.AppRepository
import com.fluentflow.app.data.ClipItem
import com.fluentflow.app.flow.FlowOverlayActivity
import com.fluentflow.app.model.ModelInstaller
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sin

class FloatingBubbleService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var repo: AppRepository
    private lateinit var installer: ModelInstaller
    private lateinit var speech: SpeechController
    private lateinit var whisper: WhisperController
    private lateinit var cloudStt: CloudWhisperController
    private var rootPill: FrameLayout? = null
    private var iconView: ImageView? = null
    private var waveView: MiniWaveView? = null
    private var spinnerView: MiniSpinnerView? = null
    private var params: WindowManager.LayoutParams? = null
    private var widthAnim: ValueAnimator? = null
    private var snapAnim: ValueAnimator? = null
    private var listening = false
    private var currentState = BubbleState.IDLE
    private var activeSnapshot: TargetFieldSnapshot? = null
    private var editModeActive = false
    private val flowBrain by lazy { com.fluentflow.app.flow.FlowBrain(this, installer) }
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        repo = AppRepository(this)
        installer = ModelInstaller(this)
        isRunning = true

        val onPartialCb: (String) -> Unit = { text ->
            handler.post {
                if (listening && !text.startsWith("Transcribing", ignoreCase = true)) {
                    updateBubbleState(BubbleState.LISTENING)
                }
            }
        }
        val onFinalCb: (String) -> Unit = { raw ->
            handler.post { handleDictationComplete(raw) }
        }
        val onAmpCb: (Float) -> Unit = { amp ->
            handler.post { waveView?.pushAmplitude(amp) }
        }
        val onStateCb: (Boolean) -> Unit = { active ->
            handler.post {
                listening = active
                if (active) {
                    updateBubbleState(BubbleState.LISTENING)
                } else if (currentState == BubbleState.LISTENING) {
                    updateBubbleState(BubbleState.POLISHING)
                }
            }
        }
        val onErrCb: (String) -> Unit = { err ->
            handler.post {
                updateBubbleState(BubbleState.IDLE)
                Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
            }
        }
        val onCloudErrCb: (String) -> Unit = { err ->
            handler.post {
                val prefs = repo.loadPrefs()
                if (prefs.autoFallbackEngine && !err.contains("No speech", ignoreCase = true)) {
                    Toast.makeText(this, "Fallback active ($err)", Toast.LENGTH_SHORT).show()
                    startLocalFallback(prefs)
                } else {
                    updateBubbleState(BubbleState.IDLE)
                    Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                }
            }
        }

        speech = SpeechController(this, onPartialCb, onFinalCb, onAmpCb, onStateCb, onErrCb)
        whisper = WhisperController(this, onPartialCb, onFinalCb, onAmpCb, onStateCb, onErrCb)
        cloudStt = CloudWhisperController(this, onPartialCb, onFinalCb, onAmpCb, onStateCb, onCloudErrCb)

        startForeground(NOTIF_ID, buildNotification())
        showBubble()

        FluentAccessibilityService.onFocusChanged = { inField, _ ->
            handler.post {
                val prefs = repo.loadPrefs()
                val view = rootPill ?: return@post
                if (prefs.autoShowBubbleInInputs && !listening && currentState == BubbleState.IDLE) {
                    view.animate()
                        .alpha(if (inField) 0.90f else 0.38f)
                        .setDuration(200)
                        .start()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        widthAnim?.cancel()
        snapAnim?.cancel()
        FluentAccessibilityService.onFocusChanged = null
        speech.stop()
        whisper.release()
        cloudStt.stop()
        rootPill?.let { runCatching { wm.removeView(it) } }
        rootPill = null
    }

    private fun startLocalFallback(prefs: com.fluentflow.app.data.AppPrefs) {
        val terms = repo.loadTerms().map { it.replacement }
        val model = NativeBridge.models().find { it.id == prefs.activeWhisperModelId && it.category == "stt" }
        val file = model?.let { installer.modelFile(it) }
        if (model != null && file != null && installer.isInstalled(model)) {
            whisper.start(file, prefs.pauseSeconds, prefs.speechLanguage)
        } else {
            speech.start(prefs.offlineOnly, prefs.pauseSeconds, prefs.speechLanguage, terms)
        }
    }

    private fun handleDictationComplete(raw: String) {
        updateBubbleState(BubbleState.POLISHING)
        val prefs = repo.loadPrefs()
        val terms = repo.loadTerms()
        val snapshot = activeSnapshot
        val isEdit = editModeActive && snapshot != null && snapshot.hasSelection
        activeSnapshot = null
        editModeActive = false

        // 1. Edit Mode ("select text + speak an instruction")
        if (isEdit && snapshot != null) {
            Thread {
                val flowPrefs = repo.loadFlowPrefs()
                val edited = flowBrain.transformSelection(snapshot.selectedText, raw, flowPrefs, prefs)
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: NativeBridge.applyOfflineEdit(snapshot.selectedText, raw)
                handler.post {
                    if (!edited.isNullOrBlank()) {
                        finishInjection(
                            raw = raw,
                            polished = edited,
                            styleId = "edit",
                            fillersRemoved = 0,
                            latencyMicros = 0L,
                            wordCountPolished = edited.split(Regex("\\s+")).size,
                            prefs = prefs,
                            snapshot = snapshot,
                            replaceSelection = true,
                            outcome = "edited"
                        )
                    } else {
                        updateBubbleState(BubbleState.IDLE)
                        Toast.makeText(this, "Edit Mode needs an AI key for that command (or try: bullets, uppercase, shorter).", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
            return
        }

        // 2. Normal dictation (respects Exact Wording toggle)
        val targetPkg = snapshot?.packageName?.ifBlank { null } ?: FluentAccessibilityService.lastAppPackage
        val effectiveStyle = if (prefs.preserveExactWording) {
            "verbatim"
        } else {
            NativeBridge.resolveEffectiveStyle(prefs.activeStyle, targetPkg, prefs.perAppStyles)
        }
        val out = NativeBridge.polish(
            rawText = raw,
            styleId = effectiveStyle,
            fillerLevel = if (prefs.preserveExactWording) "off" else prefs.fillerLevel,
            terms = terms,
            appPackage = targetPkg
        )
        val polished = out.polishedText

        if (polished.isNotBlank()) {
            finishInjection(
                raw = raw,
                polished = polished,
                styleId = out.styleId,
                fillersRemoved = out.fillersRemoved,
                latencyMicros = out.latencyMicros,
                wordCountPolished = out.wordCountPolished,
                prefs = prefs,
                snapshot = snapshot,
                replaceSelection = false,
                outcome = "ok"
            )
        } else {
            updateBubbleState(BubbleState.IDLE)
            Toast.makeText(this, "No speech detected.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun finishInjection(
        raw: String,
        polished: String,
        styleId: String,
        fillersRemoved: Int,
        latencyMicros: Long,
        wordCountPolished: Int,
        prefs: com.fluentflow.app.data.AppPrefs,
        snapshot: TargetFieldSnapshot?,
        replaceSelection: Boolean,
        outcome: String
    ) {
        val targetPkg = snapshot?.packageName?.ifBlank { null } ?: FluentAccessibilityService.lastAppPackage
        val svc = FluentAccessibilityService.instance
        val result = when {
            prefs.autoInjectText && svc != null -> svc.injectText(
                text = polished,
                allowClipboardCopy = prefs.autoCopy,
                snapshot = snapshot,
                lockToOriginalField = prefs.lockToOriginalField,
                replaceSelection = replaceSelection
            )
            prefs.autoCopy -> {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("FluentFlow", polished))
                InjectResult.COPIED_ONLY
            }
            else -> InjectResult.SAVED_NO_COPY
        }

        if (result != InjectResult.PASSWORD_PROTECTED) {
            repo.saveLastRetainedText(polished)
        }

        when (result) {
            InjectResult.INSERTED, InjectResult.PASTED -> Unit
            InjectResult.PASSWORD_PROTECTED -> {
                Toast.makeText(
                    this,
                    "Password field protected — text was not injected or copied.",
                    Toast.LENGTH_SHORT
                ).show()
            }
            InjectResult.FIELD_CHANGED -> {
                Toast.makeText(
                    this,
                    "Target field changed — saved safely. Tap Paste Again in History.",
                    Toast.LENGTH_LONG
                ).show()
            }
            InjectResult.UNVERIFIED_RETAINED -> {
                Toast.makeText(
                    this,
                    "Couldn't confirm insert — saved in History (no duplicate paste).",
                    Toast.LENGTH_LONG
                ).show()
            }
            InjectResult.COPIED_ONLY_TERMUX -> {
                Toast.makeText(
                    this,
                    "Copied — Termux blocks Accessibility typing. Tap Paste or use FluentFlow Voice keyboard.",
                    Toast.LENGTH_LONG
                ).show()
            }
            InjectResult.SAVED_NO_COPY -> {
                Toast.makeText(
                    this,
                    if (svc == null && FluentAccessibilityService.isEnabledInSettings(this)) {
                        "Accessibility stopped by Android — re-enable in Settings (saved in History)"
                    } else if (targetPkg == FluentAccessibilityService.TERMUX_PKG) {
                        "Termux blocks Accessibility typing — use FluentFlow Voice keyboard (saved in History)"
                    } else {
                        "Auto-copy off — text saved in History"
                    },
                    Toast.LENGTH_LONG
                ).show()
            }
            InjectResult.COPIED_ONLY -> {
                val msg = if (svc == null && FluentAccessibilityService.isEnabledInSettings(this)) {
                    "Copied — Accessibility was stopped by Android. Re-enable in Settings."
                } else {
                    "Copied text (enable Accessibility to auto-insert)"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }

        if (result != InjectResult.PASSWORD_PROTECTED) {
            repo.recordDictationStat(wordCountPolished, fillersRemoved, latencyMicros)
            val updated = listOf(
                ClipItem(
                    id = UUID.randomUUID().toString(),
                    raw = raw,
                    polished = polished,
                    styleId = styleId,
                    createdAt = System.currentTimeMillis(),
                    cleanupOutcome = outcome
                )
            ) + repo.loadHistory()
            repo.saveHistory(updated)
        }

        updateBubbleState(BubbleState.DONE)
        handler.postDelayed({ updateBubbleState(BubbleState.IDLE) }, 750)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        val idleW = dp(42)
        val pillH = dp(42)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            val s = dp(28)
            layoutParams = LinearLayout.LayoutParams(s, s)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }

        val wave = MiniWaveView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(50), dp(22)).apply {
                marginStart = dp(6)
            }
            visibility = View.GONE
        }

        val spinner = MiniSpinnerView(this).apply {
            val s = dp(20)
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                marginStart = dp(8)
            }
            visibility = View.GONE
        }

        row.addView(icon)
        row.addView(wave)
        row.addView(spinner)

        val container = FrameLayout(this).apply {
            addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            elevation = dp(6).toFloat()
            alpha = 0.72f
            background = pillBg(Color.parseColor("#EBF4F8FF"), Color.parseColor("#CC1B6EF3"), dp(1.5f))
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            idleW,
            pillH,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - idleW - dp(8)
            y = resources.displayMetrics.heightPixels / 2
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val longPressMs = ViewConfiguration.getLongPressTimeout().toLong()
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var dragged = false
        var longPressed = false
        val longPressRunnable = Runnable {
            if (!dragged) {
                longPressed = true
                container.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                startActivity(
                    Intent(this, FlowOverlayActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                )
            }
        }

        container.setOnTouchListener { v, event ->
            val dm = resources.displayMetrics
            val minY = dp(32)
            val maxY = (dm.heightPixels - pillH - dp(48)).coerceAtLeast(minY)
            val maxX = (dm.widthPixels - lp.width - dp(4)).coerceAtLeast(0)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Cancel any in-flight snap/width animation so dragging never fights or sticks.
                    snapAnim?.cancel()
                    widthAnim?.cancel()
                    v.animate().cancel()
                    initialX = lp.x
                    initialY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragged = false
                    longPressed = false
                    handler.postDelayed(longPressRunnable, longPressMs)
                    v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(75).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (!dragged && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragged = true
                        handler.removeCallbacks(longPressRunnable)
                    }
                    lp.x = (initialX + dx).coerceIn(dp(4), maxX)
                    lp.y = (initialY + dy).coerceIn(minY, maxY)
                    runCatching { wm.updateViewLayout(v, lp) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    v.animate().scaleX(1f).scaleY(1f).setDuration(140)
                        .setInterpolator(OvershootInterpolator(1.2f)).start()
                    if (event.actionMasked == MotionEvent.ACTION_UP && !longPressed) {
                        if (!dragged) {
                            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            toggleDictation()
                        } else {
                            snapToEdge(v, lp)
                        }
                    } else if (dragged) {
                        snapToEdge(v, lp)
                    }
                    true
                }
                else -> false
            }
        }

        rootPill = container
        iconView = icon
        waveView = wave
        spinnerView = spinner
        params = lp
        wm.addView(container, lp)
    }

    private fun animatePillWidth(targetWidthPx: Int) {
        val view = rootPill ?: return
        val lp = params ?: return
        val screenW = resources.displayMetrics.widthPixels
        val anchoredRight = (lp.x + lp.width / 2) >= screenW / 2
        val startW = lp.width
        val rightEdge = lp.x + startW

        widthAnim?.cancel()
        widthAnim = ValueAnimator.ofInt(startW, targetWidthPx).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val newW = anim.animatedValue as Int
                lp.width = newW
                if (anchoredRight) {
                    lp.x = (rightEdge - newW).coerceAtLeast(dp(6))
                }
                runCatching { wm.updateViewLayout(view, lp) }
            }
            start()
        }
    }

    private fun snapToEdge(view: View, lp: WindowManager.LayoutParams) {
        snapAnim?.cancel()
        val screenW = resources.displayMetrics.widthPixels
        val targetX = if (lp.x + lp.width / 2 < screenW / 2) dp(8) else screenW - lp.width - dp(8)
        snapAnim = ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 190
            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { anim ->
                lp.x = anim.animatedValue as Int
                runCatching { wm.updateViewLayout(view, lp) }
            }
            start()
        }
    }

    private fun toggleDictation() {
        if (listening) {
            speech.stop()
            whisper.stop()
            cloudStt.stop()
            return
        }
        val prefs = repo.loadPrefs()
        val terms = repo.loadTerms().map { it.replacement }
        activeSnapshot = FluentAccessibilityService.instance?.captureTargetSnapshot(includeNearbyContext = prefs.contextAwareCleanup)
        editModeActive = prefs.editModeEnabled && (activeSnapshot?.hasSelection == true)
        if (editModeActive && repo.shouldShowEditModeHint()) {
            repo.markEditModeHintShown()
            Toast.makeText(this, "Edit Mode — say how to rewrite", Toast.LENGTH_SHORT).show()
        }
        updateBubbleState(BubbleState.LISTENING)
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

    private fun updateBubbleState(state: BubbleState) {
        currentState = state
        val view = rootPill ?: return
        val wave = waveView ?: return
        val spinner = spinnerView ?: return
        when (state) {
            BubbleState.IDLE -> {
                wave.setActive(false)
                wave.visibility = View.GONE
                spinner.setActive(false)
                spinner.visibility = View.GONE
                animatePillWidth(dp(42))
                view.animate().alpha(0.70f).setDuration(180).start()
                view.background = pillBg(Color.parseColor("#EBF4F8FF"), Color.parseColor("#CC1B6EF3"), dp(1.5f))
            }
            BubbleState.LISTENING -> {
                spinner.setActive(false)
                spinner.visibility = View.GONE
                wave.visibility = View.VISIBLE
                val strokeHex = if (editModeActive) "#F59E0B" else "#E11D48"
                val fillHex = if (editModeActive) "#F5FFFBEB" else "#F5FFF1F2"
                wave.setColor(Color.parseColor(strokeHex))
                wave.setActive(true)
                animatePillWidth(dp(106))
                view.animate().alpha(1f).setDuration(150).start()
                view.background = pillBg(Color.parseColor(fillHex), Color.parseColor(strokeHex), dp(2f))
            }
            BubbleState.POLISHING -> {
                wave.setActive(false)
                wave.visibility = View.GONE
                spinner.visibility = View.VISIBLE
                spinner.setActive(true)
                animatePillWidth(dp(74))
                view.animate().alpha(1f).setDuration(120).start()
                view.background = pillBg(Color.parseColor("#F5EFF6FF"), Color.parseColor("#1B6EF3"), dp(2f))
            }
            BubbleState.DONE -> {
                wave.setActive(false)
                wave.visibility = View.GONE
                spinner.setActive(false)
                spinner.visibility = View.GONE
                animatePillWidth(dp(42))
                view.animate().alpha(1f).scaleX(1.12f).scaleY(1.12f).setDuration(120).withEndAction {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                }.start()
                view.background = pillBg(Color.parseColor("#F0FDF4"), Color.parseColor("#16A34A"), dp(2f))
            }
        }
    }

    private fun pillBg(fillColor: Int, strokeColor: Int, strokePx: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(24).toFloat()
        setColor(fillColor)
        setStroke(strokePx, strokeColor)
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value,
        resources.displayMetrics
    ).toInt()

    private fun buildNotification(): Notification {
        val channelId = "fluentflow_bubble"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "FluentFlow Quick Dictate", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("FluentFlow pill active")
            .setContentText("Tap the floating pill anywhere to dictate.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private enum class BubbleState { IDLE, LISTENING, POLISHING, DONE }

    private class MiniSpinnerView(context: Context) : View(context) {
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A1B6EF3")
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 2.2f
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1B6EF3")
            style = Paint.Style.STROKE
            strokeWidth = context.resources.displayMetrics.density * 2.2f
            strokeCap = Paint.Cap.ROUND
        }
        private val rect = RectF()
        private var angle = 0f
        private var active = false

        private val ticker = object : Runnable {
            override fun run() {
                if (!active) return
                angle = (angle + 11f) % 360f
                invalidate()
                postDelayed(this, 16L)
            }
        }

        fun setActive(enabled: Boolean) {
            if (active == enabled) return
            active = enabled
            removeCallbacks(ticker)
            if (enabled) post(ticker)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(ticker)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val pad = arcPaint.strokeWidth
            rect.set(pad, pad, width - pad, height - pad)
            canvas.drawOval(rect, trackPaint)
            canvas.drawArc(rect, angle, 110f, false, arcPaint)
        }
    }

    /** Real rolling 5-bar voice equalizer — calm dots when silent, waves left-to-right on speech. */
    private class MiniWaveView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E11D48")
            style = Paint.Style.FILL
        }
        private val rect = RectF()
        private val history = FloatArray(5) { 0.16f }
        private val smoothed = FloatArray(5) { 0.16f }
        private var lastPushMs = 0L
        private var active = false

        private val ticker = object : Runnable {
            override fun run() {
                if (!active) return
                val now = System.currentTimeMillis()
                // Smoothly decay bars toward quiet baseline during silence
                if (now - lastPushMs > 180L) {
                    for (i in 0 until 4) history[i] = history[i + 1]
                    history[4] = (history[4] * 0.72f).coerceAtLeast(0.14f)
                }
                for (i in 0 until 5) {
                    smoothed[i] += (history[i] - smoothed[i]) * 0.42f
                }
                invalidate()
                postDelayed(this, 24L)
            }
        }

        fun setColor(color: Int) {
            paint.color = color
            invalidate()
        }

        fun pushAmplitude(amp: Float) {
            lastPushMs = System.currentTimeMillis()
            val boosted = (amp * 1.45f).coerceIn(0.14f, 1f)
            for (i in 0 until 4) history[i] = history[i + 1]
            history[4] = boosted
        }

        fun setActive(enabled: Boolean) {
            if (active == enabled) return
            active = enabled
            removeCallbacks(ticker)
            if (enabled) {
                for (i in 0 until 5) {
                    history[i] = 0.16f
                    smoothed[i] = 0.16f
                }
                lastPushMs = System.currentTimeMillis()
                post(ticker)
            }
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(ticker)
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val count = 5
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val barW = w / (count * 2f - 1f)
            val centerY = h / 2f
            for (i in 0 until count) {
                val barH = (h * smoothed[i]).coerceIn(barW * 1.15f, h * 0.96f)
                val left = i * barW * 2f
                rect.set(left, centerY - barH / 2f, left + barW, centerY + barH / 2f)
                canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
            }
        }
    }

    companion object {
        private const val NOTIF_ID = 4401

        @Volatile
        var isRunning: Boolean = false

        fun start(context: Context) {
            val intent = Intent(context, FloatingBubbleService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingBubbleService::class.java))
        }
    }
}

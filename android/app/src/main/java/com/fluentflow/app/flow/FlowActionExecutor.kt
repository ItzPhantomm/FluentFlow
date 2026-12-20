package com.fluentflow.app.flow

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import com.fluentflow.app.data.AppRepository
import com.fluentflow.app.data.ClipItem
import com.fluentflow.app.overlay.FluentAccessibilityService
import java.net.URLEncoder
import java.util.UUID

/**
 * Executes real Android system actions triggered by Flow's Rust intent router
 * or Tier-2 AI tool calls.
 */
class FlowActionExecutor(
    private val context: Context,
    private val repo: AppRepository
) {
    private var torchOn = false

    fun execute(action: FlowAction): FlowExecutionResult = runCatching {
        when (action.action) {
            "open_app" -> openApp(action.params["target"].orEmpty())
            "flashlight" -> toggleFlashlight(action.params["state"] ?: "toggle")
            "set_timer" -> setTimer(
                seconds = action.params["seconds"]?.toIntOrNull() ?: 60,
                label = action.params["label"] ?: "Flow Timer"
            )
            "set_alarm" -> setAlarm(
                hour = action.params["hour"]?.toIntOrNull() ?: 7,
                minute = action.params["minute"]?.toIntOrNull() ?: 0,
                label = action.params["label"] ?: "Flow Alarm"
            )
            "volume" -> adjustVolume(
                mode = action.params["mode"] ?: "up",
                percent = action.params["percent"]?.toIntOrNull()
            )
            "media" -> controlMedia(action.params["command"] ?: "play_pause")
            "device_action" -> runDeviceAction(action.params["kind"].orEmpty())
            "settings_panel" -> openSettingsPanel(action.params["panel"].orEmpty())
            "navigate" -> navigateTo(action.params["destination"].orEmpty())
            "web_search" -> webSearch(
                engine = action.params["engine"] ?: "google",
                query = action.params["query"].orEmpty()
            )
            "call" -> dialTarget(action.params["target"].orEmpty())
            "sms" -> composeSms(
                target = action.params["target"].orEmpty(),
                message = action.params["message"].orEmpty()
            )
            "copy_text" -> copyToClipboard(action.params["text"].orEmpty())
            "open_url" -> openUrl(action.params["url"].orEmpty())
            "battery_status" -> readBattery()
            "current_time" -> readTime()
            "current_date" -> readDate()
            "flip_coin" -> flipCoin()
            "roll_dice" -> rollDice()
            "read_clipboard" -> readClipboard()
            "open_camera" -> openCamera()
            "create_calendar_event" -> createCalendarEvent(
                title = action.params["title"] ?: "Flow Event",
                desc = action.params["description"].orEmpty()
            )
            "share_text" -> shareText(action.params["text"].orEmpty())
            "send_email" -> composeEmail(
                to = action.params["to"].orEmpty(),
                subject = action.params["subject"].orEmpty(),
                body = action.params["body"].orEmpty()
            )
            "toggle_dnd" -> openDndSettings()
            "search_play_store" -> searchPlayStore(action.params["query"].orEmpty())
            "save_note" -> saveNote(action.params["text"].orEmpty())
            "memory_save" -> saveMemory(
                key = action.params["key"].orEmpty(),
                value = action.params["value"].orEmpty()
            )
            "memory_get" -> getMemory(action.params["key"].orEmpty())
            "memory_list" -> listMemory()
            else -> FlowExecutionResult(false, "Unknown action", action.action, "I can't do that action yet.")
        }
    }.getOrElse { err ->
        FlowExecutionResult(false, "Action failed", err.message ?: "Unexpected error", "Something went wrong.")
    }

    private fun openApp(rawTarget: String): FlowExecutionResult {
        val target = rawTarget.trim().lowercase()
        if (target.isEmpty()) return FlowExecutionResult(false, "Open App", "No app name given.", "Which app?")

        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)

        var bestLabel = ""
        var bestPkg = ""
        var bestScore = 0

        for (ri in apps) {
            val label = ri.loadLabel(pm).toString()
            val labelL = label.lowercase()
            val pkg = ri.activityInfo.packageName
            val pkgL = pkg.lowercase()
            val score = when {
                labelL == target -> 100
                labelL.startsWith(target) -> 85
                labelL.contains(target) -> 70
                pkgL.contains(target.replace(" ", "")) -> 50
                else -> 0
            }
            if (score > bestScore) {
                bestScore = score
                bestLabel = label
                bestPkg = pkg
            }
        }

        if (bestPkg.isEmpty()) {
            return FlowExecutionResult(false, "App not found", "Couldn't find \"$rawTarget\" installed.", "I couldn't find $rawTarget.")
        }
        val launch = pm.getLaunchIntentForPackage(bestPkg)
            ?: return FlowExecutionResult(false, "Cannot launch", bestLabel, "Unable to open $bestLabel.")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return FlowExecutionResult(true, "Opened $bestLabel", bestPkg, "Opening $bestLabel.")
    }

    private fun toggleFlashlight(state: String): FlowExecutionResult {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val camId = cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return FlowExecutionResult(false, "Flashlight", "No flash hardware found.", "No flashlight available.")

        val desired = when (state.lowercase()) {
            "on" -> true
            "off" -> false
            else -> !torchOn
        }
        cm.setTorchMode(camId, desired)
        torchOn = desired
        val label = if (desired) "Flashlight ON" else "Flashlight OFF"
        return FlowExecutionResult(true, label, "Camera torch updated.", if (desired) "Flashlight on." else "Flashlight off.")
    }

    private fun setTimer(seconds: Int, label: String): FlowExecutionResult {
        val safeSec = seconds.coerceAtLeast(1)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, safeSec)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        val friendly = if (safeSec >= 60) "${safeSec / 60}m ${if (safeSec % 60 > 0) "${safeSec % 60}s" else ""}".trim() else "${safeSec}s"
        return FlowExecutionResult(true, "Timer set ($friendly)", label, "Timer set for $friendly.")
    }

    private fun setAlarm(hour: Int, minute: Int, label: String): FlowExecutionResult {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, h)
            putExtra(AlarmClock.EXTRA_MINUTES, m)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        val formatted = String.format("%02d:%02d", h, m)
        return FlowExecutionResult(true, "Alarm set ($formatted)", label, "Alarm set for $formatted.")
    }

    private fun adjustVolume(mode: String, percent: Int?): FlowExecutionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = AudioManager.STREAM_MUSIC
        when (mode.lowercase()) {
            "set" -> {
                val max = am.getStreamMaxVolume(stream)
                val target = ((percent ?: 50).coerceIn(0, 100) * max) / 100
                am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                return FlowExecutionResult(true, "Volume → ${percent ?: 50}%", "Media volume updated.", "Volume set to ${percent ?: 50} percent.")
            }
            "up" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "down" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "mute" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            "unmute" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
        }
        return FlowExecutionResult(true, "Volume $mode", "Media volume updated.", "Volume $mode.")
    }

    private fun controlMedia(command: String): FlowExecutionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val keyCode = when (command.lowercase()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        val label = command.replaceFirstChar { it.uppercase() }
        return FlowExecutionResult(true, "Media: $label", "Sent media command.", "$label.")
    }

    private fun runDeviceAction(kind: String): FlowExecutionResult {
        val svc = FluentAccessibilityService.instance
            ?: return FlowExecutionResult(
                false,
                "Accessibility needed",
                "Enable FluentFlow Accessibility to run $kind.",
                "Please enable Accessibility first."
            )
        val globalAction = when (kind.lowercase()) {
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT else return FlowExecutionResult(false, "Unsupported", "Requires Android 9+.", "Screenshot needs Android 9 or newer.")
            "lock" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN else return FlowExecutionResult(false, "Unsupported", "Requires Android 9+.", "Lock needs Android 9 or newer.")
            else -> return FlowExecutionResult(false, "Unknown", kind, "Unsupported device action.")
        }
        val ok = svc.runGlobalAction(globalAction)
        return if (ok) FlowExecutionResult(true, "Done: $kind", "Executed via Accessibility.", "Done.")
        else FlowExecutionResult(false, "Action failed", "System declined $kind.", "Couldn't complete $kind.")
    }

    private fun openSettingsPanel(panel: String): FlowExecutionResult {
        val action = when (panel.lowercase()) {
            "wifi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "assistant" -> Settings.ACTION_VOICE_INPUT_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return FlowExecutionResult(true, "Opened $panel settings", action, "Opening $panel settings.")
    }

    private fun navigateTo(destination: String): FlowExecutionResult {
        if (destination.isBlank()) return FlowExecutionResult(false, "Navigate", "No destination.", "Where to?")
        val uri = Uri.parse("geo:0,0?q=${URLEncoder.encode(destination, "UTF-8")}")
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return FlowExecutionResult(true, "Navigating", destination, "Navigating to $destination.")
    }

    private fun webSearch(engine: String, query: String): FlowExecutionResult {
        if (query.isBlank()) return FlowExecutionResult(false, "Search", "No query.", "What should I search?")
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = if (engine.equals("youtube", ignoreCase = true)) {
            "https://www.youtube.com/results?search_query=$encoded"
        } else {
            "https://www.google.com/search?q=$encoded"
        }
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val name = if (engine.equals("youtube", ignoreCase = true)) "YouTube" else "Google"
        return FlowExecutionResult(true, "Searched $name", query, "Searching $name for $query.")
    }

    private fun dialTarget(target: String): FlowExecutionResult {
        val clean = target.filter { it.isDigit() || it == '+' }
        val intent = Intent(Intent.ACTION_DIAL).apply {
            if (clean.isNotEmpty()) data = Uri.parse("tel:$clean")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return FlowExecutionResult(true, "Dialer opened", target, "Opening dialer for $target.")
    }

    private fun composeSms(target: String, message: String): FlowExecutionResult {
        val clean = target.filter { it.isDigit() || it == '+' }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$clean")).apply {
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return FlowExecutionResult(true, "Drafted message", "$target: $message", "Message draft opened.")
    }

    private fun copyToClipboard(text: String): FlowExecutionResult {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Flow", text))
        return FlowExecutionResult(true, "Copied to clipboard", text.take(120), "Copied.")
    }

    private fun openUrl(url: String): FlowExecutionResult {
        if (url.isBlank()) return FlowExecutionResult(false, "Open URL", "No URL provided.", "Missing URL.")
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return FlowExecutionResult(true, "Opened website", url, "Opening website.")
    }

    private fun readBattery(): FlowExecutionResult {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        val state = if (charging) "charging" else "on battery"
        return FlowExecutionResult(true, "Battery: $pct%", "Device is $state.", "Battery is at $pct percent, $state.")
    }

    private fun readTime(): FlowExecutionResult {
        val t = java.text.SimpleDateFormat("hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
        return FlowExecutionResult(true, t, "Local device time.", "It's $t.")
    }

    private fun readDate(): FlowExecutionResult {
        val d = java.text.SimpleDateFormat("EEEE, MMMM d, yyyy", java.util.Locale.getDefault()).format(java.util.Date())
        return FlowExecutionResult(true, d, "Local device date.", "Today is $d.")
    }

    private fun flipCoin(): FlowExecutionResult {
        val side = if (kotlin.random.Random.nextBoolean()) "Heads" else "Tails"
        return FlowExecutionResult(true, "Coin: $side", "Random coin toss.", "$side.")
    }

    private fun rollDice(): FlowExecutionResult {
        val n = kotlin.random.Random.nextInt(1, 7)
        return FlowExecutionResult(true, "Rolled a $n", "Standard 6-sided die.", "You rolled a $n.")
    }

    private fun readClipboard(): FlowExecutionResult {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val txt = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().trim()
        return if (txt.isEmpty()) FlowExecutionResult(false, "Clipboard empty", "Nothing copied right now.", "Your clipboard is empty.")
        else FlowExecutionResult(true, "Clipboard", txt.take(400), "Here's what you copied.")
    }

    private fun openCamera(): FlowExecutionResult {
        context.startActivity(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return FlowExecutionResult(true, "Camera opened", "Ready to capture.", "Opening camera.")
    }

    private fun createCalendarEvent(title: String, desc: String): FlowExecutionResult {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = android.provider.CalendarContract.Events.CONTENT_URI
            putExtra(android.provider.CalendarContract.Events.TITLE, title)
            if (desc.isNotBlank()) putExtra(android.provider.CalendarContract.Events.DESCRIPTION, desc)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return FlowExecutionResult(true, "Calendar event", title, "Opening calendar for $title.")
    }

    private fun shareText(text: String): FlowExecutionResult {
        if (text.isBlank()) return FlowExecutionResult(false, "Share", "Nothing to share.", "Nothing to share.")
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, "Share via").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return FlowExecutionResult(true, "Share sheet opened", text.take(120), "Sharing.")
    }

    private fun composeEmail(to: String, subject: String, body: String): FlowExecutionResult {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$to")).apply {
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return FlowExecutionResult(true, "Email draft opened", "$to · $subject", "Email draft ready.")
    }

    private fun openDndSettings(): FlowExecutionResult {
        context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return FlowExecutionResult(true, "Sound / DND settings", "Adjust Do Not Disturb or ringtone.", "Opening sound settings.")
    }

    private fun searchPlayStore(query: String): FlowExecutionResult {
        val enc = URLEncoder.encode(query, "UTF-8")
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=$enc&c=apps")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return FlowExecutionResult(true, "Play Store search", query, "Searching Play Store for $query.")
    }

    private fun saveNote(text: String): FlowExecutionResult {
        val updated = listOf(
            ClipItem(
                id = UUID.randomUUID().toString(),
                raw = text,
                polished = text,
                styleId = "note",
                createdAt = System.currentTimeMillis(),
                pinned = true
            )
        ) + repo.loadHistory()
        repo.saveHistory(updated)
        return FlowExecutionResult(true, "Note saved", text, "Note saved.")
    }

    private fun saveMemory(key: String, value: String): FlowExecutionResult {
        val cur = repo.loadFlowMemory().filterNot { it.key.equals(key, ignoreCase = true) }
        repo.saveFlowMemory(cur + FlowMemoryItem(key.lowercase(), value))
        return FlowExecutionResult(true, "Remembered \"$key\"", value, "Got it, I'll remember your $key is $value.")
    }

    private fun getMemory(key: String): FlowExecutionResult {
        val list = repo.loadFlowMemory()
        val match = list.firstOrNull { it.key.equals(key, ignoreCase = true) }
            ?: list.firstOrNull { it.key.contains(key, ignoreCase = true) || key.contains(it.key, ignoreCase = true) }
        return if (match != null) {
            FlowExecutionResult(true, match.key, match.value, "Your ${match.key} is ${match.value}.")
        } else {
            FlowExecutionResult(false, "Not in memory", "I don't have \"$key\" saved yet.", "I don't remember $key yet.")
        }
    }

    private fun listMemory(): FlowExecutionResult {
        val list = repo.loadFlowMemory()
        if (list.isEmpty()) {
            return FlowExecutionResult(true, "Memory empty", "Say \"remember my ... is ...\" to save facts locally.", "Nothing saved yet.")
        }
        val summary = list.joinToString("\n") { "• ${it.key}: ${it.value}" }
        return FlowExecutionResult(true, "Saved memory (${list.size})", summary, "You have ${list.size} items saved.")
    }
}

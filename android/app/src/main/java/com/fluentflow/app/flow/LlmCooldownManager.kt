package com.fluentflow.app.flow

import android.content.Context
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/**
 * Tracks per-model HTTP 429 cooldowns so FluentFlow skips rate-limited models instead of
 * wasting round-trips. Minute-level limits stay in memory; daily limits persist across restarts.
 */
object LlmCooldownManager {
    private const val PREF_NAME = "fluentflow_cooldowns"
    private const val DAILY_THRESHOLD_MS = 3_600_000L
    private const val DEFAULT_REPROBE_SEC = 60.0
    private const val MAX_COOLDOWN_SEC = 24.0 * 3600.0

    private val memoryExpiryMs = ConcurrentHashMap<String, Long>()

    fun isInCooldown(context: Context, model: String): Boolean {
        if (model.isBlank()) return false
        val now = System.currentTimeMillis()
        memoryExpiryMs[model]?.let { until ->
            if (now < until) return true
            memoryExpiryMs.remove(model)
        }
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val persisted = prefs.getLong(keyFor(model), 0L)
        if (persisted > 0L) {
            if (now < persisted) return true
            prefs.edit().remove(keyFor(model)).apply()
        }
        return false
    }

    fun remainingSeconds(context: Context, model: String): Long {
        if (model.isBlank()) return 0L
        val now = System.currentTimeMillis()
        val mem = memoryExpiryMs[model] ?: 0L
        val pers = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getLong(keyFor(model), 0L)
        val until = maxOf(mem, pers)
        return ((until - now) / 1000L).coerceAtLeast(0L)
    }

    fun recordRateLimit(context: Context, model: String, conn: HttpURLConnection) {
        if (model.isBlank()) return
        val (seconds, isDaily) = parseCooldown(conn)
        val clampedSec = seconds.coerceIn(1.0, MAX_COOLDOWN_SEC)
        val expiryMs = System.currentTimeMillis() + (clampedSec * 1000.0).toLong()
        if (isDaily || (clampedSec * 1000.0).toLong() >= DAILY_THRESHOLD_MS) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(keyFor(model), expiryMs)
                .apply()
        } else {
            memoryExpiryMs[model] = expiryMs
        }
    }

    fun formatRemaining(seconds: Long): String = when {
        seconds <= 0L -> ""
        seconds < 60L -> "${seconds}s"
        seconds < 3600L -> "${(seconds + 59) / 60}m"
        else -> "${seconds / 3600}h ${((seconds % 3600) + 59) / 60}m"
    }

    private fun parseCooldown(conn: HttpURLConnection): Pair<Double, Boolean> {
        val remReq = conn.getHeaderField("x-ratelimit-remaining-requests")?.trim()?.toDoubleOrNull()
        val dailyReset = conn.getHeaderField("x-ratelimit-reset-requests")?.let(::parseDuration)
        if (remReq != null && remReq <= 0.0 && dailyReset != null) {
            return dailyReset to true
        }
        conn.getHeaderField("retry-after")?.let(::parseDuration)?.let { return it to false }
        conn.getHeaderField("x-ratelimit-reset-tokens")?.let(::parseDuration)?.let { return it to false }
        return DEFAULT_REPROBE_SEC to false
    }

    /** Parses bare seconds ("2", "7.66") and compound durations ("2m59.5s", "1h0m0s", "120ms"). */
    private fun parseDuration(raw: String): Double? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        s.toDoubleOrNull()?.let { num ->
            return if (num.isFinite() && num >= 0.0) min(num, MAX_COOLDOWN_SEC) else null
        }
        var total = 0.0
        var numBuf = StringBuilder()
        var matchedAny = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isDigit() || c == '.') {
                numBuf.append(c)
                i++
                continue
            }
            val num = numBuf.toString().toDoubleOrNull() ?: return null
            if (!num.isFinite() || num < 0.0) return null
            numBuf.clear()
            when {
                s.startsWith("ms", i) -> { total += num / 1000.0; i += 2 }
                c == 'h' -> { total += num * 3600.0; i++ }
                c == 'm' -> { total += num * 60.0; i++ }
                c == 's' -> { total += num; i++ }
                else -> return null
            }
            matchedAny = true
        }
        if (!matchedAny || !total.isFinite() || total < 0.0) return null
        return min(total, MAX_COOLDOWN_SEC)
    }

    private fun keyFor(model: String) = "cooldown_$model"
}

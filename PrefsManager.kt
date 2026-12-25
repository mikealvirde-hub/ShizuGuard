package com.mike.shizuguard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class PrefsManager(context: Context) {
    private val prefs = context.getSharedPreferences("shizuguard_prefs", Context.MODE_PRIVATE)

    var autoGuardEnabled: Boolean
        get() = prefs.getBoolean("auto_guard_enabled", true)
        set(value) = prefs.edit().putBoolean("auto_guard_enabled", value).apply()

    var intervalMinutes: Int
        get() = prefs.getInt("interval_minutes", 5).coerceIn(1, 60)
        set(value) = prefs.edit().putInt("interval_minutes", value.coerceIn(1, 60)).apply()

    var autoStartOnBoot: Boolean
        get() = prefs.getBoolean("auto_start_boot", true)
        set(value) = prefs.edit().putBoolean("auto_start_boot", value).apply()

    var scheduledCleanEnabled: Boolean
        get() = prefs.getBoolean("scheduled_clean_enabled", true)
        set(value) = prefs.edit().putBoolean("scheduled_clean_enabled", value).apply()

    var scheduledHour: Int
        get() = prefs.getInt("scheduled_hour", 3).coerceIn(0, 23)
        set(value) = prefs.edit().putInt("scheduled_hour", value.coerceIn(0, 23)).apply()

    var scheduledMinute: Int
        get() = prefs.getInt("scheduled_minute", 0).coerceIn(0, 59)
        set(value) = prefs.edit().putInt("scheduled_minute", value.coerceIn(0, 59)).apply()

    var lastSweepTimeMs: Long
        get() = prefs.getLong("last_sweep_time", 0L)
        set(value) = prefs.edit().putLong("last_sweep_time", value).apply()

    var lastSweepClosedCount: Int
        get() = prefs.getInt("last_sweep_closed", 0)
        set(value) = prefs.edit().putInt("last_sweep_closed", value).apply()

    var nextSweepTimeMs: Long
        get() = prefs.getLong("next_sweep_time", 0L)
        set(value) = prefs.edit().putLong("next_sweep_time", value).apply()

    fun getUserWhitelist(): Set<String> {
        return prefs.getStringSet("user_whitelist", emptySet())?.toSet() ?: emptySet()
    }

    fun setWhitelisted(packageName: String, whitelisted: Boolean) {
        val current = getUserWhitelist().toMutableSet()
        if (whitelisted) current.add(packageName) else current.remove(packageName)
        prefs.edit().putStringSet("user_whitelist", current).apply()
    }

    fun getCleanHistory(): List<CleanRecord> {
        val raw = prefs.getString("clean_history_json", "[]") ?: "[]"
        val list = mutableListOf<CleanRecord>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    CleanRecord(
                        timestampMs = obj.optLong("ts", 0L),
                        cacheFreedMb = obj.optDouble("cacheMb", 0.0).toFloat(),
                        junkFreedMb = obj.optDouble("junkMb", 0.0).toFloat(),
                        filesRemoved = obj.optInt("files", 0),
                        modeLabel = obj.optString("mode", "Respaldo"),
                        triggerLabel = obj.optString("trigger", "Manual")
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun addCleanRecord(record: CleanRecord) {
        val current = getCleanHistory().toMutableList()
        current.add(0, record)
        val trimmed = current.take(25)
        val arr = JSONArray()
        trimmed.forEach { r ->
            val obj = JSONObject()
            obj.put("ts", r.timestampMs)
            obj.put("cacheMb", r.cacheFreedMb.toDouble())
            obj.put("junkMb", r.junkFreedMb.toDouble())
            obj.put("files", r.filesRemoved)
            obj.put("mode", r.modeLabel)
            obj.put("trigger", r.triggerLabel)
            arr.put(obj)
        }
        prefs.edit().putString("clean_history_json", arr.toString()).apply()
    }
}

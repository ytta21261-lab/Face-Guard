package com.faceguard.app

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val NAME = "faceguard_prefs"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) {
            prefs = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        }
    }

    var startHour: Int
        get() = prefs.getInt("start_hour", 7)
        set(v) = prefs.edit().putInt("start_hour", v).apply()

    var startMinute: Int
        get() = prefs.getInt("start_minute", 0)
        set(v) = prefs.edit().putInt("start_minute", v).apply()

    var endHour: Int
        get() = prefs.getInt("end_hour", 22)
        set(v) = prefs.edit().putInt("end_hour", v).apply()

    var endMinute: Int
        get() = prefs.getInt("end_minute", 0)
        set(v) = prefs.edit().putInt("end_minute", v).apply()

    var monitoringEnabled: Boolean
        get() = prefs.getBoolean("monitoring_enabled", false)
        set(v) = prefs.edit().putBoolean("monitoring_enabled", v).apply()

    var faceEmbedding: String?
        get() = prefs.getString("face_embedding", null)
        set(v) = prefs.edit().putString("face_embedding", v).apply()

    /**
     * true kalau jam saat ini ADA DI DALAM jam normal pemakaian
     * (artinya tidak perlu verifikasi wajah).
     */
    fun isWithinAllowedWindow(hour: Int, minute: Int): Boolean {
        val nowMinutes = hour * 60 + minute
        val startMinutes = startHour * 60 + startMinute
        val endMinutes = endHour * 60 + endMinute
        return if (startMinutes <= endMinutes) {
            nowMinutes in startMinutes..endMinutes
        } else {
            // window melewati tengah malam, misal 22:00 - 06:00
            nowMinutes >= startMinutes || nowMinutes <= endMinutes
        }
    }
}

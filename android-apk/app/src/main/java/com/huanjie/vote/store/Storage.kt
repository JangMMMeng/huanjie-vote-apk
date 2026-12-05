package com.huanjie.vote.store

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.huanjie.vote.model.QueuedEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 本地持久化：设备ID、村令牌、事件队列、上次查看日期 */
class Storage(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("huanjie_vote", Context.MODE_PRIVATE)
    private val gson = Gson()

    companion object {
        const val PREF_DEVICE_ID = "rv.deviceId"
        const val PREF_TOKEN_PREFIX = "rv.villageToken."
        const val PREF_EVENT_QUEUE = "rv.eventQueue"
        const val PREF_LAST_DATE = "rv.lastElectionDate"

        const val TOKEN_TTL_BUFFER_MS = 60_000L
        const val MAX_QUEUE_SIZE = 2000
    }

    // ---- 设备 ID ----
    fun getDeviceId(): String {
        val stored = sp.getString(PREF_DEVICE_ID, "") ?: ""
        if (stored.matches(Regex("^dev_[0-9a-f]{32}$"))) return stored
        val hex = (0 until 32).map {
            "0123456789abcdef"[(Math.random() * 16).toInt()]
        }.joinToString("")
        val id = "dev_$hex"
        sp.edit().putString(PREF_DEVICE_ID, id).apply()
        return id
    }

    // ---- 村令牌 ----
    data class StoredToken(val token: String, val expiresAt: String)

    fun getVillageToken(cardId: String): String {
        val json = sp.getString(PREF_TOKEN_PREFIX + cardId, null) ?: return ""
        return try {
            val st = gson.fromJson(json, StoredToken::class.java)
            if (st.token.isBlank() || st.expiresAt.isBlank()) return ""
            val exp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
                .parse(st.expiresAt)?.time ?: return ""
            if (exp - System.currentTimeMillis() < TOKEN_TTL_BUFFER_MS) return ""
            st.token
        } catch (_: Exception) { "" }
    }

    fun saveVillageToken(cardId: String, token: String, expiresAt: String) {
        sp.edit().putString(PREF_TOKEN_PREFIX + cardId, gson.toJson(StoredToken(token, expiresAt))).apply()
    }

    fun clearVillageToken(cardId: String) {
        sp.edit().remove(PREF_TOKEN_PREFIX + cardId).apply()
    }

    // ---- 事件队列 ----
    fun loadQueue(): MutableList<QueuedEvent> {
        val json = sp.getString(PREF_EVENT_QUEUE, null) ?: return mutableListOf()
        return try {
            val type = object : TypeToken<MutableList<QueuedEvent>>() {}.type
            gson.fromJson(json, type) ?: mutableListOf()
        } catch (_: Exception) { mutableListOf() }
    }

    fun saveQueue(queue: List<QueuedEvent>) {
        sp.edit().putString(PREF_EVENT_QUEUE, gson.toJson(queue)).apply()
    }

    // ---- 上次选择的日期 ----
    data class DateOverride(val date: String, val savedOn: String)

    fun getLastDate(): DateOverride? {
        val json = sp.getString(PREF_LAST_DATE, null) ?: return null
        return try { gson.fromJson(json, DateOverride::class.java) } catch (_: Exception) { null }
    }

    fun saveLastDate(date: String, savedOn: String) {
        sp.edit().putString(PREF_LAST_DATE, gson.toJson(DateOverride(date, savedOn))).apply()
    }

    fun removeLastDate() {
        sp.edit().remove(PREF_LAST_DATE).apply()
    }

    // ---- 上海时区日期 ----
    fun todayInShanghai(): String {
        val offset = 8 * 3600 * 1000L
        val shifted = Date(System.currentTimeMillis() + offset)
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(shifted)
    }

    fun nowTimeString(): String {
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.US)
        return sdf.format(Date())
    }

    fun nowIso(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }
}

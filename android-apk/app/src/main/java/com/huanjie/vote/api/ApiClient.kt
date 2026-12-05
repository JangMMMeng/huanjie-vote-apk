package com.huanjie.vote.api

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.huanjie.vote.model.*
import com.huanjie.vote.store.Storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

class ApiClient(private val storage: Storage) {

    companion object {
        const val BASE_URL = "https://hj.mcjfb.work"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    private val gson = Gson()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    class ApiError(val code: String, override val message: String, val status: Int = 0) : Exception(message)

    private suspend inline fun <reified T> request(
        path: String,
        method: String = "GET",
        body: Any? = null,
        token: String? = null,
    ): T = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(BASE_URL + path)
        if (token != null) {
            builder.addHeader("Authorization", "Bearer $token")
        }
        builder.addHeader("Content-Type", "application/json")
        if (body != null) {
            val json = gson.toJson(body)
            val reqBody = json.toRequestBody(jsonType)
            if (method == "GET") builder.get() else builder.method(method, reqBody)
        } else {
            builder.get()
        }
        try {
            val resp = client.newCall(builder.build()).execute()
            val respBody = resp.body?.string() ?: ""
            val type = object : TypeToken<ApiResponse<T>>() {}.type
            val parsed: ApiResponse<T> = gson.fromJson(respBody, type)
            if (resp.isSuccessful && parsed.code == "OK") {
                parsed.data
            } else {
                throw ApiError(parsed.code, parsed.message.ifBlank { "HTTP ${resp.code}" }, resp.code)
            }
        } catch (e: ApiError) {
            throw e
        } catch (e: Exception) {
            throw ApiError("NETWORK_ERROR", "网络请求失败")
        }
    }

    // ---- 村列表 ----
    suspend fun listCards(electionDate: String): PageResult<CardSnapshot> {
        return request("/api/cards?electionDate=$electionDate")
    }

    // ---- 口令校验 ----
    suspend fun verifyCredential(cardId: String, secret: String): VerifyCredentialResult {
        val body = mapOf("secret" to secret, "deviceId" to storage.getDeviceId())
        return request("/api/cards/$cardId/verify", "POST", body)
    }

    // ---- 本设备计票结果 ----
    suspend fun getCardResults(cardId: String, token: String): CardSnapshot {
        return request("/api/cards/$cardId/my-results", token = token)
    }

    // ---- 提交投票 ----
    suspend fun submitVote(event: VoteEventInput, token: String): VoteResult {
        return request("/api/vote-events", "POST", event, token)
    }

    // ---- 生成事件ID ----
    fun createEventId(): String = UUID.randomUUID().toString()

    fun createVoteEvent(cardId: String, candidateId: String, delta: Int): VoteEventInput {
        return VoteEventInput(
            eventId = createEventId(),
            deviceId = storage.getDeviceId(),
            cardId = cardId,
            candidateId = candidateId,
            delta = delta,
            clientTimestamp = storage.nowIso(),
            operator = null,
        )
    }
}

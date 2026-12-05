package com.huanjie.vote.api

import com.huanjie.vote.model.QueuedEvent
import com.huanjie.vote.model.VoteEventInput
import com.huanjie.vote.model.VoteResult
import com.huanjie.vote.store.Storage
import kotlinx.coroutines.*

/** 离线事件队列：pending → sending → acknowledged / rejected，顺序补传 */
class QueueManager(
    private val storage: Storage,
    private val api: ApiClient,
    private val scope: CoroutineScope,
) {

    data class FlushOutcome(
        val eventId: String,
        val rejected: Boolean,
        val result: VoteResult? = null,
        val message: String? = null,
    )

    private var flushing = false

    fun getPendingCount(): Int {
        return storage.loadQueue().count { it.status == "pending" || it.status == "sending" }
    }

    fun getQueue(): MutableList<QueuedEvent> = storage.loadQueue()

    /** 入队：同一 eventId 已存在视为成功 */
    fun enqueue(event: VoteEventInput): Pair<Boolean, String?> {
        val queue = storage.loadQueue()
        if (queue.any { it.event.eventId == event.eventId }) {
            return true to "事件已存在"
        }
        val active = queue.filter { it.status != "rejected" }
        if (active.size >= Storage.MAX_QUEUE_SIZE) {
            return false to "离线队列已满（上限 ${Storage.MAX_QUEUE_SIZE} 条），请先联网补传"
        }
        queue.add(
            QueuedEvent(
                event = event,
                status = "pending",
                attempts = 0,
                createdAt = storage.nowIso(),
            )
        )
        queue.sortWith(compareBy({ it.createdAt }, { it.event.eventId }))
        storage.saveQueue(queue)
        return true to null
    }

    /** 顺序补传队列 */
    fun flushQueue(onOutcome: (FlushOutcome) -> Unit) {
        if (flushing) return
        flushing = true
        scope.launch(Dispatchers.IO) {
            try {
                while (true) {
                    val queue = storage.loadQueue()
                    queue.sortWith(compareBy({ it.createdAt }, { it.event.eventId }))
                    val next = queue.firstOrNull { it.status == "pending" } ?: break

                    next.status = "sending"
                    next.attempts += 1
                    storage.saveQueue(queue)

                    val token = storage.getVillageToken(next.event.cardId)
                    if (token.isBlank()) {
                        next.status = "pending"
                        next.lastError = "村令牌已过期，请重新进入村列表校验口令"
                        storage.saveQueue(queue)
                        withContext(Dispatchers.Main) {
                            onOutcome(FlushOutcome(next.event.eventId, true, message = next.lastError))
                        }
                        break
                    }

                    try {
                        val result = api.submitVote(next.event, token)
                        // 成功出队
                        val updated = storage.loadQueue().filter { it.event.eventId != next.event.eventId }
                        storage.saveQueue(updated)
                        withContext(Dispatchers.Main) {
                            onOutcome(FlushOutcome(next.event.eventId, false, result = result))
                        }
                    } catch (e: ApiClient.ApiError) {
                        val isBiz = e.code !in listOf("NETWORK_ERROR", "UNAUTHORIZED") && e.status > 0
                        val refreshed = storage.loadQueue()
                        refreshed.sortWith(compareBy({ it.createdAt }, { it.event.eventId }))
                        val target = refreshed.firstOrNull { it.event.eventId == next.event.eventId }
                        if (target != null) {
                            if (isBiz) {
                                target.status = "rejected"
                                target.lastError = e.message
                                storage.saveQueue(refreshed)
                                withContext(Dispatchers.Main) {
                                    onOutcome(FlushOutcome(next.event.eventId, true, message = e.message))
                                }
                                continue
                            } else {
                                target.status = "pending"
                                target.lastError = e.message
                                storage.saveQueue(refreshed)
                                withContext(Dispatchers.Main) {
                                    onOutcome(FlushOutcome(next.event.eventId, false, message = "补传失败，已保留在本地"))
                                }
                                break
                            }
                        } else {
                            break
                        }
                    }
                }
            } finally {
                flushing = false
            }
        }
    }
}

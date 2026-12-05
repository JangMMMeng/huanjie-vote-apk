package com.huanjie.vote.model

/** 与 shared/types.ts 对齐的数据模型 */

data class ApiResponse<T>(
    val code: String,
    val data: T,
    val message: String,
)

data class PageResult<T>(
    val items: List<T>,
    val total: Int,
    val page: Int,
    val pageSize: Int,
)

data class VillageCard(
    val id: String,
    val villageName: String,
    val electionDate: String,
    val status: String,
    val version: Int,
    val createdAt: String,
    val updatedAt: String,
)

data class Candidate(
    val id: String,
    val cardId: String,
    val name: String,
    val sortNo: Int,
    val votes: Int,
)

data class CardSnapshot(
    val card: VillageCard,
    val candidates: List<Candidate>,
    val totalVotes: Int,
    val updatedAt: String,
    val credentialActive: Boolean,
)

data class VoteEventInput(
    val eventId: String,
    val deviceId: String,
    val cardId: String,
    val candidateId: String,
    val delta: Int,
    val clientTimestamp: String,
    val operator: String? = null,
)

data class VoteResult(
    val status: String,
    val eventId: String,
    val deviceId: String,
    val cardId: String,
    val electionDate: String,
    val candidateId: String,
    val delta: Int,
    val candidateVotes: Int,
    val totalVotes: Int,
    val deviceCandidateVotes: Int,
    val deviceTotalVotes: Int,
    val updatedAt: String,
    val version: Int,
)

data class VerifyCredentialResult(
    val token: String,
    val cardId: String,
    val expiresAt: String,
)

/** 队列中的单条事件 */
data class QueuedEvent(
    val event: VoteEventInput,
    var status: String,
    var attempts: Int,
    val createdAt: String,
    var lastError: String? = null,
)

/** 口令弹窗返回结果 */
data class VerifyResult(
    val token: String,
    val cardId: String,
    val expiresAt: String,
)

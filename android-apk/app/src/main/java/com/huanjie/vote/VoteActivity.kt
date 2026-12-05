package com.huanjie.vote

import android.content.Context
import android.os.Bundle
import android.os.Vibrator
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.huanjie.vote.api.ApiClient
import com.huanjie.vote.api.QueueManager
import com.huanjie.vote.databinding.ActivityVoteBinding
import com.huanjie.vote.model.Candidate
import com.huanjie.vote.model.CardSnapshot
import com.huanjie.vote.store.Storage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class VoteActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVoteBinding
    private lateinit var storage: Storage
    private lateinit var api: ApiClient
    private lateinit var queue: QueueManager
    private lateinit var vibrator: Vibrator

    private var cardId: String = ""
    private var cardStatus: String = ""
    private var candidates: List<Candidate> = emptyList()
    private var networkOnline: Boolean = true
    private var pollJob: Job? = null

    // 本地 pending 状态标记（候选ID → 是否pending）
    private val pendingSet = mutableSetOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVoteBinding.inflate(layoutInflater)
        setContentView(binding.root)

        storage = Storage(this)
        api = ApiClient(storage)
        queue = QueueManager(storage, api, lifecycleScope)
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

        cardId = intent.getStringExtra("cardId") ?: ""
        if (cardId.isBlank()) {
            Toast.makeText(this, "缺少村卡片参数", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setupList()
        startPolling()
        loadResults()
    }

    override fun onResume() {
        super.onResume()
        loadResults()
        if (networkOnline) queue.flushQueue { onFlushOutcome(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        pollJob?.cancel()
    }

    private fun setupList() {
        binding.candidateList.layoutManager = LinearLayoutManager(this)
    }

    private fun startPolling() {
        pollJob = lifecycleScope.launch {
            while (isActive) {
                delay(10_000)
                loadResults()
                if (networkOnline && queue.getPendingCount() > 0) {
                    queue.flushQueue { onFlushOutcome(it) }
                }
            }
        }
    }

    private fun updateNetStatus() {
        if (networkOnline) {
            binding.netStatus.text = "在线"
            binding.netStatus.setTextColor(getColor(R.color.status_green))
            binding.netStatus.setBackgroundResource(R.drawable.bg_net_online)
        } else {
            binding.netStatus.text = "离线暂存中"
            binding.netStatus.setTextColor(getColor(R.color.accent_gold))
            binding.netStatus.setBackgroundResource(R.drawable.bg_net_offline)
        }
        binding.syncInfo.text = "待补传 ${queue.getPendingCount()} 条 · 每 10 秒自动校准"
    }

    private fun loadResults() {
        lifecycleScope.launch {
            val token = storage.getVillageToken(cardId)
            if (token.isBlank()) {
                binding.voteError.text = "村令牌已过期，请返回村列表重新校验口令"
                binding.voteError.visibility = View.VISIBLE
                return@launch
            }
            try {
                val snap: CardSnapshot = api.getCardResults(cardId, token)
                cardStatus = snap.card.status
                binding.villageName.text = snap.card.villageName
                binding.totalVotes.text = snap.totalVotes.toString()
                binding.lastSync.text = "最后校准 ${storage.nowTimeString()}"

                // 合并本地 pending 状态
                val pendingIds = queue.getQueue()
                    .filter { (it.status == "pending" || it.status == "sending") && it.event.cardId == cardId }
                    .map { it.event.candidateId }
                    .toSet()
                pendingSet.clear()
                pendingSet.addAll(pendingIds)

                candidates = snap.candidates.sortedBy { it.sortNo }
                renderCandidates()

                if (snap.card.status == "ended") {
                    binding.voteError.text = "该村计票已结束，票数已锁定"
                    binding.voteError.visibility = View.VISIBLE
                } else {
                    binding.voteError.visibility = View.GONE
                }
                updateNetStatus()
            } catch (e: ApiClient.ApiError) {
                if (e.code == "FORBIDDEN" || e.code == "UNAUTHORIZED") {
                    storage.clearVillageToken(cardId)
                    binding.voteError.text = "入场凭证已更新，请返回村列表重新输入口令"
                    binding.voteError.visibility = View.VISIBLE
                } else {
                    binding.voteError.text = e.message.ifBlank { "票数读取失败，将自动重试" }
                    binding.voteError.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun renderCandidates() {
        binding.candidateList.adapter = CandidateAdapter(candidates) { candidate, delta ->
            applyVote(candidate, delta)
        }
    }

    private fun vibrateSuccess() {
        try {
            vibrator.vibrate(30)
        } catch (_: Exception) {}
    }

    private fun vibrateError() {
        try {
            vibrator.vibrate(longArrayOf(0, 60, 50, 60), -1)
        } catch (_: Exception) {}
    }

    private fun applyVote(candidate: Candidate, delta: Int) {
        if (cardStatus != "active") {
            vibrateError()
            Toast.makeText(this, "卡片未发布或已结束，不能计票", Toast.LENGTH_SHORT).show()
            return
        }
        if (delta == -1 && candidate.votes <= 0) {
            vibrateError()
            Toast.makeText(this, "本设备票数为 0，不能减票", Toast.LENGTH_SHORT).show()
            return
        }
        if (pendingSet.contains(candidate.id)) {
            Toast.makeText(this, "上一票正在确认，请稍候", Toast.LENGTH_SHORT).show()
            return
        }

        val event = api.createVoteEvent(cardId, candidate.id, delta)
        val (accepted, reason) = queue.enqueue(event)
        if (!accepted) {
            vibrateError()
            Toast.makeText(this, reason ?: "事件入队失败", Toast.LENGTH_SHORT).show()
            return
        }

        vibrateSuccess()
        pendingSet.add(candidate.id)
        renderCandidates()
        queue.flushQueue { onFlushOutcome(it) }
    }

    private fun onFlushOutcome(outcome: QueueManager.FlushOutcome) {
        lifecycleScope.launch {
            updateNetStatus()
            if (outcome.rejected) {
                // 找到该事件对应的候选人，取消 pending 标记
                val item = queue.getQueue().find { it.event.eventId == outcome.eventId }
                if (item != null) pendingSet.remove(item.event.candidateId)
                vibrateError()
                Toast.makeText(this@VoteActivity, outcome.message ?: "操作未被接受，请复核", Toast.LENGTH_SHORT).show()
                renderCandidates()
                return@launch
            }
            val result = outcome.result
            if (result != null) {
                pendingSet.remove(result.candidateId)
                // 用服务端权威小计更新
                candidates = candidates.map {
                    if (it.id == result.candidateId) it.copy(votes = result.deviceCandidateVotes) else it
                }
                binding.totalVotes.text = result.deviceTotalVotes.toString()
                binding.lastSync.text = "最后校准 ${storage.nowTimeString()}"
                renderCandidates()
            }
            updateNetStatus()
        }
    }

    // ---- Adapter ----
    inner class CandidateAdapter(
        private val items: List<Candidate>,
        private val onVote: (Candidate, Int) -> Unit,
    ) : RecyclerView.Adapter<CandidateAdapter.VH>() {

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val index: TextView = view.findViewById(R.id.candidate_index)
            val name: TextView = view.findViewById(R.id.candidate_name)
            val pending: TextView = view.findViewById(R.id.candidate_pending)
            val votes: TextView = view.findViewById(R.id.candidate_votes)
            val btnMinus: TextView = view.findViewById(R.id.btn_minus)
            val btnPlus: TextView = view.findViewById(R.id.btn_plus)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_candidate, parent, false)
            return VH(v)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val c = items[position]
            holder.index.text = (position + 1).toString()
            holder.name.text = c.name
            holder.votes.text = c.votes.toString()

            val isPending = pendingSet.contains(c.id)
            holder.pending.visibility = if (isPending) View.VISIBLE else View.GONE

            // 减票按钮灰态
            val minusAlpha = if (c.votes <= 0 || isPending) 0.35f else 1.0f
            holder.btnMinus.alpha = minusAlpha
            // 加票按钮灰态
            val plusAlpha = if (isPending) 0.35f else 1.0f
            holder.btnPlus.alpha = plusAlpha

            holder.btnMinus.setOnClickListener {
                if (c.votes > 0 && !isPending) onVote(c, -1)
            }
            holder.btnPlus.setOnClickListener {
                if (!isPending) onVote(c, 1)
            }
        }
    }
}

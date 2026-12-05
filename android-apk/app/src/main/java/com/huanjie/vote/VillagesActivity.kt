package com.huanjie.vote

import android.app.DatePickerDialog
import android.content.Intent
import android.os.Bundle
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
import com.huanjie.vote.databinding.ActivityVillagesBinding
import com.huanjie.vote.model.CardSnapshot
import com.huanjie.vote.store.Storage
import kotlinx.coroutines.launch
import java.util.Calendar

class VillagesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVillagesBinding
    private lateinit var storage: Storage
    private lateinit var api: ApiClient

    private var electionDate: String = ""
    private var today: String = ""
    private var datePickedByUser: Boolean = false
    private var cards: List<CardSnapshot> = emptyList()
    private var targetCardId: String = ""

    private val STATUS_LABEL = mapOf(
        "draft" to "未开始",
        "active" to "进行中",
        "ended" to "已结束",
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVillagesBinding.inflate(layoutInflater)
        setContentView(binding.root)

        storage = Storage(this)
        api = ApiClient(storage)

        today = storage.todayInShanghai()

        // 恢复上次选择的日期（仅当天有效）
        val remembered = storage.getLastDate()
        electionDate = if (remembered != null && remembered.savedOn == today &&
            remembered.date.matches(Regex("^\\d{4}-\\d{2}-\\d{2}$"))
        ) {
            datePickedByUser = true
            remembered.date
        } else {
            today
        }
        updateDatePill()

        // 日期选择
        binding.datePill.setOnClickListener { showDatePicker() }
        binding.btnBackToday.setOnClickListener {
            electionDate = today
            datePickedByUser = false
            storage.removeLastDate()
            updateDatePill()
            loadCards()
        }

        // 口令弹窗：点击遮罩取消
        binding.passwordMask.setOnClickListener { hidePasswordDialog() }
        binding.btnPasswordCancel.setOnClickListener { hidePasswordDialog() }
        binding.btnPasswordConfirm.setOnClickListener { onConfirmPassword() }

        loadCards()
    }

    override fun onResume() {
        super.onResume()
        // 跨天自动回到今天
        val newToday = storage.todayInShanghai()
        if (newToday != today) {
            today = newToday
            electionDate = today
            datePickedByUser = false
            storage.removeLastDate()
            updateDatePill()
        }
        loadCards()
    }

    private fun updateDatePill() {
        binding.datePill.text = if (electionDate.isBlank()) "选择日期 ▾" else "$electionDate ▾"
        binding.btnBackToday.visibility = if (electionDate != today) View.VISIBLE else View.GONE
    }

    private fun showDatePicker() {
        val cal = Calendar.getInstance()
        val (y, m, d) = electionDate.split("-").map { it.toIntOrNull() ?: 0 }
        if (y > 0) { cal.set(y, m - 1, d) }
        DatePickerDialog(this, { _, year, month, day ->
            val mm = (month + 1).toString().padStart(2, '0')
            val dd = day.toString().padStart(2, '0')
            electionDate = "$year-$mm-$dd"
            datePickedByUser = true
            storage.saveLastDate(electionDate, today)
            updateDatePill()
            loadCards()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun loadCards() {
        binding.loading.visibility = View.VISIBLE
        binding.errorBar.visibility = View.GONE
        binding.empty.visibility = View.GONE

        val date = electionDate.ifBlank { today }
        lifecycleScope.launch {
            try {
                val result = api.listCards(date)
                cards = result.items
                binding.loading.visibility = View.GONE
                binding.empty.visibility = if (cards.isEmpty()) View.VISIBLE else View.GONE
                setupAdapter()
            } catch (e: ApiClient.ApiError) {
                binding.loading.visibility = View.GONE
                binding.errorBar.text = e.message
                binding.errorBar.visibility = View.VISIBLE
            }
        }
    }

    private fun setupAdapter() {
        binding.cardList.layoutManager = LinearLayoutManager(this)
        binding.cardList.adapter = VillageAdapter(cards) { card ->
            onSelectCard(card)
        }
    }

    private fun onSelectCard(card: CardSnapshot) {
        if (card.card.status == "ended") {
            Toast.makeText(this, "该村计票已结束", Toast.LENGTH_SHORT).show()
            return
        }
        if (storage.getVillageToken(card.card.id).isNotBlank()) {
            enterVote(card.card.id)
            return
        }
        targetCardId = card.card.id
        binding.passwordTargetName.text = card.card.villageName
        binding.passwordInput.setText("")
        binding.passwordError.visibility = View.GONE
        binding.passwordMask.visibility = View.VISIBLE
    }

    private fun hidePasswordDialog() {
        binding.passwordMask.visibility = View.GONE
    }

    private fun onConfirmPassword() {
        val pwd = binding.passwordInput.text.toString().trim()
        if (targetCardId.isBlank() || pwd.isBlank()) {
            binding.passwordError.text = "请输入村口令"
            binding.passwordError.visibility = View.VISIBLE
            return
        }
        lifecycleScope.launch {
            try {
                val result = api.verifyCredential(targetCardId, pwd)
                storage.saveVillageToken(result.cardId, result.token, result.expiresAt)
                hidePasswordDialog()
                enterVote(result.cardId)
            } catch (e: ApiClient.ApiError) {
                binding.passwordError.text = e.message
                binding.passwordError.visibility = View.VISIBLE
            }
        }
    }

    private fun enterVote(cardId: String) {
        val intent = Intent(this, VoteActivity::class.java)
        intent.putExtra("cardId", cardId)
        startActivity(intent)
    }

    // ---- Adapter ----
    inner class VillageAdapter(
        private val items: List<CardSnapshot>,
        private val onClick: (CardSnapshot) -> Unit,
    ) : RecyclerView.Adapter<VillageAdapter.VH>() {

        inner class VH(val view: View) : RecyclerView.ViewHolder(view) {
            val name: TextView = view.findViewById(R.id.card_name)
            val status: TextView = view.findViewById(R.id.card_status)
            val meta: TextView = view.findViewById(R.id.card_meta)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_village_card, parent, false)
            return VH(v)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.name.text = item.card.villageName
            val label = STATUS_LABEL[item.card.status] ?: item.card.status
            holder.status.text = label
            holder.meta.text = "${item.candidates.size} 位候选人 · 点击进入计票"

            // 状态标签颜色
            val bgRes = when (item.card.status) {
                "active" -> R.drawable.bg_status_active
                "draft" -> R.drawable.bg_status_draft
                else -> R.drawable.bg_status_ended
            }
            val textColor = when (item.card.status) {
                "active" -> R.color.status_green
                "draft" -> R.color.accent_gold
                else -> R.color.text_muted
            }
            holder.status.setBackgroundResource(bgRes)
            holder.status.setTextColor(getColor(textColor))

            holder.itemView.setOnClickListener { onClick(item) }
        }
    }
}

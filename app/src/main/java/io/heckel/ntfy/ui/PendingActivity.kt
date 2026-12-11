package io.heckel.ntfy.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import io.heckel.ntfy.R
import io.heckel.ntfy.app.Application
import io.heckel.ntfy.db.Repository
import io.heckel.ntfy.msg.ApiService
import io.heckel.ntfy.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fork notice: màn "Đang chờ" — list lịch đã hẹn trên server (sched=1),
 * sửa bằng publish dialog, xoá inline. Không lưu lịch cục bộ.
 */
class PendingActivity : AppCompatActivity(), PublishFragment.PublishListener {
    private val repository: Repository by lazy { (application as Application).repository }
    private val api by lazy { ApiService(this) }

    private lateinit var progress: ProgressBar
    private lateinit var emptyText: TextView
    private lateinit var list: RecyclerView
    private lateinit var errorRow: View
    private lateinit var errorText: TextView
    private lateinit var adapter: PendingAdapter

    private var baseUrl: String = ""
    private var topic: String = ""
    private var displayName: String = ""
    private var items: List<ApiService.ScheduledMessage> = emptyList()
    private var confirmingSeq: String? = null
    private var deletingSeq: String? = null
    private var hasLoadedOnce = false
    // F6: generation của request list mới nhất; response cũ bị bỏ qua.
    private var loadGeneration = 0
    private val handler = Handler(Looper.getMainLooper())
    private val soonRunnable = Runnable {
        // F4: tới mốc 60 giây của dòng gần nhất — bind lại để hiện "Sắp bắn" + khoá nút.
        adapter.notifyDataSetChanged()
        scheduleSoonTimer()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pending)

        baseUrl = intent.getStringExtra(EXTRA_BASE_URL) ?: ""
        topic = intent.getStringExtra(EXTRA_TOPIC) ?: ""
        displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: topic

        val toolbar = findViewById<MaterialToolbar>(R.id.pending_toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }

        progress = findViewById(R.id.pending_progress)
        emptyText = findViewById(R.id.pending_empty)
        list = findViewById(R.id.pending_list)
        errorRow = findViewById(R.id.pending_error_row)
        errorText = findViewById(R.id.pending_error_text)
        adapter = PendingAdapter()
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        findViewById<MaterialButton>(R.id.pending_retry_button).setOnClickListener { load() }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onPause() {
        handler.removeCallbacks(soonRunnable)
        super.onPause()
    }

    private fun scheduleSoonTimer() {
        handler.removeCallbacks(soonRunnable)
        val now = System.currentTimeMillis()
        val nextSoonAt = items.map { it.timeSec * 1000 - 60_000 }
            .filter { it > now }.minOrNull() ?: return
        handler.postDelayed(soonRunnable, nextSoonAt - now)
    }

    override fun onPublished() {
        load()
    }

    private fun load() {
        val gen = ++loadGeneration
        progress.visibility = View.VISIBLE
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val user = repository.getUser(baseUrl)
                val fresh = api.listScheduled(baseUrl, topic, user)
                withContext(Dispatchers.Main) {
                    if (gen != loadGeneration) return@withContext
                    items = fresh
                    hasLoadedOnce = true
                    if (confirmingSeq != null && fresh.none { it.sequenceId == confirmingSeq }) {
                        confirmingSeq = null
                    }
                    progress.visibility = View.GONE
                    errorRow.visibility = View.GONE
                    emptyText.visibility = if (fresh.isEmpty()) View.VISIBLE else View.GONE
                    adapter.notifyDataSetChanged()
                    scheduleSoonTimer()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to list scheduled messages", e)
                withContext(Dispatchers.Main) {
                    if (gen != loadGeneration) return@withContext
                    progress.visibility = View.GONE
                    // Giữ list cũ khi tải lại lỗi; chỉ hiện dòng lỗi + Thử lại.
                    errorText.text = getString(R.string.scheduled_load_error)
                    errorRow.visibility = View.VISIBLE
                    // Chỉ hiện "chưa có lịch" sau lần tải THÀNH CÔNG đầu tiên — lỗi lần đầu không đồng nghĩa rỗng.
                    emptyText.visibility = if (hasLoadedOnce && items.isEmpty()) View.VISIBLE else View.GONE
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun reloadThenEdit(item: ApiService.ScheduledMessage) {
        val gen = ++loadGeneration
        lifecycleScope.launch(Dispatchers.IO) {
            val fresh = try {
                val user = repository.getUser(baseUrl)
                api.listScheduled(baseUrl, topic, user)
            } catch (e: Exception) {
                null
            }
            withContext(Dispatchers.Main) {
                if (gen != loadGeneration) return@withContext
                if (fresh == null) {
                    errorText.text = getString(R.string.scheduled_load_error)
                    errorRow.visibility = View.VISIBLE
                    return@withContext
                }
                items = fresh
                adapter.notifyDataSetChanged()
                val current = fresh.firstOrNull { it.sequenceId == item.sequenceId }
                if (current == null) {
                    Toast.makeText(this@PendingActivity, R.string.scheduled_gone, Toast.LENGTH_LONG).show()
                    return@withContext
                }
                if (current.timeSec * 1000 - System.currentTimeMillis() < 60_000) {
                    Toast.makeText(this@PendingActivity, R.string.scheduled_soon, Toast.LENGTH_LONG).show()
                    return@withContext
                }
                val fragment = PublishFragment.newInstanceEdit(baseUrl, topic, displayName, current)
                fragment.show(supportFragmentManager, PublishFragment.TAG)
            }
        }
    }

    private fun doDelete(item: ApiService.ScheduledMessage) {
        if (deletingSeq != null) return
        if (item.timeSec * 1000 - System.currentTimeMillis() < 60_000) {
            confirmingSeq = null
            adapter.notifyDataSetChanged()
            Toast.makeText(this, R.string.scheduled_soon, Toast.LENGTH_LONG).show()
            return
        }
        loadGeneration++ // F6: load cũ đang bay không được đè dữ liệu sau xoá
        deletingSeq = item.sequenceId
        adapter.notifyDataSetChanged()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val user = repository.getUser(baseUrl)
                api.deleteScheduled(baseUrl, topic, item.sequenceId, user)
                withContext(Dispatchers.Main) {
                    deletingSeq = null
                    confirmingSeq = null
                    // Bỏ dòng ngay sau xoá thành công: nếu tải lại lỗi, dòng đã xoá không xuất hiện lại như chưa xoá.
                    items = items.filterNot { it.sequenceId == item.sequenceId }
                    adapter.notifyDataSetChanged()
                    scheduleSoonTimer()
                    load()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to delete scheduled message", e)
                withContext(Dispatchers.Main) {
                    deletingSeq = null
                    confirmingSeq = null
                    errorText.text = errorMessageFor(e)
                    errorRow.visibility = View.VISIBLE
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun errorMessageFor(e: Exception): String {
        return when (e) {
            is ApiService.UnauthorizedException -> {
                if (e.user != null) {
                    getString(R.string.detail_test_message_error_unauthorized_user, e.user.username)
                } else {
                    getString(R.string.detail_test_message_error_unauthorized_anon)
                }
            }
            is ApiService.ApiException -> {
                when (e.code) {
                    40005 -> getString(R.string.scheduled_error_too_early)
                    40006 -> getString(R.string.scheduled_error_too_far)
                    else -> getString(R.string.publish_dialog_error_server, e.error, e.code)
                }
            }
            else -> getString(R.string.publish_dialog_error_sending, e.message)
        }
    }

    private inner class PendingAdapter : RecyclerView.Adapter<PendingAdapter.Holder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.fragment_pending_item, parent, false)
            return Holder(view)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            val soon = (item.timeSec * 1000) - System.currentTimeMillis() < 60_000
            holder.time.text = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(item.timeSec * 1000))
            holder.message.text = item.message
            if (item.title.isNotEmpty()) {
                holder.title.visibility = View.VISIBLE
                holder.title.text = item.title
            } else {
                holder.title.visibility = View.GONE
            }
            holder.soon.visibility = if (soon) View.VISIBLE else View.GONE
            holder.deleteButton.visibility = if (soon) View.GONE else View.VISIBLE
            holder.deleteButton.isEnabled = !soon && deletingSeq != item.sequenceId
            val confirming = confirmingSeq == item.sequenceId
            holder.confirmRow.visibility = if (confirming) View.VISIBLE else View.GONE
            holder.deleteYes.isEnabled = deletingSeq != item.sequenceId
            holder.deleteNo.isEnabled = deletingSeq != item.sequenceId
            holder.deleteYes.text = if (deletingSeq == item.sequenceId) {
                getString(R.string.scheduled_deleting)
            } else {
                getString(R.string.scheduled_delete)
            }
            holder.itemView.setOnClickListener {
                when {
                    soon -> Toast.makeText(this@PendingActivity, R.string.scheduled_soon, Toast.LENGTH_LONG).show()
                    deletingSeq == null -> reloadThenEdit(item)
                }
            }
            holder.deleteButton.setOnClickListener {
                confirmingSeq = item.sequenceId
                notifyDataSetChanged()
            }
            holder.deleteYes.setOnClickListener { doDelete(item) }
            holder.deleteNo.setOnClickListener {
                confirmingSeq = null
                notifyDataSetChanged()
            }
        }

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val time: TextView = view.findViewById(R.id.pending_item_time)
            val message: TextView = view.findViewById(R.id.pending_item_message)
            val title: TextView = view.findViewById(R.id.pending_item_title)
            val soon: TextView = view.findViewById(R.id.pending_item_soon)
            val deleteButton: MaterialButton = view.findViewById(R.id.pending_item_delete)
            val confirmRow: View = view.findViewById(R.id.pending_item_confirm_row)
            val deleteYes: MaterialButton = view.findViewById(R.id.pending_item_delete_yes)
            val deleteNo: MaterialButton = view.findViewById(R.id.pending_item_delete_no)
        }
    }

    companion object {
        const val TAG = "NtfyPendingActivity"
        const val EXTRA_SUBSCRIPTION_ID = "subscriptionId"
        const val EXTRA_BASE_URL = "baseUrl"
        const val EXTRA_TOPIC = "topic"
        const val EXTRA_DISPLAY_NAME = "displayName"
    }
}

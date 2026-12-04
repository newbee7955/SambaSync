package com.sambasync.tool.ui.tasks

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.Adapter.StateRestorationPolicy
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sambasync.tool.R
import com.sambasync.tool.databinding.FragmentTaskManagementBinding
import com.sambasync.tool.databinding.TaskHomeHeaderBinding
import com.sambasync.tool.ui.MainActivity
import com.sambasync.tool.ui.monitor.SyncDetailActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@AndroidEntryPoint
class TaskManagementFragment : Fragment(R.layout.fragment_task_management) {
    private val model: TaskViewModel by viewModels()
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentTaskManagementBinding.bind(view)
        val adapter = TaskAdapter(::primary, ::menu)
        val header = TaskHomeHeaderAdapter(
            create = { startActivity(TaskEditActivity.createIntent(requireContext())) },
            connections = { (requireActivity() as MainActivity).openPage("connections") },
            filter = model::filterPending
        )
        b.recyclerView.layoutManager = LinearLayoutManager(requireContext())
        b.recyclerView.adapter = ConcatAdapter(header, adapter)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.home.combine(model.pendingOnly) { home, pending -> home to pending }.collect { (home, pending) ->
                    val cards = home.cards
                    val pendingCards = cards.filter { it.needsAttention }
                    if (cards.isEmpty() && pending) model.filterPending(false)
                    header.render(TaskHomeSummary(cards.size, pendingCards.size, home.connectionCount, pending))
                    adapter.submitList(if (pending) pendingCards else cards) {
                        header.stateRestorationPolicy = StateRestorationPolicy.ALLOW
                    }
                }
            }
        }
    }

    override fun onResume() { super.onResume(); model.checkGrants() }

    private fun edit(id: String, step: Int) {
        startActivity(TaskEditActivity.editIntent(requireContext(), id, step))
    }

    private fun primary(item: TaskCard) {
        when (item.action) {
            "启用任务" -> changeEnabled(item, true)
            "查看执行设置" -> (requireActivity() as MainActivity).openPage("settings")
            "处理连接" -> (requireActivity() as MainActivity).openPage("connections")
            "重新选目录" -> edit(item.task.taskId, 1)
            "重试调度登记" -> viewLifecycleOwner.lifecycleScope.launch {
                try { model.retrySchedule(item.task) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { Toast.makeText(requireContext(), "调度登记失败。${e.localizedMessage.orEmpty()}", Toast.LENGTH_LONG).show() }
            }
            "预览变更" -> edit(item.task.taskId, 2)
            else -> item.log?.let { startActivity(SyncDetailActivity.intent(requireContext(), it.logId)) }
        }
    }

    private fun changeEnabled(item: TaskCard, enabled: Boolean) {
        viewLifecycleOwner.lifecycleScope.launch {
            try { model.setEnabled(item.task, enabled) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Toast.makeText(requireContext(), "任务更新未完成。${e.localizedMessage.orEmpty()}", Toast.LENGTH_LONG).show() }
        }
    }

    private fun menu(item: TaskCard, anchor: View) {
        PopupMenu(requireContext(), anchor).apply {
            menu.add(0, 1, 0, R.string.edit_sync)
            menu.add(0, 2, 1, R.string.expand_schedule)
            if (item.log != null) menu.add(0, 3, 2, R.string.run_details)
            if (item.task.isEnabled) menu.add(0, 5, 3, "停用任务")
            menu.add(0, 4, 3, R.string.danger_remove)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> edit(item.task.taskId, 0)
                    2 -> MaterialAlertDialogBuilder(requireContext()).setTitle(item.task.taskName)
                        .setMessage(model.scheduleText(item.task)).setPositiveButton("关闭", null).show()
                    3 -> item.log?.let { log -> startActivity(SyncDetailActivity.intent(requireContext(), log.logId)) }
                    5 -> MaterialAlertDialogBuilder(requireContext()).setTitle("停用此任务？")
                        .setMessage("将停止调度并取消尚未提交的操作，已有文件和运行记录保留。")
                        .setNegativeButton("继续使用", null).setPositiveButton("停用任务") { _, _ -> changeEnabled(item, false) }.show()
                    4 -> MaterialAlertDialogBuilder(requireContext()).setTitle("移除“${item.task.taskName}”？")
                        .setMessage("将停用后续调度并取消尚未提交的操作。手机和 NAS 文件均会保留，过去的运行仍可在活动中查看。")
                        .setNegativeButton("保留任务", null).setPositiveButton("移除任务") { _, _ ->
                            viewLifecycleOwner.lifecycleScope.launch {
                                try { model.remove(item.task) }
                                catch (e: CancellationException) { throw e }
                                catch (e: Exception) { Toast.makeText(requireContext(), "移除失败。${e.localizedMessage}", Toast.LENGTH_LONG).show() }
                            }
                        }.show()
                }
                true
            }
        }.show()
    }
}

private data class TaskHomeSummary(
    val total: Int,
    val pending: Int,
    val connections: Int,
    val pendingOnly: Boolean
)

private class TaskHomeHeaderAdapter(
    private val create: () -> Unit,
    private val connections: () -> Unit,
    private val filter: (Boolean) -> Unit
) : RecyclerView.Adapter<TaskHomeHeaderAdapter.Holder>() {
    class Holder(val binding: TaskHomeHeaderBinding) : RecyclerView.ViewHolder(binding.root)

    private var summary: TaskHomeSummary? = null

    init {
        stateRestorationPolicy = StateRestorationPolicy.PREVENT
    }

    fun render(value: TaskHomeSummary) {
        if (summary == value) return
        summary = value
        notifyItemChanged(0, value)
    }

    override fun getItemCount() = 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = TaskHomeHeaderBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        ViewCompat.setAccessibilityHeading(binding.homeHeading, true)
        binding.emptyCreate.setOnClickListener { create() }
        binding.fabAddTask.setOnClickListener { create() }
        binding.connectionCard.setOnClickListener { connections() }
        binding.allTasks.setOnClickListener { filter(false) }
        binding.pendingTasks.setOnClickListener { filter(true) }
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.binding.show(summary)
    }

    private fun TaskHomeHeaderBinding.show(state: TaskHomeSummary?) {
        homeLoading.isVisible = state == null
        val empty = state?.total == 0
        val hasTasks = state != null && state.total > 0
        emptyPanel.isVisible = empty
        connectionCard.isVisible = empty
        fabAddTask.isVisible = hasTasks
        filters.isVisible = hasTasks
        noPending.isVisible = hasTasks && state?.pendingOnly == true && state.pending == 0
        if (state == null) return
        val context = root.context
        allTasks.text = context.getString(R.string.task_home_all, state.total)
        pendingTasks.text = context.getString(R.string.task_home_attention, state.pending)
        filters.check(if (state.pendingOnly) pendingTasks.id else allTasks.id)
        if (!empty) return
        val count = if (state.connections == 0) context.getString(R.string.task_home_no_connection)
        else context.getString(R.string.task_home_saved_connections, state.connections)
        connectionCount.text = count
        connectionCard.contentDescription = context.getString(
            R.string.task_home_connection_action, context.getString(R.string.task_home_nas_connections), count
        )
    }
}

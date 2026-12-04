package com.sambasync.tool.ui.monitor

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
import com.sambasync.tool.R
import com.sambasync.tool.databinding.FragmentSyncMonitorBinding
import com.sambasync.tool.databinding.HistoryListHeaderBinding
import com.sambasync.tool.databinding.HistoryPagerBinding
import com.sambasync.tool.ui.tasks.TaskEditActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SyncMonitorFragment : Fragment(R.layout.fragment_sync_monitor) {
    private val model: SyncMonitorViewModel by viewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val binding = FragmentSyncMonitorBinding.bind(view)
        val history = TaskHistoryAdapter { startActivity(SyncDetailActivity.intent(requireContext(), it)) }
        history.stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
        val heading = HistoryHeadingAdapter(model::filter) {
            startActivity(TaskEditActivity.createIntent(requireContext()))
        }
        binding.runs.layoutManager = LinearLayoutManager(requireContext())
        val pager = HistoryPagerBinding.inflate(layoutInflater, binding.runs, false)
        pager.root.isVisible = false
        binding.runs.adapter = ConcatAdapter(heading, history, HistorySection(pager.root))
        var pageToShow: Int? = null
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.history.collect { (window, rows) ->
                    heading.show(HistoryHeading(window.counts.total, window.counts.attention, window.attention))
                    pager.show(window.index, window.size) { index -> pageToShow = index; model.page(index) }
                    history.submitList(rows) {
                        if (pageToShow == window.index) {
                            pageToShow = null
                            (binding.runs.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(0, 0)
                        }
                    }
                }
            }
        }
    }
}

private data class HistoryHeading(val total: Int, val attention: Int, val filtered: Boolean)

private class HistoryHeadingAdapter(
    private val filter: (Boolean) -> Unit,
    private val createTask: () -> Unit
) : RecyclerView.Adapter<HistoryHeadingAdapter.Holder>() {
    private var state: HistoryHeading? = null

    class Holder(val binding: HistoryListHeaderBinding) : RecyclerView.ViewHolder(binding.root)

    fun show(newState: HistoryHeading) {
        if (state == newState) return
        state = newState
        notifyItemChanged(0, newState)
    }

    override fun getItemCount() = 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = HistoryListHeaderBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        ViewCompat.setAccessibilityHeading(binding.heading, true)
        binding.all.setOnClickListener { filter(false) }
        binding.attention.setOnClickListener { filter(true) }
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val current = state ?: return
        with(holder.binding) {
            filters.isVisible = current.total > 0
            all.text = root.context.getString(R.string.history_all_runs, current.total)
            attention.text = root.context.getString(R.string.history_attention_runs, current.attention)
            filters.check(if (current.filtered) attention.id else all.id)
            val noRuns = current.total == 0
            emptyPanel.isVisible = noRuns || current.filtered && current.attention == 0
            empty.setText(if (noRuns) R.string.history_no_runs else R.string.history_no_attention)
            emptyHint.setText(if (noRuns) R.string.activity_empty else R.string.history_attention_hint)
            emptyAction.setText(if (noRuns) R.string.new_sync else R.string.history_show_all)
            emptyAction.setOnClickListener { if (noRuns) createTask() else filter(false) }
        }
    }
}

package com.sambasync.tool.ui.monitor

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.databinding.ItemRunningTaskBinding

/**
 * 正在运行的任务适配器
 */
class RunningTasksAdapter(
    private val onCancelClick: (String) -> Unit,
    private val onPauseClick: (String) -> Unit = {}
) : ListAdapter<TaskProgress, RunningTasksAdapter.ViewHolder>(DiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemRunningTaskBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding, onCancelClick, onPauseClick)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ViewHolder(
        private val binding: ItemRunningTaskBinding,
        private val onCancelClick: (String) -> Unit,
        private val onPauseClick: (String) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(taskProgress: TaskProgress) {
            binding.apply {
                tvTaskName.text = taskProgress.task.taskName
                tvMessage.text = taskProgress.message
                progressBar.progress = taskProgress.progress
                tvProgress.text = "${taskProgress.progress}%"

                btnCancel.setOnClickListener {
                    onCancelClick(taskProgress.task.taskId)
                }

                btnPause.setOnClickListener {
                    onPauseClick(taskProgress.task.taskId)
                }
            }
        }
    }

    private class DiffCallback : DiffUtil.ItemCallback<TaskProgress>() {
        override fun areItemsTheSame(oldItem: TaskProgress, newItem: TaskProgress): Boolean {
            return oldItem.task.taskId == newItem.task.taskId
        }

        override fun areContentsTheSame(oldItem: TaskProgress, newItem: TaskProgress): Boolean {
            return oldItem == newItem
        }
    }
}

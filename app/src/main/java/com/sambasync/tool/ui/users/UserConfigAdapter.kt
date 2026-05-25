package com.sambasync.tool.ui.users

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.databinding.ItemUserConfigBinding
import java.text.SimpleDateFormat
import java.util.*

/**
 * 用户配置列表Adapter
 */
class UserConfigAdapter(
    private val onTestClick: (SambaUser) -> Unit,
    private val onEditClick: (SambaUser) -> Unit,
    private val onDeleteClick: (SambaUser) -> Unit,
    private val onEnabledChanged: (SambaUser, Boolean) -> Unit
) : ListAdapter<SambaUser, UserConfigAdapter.UserViewHolder>(UserDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): UserViewHolder {
        val binding = ItemUserConfigBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return UserViewHolder(binding)
    }

    override fun onBindViewHolder(holder: UserViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class UserViewHolder(
        private val binding: ItemUserConfigBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(user: SambaUser) {
            binding.apply {
                tvUserAlias.text = user.userAlias
                tvServerInfo.text = "${user.serverAddress}:${user.serverPort}"
                tvAccountInfo.text = if (user.isAnonymous) {
                    "匿名访问"
                } else {
                    "账号: ${user.loginAccount}"
                }

                // 测试结果
                tvTestResult.text = user.lastTestResult ?: "未测试"
                tvTestTime.text = user.lastTestTime?.let { time ->
                    val format = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                    format.format(Date(time))
                } ?: ""

                // 启用开关
                switchEnabled.isChecked = user.isEnabled
                switchEnabled.setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked != user.isEnabled) {
                        onEnabledChanged(user, isChecked)
                    }
                }

                // 按钮事件
                btnTest.setOnClickListener { onTestClick(user) }
                btnEdit.setOnClickListener { onEditClick(user) }
                btnDelete.setOnClickListener { onDeleteClick(user) }
            }
        }
    }

    class UserDiffCallback : DiffUtil.ItemCallback<SambaUser>() {
        override fun areItemsTheSame(oldItem: SambaUser, newItem: SambaUser): Boolean {
            return oldItem.userId == newItem.userId
        }

        override fun areContentsTheSame(oldItem: SambaUser, newItem: SambaUser): Boolean {
            return oldItem == newItem
        }
    }
}

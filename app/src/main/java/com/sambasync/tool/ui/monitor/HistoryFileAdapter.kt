package com.sambasync.tool.ui.monitor

import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.inSpans
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.R
import com.sambasync.tool.data.local.dao.RunFileListRow
import com.sambasync.tool.data.model.*
import com.sambasync.tool.databinding.HistoryPagerBinding
import com.sambasync.tool.ui.common.planChoiceLabel
import com.sambasync.tool.ui.common.planGroup

internal data class HistoryFileRow(
    val path: String, val status: FileStatus, val action: String, val error: String?,
    val historic: SyncFileDetail? = null
)

internal data class FileStatus(val label: String, val appearance: SyncLogStatus)

internal fun RunFileListRow.historyRow(run: SyncLogStatus, direction: SyncDirection): HistoryFileRow {
    val stopped = !run.active && run != SyncLogStatus.WAITING
    val status = when (state) {
        "REVIEW" -> if (stopped) FileStatus("未确认", SyncLogStatus.CANCELLED) else FileStatus("待选择", SyncLogStatus.WAITING)
        "PENDING" -> if (stopped) FileStatus("未执行", SyncLogStatus.CANCELLED) else FileStatus("待执行", SyncLogStatus.STARTED)
        "APPLYING" -> if (stopped) FileStatus("提交结果待核对", SyncLogStatus.WAITING) else FileStatus("提交中", SyncLogStatus.RUNNING)
        "RETRY" -> if (stopped) FileStatus("未完成", SyncLogStatus.CANCELLED) else FileStatus("等待重试", SyncLogStatus.WAITING)
        "DONE" -> FileStatus("已完成", SyncLogStatus.SUCCESS)
        "FAILED" -> FileStatus("失败", SyncLogStatus.FAILED)
        "SKIPPED" -> FileStatus("已跳过", SyncLogStatus.CANCELLED)
        else -> FileStatus("待核对", SyncLogStatus.WAITING)
    }
    val label = if (action == "CONFLICT") planGroup(originalAction, localSize, remoteSize)
        else planChoiceLabel(action, originalAction, targetPath, localSize, remoteSize, direction)
    return HistoryFileRow(relativePath, status, label, error)
}

internal fun SyncFileDetail.historyRow(): HistoryFileRow {
    val status = when (result) {
        SyncFileResult.SUCCESS -> FileStatus("成功", SyncLogStatus.SUCCESS)
        SyncFileResult.FAILED -> FileStatus("失败", SyncLogStatus.FAILED)
        SyncFileResult.SKIPPED -> FileStatus("跳过", SyncLogStatus.CANCELLED)
        SyncFileResult.CONFLICT -> FileStatus("冲突", SyncLogStatus.WAITING)
        SyncFileResult.IN_PROGRESS -> FileStatus("旧运行中断，待核实", SyncLogStatus.WAITING)
    }
    val action = when (operationType) {
        SyncOperationType.UPLOAD -> "上传到 NAS"
        SyncOperationType.DOWNLOAD -> "下载到手机"
        SyncOperationType.DELETE_LOCAL -> "删除手机文件"
        SyncOperationType.DELETE_REMOTE -> "删除 NAS 文件"
        SyncOperationType.SKIP -> "跳过此项"
        SyncOperationType.UPDATE_LOCAL -> "更新手机文件"
        SyncOperationType.UPDATE_REMOTE -> "更新 NAS 文件"
        SyncOperationType.CONFLICT -> "版本冲突"
    }
    return HistoryFileRow(relativePath, status, action, errorMessage, this)
}

internal class HistoryFileAdapter(private val open: (HistoryFileRow) -> Unit) :
    ListAdapter<HistoryFileRow, HistoryFileAdapter.Holder>(object : DiffUtil.ItemCallback<HistoryFileRow>() {
        override fun areItemsTheSame(oldItem: HistoryFileRow, newItem: HistoryFileRow): Boolean =
            if (oldItem.historic != null || newItem.historic != null) oldItem.historic?.detailId == newItem.historic?.detailId
            else oldItem.path == newItem.path
        override fun areContentsTheSame(oldItem: HistoryFileRow, newItem: HistoryFileRow) = oldItem == newItem
    }) {
    class Holder(val cell: TextView) : RecyclerView.ViewHolder(cell)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.history_file_row, parent, false) as TextView).also { holder ->
            holder.cell.setOnClickListener {
                val i = holder.bindingAdapterPosition
                if (i != RecyclerView.NO_POSITION) open(getItem(i))
            }
        }

    override fun onBindViewHolder(holder: Holder, position: Int) = with(holder.cell) {
        val row = getItem(position)
        val tone = ContextCompat.getColor(context, row.status.appearance.color())
        val muted = ContextCompat.getColor(context, R.color.ui_text_muted)
        text = buildSpannedString {
            bold { append(row.path) }
            append('\n')
            inSpans(RelativeSizeSpan(0.87f)) {
                inSpans(ForegroundColorSpan(tone)) { append(row.status.label) }
                inSpans(ForegroundColorSpan(muted)) { append(" · "); append(row.action) }
                if (!row.error.isNullOrBlank()) inSpans(ForegroundColorSpan(tone)) { append('\n'); append(row.error) }
            }
        }
        val icon = AppCompatResources.getDrawable(context, row.status.appearance.icon())?.mutate()?.apply { setTint(tone) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, AppCompatResources.getDrawable(context, R.drawable.history_chevron), null)
    }
}

/** Only one instance is attached, and updates do not replace the header or its focused controls. */
internal class HistorySection(private val view: View) : RecyclerView.Adapter<HistorySection.Holder>() {
    class Holder(view: View) : RecyclerView.ViewHolder(view)
    override fun getItemCount() = 1
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(view)
    override fun onBindViewHolder(holder: Holder, position: Int) = Unit
}

internal const val HISTORY_PAGE_SIZE = 40

internal fun HistoryPagerBinding.show(index: Int, count: Int, change: (Int) -> Unit) {
    val start = index * HISTORY_PAGE_SIZE
    root.isVisible = count > HISTORY_PAGE_SIZE
    page.isVisible = root.isVisible
    if (root.isVisible) {
        val text = root.context.getString(R.string.history_page_range, start + 1, minOf(start + HISTORY_PAGE_SIZE, count), count)
        if (page.text.toString() != text) page.text = text
    }
    prev.isVisible = index > 0
    next.isVisible = start + HISTORY_PAGE_SIZE < count
    prev.setOnClickListener { change(index - 1) }
    next.setOnClickListener { change(index + 1) }
}

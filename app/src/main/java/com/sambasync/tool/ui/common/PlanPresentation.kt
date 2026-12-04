package com.sambasync.tool.ui.common

import android.content.Context
import android.text.format.Formatter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.gson.Gson
import com.sambasync.tool.core.sync.PlannedFile
import com.sambasync.tool.data.model.RunFile
import com.sambasync.tool.data.model.SyncDirection
import java.text.DateFormat
import java.util.Date

fun formatWhen(value: Long?): String = value?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) } ?: "暂无记录"

fun SyncDirection.label(): String = when (this) {
    SyncDirection.LOCAL_TO_REMOTE -> "手机 → NAS"
    SyncDirection.REMOTE_TO_LOCAL -> "NAS → 手机"
    SyncDirection.BIDIRECTIONAL -> "手机 ↔ NAS"
}

internal data class PlanLine(
    val path: String, val original: String, val action: String, val alternate: String?,
    val localSize: Long?, val remoteSize: Long?, val localTime: Long?, val remoteTime: Long?,
    val localHash: String?, val remoteHash: String?, val state: String = "", val error: String? = null,
    val allowed: List<String>? = null, val reason: String? = null, val verification: String? = null,
    val localRoot: String? = null, val remoteRoot: String? = null
) {
    val group: String get() = planGroup(original, localSize, remoteSize)

    fun choiceLabel(value: String, direction: SyncDirection): String =
        planChoiceLabel(value, original, alternate, localSize, remoteSize, direction)

    fun choices(direction: SyncDirection): List<String> = when (original) {
        "DELETE_LOCAL", "DELETE_REMOTE" -> listOf("SKIP", original)
        "CONFLICT" -> buildList {
            add("SKIP")
            if (localHash != null && direction != SyncDirection.REMOTE_TO_LOCAL) add("UPLOAD")
            if (remoteHash != null && direction != SyncDirection.LOCAL_TO_REMOTE) add("DOWNLOAD")
            val copyHash = if (direction == SyncDirection.REMOTE_TO_LOCAL) remoteHash else localHash
            if (localSize != null && remoteSize != null && copyHash != null && !alternate.isNullOrBlank() && alternate != path) add("KEEP_BOTH")
        }
        else -> if (state == "REVIEW") buildList {
            add("SKIP")
            if (original == "UPLOAD" && localHash != null && direction != SyncDirection.REMOTE_TO_LOCAL) add("UPLOAD")
            if (original == "DOWNLOAD" && remoteHash != null && direction != SyncDirection.LOCAL_TO_REMOTE) add("DOWNLOAD")
            if (original == "KEEP_BOTH" && !alternate.isNullOrBlank() && alternate != path) add("KEEP_BOTH")
        } else emptyList()
    }.filter { allowed == null || it in allowed }

    fun summary(context: Context, phone: String, nas: String): String {
        fun side(size: Long?, stamp: Long?, hash: String?): String {
            if (size == null) return "预览时未发现文件"
            return "${Formatter.formatFileSize(context, size)}（$size 字节） · ${formatWhen(stamp)}\n摘要 ${hash ?: "未核验"}"
        }
        return buildString {
            append("手机  ${phone.trimEnd('/')}/$path\n${side(localSize, localTime, localHash)}")
            append("\n\nNAS  ${nas.trimEnd('/')}/$path\n${side(remoteSize, remoteTime, remoteHash)}")
            verification?.takeIf { it.isNotBlank() }?.let { append("\n\n核验  $it") }
            reason?.takeIf { it.isNotBlank() }?.let { append("\n$it") }
            if (!error.isNullOrBlank()) append("\n\n$error")
        }
    }
}

internal fun planGroup(original: String, localSize: Long?, remoteSize: Long?): String = when (original) {
    "CONFLICT" -> "冲突"
    "DELETE_LOCAL" -> "删除手机文件"
    "DELETE_REMOTE" -> "删除 NAS 文件"
    "UPLOAD" -> if (remoteSize != null) "覆盖 NAS 版本" else "上传到 NAS"
    "DOWNLOAD" -> if (localSize != null) "覆盖手机版本" else "下载到手机"
    "KEEP_BOTH" -> "保留两份"
    else -> "跳过"
}

internal fun planChoiceLabel(action: String, original: String, alternate: String?, localSize: Long?,
                            remoteSize: Long?, direction: SyncDirection): String = when (action) {
    "UPLOAD" -> if (remoteSize == null) "将手机版本复制到 NAS" else "用手机版本覆盖 NAS"
    "DOWNLOAD" -> if (localSize == null) "将 NAS 版本复制到手机" else "用 NAS 版本覆盖手机"
    "DELETE_LOCAL" -> "删除手机上的此文件"
    "DELETE_REMOTE" -> "删除 NAS 上的此文件"
    "KEEP_BOTH" -> "保留两份，在${if (direction == SyncDirection.REMOTE_TO_LOCAL) "手机" else "NAS"}另存为 $alternate"
    "CONFLICT" -> "等待选择"
    else -> if (original.startsWith("DELETE_")) "保留此文件" else "跳过此项"
}

internal fun PlannedFile.line(choice: String? = null) = PlanLine(relativePath, action, choice ?: action, targetPath,
    localSize, remoteSize, localModifiedAt, remoteModifiedAt, localHash, remoteHash,
    allowed = allowedActions, reason = reason, verification = verification, localRoot = localDisplayRoot, remoteRoot = remoteDisplayRoot)
private val planJson = Gson()
internal fun RunFile.line(): PlanLine {
    val details = runCatching { planJson.fromJson(payload, PlannedFile::class.java) }.getOrNull()
    return PlanLine(relativePath, originalAction, action, targetPath, localSize, remoteSize,
        localModifiedAt, remoteModifiedAt, localHash, remoteHash, state, error, details?.allowedActions,
        details?.reason, details?.verification, details?.localDisplayRoot, details?.remoteDisplayRoot)
}

internal fun showPlanItem(context: Context, item: PlanLine, phone: String, nas: String, direction: SyncDirection,
                          editable: Boolean, onDecision: (String) -> Unit) {
    val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = (20 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad / 2, pad, 0)
        addView(TextView(context).apply { text = item.summary(context, phone, nas); setTextIsSelectable(true) })
    }
    val dialog = MaterialAlertDialogBuilder(context).setTitle(item.path)
        .setView(ScrollView(context).apply { addView(body) })
        .setNegativeButton("关闭", null).create()
    if (editable) {
        for (choice in item.choices(direction)) {
            body.addView(MaterialButton(context).apply {
                text = item.choiceLabel(choice, direction)
                isAllCaps = false
                minHeight = (48 * resources.displayMetrics.density).toInt()
                setOnClickListener { dialog.dismiss(); onDecision(choice) }
            })
        }
    }
    dialog.show()
}

package com.sambasync.tool.ui.tasks

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.TypefaceSpan
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.text.buildSpannedString
import androidx.core.text.inSpans
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sambasync.tool.R
import com.sambasync.tool.core.sync.PlannedFile
import com.sambasync.tool.core.samba.SmbEndpoint
import com.sambasync.tool.data.model.*
import com.sambasync.tool.databinding.ActivityTaskEditBinding
import com.sambasync.tool.ui.common.*
import com.sambasync.tool.ui.monitor.SyncDetailActivity
import com.sambasync.tool.ui.users.ConnectionEditorDialog
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class TaskEditActivity : AppCompatActivity() {
    private lateinit var b: ActivityTaskEditBinding
    private val model: TaskEditViewModel by viewModels()
    private var rendering = false
    private var previousStep = -1
    private var lastPlan: List<PlannedFile>? = null
    private var lastChoices: Map<String, String>? = null
    private val task get() = model.screen.value.task
    private val user get() = model.users.value.firstOrNull { it.userId == task?.associatedUserId }

    private val pickLocal = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val uri = data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            lifecycleScope.launch {
                val draft = model.screen.map { it.task }.filterNotNull().first()
                try {
                    val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    require(flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 && DocumentsContract.isTreeUri(uri)) { "未获得目录读取授权" }
                    if (draft.syncDirection != SyncDirection.LOCAL_TO_REMOTE) require(flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0) { "下载需要可写的目录" }
                    val display = withContext(Dispatchers.IO) {
                        contentResolver.takePersistableUriPermission(uri, flags)
                        val doc = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                        contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        } ?: error("目录未能读取，请重新选择。")
                    }
                    task?.let { model.edit(it.copy(localTreeUri = uri.toString(), localFolderPath = display, localGrantFlags = flags)) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { model.report("目录授权失败。${e.localizedMessage.orEmpty()}") }
            }
        }
    }
    private val pickRemote = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val path = result.data?.getStringExtra("selected_path")
        if (result.resultCode == Activity.RESULT_OK && !path.isNullOrBlank()) lifecycleScope.launch {
            val draft = model.screen.map { it.task }.filterNotNull().first()
            if (result.data?.getStringExtra("user_id") == draft.associatedUserId) model.edit(draft.copy(remoteFolderPath = path))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityTaskEditBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.toolbar.setTitle(if (intent.hasExtra(EXTRA_TASK_ID)) R.string.edit_sync else R.string.new_sync)
        b.toolbar.setNavigationOnClickListener { back() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() = back() })
        ViewCompat.setAccessibilityHeading(b.heading, true)
        ViewCompat.setAccessibilityHeading(b.planSummary, true)
        b.backup.text = twoLines(getString(R.string.direction_backup), getString(R.string.wizard_backup_note))
        b.download.text = twoLines(getString(R.string.direction_download), getString(R.string.wizard_download_note))
        b.both.text = twoLines(getString(R.string.direction_both), getString(R.string.wizard_both_note))
        describeField(b.connection, b.serverLabel, b.connectionName)
        describeField(b.pickLocal, b.localLabel, b.localName)
        describeField(b.pickRemote, b.remoteLabel, b.remoteName)
        setRulesOpen(savedInstanceState?.getBoolean("rulesOpen") ?: false)
        b.name.doAfterTextChanged { if (!rendering) task?.let { t -> model.edit(t.copy(taskName = it.toString())) } }
        b.directions.setOnCheckedChangeListener { _, id ->
            if (!rendering) task?.let { t -> model.edit(t.copy(syncDirection = when (id) {
                R.id.download -> SyncDirection.REMOTE_TO_LOCAL
                R.id.both -> SyncDirection.BIDIRECTIONAL
                else -> SyncDirection.LOCAL_TO_REMOTE
            })) }
        }
        b.connection.setOnClickListener { chooseConnection() }
        b.addConnection.setOnClickListener { ConnectionEditorDialog.create().show(supportFragmentManager, "connection") }
        supportFragmentManager.setFragmentResultListener(ConnectionEditorDialog.RESULT, this) { _, data ->
            val id = data.getString("id") ?: return@setFragmentResultListener
            lifecycleScope.launch {
                val draft = model.screen.map { it.task }.filterNotNull().first()
                val saved = model.connections.getUserById(id)
                val keepRemote = draft.associatedUserId == id && saved != null &&
                    runCatching { SmbEndpoint.from(saved).resolve(draft.remoteFolderPath, true) }.isSuccess
                model.edit(draft.copy(associatedUserId = id, remoteFolderPath = if (keepRemote) draft.remoteFolderPath else data.getString("root").orEmpty()))
            }
        }
        b.testConnection.setOnClickListener {
            val account = user ?: return@setOnClickListener
            b.testConnection.isEnabled = false
            lifecycleScope.launch {
                try {
                    model.report(when (val result = model.connections.testConnection(account)) {
                        is ConnectionTestResult.Success -> "读取测试通过。${result.message}"
                        is ConnectionTestResult.Failure -> {
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) MaterialAlertDialogBuilder(this@TaskEditActivity)
                                .setTitle("未能读取 NAS 共享").setMessage(result.error).setNegativeButton("关闭", null)
                                .setPositiveButton("修改此连接") { _, _ ->
                                    ConnectionEditorDialog.create(account.userId).show(supportFragmentManager, "connection")
                                }.show()
                            result.error
                        }
                    })
                } finally { b.testConnection.isEnabled = true }
            }
        }
        b.pickLocal.setOnClickListener {
            val request = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
            task?.localTreeUri?.let { request.putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(it)) }
            pickLocal.launch(request)
        }
        b.pickRemote.setOnClickListener {
            val account = user ?: return@setOnClickListener
            pickRemote.launch(Intent(this, RemoteFolderPickerActivity::class.java)
                .putExtra("user_id", account.userId).putExtra("current_path", task?.remoteFolderPath))
        }
        b.toggleRules.setOnClickListener { setRulesOpen(!b.rules.isVisible) }
        b.compare.setOnClickListener { task?.let { t -> choices("文件比对", arrayOf("快速比对", "标准比对", "严格摘要比对"), t.compareStrategy.ordinal) {
            model.edit(t.copy(compareStrategy = FileCompareStrategy.values()[it]))
        } } }
        b.conflict.setOnClickListener { task?.let { t -> choices("冲突处理", resources.getStringArray(R.array.conflict_strategies), t.conflictStrategy.ordinal) {
            model.edit(t.copy(conflictStrategy = ConflictStrategy.values()[it]))
        } } }
        b.trigger.setOnClickListener { task?.let { t -> choices("触发方式", resources.getStringArray(R.array.trigger_modes), t.triggerMode.ordinal) {
            model.edit(t.copy(triggerMode = TriggerMode.values()[it]))
        } } }
        b.deletes.setOnCheckedChangeListener { _, value -> if (!rendering) task?.let { model.edit(it.copy(deleteSyncEnabled = value)) } }
        b.incremental.setOnCheckedChangeListener { _, value -> if (!rendering) task?.let { model.edit(it.copy(incrementalSyncEnabled = value)) } }
        b.schedule.setOnClickListener { ScheduleEditorDialog.create(task?.scheduleConfig).show(supportFragmentManager, "schedule") }
        supportFragmentManager.setFragmentResultListener(ScheduleEditorDialog.RESULT, this) { _, data ->
            task?.let { model.edit(it.copy(scheduleConfig = data.getString("config"))) }
        }
        b.next.setOnClickListener {
            val draft = task ?: return@setOnClickListener
            if (model.screen.value.step == 0) {
                WindowCompat.getInsetsController(window, b.root).hide(WindowInsetsCompat.Type.ime())
                b.name.clearFocus()
                if (draft.taskName.isBlank()) model.edit(draft.copy(taskName = getString(when (draft.syncDirection) {
                    SyncDirection.LOCAL_TO_REMOTE -> R.string.direction_backup
                    SyncDirection.REMOTE_TO_LOCAL -> R.string.direction_download
                    SyncDirection.BIDIRECTIONAL -> R.string.direction_both
                })))
                model.step(1)
            } else {
                val error = model.rootsError(draft)
                if (error != null) model.report(error)
                else if (user?.isEnabled != true) model.report("请选择已启用的 NAS 连接。")
                else model.step(2)
            }
        }
        b.back.setOnClickListener { back() }
        b.scan.setOnClickListener { model.preview() }
        b.save.setOnClickListener { model.save(false) }
        b.execute.setOnClickListener { model.save(true) }
        b.retrySchedule.setOnClickListener { model.retrySchedule() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { combine(model.screen, model.users) { state, users -> state to users }.collect { (state, users) -> render(state, users) } }
        }
    }

    private fun chooseConnection() {
        val choices = model.users.value.filter { it.isEnabled }
        if (choices.isEmpty()) { ConnectionEditorDialog.create().show(supportFragmentManager, "connection"); return }
        MaterialAlertDialogBuilder(this).setTitle(R.string.choose_connection).setItems(choices.map { it.userAlias }.toTypedArray()) { _, index ->
            val selected = choices[index]
            task?.let { if (selected.userId != it.associatedUserId) model.edit(it.copy(associatedUserId = selected.userId,
                remoteFolderPath = selected.defaultSharePath.orEmpty())) }
        }.apply {
            user?.let { current -> setNeutralButton("编辑当前连接") { _, _ ->
                ConnectionEditorDialog.create(current.userId).show(supportFragmentManager, "connection")
            } }
        }.show()
    }

    private fun choices(title: String, entries: Array<String>, current: Int, selected: (Int) -> Unit) {
        MaterialAlertDialogBuilder(this).setTitle(title).setSingleChoiceItems(entries, current) { dialog, index ->
            selected(index); dialog.dismiss()
        }.show()
    }

    private fun twoLines(title: String, detail: String) = buildSpannedString {
        append(title)
        append('\n')
        inSpans(RelativeSizeSpan(0.83f), ForegroundColorSpan(getColor(R.color.ui_text_muted)), TypefaceSpan("sans-serif")) {
            append(detail)
        }
    }

    private fun describeField(row: View, label: TextView, value: TextView) {
        ViewCompat.setAccessibilityDelegate(row, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
                info.text = value.text
                info.contentDescription = "${label.text}，${value.text}"
            }
        })
    }

    private fun setRulesOpen(open: Boolean) {
        b.rules.isVisible = open
        val chevron = if (open) R.drawable.wizard_icon_collapse else R.drawable.wizard_icon_expand
        b.toggleRules.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.wizard_icon_sliders, 0, chevron, 0)
        ViewCompat.setStateDescription(b.toggleRules, getString(if (open) R.string.wizard_expanded else R.string.wizard_collapsed))
    }

    private fun renderStep(step: Int) {
        b.stepLabel.text = getString(R.string.wizard_step_count, step + 1)
        b.stepLabel.contentDescription = getString(R.string.wizard_step_spoken, step + 1)
        b.heading.setText(listOf(R.string.wizard_direction, R.string.wizard_roots, R.string.wizard_preview)[step])
        val bars = listOf(b.directionBar, b.foldersBar, b.previewBar)
        val labels = listOf(b.directionStep, b.foldersStep, b.previewStep)
        bars.forEachIndexed { index, bar ->
            bar.backgroundTintList = ColorStateList.valueOf(getColor(if (index <= step) R.color.ui_accent else R.color.ui_border))
            labels[index].setTextColor(getColor(if (index == step) R.color.ui_accent else R.color.ui_text_muted))
        }
    }

    private fun orderEndpoints(container: LinearLayout, first: View, second: View) {
        if (container.getChildAt(0) == first) return
        container.removeView(first)
        container.removeView(second)
        container.addView(first, 0)
        container.addView(second)
    }

    private fun renderEndpoints(t: SyncTask, account: SambaUser?) {
        val local = getString(R.string.local_folder_label)
        val remote = getString(R.string.remote_folder_label)
        val download = t.syncDirection == SyncDirection.REMOTE_TO_LOCAL
        val both = t.syncDirection == SyncDirection.BIDIRECTIONAL
        b.localLabel.text = if (both) local else getString(if (download) R.string.wizard_target_folder else R.string.wizard_source_folder, local)
        b.remoteLabel.text = if (both) remote else getString(if (download) R.string.wizard_source_folder else R.string.wizard_target_folder, remote)
        b.localName.text = t.localFolderPath.ifBlank { getString(R.string.no_phone) }
        b.remoteName.text = t.remoteFolderPath.ifBlank {
            getString(if (account?.isEnabled == true) R.string.no_nas else R.string.wizard_choose_connection_first)
        }
        b.connectionName.text = when {
            account == null -> getString(R.string.choose_connection)
            account.isEnabled -> account.userAlias
            else -> getString(R.string.wizard_inactive_account, account.userAlias)
        }
        b.pickRemote.isEnabled = account?.isEnabled == true
        b.testConnection.isEnabled = account?.isEnabled == true
        orderEndpoints(b.folderFields, if (download) b.pickRemote else b.pickLocal, if (download) b.pickLocal else b.pickRemote)

        b.rootsSummary.text = t.taskName
        b.previewRoute.text = t.syncDirection.label()
        b.previewLocalLabel.text = b.localLabel.text
        b.previewRemoteLabel.text = b.remoteLabel.text
        b.previewLocalName.text = b.localName.text
        b.previewRemoteName.text = listOfNotNull(account?.userAlias, b.remoteName.text.toString()).joinToString(" · ")
        orderEndpoints(b.previewEndpoints, if (download) b.previewRemoteRow else b.previewLocalRow,
            if (download) b.previewLocalRow else b.previewRemoteRow)
    }

    private fun render(s: EditorScreen, accounts: List<SambaUser>) {
        if (s.completed) {
            if (isFinishing) return
            Toast.makeText(this, s.message.ifBlank { if (s.runId == null) "任务已保存" else "本次运行已登记" }, Toast.LENGTH_SHORT).show()
            s.runId?.let { startActivity(SyncDetailActivity.intent(this, it)) }
            setResult(RESULT_OK)
            finish()
            return
        }
        val messageChanged = b.status.text.toString() != s.message
        if (messageChanged) b.status.text = s.message
        b.status.isVisible = s.message.isNotBlank()
        b.progress.isVisible = s.busy || (s.task == null && s.message.isBlank())
        b.feedback.isVisible = b.status.isVisible || b.progress.isVisible
        b.next.isVisible = s.task != null && s.step < 2
        b.next.isEnabled = !s.busy
        b.back.isVisible = s.task != null && s.step > 0
        b.back.isEnabled = !s.busy
        b.stepDirection.isVisible = s.task != null && s.step == 0
        b.stepRoots.isVisible = s.task != null && s.step == 1
        b.stepPreview.isVisible = s.task != null && s.step == 2
        b.save.isVisible = !s.schedulePending && (s.step == 2 || (s.step == 0 && model.isNameEdit(s.task)))
        b.execute.isVisible = s.step == 2 && !s.schedulePending
        b.save.isEnabled = !s.busy
        b.execute.isEnabled = !s.busy && s.plan != null && s.plan.none { TaskEditViewModel.requiresChoice(it.action) && it.relativePath !in s.choices }
        b.scan.isEnabled = !s.busy
        b.retrySchedule.isVisible = s.schedulePending
        b.retrySchedule.isEnabled = !s.busy
        val t = s.task ?: return
        rendering = true
        val account = accounts.firstOrNull { it.userId == t.associatedUserId }
        if (previousStep != s.step) renderStep(s.step)
        if (b.name.text.toString() != t.taskName) b.name.setText(t.taskName)
        b.directions.check(listOf(R.id.backup, R.id.download, R.id.both)[t.syncDirection.ordinal])
        renderEndpoints(t, account)
        b.compare.text = twoLines(getString(R.string.rules_compare), listOf("快速比对", "标准比对", "严格摘要比对")[t.compareStrategy.ordinal])
        b.conflict.text = twoLines(getString(R.string.rules_conflict), resources.getStringArray(R.array.conflict_strategies)[t.conflictStrategy.ordinal])
        b.deletes.isChecked = t.deleteSyncEnabled
        b.incremental.isChecked = t.incrementalSyncEnabled
        b.trigger.text = twoLines(getString(R.string.schedule_mode), resources.getStringArray(R.array.trigger_modes)[t.triggerMode.ordinal])
        b.schedule.isVisible = t.triggerMode == TriggerMode.SCHEDULED
        b.schedule.text = t.scheduleConfig?.let { runCatching { model.gsonCodec.fromJson(it, ScheduleConfig::class.java).scheduleTime }.getOrNull() }?.let { "$it · 更改运行时间与条件" }
            ?: getString(R.string.configure_schedule)
        b.planSummary.isVisible = s.plan != null || !s.busy
        if (s.step == 2 && (lastPlan !== s.plan || lastChoices != s.choices || previousStep != s.step)) renderGroups(s)
        if (previousStep != s.step) {
            b.scroll.post { b.scroll.scrollTo(0, 0) }
            if (previousStep >= 0) b.heading.announceForAccessibility(b.heading.text)
        } else if (messageChanged && b.status.isVisible) {
            b.scroll.post { b.scroll.smoothScrollTo(0, b.feedback.top) }
        }
        previousStep = s.step
        rendering = false
    }

    private fun renderGroups(s: EditorScreen) {
        lastPlan = s.plan
        lastChoices = s.choices
        b.planGroups.removeAllViews()
        val plan = s.plan.orEmpty()
        val undecided = plan.count { TaskEditViewModel.requiresChoice(it.action) && it.relativePath !in s.choices }
        b.planSummary.text = when {
            s.plan == null -> getString(R.string.wizard_no_review)
            plan.isEmpty() -> getString(R.string.plan_empty)
            undecided > 0 -> getString(R.string.wizard_reviewed, plan.size) + " · " + getString(R.string.wizard_unresolved, undecided)
            else -> getString(R.string.wizard_reviewed, plan.size)
        }
        b.planGroups.isVisible = plan.isNotEmpty()
        val groups = plan.groupBy { it.line().group }.entries
            .sortedBy { (_, rows) -> if (TaskEditViewModel.requiresChoice(rows.first().action)) 0 else 1 }
        for ((index, group) in groups.withIndex()) {
            val (name, rows) = group
            val pending = rows.count { TaskEditViewModel.requiresChoice(it.action) && it.relativePath !in s.choices }
            val count = getString(R.string.wizard_group_count, name, rows.size)
            val title = if (pending > 0) "$count，" + getString(R.string.wizard_unresolved, pending) else count
            val sample = if (rows.size == 1) rows.first().relativePath else getString(R.string.wizard_group_files, rows.first().relativePath)
            val icon = when (rows.first().action) {
                "DELETE_LOCAL", "DELETE_REMOTE" -> R.drawable.wizard_icon_delete
                "CONFLICT" -> R.drawable.wizard_icon_warning
                "UPLOAD" -> R.drawable.wizard_icon_backup
                "DOWNLOAD" -> R.drawable.wizard_icon_download
                "KEEP_BOTH" -> R.drawable.wizard_icon_both
                else -> R.drawable.wizard_icon_folder
            }
            if (index != 0) layoutInflater.inflate(R.layout.wizard_row_divider, b.planGroups, true)
            val button = layoutInflater.inflate(R.layout.wizard_plan_group, b.planGroups, false) as Button
            button.text = twoLines(title, sample)
            button.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, R.drawable.wizard_icon_chevron, 0)
            button.setOnClickListener { showGroup(count, rows) }
            b.planGroups.addView(button)
        }
    }

    private fun showGroup(title: String, rows: List<PlannedFile>) {
        val s = model.screen.value
        val draft = s.task ?: return
        val labels = rows.map { row ->
            val choice = s.choices[row.relativePath]
            if (choice == null) row.relativePath else twoLines(row.relativePath, row.line().choiceLabel(choice, draft.syncDirection))
        }
        MaterialAlertDialogBuilder(this).setTitle(title)
            .setAdapter(ArrayAdapter(this, R.layout.wizard_plan_file, labels)) { _, index ->
                val row = rows[index]
                val line = row.line(s.choices[row.relativePath])
                val phone = line.localRoot ?: draft.localFolderPath
                val nas = listOfNotNull(user?.userAlias, line.remoteRoot ?: draft.remoteFolderPath).joinToString(" ")
                showPlanItem(this, line, phone, nas, draft.syncDirection, TaskEditViewModel.requiresChoice(row.action)) { choice ->
                    model.choose(row.relativePath, choice)
                }
            }.setNegativeButton("关闭", null).show()
    }

    private fun back() {
        val s = model.screen.value
        if (s.task == null) { finish(); return }
        if (s.busy) {
            model.cancelScan()
            return
        }
        if (s.step > 0) model.step(s.step - 1)
        else MaterialAlertDialogBuilder(this).setTitle("退出同步编辑？").setNegativeButton("继续编辑", null)
            .setPositiveButton("放弃草稿") { _, _ -> model.discard(); finish() }.show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("rulesOpen", b.rules.isVisible)
    }

    companion object {
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_STEP = "editor_step"

        fun createIntent(context: Context) = Intent(context, TaskEditActivity::class.java)

        fun editIntent(context: Context, taskId: String, step: Int = 0): Intent {
            require(taskId.isNotBlank() && step in 0..2)
            return Intent(context, TaskEditActivity::class.java).putExtra(EXTRA_TASK_ID, taskId).putExtra(EXTRA_STEP, step)
        }
    }
}

package com.sambasync.tool.ui.tasks

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.sambasync.tool.R
import com.sambasync.tool.data.model.TriggerMode
import com.sambasync.tool.data.repository.SambaUserRepository
import com.sambasync.tool.data.repository.SyncTaskRepository
import com.sambasync.tool.databinding.ActivityTaskDetailBinding
import com.sambasync.tool.ui.common.label
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Shows the current saved configuration linked to a historical run, without starting a scan. */
@AndroidEntryPoint
class TaskDetailActivity : AppCompatActivity() {
    @Inject lateinit var tasks: SyncTaskRepository
    @Inject lateinit var connections: SambaUserRepository

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b = ActivityTaskDetailBinding.inflate(layoutInflater)
        setContentView(b.root)
        b.toolbar.setNavigationOnClickListener { finish() }
        ViewCompat.setAccessibilityHeading(b.name, true)

        fun showMessage(message: Int) {
            b.details.isVisible = false
            b.message.setText(message)
            b.message.isVisible = true
        }

        val id = intent.getStringExtra(EXTRA_TASK_ID)
        if (id.isNullOrBlank()) {
            showMessage(R.string.task_detail_invalid)
            return
        }
        b.edit.setOnClickListener { startActivity(TaskEditActivity.editIntent(this, id)) }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                tasks.observeTask(id).distinctUntilChanged().flatMapLatest { task ->
                    if (task == null) flowOf(null to null)
                    else connections.observeUser(task.associatedUserId).map { account -> task to account }
                }.distinctUntilChanged().catch {
                    showMessage(R.string.task_detail_load_error)
                }.collect { (task, account) ->
                    if (task == null) {
                        showMessage(R.string.task_detail_missing)
                        return@collect
                    }
                    b.name.text = task.taskName
                    b.summary.text = getString(R.string.task_detail_summary, task.syncDirection.label(),
                        getString(if (task.triggerMode == TriggerMode.MANUAL) R.string.manual_label else R.string.scheduled_label),
                        getString(if (task.isEnabled) R.string.task_detail_enabled else R.string.task_home_stopped))
                    b.connectionName.text = when {
                        account == null -> getString(R.string.wizard_unavailable_connection)
                        !account.isEnabled -> getString(R.string.wizard_inactive_account, account.userAlias)
                        else -> account.userAlias
                    }
                    b.localName.text = task.localFolderPath.ifBlank { getString(R.string.no_phone) }
                    b.remoteName.text = task.remoteFolderPath.ifBlank { getString(R.string.no_nas) }
                    b.message.isVisible = false
                    b.details.isVisible = true
                }
            }
        }
    }

    companion object {
        private const val EXTRA_TASK_ID = "task_id"
        fun intent(context: Context, taskId: String): Intent {
            require(taskId.isNotBlank())
            return Intent(context, TaskDetailActivity::class.java).putExtra(EXTRA_TASK_ID, taskId)
        }
    }
}

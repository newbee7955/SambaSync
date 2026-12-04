package com.sambasync.tool.ui.tasks

import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.sambasync.tool.R
import com.sambasync.tool.core.samba.SmbEndpoint
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.databinding.ActivityRemoteFolderPickerBinding
import com.sambasync.tool.ui.files.FileAdapter
import com.sambasync.tool.ui.files.FileBrowserViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class RemoteFolderPickerActivity : AppCompatActivity() {
    private val model: FileBrowserViewModel by viewModels()
    private var account: SambaUser? = null
    private var endpoint: SmbEndpoint? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val b = ActivityRemoteFolderPickerBinding.inflate(layoutInflater)
        setContentView(b.root)
        val id = intent.getStringExtra("user_id") ?: run { finish(); return }
        val adapter = FileAdapter(onItemClick = { file -> account?.let { model.load(it, file.filePath) } }, onItemLongClick = { false })
        b.files.layoutManager = LinearLayoutManager(this)
        b.files.adapter = adapter
        b.choose.isEnabled = false
        fun up() {
            val path = model.directory.value.path
            val root = endpoint?.rootUrl
            if (root == null || path == root) finish()
            else account?.let { model.load(it, path.trimEnd('/').substringBeforeLast('/') + "/") }
        }
        b.toolbar.setNavigationOnClickListener { finish() }
        b.up.setOnClickListener { up() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) { override fun handleOnBackPressed() = up() })
        b.more.setOnClickListener { model.more() }
        b.choose.setOnClickListener {
            val dir = model.directory.value
            if (dir.error != null || dir.loading || dir.path.isEmpty()) return@setOnClickListener
            val path = "/" + dir.path.substringAfter("smb://").substringAfter('/').trimEnd('/')
            setResult(RESULT_OK, Intent().putExtra("selected_path", path).putExtra("user_id", id))
            finish()
        }
        lifecycleScope.launch {
            val user = model.accounts.getUserById(id)?.takeIf { it.isEnabled }
            if (user == null) {
                b.progress.isVisible = false
                b.status.setText(R.string.wizard_unavailable_connection)
                return@launch
            }
            try {
                val bound = SmbEndpoint.from(user)
                account = user
                endpoint = bound
                b.accountName.text = user.userAlias
                val old = model.saved.get<String>("path") ?: intent.getStringExtra("current_path")
                val start = old?.takeIf { it.isNotBlank() }?.let { runCatching { bound.resolve(it, true) }.getOrNull() } ?: bound.rootUrl
                model.load(user, start)
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    model.directory.collect { dir ->
                        val folders = dir.files.filter { it.isDirectory }
                        adapter.submitList(folders)
                        b.locationPanel.isVisible = dir.path.isNotEmpty()
                        b.path.text = "/" + dir.path.substringAfter("smb://").substringAfter('/', "").trim('/')
                        b.progress.isVisible = dir.loading
                        val message = when {
                            dir.error != null -> dir.error
                            dir.loading -> getString(R.string.wizard_reading_folders)
                            folders.isEmpty() -> getString(R.string.wizard_no_subfolders)
                            else -> ""
                        }
                        b.feedback.isVisible = message.isNotEmpty()
                        if (b.status.text.toString() != message) b.status.text = message
                        b.up.isEnabled = dir.path.isNotEmpty() && dir.path != bound.rootUrl
                        b.choose.isEnabled = !dir.loading && dir.error == null && dir.path.isNotEmpty()
                        b.more.isVisible = dir.more
                    }
                }
            } catch (e: SecurityException) {
                b.feedback.isVisible = true
                b.progress.isVisible = false
                b.status.text = e.localizedMessage
            }
        }
    }

    override fun onStart() { super.onStart(); model.reconnectIfLoading() }
    override fun onStop() { model.releaseListing(); super.onStop() }
}

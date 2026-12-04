package com.sambasync.tool.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.MenuItem
import androidx.core.view.isVisible
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.sambasync.tool.SambaSyncApplication
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.sambasync.tool.R
import com.sambasync.tool.databinding.ActivityMainBinding
import com.sambasync.tool.ui.files.FileBrowserFragment
import com.sambasync.tool.ui.monitor.SyncDetailActivity
import com.sambasync.tool.ui.monitor.SyncMonitorFragment
import com.sambasync.tool.ui.settings.SettingsFragment
import com.sambasync.tool.ui.tasks.TaskManagementFragment
import com.sambasync.tool.ui.upload.UploadQueueFragment
import com.sambasync.tool.ui.users.UserConfigFragment
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private var tab = R.id.nav_tasks
    private val stacks = mutableMapOf<Int, ArrayList<String>>()
    private var checked = false
    private var attached = false
    private var checking: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val restored = supportFragmentManager.fragments.filter { it.id == R.id.nav_host_fragment }
        if (restored.isNotEmpty()) {
            val transaction = supportFragmentManager.beginTransaction()
            restored.forEach { transaction.setMaxLifecycle(it, Lifecycle.State.CREATED) }
            transaction.commitNow()
        }
        tab = savedInstanceState?.getInt("section", R.id.nav_tasks) ?: R.id.nav_tasks
        for ((id, root) in listOf(R.id.nav_tasks to "tasks", R.id.nav_files to "files", R.id.nav_monitor to "activity")) {
            stacks[id] = savedInstanceState?.getStringArrayList("stack$id") ?: arrayListOf(root)
        }
        binding.bottomNavigation.selectedItemId = tab
        binding.bottomNavigation.setOnItemSelectedListener {
            if (!checked) return@setOnItemSelectedListener false
            tab = it.itemId
            showCurrent()
            true
        }
        binding.toolbar.menu.apply {
            add(0, 1, 0, R.string.connections).setIcon(R.drawable.ui_ic_server)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            add(0, 2, 1, R.string.workflow_settings)
            add(0, 3, 2, R.string.upload_queue)
        }
        binding.toolbar.setOnMenuItemClickListener {
            openPage(when (it.itemId) { 1 -> "connections"; 2 -> "settings"; else -> "queue" })
            true
        }
        binding.toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        binding.storageRetry.setOnClickListener { checkStorage() }
        binding.storageSettings.setOnClickListener {
            val settings = Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            if (settings.resolveActivity(packageManager) != null) startActivity(settings) else startActivity(Intent(Settings.ACTION_SETTINGS))
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!checked) { finish(); return }
                val stack = stacks.getValue(tab)
                val current = supportFragmentManager.findFragmentByTag(tag(stack.last()))
                when {
                    current is FileBrowserFragment && current.handleBack() -> Unit
                    stack.size > 1 -> { stack.removeAt(stack.lastIndex); showCurrent() }
                    tab != R.id.nav_tasks -> binding.bottomNavigation.selectedItemId = R.id.nav_tasks
                    else -> finish()
                }
            }
        })
        checkStorage()
    }

    private fun checkStorage() {
        if (checking?.isActive == true) return
        binding.toolbar.isVisible = false
        binding.storageRetry.isVisible = false
        binding.storageSettings.isVisible = false
        binding.storageTitle.setText(R.string.open_storage)
        binding.storageMessage.text = ""
        checking = lifecycleScope.launch {
            checked = (application as SambaSyncApplication).checkStorage().isSuccess
            binding.storagePanel.isVisible = !checked
            binding.toolbar.isVisible = checked
            binding.bottomNavigation.isVisible = checked
            binding.navDivider.isVisible = checked
            binding.navHostFragment.isVisible = checked
            if (checked) openWhenReady() else {
                binding.storageTitle.setText(R.string.storage_unavailable)
                binding.storageMessage.setText(R.string.storage_recovery_help)
                binding.storageRetry.isVisible = true
                binding.storageSettings.isVisible = true
            }
        }
    }

    private fun openWhenReady() {
        if (!checked || supportFragmentManager.isStateSaved || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        if (!attached) { attached = true; showCurrent() }
        routeRun(intent)
    }

    override fun onPostResume() {
        super.onPostResume()
        openWhenReady()
    }

    fun openPage(page: String) {
        if (!checked) return
        val stack = stacks.getValue(tab)
        if (stack.last() != page) stack.add(page)
        showCurrent()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openWhenReady()
    }

    private fun routeRun(intent: Intent) {
        if (intent.getBooleanExtra("open_transfer_queue", false)) {
            intent.removeExtra("open_transfer_queue")
            binding.bottomNavigation.selectedItemId = R.id.nav_files
            openPage("queue")
        }
        val id = intent.getStringExtra(SyncDetailActivity.EXTRA_SYNC_LOG_ID) ?: return
        intent.removeExtra(SyncDetailActivity.EXTRA_SYNC_LOG_ID)
        stacks[R.id.nav_monitor] = arrayListOf("activity")
        binding.bottomNavigation.selectedItemId = R.id.nav_monitor
        startActivity(SyncDetailActivity.intent(this, id))
    }

    private fun tag(page: String) = "$tab/$page"

    private fun showCurrent() {
        val stack = stacks.getValue(tab)
        val page = stack.last()
        val key = tag(page)
        val manager = supportFragmentManager
        val transaction = manager.beginTransaction().setReorderingAllowed(true)
        for (fragment in manager.fragments) {
            if (fragment.id == R.id.nav_host_fragment && fragment.tag != key && !fragment.isHidden) {
                transaction.hide(fragment).setMaxLifecycle(fragment, Lifecycle.State.CREATED)
            }
        }
        val existing = manager.findFragmentByTag(key)
        val fragment = existing ?: when (page) {
            "files" -> FileBrowserFragment()
            "activity" -> SyncMonitorFragment()
            "settings" -> SettingsFragment()
            "connections" -> UserConfigFragment()
            "queue" -> UploadQueueFragment()
            else -> TaskManagementFragment()
        }
        if (existing == null) transaction.add(R.id.nav_host_fragment, fragment, key) else transaction.show(fragment)
        transaction.setMaxLifecycle(fragment, Lifecycle.State.RESUMED).setPrimaryNavigationFragment(fragment).commitNow()
        val topLevel = stack.size == 1
        binding.toolbar.title = getString(when (page) {
            "settings" -> R.string.workflow_settings
            "connections" -> R.string.connections
            "queue" -> R.string.upload_queue
            else -> R.string.ui_brand
        })
        binding.toolbar.menu.findItem(1).isVisible = page != "connections"
        binding.toolbar.menu.findItem(2).isVisible = page != "settings"
        binding.toolbar.menu.findItem(3).isVisible = page != "queue"
        if (topLevel) {
            binding.toolbar.navigationIcon = null
            binding.toolbar.navigationContentDescription = null
            binding.toolbar.setLogo(R.drawable.ui_brand_mark)
        } else {
            binding.toolbar.logo = null
            binding.toolbar.setNavigationIcon(R.drawable.ic_back)
            binding.toolbar.setNavigationContentDescription(R.string.back_up)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("section", tab)
        stacks.forEach { (id, stack) -> outState.putStringArrayList("stack$id", stack) }
    }
}

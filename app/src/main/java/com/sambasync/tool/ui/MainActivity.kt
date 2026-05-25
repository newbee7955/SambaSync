package com.sambasync.tool.ui

import android.content.ContentValues.TAG
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.sambasync.tool.R
import com.sambasync.tool.core.permission.PermissionManager
import com.sambasync.tool.databinding.ActivityMainBinding
import com.sambasync.tool.ui.files.FileBrowserFragment
import com.sambasync.tool.ui.monitor.SyncMonitorFragment
import com.sambasync.tool.ui.settings.SettingsFragment
import com.sambasync.tool.ui.tasks.TaskManagementFragment
import com.sambasync.tool.ui.users.UserConfigFragment
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import javax.inject.Inject

/**
 * 主Activity - 使用Bottom Navigation实现5个Tab切换
 */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    @Inject
    lateinit var permissionManager: PermissionManager

    // 权限请求启动器
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.entries.all { it.value }
        if (!allGranted) {
            // 如果有权限被拒绝，且是必需权限，可以给予提示
            val deniedPermissions = permissions.filter { !it.value }.keys
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                deniedPermissions.contains(android.Manifest.permission.POST_NOTIFICATIONS)) {
                Toast.makeText(this, "通知权限被拒绝，您将无法看到同步进度", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupBottomNavigation()
        
        // 默认显示任务管理Fragment
        if (savedInstanceState == null) {
            loadFragment(TaskManagementFragment())
        }

        // 检查并请求权限
        checkAndRequestPermissions()
    }

    /**
     * 检查并请求必要权限
     */
    private fun checkAndRequestPermissions() {
        // 1. 处理存储权限 (Android 11+ 特殊处理)
        if (!hasAllFilesPermission()) {
            showPermissionRationaleDialog(
                PermissionManager.PermissionType.STORAGE,
                "应用需要访问所有文件的权限来执行同步操作。请在接下来的设置页面中开启。"
            ) {
                requestAllFilesPermission()
            }
            return
        }

        // 2. 处理通知权限 (Android 13+ 运行时权限)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!permissionManager.hasNotificationPermission()) {
                val permission = permissionManager.getNotificationPermission()!!
                if (shouldShowRequestPermissionRationale(permission)) {
                    showPermissionRationaleDialog(
                        PermissionManager.PermissionType.NOTIFICATION,
                        permissionManager.getPermissionRationale(PermissionManager.PermissionType.NOTIFICATION)
                    ) {
                        requestPermissionLauncher.launch(arrayOf(permission))
                    }
                } else {
                    requestPermissionLauncher.launch(arrayOf(permission))
                }
            }
        }
    }

    /**
     * 显示权限说明对话框
     */
    private fun showPermissionRationaleDialog(
        type: PermissionManager.PermissionType,
        message: String,
        onConfirm: () -> Unit
    ) {
        AlertDialog.Builder(this)
            .setTitle("需要权限")
            .setMessage(message)
            .setPositiveButton("去开启") { _, _ -> onConfirm() }
            .setNegativeButton("取消", null)
            .show()
    }

    fun hasAllFilesPermission(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                Environment.isExternalStorageManager()
    }

    fun requestAllFilesPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (e: Exception) {
                val intent =
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                startActivity(intent)
            }
        }
    }


    /**
     * 设置底部导航栏
     */
    private fun setupBottomNavigation() {
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_tasks -> {
                    loadFragment(TaskManagementFragment())
                    true
                }
                R.id.nav_users -> {
                    loadFragment(UserConfigFragment())
                    true
                }
                R.id.nav_files -> {
                    loadFragment(FileBrowserFragment())
                    true
                }
                R.id.nav_monitor -> {
                    loadFragment(SyncMonitorFragment())
                    true
                }
                R.id.nav_settings -> {
                    loadFragment(SettingsFragment())
                    true
                }
                else -> false
            }
        }
    }

    /**
     * 加载Fragment
     */
    private fun loadFragment(fragment: Fragment) {
        // 检查当前是否已经是该 Fragment
        val currentFragment = supportFragmentManager.findFragmentById(R.id.nav_host_fragment)
        if (currentFragment != null && currentFragment::class == fragment::class) {
            return
        }

        supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                R.anim.fade_in,
                R.anim.fade_out
            )
            .replace(R.id.nav_host_fragment, fragment)
            .commit()
    }
}

package com.sambasync.tool.ui.settings

import android.content.ActivityNotFoundException
import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import com.sambasync.tool.R
import com.sambasync.tool.core.permission.BatteryOptimizationManager
import com.sambasync.tool.databinding.FragmentSettingsBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class SettingsFragment : Fragment() {
    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private val viewModel: SettingsViewModel by viewModels()

    private val exportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) viewModel.exportDiagnostics(uri)
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) binding.notifyPermission.isVisible = false
        else Toast.makeText(requireContext(), "可在活动中查看同步进度，通知授权可在系统设置修改。", Toast.LENGTH_LONG).show()
    }

    @Inject
    lateinit var batteryOptimizationManager: BatteryOptimizationManager

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupViews()
        observeViewModel()
        checkBackgroundExecution()
    }

    private fun setupViews() {
        val prefs = requireContext().getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
        listOf(Triple(binding.previewOnly, "sync_preview_only", false), Triple(binding.scheduledEnabled, "scheduled_sync_enabled", true),
            Triple(binding.deletionsEnabled, "sync_deletions_enabled", true)).forEach { (toggle, key, default) ->
            toggle.isChecked = prefs.getBoolean(key, default)
            toggle.setOnCheckedChangeListener { _, enabled -> viewModel.setExecutionPolicy(key, enabled) }
        }
        binding.notifyPermission.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName))
        }
        binding.switchDefaultDeleteSync.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setDefaultDeleteSync(isChecked)
        }

        binding.switchDefaultIncrementalSync.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setDefaultIncrementalSync(isChecked)
        }

        binding.switchOnlyWifi.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setOnlyWiFiSync(isChecked)
        }

        binding.switchMobileWarning.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setMobileNetworkWarning(isChecked)
        }

        binding.switchNotifyStart.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setNotifyOnStart(isChecked)
        }

        binding.switchNotifyComplete.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setNotifyOnComplete(isChecked)
        }

        binding.switchNotifyFailed.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setNotifyOnFailed(isChecked)
        }

        binding.switchNotifyConflict.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setNotifyOnConflict(isChecked)
        }

        binding.btnCleanLogs.setOnClickListener {
            AlertDialog.Builder(requireContext()).setTitle("清理到期的旧日志？").setMessage("将移除超过保留期限的历史记录。")
                .setNegativeButton("保留", null).setPositiveButton("清理") { _, _ -> viewModel.cleanOldLogs() }.show()
        }

        binding.btnExportLogs.setOnClickListener {
            AlertDialog.Builder(requireContext()).setTitle(R.string.private_diagnostics).setMessage(R.string.diagnostics_hint)
                .setNegativeButton("取消", null).setPositiveButton("选择保存位置") { _, _ ->
                    exportPicker.launch("sambasync-diagnostics.txt")
                }.show()
        }

        binding.btnBatterySettings.setOnClickListener {
            openBatterySettings()
        }

        binding.btnExactAlarmSettings.setOnClickListener {
            openExactAlarmSettings()
        }

        binding.btnShowRecommendation.setOnClickListener {
            showRecommendationDialog()
        }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.defaultDeleteSync.collect { enabled ->
                binding.switchDefaultDeleteSync.isChecked = enabled
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.defaultIncrementalSync.collect { enabled ->
                binding.switchDefaultIncrementalSync.isChecked = enabled
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.onlyWiFiSync.collect { enabled ->
                binding.switchOnlyWifi.isChecked = enabled
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.mobileNetworkWarning.collect { enabled ->
                binding.switchMobileWarning.isChecked = enabled
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.notifyOnStart.collect { enabled ->
                binding.switchNotifyStart.isChecked = enabled
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.notifyOnComplete.collect { enabled ->
                binding.switchNotifyComplete.isChecked = enabled
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.notifyOnFailed.collect { enabled ->
                binding.switchNotifyFailed.isChecked = enabled
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.notifyOnConflict.collect { enabled ->
                binding.switchNotifyConflict.isChecked = enabled
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.logRetentionDays.collect { days ->
                binding.tvLogRetention.text = "$days 天"
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.message.collect { message ->
                message?.let {
                    Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show()
                    viewModel.clearMessage()
                }
            }
        }
    }

    private fun checkBackgroundExecution() {
        val isIgnoring = batteryOptimizationManager.isIgnoringBatteryOptimizations()
        val canScheduleExactAlarms = batteryOptimizationManager.canScheduleExactAlarms()

        binding.tvBatteryOptimizationStatus.text = batteryOptimizationManager.getBatteryOptimizationStatus()
        binding.tvBatteryOptimizationStatus.setBackgroundResource(
            if (isIgnoring) R.drawable.bg_status_success else R.drawable.bg_status_warning
        )
        binding.btnBatterySettings.visibility = if (isIgnoring) View.GONE else View.VISIBLE

        binding.tvExactAlarmStatus.text = batteryOptimizationManager.getExactAlarmStatus()
        binding.tvExactAlarmStatus.setBackgroundResource(
            if (canScheduleExactAlarms) R.drawable.bg_status_success else R.drawable.bg_status_warning
        )
        binding.btnExactAlarmSettings.visibility = if (canScheduleExactAlarms) View.GONE else View.VISIBLE
    }

    private fun openBatterySettings() {
        try {
            val intent = batteryOptimizationManager.createBatteryOptimizationIntent()
            if (intent != null) {
                startActivity(intent)
            } else {
                Toast.makeText(requireContext(), "当前系统版本无需设置电池优化", Toast.LENGTH_SHORT).show()
            }
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(requireContext(), "无法打开设置页面，请手动关闭电池优化", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "打开设置失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openExactAlarmSettings() {
        try {
            val intent = batteryOptimizationManager.createExactAlarmSettingsIntent()
            if (intent != null) {
                startActivity(intent)
            } else {
                Toast.makeText(requireContext(), "当前系统版本无需设置精确闹钟权限", Toast.LENGTH_SHORT).show()
            }
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(requireContext(), "无法打开精确闹钟设置页面，请在系统设置中手动允许", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(requireContext(), "打开设置失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showRecommendationDialog() {
        AlertDialog.Builder(requireContext())
            .setTitle("后台运行说明")
            .setMessage(batteryOptimizationManager.getRecommendation())
            .setPositiveButton("知道了", null)
            .setNegativeButton("允许精确闹钟") { _, _ ->
                openExactAlarmSettings()
            }
            .setNeutralButton("关闭电池优化") { _, _ ->
                openBatterySettings()
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        binding.notifyPermission.isVisible = !androidx.core.app.NotificationManagerCompat.from(requireContext()).areNotificationsEnabled()
        checkBackgroundExecution()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

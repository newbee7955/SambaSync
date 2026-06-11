package com.sambasync.tool.ui.tasks

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.addTextChangedListener
import androidx.fragment.app.DialogFragment
import com.google.android.material.chip.Chip
import com.sambasync.tool.R
import com.sambasync.tool.data.model.FileFilterRules
import com.sambasync.tool.databinding.DialogFileFilterBinding
import com.google.gson.Gson

/**
 * 文件过滤规则配置对话框
 */
class FileFilterDialog : DialogFragment() {

    private var _binding: DialogFileFilterBinding? = null
    private val binding get() = _binding!!

    private var currentRules: FileFilterRules? = null
    private var onRulesApplied: ((FileFilterRules?) -> Unit)? = null

    private val includeExtensions = mutableListOf<String>()
    private val excludeExtensions = mutableListOf<String>()

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        _binding = DialogFileFilterBinding.inflate(LayoutInflater.from(requireContext()))

        // 解析传入的规则
        val rulesJson = arguments?.getString(ARG_RULES)
        if (!rulesJson.isNullOrEmpty()) {
            currentRules = Gson().fromJson(rulesJson, FileFilterRules::class.java)
            loadRules(currentRules!!)
        }

        setupViews()

        return AlertDialog.Builder(requireContext())
            .setTitle("文件过滤规则")
            .setView(binding.root)
            .setPositiveButton("应用") { _, _ ->
                applyRules()
            }
            .setNegativeButton("取消", null)
            .setNeutralButton("重置") { _, _ ->
                onRulesApplied?.invoke(null)
            }
            .create()
    }

    private fun setupViews() {
        // 启用/禁用过滤
        binding.switchFilterEnabled.setOnCheckedChangeListener { _, isChecked ->
            binding.filterContent.alpha = if (isChecked) 1f else 0.5f
            binding.filterContent.isEnabled = isChecked
        }

        // 添加扩展名白名单
        binding.btnAddInclude.setOnClickListener {
            val ext = binding.etIncludeExtension.text.toString().trim().lowercase()
            if (ext.isNotEmpty() && !includeExtensions.contains(ext)) {
                addExtensionChip(ext, true)
                includeExtensions.add(ext)
                binding.etIncludeExtension.text?.clear()
            }
        }

        // 添加扩展名黑名单
        binding.btnAddExclude.setOnClickListener {
            val ext = binding.etExcludeExtension.text.toString().trim().lowercase()
            if (ext.isNotEmpty() && !excludeExtensions.contains(ext)) {
                addExtensionChip(ext, false)
                excludeExtensions.add(ext)
                binding.etExcludeExtension.text?.clear()
            }
        }

        // 文件大小限制
        binding.etMinSize.addTextChangedListener { text ->
            validateSizeInputs()
        }
        binding.etMaxSize.addTextChangedListener { text ->
            validateSizeInputs()
        }

        // 修改时间过滤
        val timeOptions = arrayOf("不限制", "今天", "最近7天", "最近30天", "最近90天")
        binding.spinnerModifiedAfter.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            timeOptions
        )
    }

    private fun loadRules(rules: FileFilterRules) {
        // 加载扩展名白名单
        rules.includeExtensions?.forEach { ext ->
            addExtensionChip(ext, true)
            includeExtensions.add(ext)
        }

        // 加载扩展名黑名单
        rules.excludeExtensions?.forEach { ext ->
            addExtensionChip(ext, false)
            excludeExtensions.add(ext)
        }

        // 加载文件大小限制
        rules.minFileSize?.let { size ->
            binding.etMinSize.setText(size.toString())
        }
        rules.maxFileSize?.let { size ->
            binding.etMaxSize.setText(size.toString())
        }

        // 加载修改时间过滤
        val timeIndex = when (rules.modifiedAfter) {
            System.currentTimeMillis() - 24 * 60 * 60 * 1000 -> 1 // 今天
            System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000 -> 2 // 最近7天
            System.currentTimeMillis() - 30 * 24 * 60 * 60 * 1000 -> 3 // 最近30天
            System.currentTimeMillis() - 90 * 24 * 60 * 60 * 1000 -> 4 // 最近90天
            else -> 0 // 不限制
        }
        binding.spinnerModifiedAfter.setSelection(timeIndex)

        // 启用开关
        binding.switchFilterEnabled.isChecked = true
    }

    private fun addExtensionChip(extension: String, isInclude: Boolean) {
        val chip = Chip(requireContext()).apply {
            text = if (extension.startsWith(".")) extension else ".$extension"
            isCloseIconVisible = true
            setOnCloseIconClickListener {
                if (isInclude) {
                    binding.chipGroupInclude.removeView(this)
                    includeExtensions.remove(extension)
                } else {
                    binding.chipGroupExclude.removeView(this)
                    excludeExtensions.remove(extension)
                }
            }
        }

        if (isInclude) {
            binding.chipGroupInclude.addView(chip)
        } else {
            binding.chipGroupExclude.addView(chip)
        }
    }

    private fun validateSizeInputs(): Boolean {
        val minSize = binding.etMinSize.text.toString().toLongOrNull() ?: 0
        val maxSize = binding.etMaxSize.text.toString().toLongOrNull() ?: Long.MAX_VALUE

        return if (minSize > maxSize && maxSize > 0) {
            binding.etMaxSize.error = "最大值不能小于最小值"
            false
        } else {
            binding.etMaxSize.error = null
            true
        }
    }

    private fun applyRules() {
        if (!binding.switchFilterEnabled.isChecked) {
            onRulesApplied?.invoke(null)
            return
        }

        if (!validateSizeInputs()) {
            return
        }

        val minSize = binding.etMinSize.text.toString().toLongOrNull()
        val maxSize = binding.etMaxSize.text.toString().toLongOrNull()

        val modifiedAfter = when (binding.spinnerModifiedAfter.selectedItemPosition) {
            1 -> System.currentTimeMillis() - 24 * 60 * 60 * 1000 // 今天
            2 -> System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000 // 最近7天
            3 -> System.currentTimeMillis() - 30 * 24 * 60 * 60 * 1000 // 最近30天
            4 -> System.currentTimeMillis() - 90 * 24 * 60 * 60 * 1000 // 最近90天
            else -> null
        }

        val rules = FileFilterRules(
            includeExtensions = includeExtensions.takeIf { it.isNotEmpty() },
            excludeExtensions = excludeExtensions.takeIf { it.isNotEmpty() },
            minFileSize = minSize,
            maxFileSize = maxSize,
            modifiedAfter = modifiedAfter
        )

        onRulesApplied?.invoke(rules)
    }

    fun setOnRulesAppliedListener(listener: (FileFilterRules?) -> Unit) {
        onRulesApplied = listener
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_RULES = "rules"

        fun newInstance(rulesJson: String?): FileFilterDialog {
            return FileFilterDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_RULES, rulesJson)
                }
            }
        }
    }
}

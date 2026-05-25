package com.sambasync.tool.ui.common

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sambasync.tool.databinding.DialogFolderPickerBinding
import com.sambasync.tool.data.model.SmbFileInfo
import com.sambasync.tool.ui.files.FileAdapter
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

/**
 * Samba文件夹选择对话框
 */
@AndroidEntryPoint
class SambaFolderPickerDialog : DialogFragment() {

    private var _binding: DialogFolderPickerBinding? = null
    private val binding get() = _binding!!
    private val viewModel: SambaFolderPickerViewModel by viewModels()

    private lateinit var fileAdapter: FileAdapter
    private var onFolderSelected: ((String) -> Unit)? = null
    private var userId: String = ""
    private var currentPath: String = ""

    companion object {
        private const val ARG_USER_ID = "user_id"
        private const val ARG_INITIAL_PATH = "initial_path"

        fun newInstance(
            userId: String,
            initialPath: String = "/",
            onFolderSelected: (String) -> Unit
        ): SambaFolderPickerDialog {
            return SambaFolderPickerDialog().apply {
                arguments = Bundle().apply {
                    putString(ARG_USER_ID, userId)
                    putString(ARG_INITIAL_PATH, initialPath)
                }
                this.onFolderSelected = onFolderSelected
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        userId = arguments?.getString(ARG_USER_ID) ?: ""
        currentPath = arguments?.getString(ARG_INITIAL_PATH) ?: "/"
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogFolderPickerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupViews()
        observeViewModel()
        loadFolder(currentPath)
    }

    private fun setupViews() {
        // 设置RecyclerView
        fileAdapter = FileAdapter(
            onItemClick = { fileInfo ->
                if (fileInfo.isDirectory) {
                    // 进入子目录
                    currentPath = fileInfo.filePath
                    loadFolder(currentPath)
                }
            },
            onItemLongClick = { false }
        )

        binding.rvFiles.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = fileAdapter
        }

        // 设置当前路径显示
        binding.tvCurrentPath.text = currentPath

        // 返回上级按钮
        binding.btnBack.setOnClickListener {
            if (currentPath != "/") {
                currentPath = currentPath.substringBeforeLast("/")
                if (currentPath.isEmpty()) currentPath = "/"
                loadFolder(currentPath)
            }
        }

        // 确认选择按钮
        binding.btnSelect.setOnClickListener {
            onFolderSelected?.invoke(currentPath)
            dismiss()
        }

        // 取消按钮
        binding.btnCancel.setOnClickListener {
            dismiss()
        }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.files.collect { files ->
                // 只显示文件夹
                val folders = files.filter { it.isDirectory }
                fileAdapter.submitList(folders)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isLoading.collect { isLoading ->
                binding.progressBar.visibility = if (isLoading) View.VISIBLE else View.GONE
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.error.collect { error ->
                error?.let {
                    binding.tvError.visibility = View.VISIBLE
                    binding.tvError.text = it
                }
            }
        }
    }

    private fun loadFolder(path: String) {
        binding.tvCurrentPath.text = path
        binding.tvError.visibility = View.GONE
        viewModel.loadFolder(userId, path)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

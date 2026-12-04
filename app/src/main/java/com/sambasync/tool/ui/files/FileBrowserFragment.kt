package com.sambasync.tool.ui.files

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.PopupMenu
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sambasync.tool.R
import com.sambasync.tool.core.samba.SmbEndpoint
import com.sambasync.tool.core.samba.SmbThumbnailLoader
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.data.model.SmbFileInfo
import com.sambasync.tool.databinding.FragmentFileBrowserBinding
import com.sambasync.tool.ui.MainActivity
import com.sambasync.tool.ui.common.formatWhen
import com.sambasync.tool.ui.users.ConnectionEditorDialog
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class FileBrowserFragment : Fragment(R.layout.fragment_file_browser) {
    private val model: FileBrowserViewModel by viewModels()
    @Inject lateinit var transfers: BrowserTransfers
    @Inject lateinit var thumbnailLoader: SmbThumbnailLoader
    private var binding: FragmentFileBrowserBinding? = null
    private lateinit var adapter: FileAdapter
    private var thumbnails: FileThumbnailViewport? = null
    private var accounts = emptyList<SambaUser>()
    private var account: SambaUser? = null
    private var trailPath = ""

    private val uploadPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { docs ->
        if (docs.isEmpty()) clearPicker() else {
            for (uri in docs) runCatching { requireContext().contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            reviewTransfer(docs, null)
        }
    }
    private val treePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val uri = data?.data
        if (result.resultCode != Activity.RESULT_OK || uri == null) clearPicker() else try {
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            require(flags == (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) { "请选择可读写的手机目录。" }
            requireContext().contentResolver.takePersistableUriPermission(uri, flags)
            reviewTransfer(emptyList(), uri)
        } catch (e: Exception) { clearPicker(); model.feedback.value = e.localizedMessage.orEmpty() }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val b = FragmentFileBrowserBinding.bind(view)
        binding = b
        trailPath = ""
        adapter = FileAdapter(
            onItemClick = { file ->
                if (file.isDirectory) navigate(file.filePath)
                else previewDialog(file)?.show(childFragmentManager, "preview") ?: options(file)
            },
            onItemLongClick = { true },
            onItemActions = ::options,
            onSelectionChanged = { n ->
                binding?.selected?.apply {
                    isVisible = adapter.isSelecting()
                    text = if (n > 0) "已选择 $n 项 · 文件操作" else getString(R.string.ui_select_cancel)
                }
                model.selection = adapter.selectedPaths()
            })
        adapter.stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
        b.files.layoutManager = LinearLayoutManager(requireContext())
        b.files.adapter = adapter
        thumbnails = FileThumbnailViewport(b.files, adapter, viewLifecycleOwner.lifecycleScope, thumbnailLoader::load)
        if (model.selection.isNotEmpty()) adapter.restoreSelection(model.selection)
        b.add.setOnClickListener { ConnectionEditorDialog.create().show(childFragmentManager, "new_connection") }
        childFragmentManager.setFragmentResultListener(ConnectionEditorDialog.RESULT, viewLifecycleOwner) { _, result ->
            val id = result.getString("id")
            model.saved["account"] = id
            thumbnails?.setDirectory(null)
            account = null
            viewLifecycleOwner.lifecycleScope.launch {
                val user = model.accounts.getUserById(id.orEmpty())
                if (model.saved.get<String>("account") == id) selectAccount(user)
            }
        }
        b.connection.setOnClickListener {
            if (accounts.isEmpty()) b.add.performClick() else MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.choose_connection)
                .setItems(accounts.map { it.userAlias }.toTypedArray()) { _, i -> selectAccount(accounts[i]) }.show()
        }
        b.actions.setOnClickListener { menu(b.actions) }
        b.upload.setOnClickListener { picker(null) }
        b.retry.setOnClickListener {
            account?.let { user ->
                val path = model.directory.value.path
                if (path.isBlank()) selectAccount(user) else model.load(user, path, true)
            }
        }
        b.selected.setOnClickListener {
            val selected = adapter.getSelectedItems()
            if (selected.isEmpty()) {
                adapter.exitSelectionMode()
                return@setOnClickListener
            }
            val entries = listOfNotNull("下载选中的文件", "核对并删除", "全选已加载项目", "取消选择", "重命名".takeIf { selected.size == 1 })
            MaterialAlertDialogBuilder(requireContext()).setTitle("已选择 ${selected.size} 项").setItems(entries.toTypedArray()) { _, i ->
                when (i) {
                    0 -> picker(selected)
                    1 -> delete(selected)
                    2 -> adapter.selectAll()
                    3 -> adapter.exitSelectionMode()
                    4 -> nameDialog("重命名", selected.first().fileName) { name ->
                        account?.let { model.rename(it, selected.first(), name) }
                        adapter.exitSelectionMode()
                    }
                }
            }.show()
        }
        b.more.setOnClickListener { model.more() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { model.users.collect { available ->
                    accounts = available
                    val target = available.firstOrNull { it.userId == model.saved.get<String>("account") } ?: available.firstOrNull()
                    if (account?.userId != target?.userId || account?.credentialVersion != target?.credentialVersion ||
                        target == null || model.directory.value.userId != target.userId) selectAccount(target)
                    else { account = target; displayAccount(b, target) }
                    // Recheck the enabled account and credential version after each lifecycle restart.
                    thumbnails?.start()
                } }
                launch { model.directory.collect { renderDirectory(b, it) } }
                launch { model.feedback.collect { msg -> if (msg.isNotBlank()) {
                    model.feedback.value = ""
                    MaterialAlertDialogBuilder(requireContext()).setTitle("文件操作").setMessage(msg).setPositiveButton("关闭", null).show()
                } } }
            }
        }
    }

    private fun displayAccount(b: FragmentFileBrowserBinding, user: SambaUser?) {
        b.location.isVisible = user != null
        b.connection.text = user?.userAlias
        b.connection.contentDescription = user?.let { getString(R.string.ui_choose_server) + "，" + it.userAlias }
    }

    private fun renderDirectory(b: FragmentFileBrowserBinding, dir: DirectoryPage) {
        if (dir !== model.directory.value) return
        val scope = account?.takeIf { it.userId == dir.userId && dir.path.isNotBlank() }
            ?.let { ThumbnailDirectory(it.userId, it.credentialVersion, dir.path) }
        thumbnails?.setDirectory(scope)
        val files = if (scope == null) emptyList() else dir.files
        val connected = account != null
        val empty = files.isEmpty()
        adapter.submitList(files)
        b.more.isVisible = dir.more
        b.files.isVisible = !empty
        b.emptyPane.isVisible = empty
        b.fileTools.isVisible = connected && (!empty || (!dir.loading && dir.error == null && dir.path.isNotBlank()))
        b.upload.isVisible = dir.error == null && !dir.loading
        b.status.text = dir.error ?: getString(if (dir.more) R.string.ui_files_loaded else R.string.ui_files_entries, files.size)
        b.add.isVisible = !connected
        b.retry.isVisible = connected && dir.error != null
        b.directoryProgress.isVisible = connected && dir.loading
        b.emptyArt.isVisible = !dir.loading
        b.emptyTitle.setText(when {
            !connected -> R.string.ui_files_new_title
            dir.error != null -> R.string.ui_files_error
            dir.loading -> R.string.ui_files_loading
            else -> R.string.ui_files_empty
        })
        b.emptyMessage.text = when {
            !connected -> getString(R.string.ui_files_new_help)
            dir.error != null -> dir.error
            dir.loading -> ""
            else -> getString(R.string.ui_files_empty_help)
        }
        b.emptyMessage.isVisible = b.emptyMessage.text.isNotBlank()
        if (dir.path != trailPath) trail(dir.path)
    }

    private fun selectAccount(user: SambaUser?) {
        val same = user?.userId == model.saved.get<String>("account")
        if (account?.userId != user?.userId || account?.credentialVersion != user?.credentialVersion || user == null) {
            thumbnails?.setDirectory(null)
        }
        if (!same || (account != null && account?.credentialVersion != user?.credentialVersion)) adapter.exitSelectionMode()
        account = user
        binding?.let { displayAccount(it, user) }
        if (user == null) { model.clear(); return }
        val endpoint = try { SmbEndpoint.from(user) } catch (e: Exception) {
            model.load(user, user.defaultSharePath.orEmpty()); return
        }
        val saved = model.saved.get<String>("path")?.takeIf { same }
        val path = saved?.let { runCatching { endpoint.resolve(it, true) }.getOrNull() } ?: endpoint.rootUrl
        model.load(user, path, force = model.directory.value.error != null)
        binding?.let { renderDirectory(it, model.directory.value) }
    }

    private fun trail(path: String) {
        trailPath = path
        val b = binding ?: return
        b.trail.removeAllViews()
        val user = account ?: return
        val root = runCatching { SmbEndpoint.from(user).rootUrl }.getOrNull() ?: return
        if (!path.startsWith(root)) return
        var current = root
        fun add(name: String, target: String) {
            val density = resources.displayMetrics.density
            if (b.trail.childCount > 0) {
                b.trail.addView(ImageView(requireContext()).apply {
                    setImageResource(R.drawable.ui_ic_chevron)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams((14 * density).toInt(), (14 * density).toInt()))
            }
            b.trail.addView(MaterialButton(requireContext(), null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = name
                isAllCaps = false
                minWidth = (48 * density).toInt()
                minimumWidth = minWidth
                minHeight = (48 * density).toInt()
                setPadding((8 * density).toInt(), 0, (8 * density).toInt(), 0)
                isSelected = target == path
                contentDescription = (if (isSelected) "当前目录 " else "返回目录 ") + name
                setOnClickListener { if (target != path) navigate(target) }
            })
        }
        add(user.defaultSharePath.orEmpty().trim('/'), root)
        for (part in path.removePrefix(root).trim('/').split('/').filter { it.isNotBlank() }) {
            current = SmbEndpoint.child(current, part, true)
            add(part, current)
        }
        b.trailScroll.post { b.trailScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    fun handleBack(): Boolean {
        if (binding == null) return false
        if (adapter.isSelecting()) { adapter.exitSelectionMode(); return true }
        val user = account ?: return false
        val root = runCatching { SmbEndpoint.from(user).rootUrl }.getOrNull() ?: return false
        val path = model.directory.value.path
        if (path == root || !path.startsWith(root)) return false
        navigate(path.trimEnd('/').substringBeforeLast('/') + "/")
        return true
    }

    private fun navigate(path: String) {
        val user = account ?: return
        thumbnails?.setDirectory(null)
        adapter.exitSelectionMode()
        model.load(user, path)
        binding?.let { renderDirectory(it, model.directory.value) }
    }

    private fun menu(anchor: View) {
        PopupMenu(requireContext(), anchor).apply {
            val dir = model.directory.value
            if (account != null && dir.path.isNotEmpty()) {
                menu.add(0, 1, 0, "上传文件")
                menu.add(0, 2, 1, "新建文件夹")
                if (dir.files.isNotEmpty()) menu.add(0, 3, 2, "选择多个文件")
                menu.add(0, 4, 3, "刷新目录")
            }
            menu.add(0, 5, 4, R.string.upload_queue)
            menu.add(0, 6, 5, R.string.connections)
            menu.add(0, 7, 6, "文件操作历史")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> picker(null)
                    2 -> nameDialog("新建文件夹", "") { value -> account?.let { user -> model.mkdir(user, value) } }
                    3 -> adapter.enterSelectionMode()
                    4 -> account?.let { user -> model.load(user, dir.path, true) }
                    5 -> (requireActivity() as MainActivity).openPage("queue")
                    6 -> (requireActivity() as MainActivity).openPage("connections")
                    7 -> viewLifecycleOwner.lifecycleScope.launch {
                        val records = model.operationLogs.first()
                        val text = records.map { log -> "${formatWhen(log.timestamp)}  ${log.operationType} · ${log.fileName} · ${log.result}" }
                        MaterialAlertDialogBuilder(requireContext()).setTitle("文件操作历史").apply {
                            if (text.isEmpty()) setMessage("尚无文件操作记录") else setItems(text.toTypedArray(), null)
                        }.setPositiveButton("关闭", null).show()
                    }
                }
                true
            }
        }.show()
    }

    private fun options(file: SmbFileInfo) {
        val preview = previewDialog(file)
        val actions = listOfNotNull("预览".takeIf { preview != null }, "下载", "重命名", "核对并删除", "文件详情")
        MaterialAlertDialogBuilder(requireContext()).setTitle(file.fileName).setItems(actions.toTypedArray()) { _, i ->
            when (actions[i]) {
                "预览" -> preview?.show(childFragmentManager, "preview")
                "下载" -> picker(listOf(file))
                "重命名" -> nameDialog("重命名", file.fileName) { name -> account?.let { model.rename(it, file, name) } }
                "核对并删除" -> delete(listOf(file))
                else -> MaterialAlertDialogBuilder(requireContext()).setTitle(file.fileName)
                    .setMessage("${file.filePath}\n${file.fileSize} 字节\n修改时间  ${formatWhen(file.lastModified)}").setPositiveButton("关闭", null).show()
            }
        }.show()
    }

    private fun previewDialog(file: SmbFileInfo): androidx.fragment.app.DialogFragment? {
        if (file.isDirectory) return null
        val user = account ?: return null
        val p = file.filePath
        val n = file.fileName
        return when (file.getExtension().lowercase()) {
            "jpg","jpeg","png","gif","bmp","webp" -> ImagePreviewDialog.newInstance(user.userId,p,n)
            "mp4","avi","mkv","mov","wmv","flv","m4v","webm" -> VideoPreviewDialog.newInstance(user.userId,p,n)
            "mp3","wav","flac","aac","ogg","m4a","wma","opus" -> AudioPreviewDialog.newInstance(user.userId,p,n)
            "doc","docx","xls","xlsx","ppt","pptx","pdf" -> OfficePreviewDialog.newInstance(user.userId,p,n)
            "txt","log","xml","json","md","csv","html","htm","css","js","java","kt","py","c","cpp","h","sh","bat","ini","cfg","conf","yaml","yml","properties" -> TextPreviewDialog.newInstance(user.userId,p,n)
            else -> null
        }
    }

    private fun nameDialog(title: String, value: String, onApply: (String) -> Unit) {
        val field = EditText(requireContext()).apply { hint = "名称"; setText(value); setSelectAllOnFocus(true) }
        val dialog = MaterialAlertDialogBuilder(requireContext()).setTitle(title).setView(field).setNegativeButton("取消", null).setPositiveButton("确定", null).create()
        dialog.setOnShowListener { dialog.getButton(-1).setOnClickListener {
            val name = field.text.toString()
            if (runCatching { SmbEndpoint.validateName(name) }.isFailure) field.error = "请输入有效的文件或文件夹名称"
            else { dialog.dismiss(); onApply(name) }
        } }
        dialog.show()
    }

    private fun delete(files: List<SmbFileInfo>) {
        val user = account ?: return
        if (files.isEmpty()) return
        val checked = BooleanArray(files.size) { true }
        val paths = files.map { it.filePath }.toTypedArray()
        MaterialAlertDialogBuilder(requireContext()).setTitle("核对 ${user.userAlias} 上的 ${files.size} 项")
            .setMultiChoiceItems(paths, checked) { _, i, chosen -> checked[i] = chosen }
            .setNegativeButton("保留文件", null).setPositiveButton("核对所选项目") { _, _ ->
                val chosen = files.filterIndexed { i, _ -> checked[i] }
                if (chosen.isEmpty()) return@setPositiveButton
                MaterialAlertDialogBuilder(requireContext()).setTitle("从 NAS 删除 ${chosen.size} 项？")
                    .setMessage("${user.userAlias}（${user.serverAddress}:${user.serverPort}）\n${chosen.joinToString("\n") { it.filePath }}")
                    .setNegativeButton("保留文件", null).setPositiveButton("从 NAS 删除") { _, _ ->
                        model.delete(user, chosen); adapter.exitSelectionMode()
                    }.show()
            }.show()
    }

    private fun picker(files: List<SmbFileInfo>?) {
        val user = account ?: return
        if (files != null && (files.isEmpty() || files.any { it.isDirectory })) {
            model.feedback.value = "请选择文件。可进入文件夹后选择其中的文件。"; return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                clearPicker()
                val selection = BrowserSelection(user.userId, user.credentialVersion, model.directory.value.path,
                    files.orEmpty().map { BrowserEntry(it.filePath, it.fileName) })
                model.saved["picker"] = transfers.store(selection)
                if (files == null) uploadPicker.launch(arrayOf("*/*"))
                else treePicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { clearPicker(); model.feedback.value = e.localizedMessage.orEmpty() }
        }
    }

    private fun clearPicker() {
        model.saved.remove<String>("picker")?.let(transfers::clear)
    }

    private fun reviewTransfer(docs: List<Uri>, tree: Uri?) {
        val token = model.saved.get<String>("picker") ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val selection = transfers.read(token)
                val (dest, rows) = transfers.prepare(selection, docs, tree)
                val collisions = rows.filter { it.name != it.alternate }
                fun submit(items: List<TransferDestination>) {
                    clearPicker()
                    if (items.isEmpty()) { model.feedback.value = "已跳过全部重名文件"; return }
                    model.action { transfers.enqueue(selection, items, tree) }
                    adapter.exitSelectionMode()
                }
                val target = if (tree == null) "NAS" else "手机"
                MaterialAlertDialogBuilder(requireContext()).setTitle("${if (tree == null) "上传" else "下载"} ${rows.size} 项")
                    .setMessage("目标 $target · $dest\n" + if (collisions.isEmpty()) rows.joinToString("\n") { it.name }
                        else "以下目标已有同名文件。可保留原件并另存为\n" + collisions.joinToString("\n") { "${it.name} → ${it.alternate}" })
                    .setNegativeButton("取消") { _, _ -> clearPicker() }.setOnCancelListener { clearPicker() }
                    .setPositiveButton(if (collisions.isEmpty()) "加入队列" else "按所列名称另存") { _, _ -> submit(rows) }
                    .apply { if (collisions.isNotEmpty()) setNeutralButton("跳过重名") { _, _ -> submit(rows.filter { it.name == it.alternate }) } }
                    .show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { clearPicker(); model.feedback.value = e.localizedMessage.orEmpty() }
        }
    }

    override fun onStart() { super.onStart(); model.reconnectIfLoading() }
    override fun onStop() {
        thumbnails?.stop()
        model.releaseListing()
        super.onStop()
    }

    override fun onDestroyView() {
        thumbnails?.stop()
        thumbnails = null
        binding?.files?.adapter = null
        binding = null
        super.onDestroyView()
    }
}

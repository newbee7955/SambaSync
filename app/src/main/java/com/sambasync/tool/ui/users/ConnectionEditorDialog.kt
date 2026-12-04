package com.sambasync.tool.ui.users

import android.app.Dialog
import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.sambasync.tool.core.samba.SmbEndpoint
import com.sambasync.tool.data.model.SambaUser
import com.sambasync.tool.data.repository.SambaUserRepository
import com.sambasync.tool.databinding.DialogUserEditBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class ConnectionEditorDialog : DialogFragment() {
    @Inject lateinit var repository: SambaUserRepository

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val form = DialogUserEditBinding.inflate(layoutInflater)
        val id = requireArguments().getString("id")
        form.connectionTitle.text = if (id == null) "添加连接" else "编辑连接"
        val draftId = requireNotNull(requireArguments().getString("draftId"))
        var existing: SambaUser? = null
        form.btnSave.isEnabled = id == null
        fun authentication(anonymous: Boolean) {
            form.tilLoginAccount.visibility = if (anonymous) android.view.View.GONE else android.view.View.VISIBLE
            form.tilPassword.visibility = if (anonymous) android.view.View.GONE else android.view.View.VISIBLE
            if (anonymous) form.etPassword.text?.clear()
        }
        form.switchAnonymous.setOnCheckedChangeListener { _, enabled -> authentication(enabled) }
        if (id != null) lifecycleScope.launch {
            existing = repository.getUserById(id)
            val user = existing
            if (user == null) { form.feedback.text = "连接已被移除。"; return@launch }
            if (savedInstanceState == null) {
                form.etUserAlias.setText(user.userAlias)
                form.etServerAddress.setText(user.serverAddress)
                form.etPort.setText(user.serverPort.toString())
                form.etLoginAccount.setText(user.loginAccount)
                form.etDefaultSharePath.setText(user.defaultSharePath)
                form.switchAnonymous.isChecked = user.isAnonymous
                form.requireEncryption.isChecked = user.requireEncryption
            }
            authentication(form.switchAnonymous.isChecked)
            form.btnSave.isEnabled = true
        }
        form.btnCancel.setOnClickListener { dismiss() }
        form.btnSave.setOnClickListener {
            val alias = form.etUserAlias.text.toString().trim()
            val host = form.etServerAddress.text.toString().trim()
            val port = form.etPort.text.toString().toIntOrNull()
            val share = form.etDefaultSharePath.text.toString().trim().trim('/')
            val anon = form.switchAnonymous.isChecked
            val account = form.etLoginAccount.text.toString().trim()
            val password = form.etPassword.text.toString().takeIf { it.isNotEmpty() && !anon }
            when {
                alias.isBlank() -> form.etUserAlias.error = "请输入连接名称"
                host.isBlank() -> form.etServerAddress.error = "请输入 NAS 主机名或 IP 地址"
                port == null || port !in 1..65535 -> form.etPort.error = "端口范围为 1–65535"
                share.isBlank() -> form.etDefaultSharePath.error = "请输入已授权的共享名，可包含子目录"
                !anon && account.isBlank() -> form.etLoginAccount.error = "请输入登录账号"
                else -> {
                    val base = existing ?: SambaUser(userId = draftId, userAlias = alias, serverAddress = host)
                    val user = base.copy(userAlias = alias, serverAddress = host, serverPort = port,
                        defaultSharePath = "/$share", isAnonymous = anon, loginAccount = if (anon) null else account,
                        requireEncryption = form.requireEncryption.isChecked)
                    val validation = runCatching { SmbEndpoint.from(user) }.exceptionOrNull()
                    if (validation != null) {
                        form.feedback.text = validation.localizedMessage ?: "请核对主机和共享目录。"
                        return@setOnClickListener
                    }
                    form.btnSave.isEnabled = false
                    lifecycleScope.launch {
                        try {
                            if (existing == null) repository.addUser(user, password).getOrThrow()
                            else repository.updateUser(user, password).getOrThrow()
                            parentFragmentManager.setFragmentResult(RESULT, bundleOf("id" to user.userId, "root" to user.defaultSharePath))
                            form.etPassword.text?.clear()
                            dismiss()
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            form.feedback.text = "保存连接失败。${e.localizedMessage.orEmpty()}"
                            form.btnSave.isEnabled = true
                        }
                    }
                }
            }
        }
        return MaterialAlertDialogBuilder(requireContext()).setView(form.root).create()
    }

    companion object {
        const val RESULT = "connection.saved"
        fun create(id: String? = null) = ConnectionEditorDialog().apply {
            arguments = bundleOf("id" to id, "draftId" to UUID.randomUUID().toString())
        }
    }
}

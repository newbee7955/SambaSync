package com.sambasync.tool.ui.files


import com.sambasync.tool.R
import com.sambasync.tool.core.samba.PreviewKind
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class OfficePreviewDialog : BoundedPreviewDialog(R.layout.dialog_office_preview, PreviewKind.OFFICE) {

    companion object {
        fun newInstance(userId: String, filePath: String, fileName: String) = OfficePreviewDialog().apply {
            arguments = args(userId, filePath, fileName)
        }
    }
}

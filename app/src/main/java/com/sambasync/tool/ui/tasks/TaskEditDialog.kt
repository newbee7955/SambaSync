package com.sambasync.tool.ui.tasks

import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import com.sambasync.tool.R

/** Restored dialogs from older versions continue in the same task editor. */
class TaskEditDialog : DialogFragment() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val id = arguments?.getString(TaskEditActivity.EXTRA_TASK_ID)
            when {
                arguments?.containsKey(TaskEditActivity.EXTRA_TASK_ID) != true -> startActivity(TaskEditActivity.createIntent(requireContext()))
                !id.isNullOrBlank() -> startActivity(TaskEditActivity.editIntent(requireContext(), id))
                else -> Toast.makeText(requireContext(), R.string.task_detail_invalid, Toast.LENGTH_SHORT).show()
            }
        }
        dismissAllowingStateLoss()
    }
}

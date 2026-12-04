package com.sambasync.tool

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue

/** Uses public platform actions on the application's active window, including on Android 16. */
internal class WorkflowAccessibility(private val checkFocus: Boolean = false) {
    val automation = InstrumentationRegistry.getInstrumentation()
        .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).apply {
            serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        }
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun flatten(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(root)
        for (i in 0 until root.childCount) root.getChild(i)?.let { yieldAll(flatten(it)) }
    }

    fun find(description: String, documents: Boolean = false, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val started = SystemClock.elapsedRealtime()
        var lastScroll = started
        var currentPackage = ""
        while (SystemClock.elapsedRealtime() - started < 18_000) {
            val root = automation.rootInActiveWindow
            currentPackage = root?.packageName?.toString().orEmpty()
            val allowed = currentPackage == app || documents && currentPackage in setOf("com.google.android.documentsui", "com.android.documentsui", "android")
            if (root != null && allowed) {
                val nodes = flatten(root).toList()
                val selected = nodes.firstOrNull(predicate)
                if (selected != null) {
                    if (selected.isVisibleToUser) return selected
                    selected.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                } else if (SystemClock.elapsedRealtime() - lastScroll > 900) {
                    nodes.firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                    lastScroll = SystemClock.elapsedRealtime()
                }
            }
            SystemClock.sleep(100)
        }
        error("Could not reach ${description} in permitted application window (foreground: ${currentPackage}).")
    }

    fun id(id: String) = find(id) { it.viewIdResourceName == "$app:id/$id" && it.isEnabled }
    fun label(text: String, documents: Boolean = false) = find(text, documents) {
        it.text?.toString() == text || it.contentDescription?.toString() == text
    }

    fun press(selected: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = selected
        while (target != null && !target.isClickable) target = target.parent
        val control = requireNotNull(target) { "This label has no actionable parent." }
        val active = automation.rootInActiveWindow
        check(active != null && active.packageName == control.packageName && active.windowId == control.windowId) {
            "The selected window is no longer in the foreground."
        }
        val focused = control.isAccessibilityFocused || control.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        if (checkFocus) {
            assertTrue("The action must accept screen-reader focus.", focused)
            val deadline = SystemClock.elapsedRealtime() + 2_000
            while (!control.isAccessibilityFocused && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(40)
                control.refresh()
            }
            assertTrue("The activated node must own accessibility focus.", control.isAccessibilityFocused)
        }
        assertTrue("The focused control must accept activation.", control.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    fun type(control: AccessibilityNodeInfo, text: String) {
        val value = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        assertTrue(control.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value))
    }
}

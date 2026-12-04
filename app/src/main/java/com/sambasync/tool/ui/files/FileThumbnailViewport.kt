package com.sambasync.tool.ui.files

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.LruCache
import android.view.View
import android.view.ViewTreeObserver
import androidx.recyclerview.widget.RecyclerView
import com.sambasync.tool.data.model.SmbFileInfo
import kotlinx.coroutines.CoroutineScope

internal data class ThumbnailDirectory(val userId: String, val credentialVersion: Long, val path: String)

/** Owns thumbnail work for one shared-files view. Only clipped, currently bound rows are eligible. */
internal class FileThumbnailViewport(
    private val list: RecyclerView,
    private val adapter: FileAdapter,
    scope: CoroutineScope,
    load: suspend (String, Long, SmbFileInfo, Int) -> Bitmap?
) : RecyclerView.OnScrollListener(), ViewTreeObserver.OnPreDrawListener,
    ViewTreeObserver.OnWindowFocusChangeListener, View.OnAttachStateChangeListener {
    private data class Request(val directory: ThumbnailDirectory, val file: SmbFileInfo, val size: Int)

    private val listBounds = Rect()
    private val rowBounds = Rect()
    private var directory: ThumbnailDirectory? = null
    private var started = false
    private var observer: ViewTreeObserver? = null
    private val rows = mutableMapOf<Request, FileAdapter.FileViewHolder>()
    private val cache = object : LruCache<Request, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: Request, value: Bitmap) = value.allocationByteCount
    }
    private val requests = VisibleThumbnailRequests<Request, Bitmap>(scope, ::stillVisible,
        { request -> load(request.directory.userId, request.directory.credentialVersion, request.file, request.size) },
        { request, bitmap ->
            cache.put(request, bitmap)
            rows[request]?.showThumbnail(request.file, bitmap)
        })

    fun setDirectory(next: ThumbnailDirectory?) {
        if (directory == next) return
        directory = next
        clear()
        // Null clears the current list synchronously and supersedes any diff still running for it.
        adapter.submitList(null)
    }

    fun start() {
        if (started) return
        started = true
        list.addOnScrollListener(this)
        list.addOnAttachStateChangeListener(this)
        if (list.isAttachedToWindow) onViewAttachedToWindow(list)
    }

    fun stop() {
        if (started) {
            started = false
            list.removeOnScrollListener(this)
            list.removeOnAttachStateChangeListener(this)
            removeWindowListeners()
        }
        clear()
    }

    override fun onViewAttachedToWindow(view: View) {
        observer = view.viewTreeObserver.also {
            it.addOnPreDrawListener(this)
            it.addOnWindowFocusChangeListener(this)
        }
        view.invalidate()
    }

    override fun onViewDetachedFromWindow(view: View) {
        removeWindowListeners()
        clear()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) list.invalidate() else cancelReads()
    }

    private fun removeWindowListeners() {
        observer?.takeIf { it.isAlive }?.apply {
            removeOnPreDrawListener(this@FileThumbnailViewport)
            removeOnWindowFocusChangeListener(this@FileThumbnailViewport)
        }
        observer = null
    }

    private fun cancelReads() {
        rows.clear()
        requests.update(emptySet())
    }

    private fun clear() {
        cancelReads()
        cache.evictAll()
        for (i in 0 until list.childCount) {
            (list.getChildViewHolder(list.getChildAt(i)) as? FileAdapter.FileViewHolder)?.clearThumbnail()
        }
    }

    override fun onPreDraw(): Boolean {
        updateVisible()
        return true
    }

    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = updateVisible()

    private fun updateVisible() {
        rows.clear()
        val scope = directory
        val needed = mutableSetOf<Request>()
        if (scope != null && locateList()) {
            for (i in 0 until list.childCount) {
                val row = list.getChildAt(i)
                val holder = list.getChildViewHolder(row) as? FileAdapter.FileViewHolder ?: continue
                val file = holder.boundFile ?: continue
                if (!holder.supportsThumbnail) continue
                if (holder.thumbnailSize <= 0 || !visibleRow(holder, file)) continue
                val key = Request(scope, file, holder.thumbnailSize)
                rows[key] = holder
                if (holder.hasThumbnail) continue
                val cached = cache.get(key)
                if (cached == null) needed.add(key) else holder.showThumbnail(file, cached)
            }
        }
        requests.update(needed)
    }

    private fun stillVisible(key: Request): Boolean {
        val holder = rows[key] ?: return false
        return directory == key.directory && holder.thumbnailSize == key.size &&
            locateList() && visibleRow(holder, key.file)
    }

    private fun locateList(): Boolean = started && list.isAttachedToWindow && list.isShown && list.hasWindowFocus() &&
        list.windowVisibility == View.VISIBLE && list.getGlobalVisibleRect(listBounds) && !listBounds.isEmpty

    private fun visibleRow(holder: FileAdapter.FileViewHolder, file: SmbFileInfo): Boolean {
        val row = holder.itemView
        val position = holder.bindingAdapterPosition
        return row.parent === list && holder.bindingAdapter === adapter &&
            adapter.currentList.getOrNull(position) == file && holder.boundFile == file &&
            row.isShown && row.alpha > 0f && row.getGlobalVisibleRect(rowBounds) && !rowBounds.isEmpty &&
            Rect.intersects(listBounds, rowBounds)
    }
}

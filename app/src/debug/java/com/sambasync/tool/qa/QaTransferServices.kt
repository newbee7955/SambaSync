package com.sambasync.tool.qa

import com.sambasync.tool.core.upload.QueueFence
import com.sambasync.tool.core.upload.QueueInputStore
import com.sambasync.tool.core.upload.UploadQueueManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface QaTransferServices {
    fun queue(): UploadQueueManager
    fun fence(): QueueFence
    fun inputs(): QueueInputStore
}

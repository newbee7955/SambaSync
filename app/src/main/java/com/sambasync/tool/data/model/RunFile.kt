package com.sambasync.tool.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** The single durable handoff from UI or alarm to WorkManager for one task. */
@Entity(tableName = "active_runs", indices = [Index(value = ["runId"], unique = true)])
data class ActiveRun(
    @PrimaryKey val taskId: String,
    val runId: String,
    val revision: Long,
    val generation: Int = 0,
    val phase: String = "QUEUED",
    val scope: String? = null,
    val prepared: Boolean = false,
    val owner: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val ioRetries: Int = 0,
    @androidx.room.ColumnInfo(defaultValue = "0") val foregroundDenials: Int = 0,
)

@Entity(tableName = "run_files", primaryKeys = ["runId", "relativePath"], indices = [Index("runId", "state", "relativePath")])
data class RunFile(
    val runId: String,
    val relativePath: String,
    val originalAction: String,
    val action: String,
    val state: String,
    val localHash: String?,
    val remoteHash: String?,
    val size: Long,
    val targetPath: String,
    val localSize: Long?,
    val remoteSize: Long?,
    val localModifiedAt: Long?,
    val remoteModifiedAt: Long?,
    val payload: String,
    val error: String? = null,
)

/** Contains only common versions observed during a complete, successful scan. */
@Entity(tableName = "verified_files", primaryKeys = ["taskId", "scope", "relativePath"])
data class VerifiedFile(val taskId: String, val scope: String, val relativePath: String, val sha256: String)

@Entity(tableName = "scheduled_triggers")
data class ScheduledTrigger(@PrimaryKey val triggerKey: String, val runId: String)

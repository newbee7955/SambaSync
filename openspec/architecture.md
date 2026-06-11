# SambaSyncTool Core Design Baseline

## Scope

SambaSyncTool is a Kotlin Android application for browsing Samba shares and synchronizing local and remote folders manually or on a schedule.

## Current Modules

- `core/samba`: SMB connection and file transfer primitives.
- `core/sync`: directory comparison, conflict resolution, scheduling, and sync execution.
- `core/upload`: queued upload orchestration through WorkManager.
- `data/local`: Room database, DAOs, and migrations.
- `data/repository`: repository wrappers for users, files, tasks, logs, snapshots, and upload queue state.
- `worker`: WorkManager workers for sync and upload execution.
- `ui`: Fragment/ViewModel based screens for users, files, tasks, monitor, settings, and upload queue.

## Design Constraints

- SMB and filesystem transfer work must not run on the main thread.
- Long-running work should run through WorkManager when user-visible progress, retry, cancellation, or background survival is required.
- Sync decisions that can delete data must be based on persisted previous state, not only the current one-sided file listing.
- Task status updates must represent the real terminal state of a Worker; a worker that pauses for manual conflict resolution is not successful.
- Core behavior should be unit-testable without a real SMB server by extracting decision logic away from JCIFS objects where possible.

## Known Gaps

- Manual conflict resolution is represented in models but not completed as an end-to-end UI/workflow.
- Incremental sync currently relies heavily on `lastSyncTime`; file snapshots exist but are not yet the source of truth for delete-vs-new decisions.
- File browser direct transfers and upload queue transfers follow separate execution paths.
- Documentation and OpenSpec baselines were missing before this cleanup.

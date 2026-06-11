## Why

The sync engine currently has several reliability gaps around terminal task state, manual conflict handling, and delete/incremental decisions. These areas can cause misleading success states or incorrect file operations, so they need a documented baseline and focused stabilization before expanding features.

## What Changes

- Add a distinct waiting-for-conflict-resolution task state so manual conflicts do not complete as successful syncs.
- Ensure `SyncWorker` stops success finalization when the sync engine reports unresolved manual conflicts.
- Introduce a testable sync decision layer for classifying local-only and remote-only files as new-file transfers or delete candidates.
- Wire snapshot-backed decision inputs into the sync flow enough to prevent delete sync from relying only on current directory listings.
- Add deterministic unit tests for conflict state handling and delete/incremental decision behavior.
- Document the current Android architecture and sync core baseline in OpenSpec.

## Capabilities

### New Capabilities
- None.

### Modified Capabilities
- `sync-core`: Strengthen task lifecycle, manual conflict handling, snapshot-backed delete/incremental decisions, and automated verification.

## Impact

- Affected code: `SyncTask`, Room migrations/converters, `SyncWorker`, `SyncEngine`, `FileSnapshotRepository`, sync-related tests.
- Affected behavior: task status display, sync logs, manual conflict handling, and delete sync decisions.
- Dependencies: no new runtime dependencies expected; test dependencies already include JUnit and coroutine test support.

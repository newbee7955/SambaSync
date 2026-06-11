## Context

The project already contains a sync engine, WorkManager workers, Room entities, a conflict resolver, and a file snapshot repository. The current implementation still has reliability gaps: manual conflict progress can be emitted and then followed by successful worker finalization, delete sync decisions are inferred from current one-sided listings, and snapshot data is not yet the source of truth for incremental/delete behavior.

This change targets the core sync path while keeping the existing MVVM, Repository, Hilt, Room, and WorkManager structure intact.

## Goals / Non-Goals

**Goals:**
- Persist a distinct waiting-for-conflict-resolution sync status.
- Prevent `SyncWorker` from writing success when `SyncEngine` stops for manual conflict input.
- Introduce a small testable decision layer for classifying one-sided files.
- Use previous snapshots where available to distinguish new files from deleted files.
- Add focused unit tests for the new decision and worker-state behavior.

**Non-Goals:**
- Build the full conflict-resolution UI.
- Replace JCIFS or the existing transfer implementation.
- Redesign the whole sync engine.
- Implement a complete snapshot archive/restore system.

## Decisions

### Add `WAITING_FOR_CONFLICT_RESOLUTION`

Add a new `SyncStatus` value instead of overloading `FAILED`. This lets the task list and monitor represent a paused-by-design state and avoids mixing user action requirements with errors.

Alternative considered: keep using `FAILED` with an error message. That is simpler but makes retry, monitor filtering, and user messaging ambiguous.

### Use an explicit worker flag for manual conflicts

Track whether any collected `SyncProgress` has `needUserInput = true`. After collection, branch to a waiting state and return a non-success WorkManager result instead of allowing normal success finalization.

Alternative considered: throw from inside `collect`. That also works but couples a business state to exception handling and makes logs look like failures.

### Extract sync action classification

Add a pure Kotlin helper that classifies `LocalOnly` and `RemoteOnly` cases using optional previous snapshot presence and `deleteSyncEnabled`. This keeps the dangerous delete/new-file decision unit-testable without a Samba server.

Alternative considered: keep the logic inline in `SyncEngine`. Inline logic is faster to implement but hard to test and easier to regress.

### Keep snapshot integration incremental

Use previous snapshot presence as the first stabilizing signal, but do not attempt a full snapshot lifecycle rewrite in this change. The helper can accept snapshot facts now and be expanded later.

## Risks / Trade-offs

- New enum value requires Room converter compatibility and UI status mapping updates.
  Mitigation: enums are stored as strings by existing converters; update visible status mappings and add tests where practical.
- Snapshot data may be missing for existing tasks.
  Mitigation: when no previous snapshot exists, preserve existing transfer behavior and avoid delete classification based solely on absence.
- Unit tests may require Gradle/SDK environment cleanup before they can run locally.
  Mitigation: keep tests as JVM unit tests and report any environment blocker clearly.

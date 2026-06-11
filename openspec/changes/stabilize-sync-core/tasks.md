## 1. State Handling

- [x] 1.1 Add a waiting-for-conflict-resolution sync status and update UI status text/color mappings.
- [x] 1.2 Update `SyncWorker` so manual conflict progress cannot fall through to success finalization.

## 2. Sync Decision Logic

- [x] 2.1 Add a pure sync decision helper for one-sided file classification.
- [x] 2.2 Use snapshot evidence in `SyncEngine` to avoid classifying one-sided files as deletes without prior synchronized state.

## 3. Verification

- [x] 3.1 Add JVM unit tests for sync decision classification.
- [x] 3.2 Validate OpenSpec artifacts and run available Gradle verification.

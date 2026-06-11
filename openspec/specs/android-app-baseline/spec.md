## Purpose

This baseline describes the current Android SambaSyncTool application modules and engineering constraints so future changes have a stable project reference.

## Requirements

### Requirement: application architecture
The application SHALL keep the existing Kotlin Android MVVM structure with Hilt dependency injection, Room persistence, WorkManager background work, and repository abstractions.

#### Scenario: adding a feature
- **WHEN** a feature needs data access, background execution, or UI state
- **THEN** it SHALL prefer the existing repository, Worker, ViewModel, and Fragment patterns before adding new architectural layers

### Requirement: Samba operations
Samba operations SHALL run off the main thread and use the existing `SambaConnectionPool` and `FileTransferService` abstractions.

#### Scenario: browsing or transferring files
- **WHEN** UI code lists, uploads, downloads, deletes, or renames Samba files
- **THEN** the network operation SHALL be delegated through repository/core services rather than performed directly in UI classes

### Requirement: Android background constraints
Long-running sync or upload work SHALL use WorkManager foreground execution with notifications when required by Android background execution rules.

#### Scenario: app is backgrounded during transfer
- **WHEN** a sync or queued upload is in progress
- **THEN** the work SHOULD continue through WorkManager and expose progress via persisted state or WorkManager progress data

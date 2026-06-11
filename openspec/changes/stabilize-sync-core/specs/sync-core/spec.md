## MODIFIED Requirements

### Requirement: sync task lifecycle states
The system SHALL persist a sync task lifecycle that distinguishes pending, running, success, partial success, failed, cancelled, and waiting-for-conflict-resolution states.

#### Scenario: task starts
- **WHEN** a manual or scheduled sync work item starts
- **THEN** the task status SHALL become `RUNNING`
- **AND** a sync log SHALL be created with status `RUNNING`

#### Scenario: task completes successfully
- **WHEN** all selected file operations finish without failures or unresolved conflicts
- **THEN** the task status SHALL become `SUCCESS`
- **AND** the sync log SHALL be completed with transferred file and byte counts

#### Scenario: task needs manual conflict resolution
- **WHEN** a conflict strategy requires user choice
- **THEN** the task SHALL NOT be marked `SUCCESS`
- **AND** the task SHALL be persisted in a waiting-for-conflict-resolution state
- **AND** the sync log SHALL NOT be completed as `SUCCESS`

### Requirement: incremental and delete sync decisions
The system SHALL use persisted file state to distinguish new files from files deleted on the opposite side when incremental sync or delete sync is enabled.

#### Scenario: local file is newly created
- **GIVEN** a file exists locally and no previous snapshot records it as synchronized remotely
- **WHEN** sync compares local and remote trees
- **THEN** the file SHALL be treated as a candidate upload

#### Scenario: remote file was deleted after previous sync
- **GIVEN** a previous snapshot recorded the file as synchronized remotely
- **AND** the file is now missing remotely
- **WHEN** delete sync is enabled
- **THEN** the local file SHALL be treated as a delete candidate instead of an upload candidate

#### Scenario: delete sync has no snapshot evidence
- **GIVEN** a file exists on only one side
- **AND** no previous snapshot records the file as synchronized on the missing side
- **WHEN** delete sync is enabled
- **THEN** the system SHALL NOT classify the file as a delete candidate based only on current absence

### Requirement: core verification
The project SHALL include automated checks for sync decision behavior that can run without a real Samba server.

#### Scenario: developer validates core behavior
- **WHEN** unit tests are run
- **THEN** conflict handling, task state transitions, filter rules, and delete/incremental decision helpers SHALL be covered by deterministic tests

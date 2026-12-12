# Spec Delta

## Purpose

为短剧创作者提供租户隔离的参考视频复刻工作区，将参考素材转成保留镜头顺序和时间位置的可编辑分镜草稿，并接入项目已有的资产替换与视频生产流程。

## ADDED Requirements

### Requirement: Expose a dedicated recreation workspace
The system SHALL expose viral video recreation through a dedicated first-level creation menu entry and page, adjacent to the existing video decomposition entry.

#### Scenario: Open the recreation workspace
- **WHEN** an authorized tenant member selects `爆款复刻`
- **THEN** the system opens the dedicated recreation page without requiring navigation through video decomposition or a project detail page
- **AND** the page can create tasks and list the current tenant's recreation tasks

#### Scenario: Hide the entry from unauthorized members
- **WHEN** a member lacks the permission to use viral video recreation
- **THEN** the menu entry is not visible and requests to the recreation workspace or its APIs are rejected

### Requirement: Import a reference video from an external share link
The workspace SHALL import a single supported Douyin video share link via BugPK first, with TikHub as a conditional fallback. Each supplier SHALL be independently verified for authorized retrieval of complete video files before use. The system SHALL verify the tenant/project-scoped COS object before starting analysis. Local upload SHALL remain available.

#### Scenario: Submit a supported external share link
- **WHEN** automatic import is enabled and an authorized member pastes a supported share link or share text containing one supported link and selects a target project
- **THEN** the system creates a pending task bound to the current tenant and selected project
- **AND** reports import progress until the reference video is verified in COS

#### Scenario: Show an actionable import failure
- **WHEN** the link cannot be accepted or the video cannot be retrieved with authorization
- **THEN** the system displays the import failure and offers another link or a local upload
- **AND** no model call or analysis point reservation occurs

#### Scenario: Keep unverified channels disabled
- **WHEN** BugPK has not passed verification
- **THEN** automatic import is disabled and local upload remains available
- **AND** if only TikHub has not passed verification, it stays disabled without blocking verified BugPK import

#### Scenario: Import succeeds through the primary supplier
- **WHEN** the file retrieved via BugPK passes media validation
- **THEN** the system continues to the shared COS storage path without querying TikHub

#### Scenario: Switch once after an eligible primary channel failure
- **WHEN** BugPK has a classified channel failure, TikHub is enabled and the paid fallback budget allows it
- **THEN** the system queries TikHub at most once in the same import task and records the fallback reason
- **AND** the returned video must pass the same media and COS validation before analysis

#### Scenario: Do not switch on a permanent rejection or downstream failure
- **WHEN** the input is invalid, the work is private, deleted, restricted or not a video, the business error is unclassified, or a security, file-limit, COS or analysis check fails
- **THEN** the system does not query TikHub for that failure

#### Scenario: Neither supplier produces a verified media file
- **WHEN** the primary supplier cannot produce a verified media file and the fallback also fails or is not available
- **THEN** the import does not report success or enqueue analysis, even if a supplier returned successful work metadata
- **AND** the user can supply another link or upload a local video

### Requirement: Produce editable recreation prompts from the reference video
The system SHALL asynchronously analyze the verified COS reference video using a task-scoped access URL and produce editable shot-level draft data.

#### Scenario: Produce a shot-level draft
- **WHEN** video understanding successfully analyzes the source video
- **THEN** the task draft contains ordered shots, each with source start and end positions, source observations, and a separate prompt draft with placeholders for replaceable assets
- **AND** the draft is editable before it is imported into the project

#### Scenario: Replace an asset without analyzing the source again
- **WHEN** an authorized member changes the target asset or SKU bound to a shot placeholder
- **THEN** the system updates the selected references while retaining the source observations and without making another video-understanding call

#### Scenario: Retry an eligible failed task
- **WHEN** a member retries a failed analysis or draft-generation stage after the COS source has been verified
- **THEN** only the failed task is retried using existing AI execution and billing lifecycle rules
- **AND** the retry uses the existing verified COS source and preserves confirmed project storyboards

### Requirement: Enforce tenant and project isolation
The system SHALL enforce current-tenant ownership for recreation tasks and COS upload sessions and SHALL enforce project access for any project-bound operation.

#### Scenario: Reject cross-tenant task access
- **WHEN** a user from one tenant reads, edits, retries, imports, or generates output for a task owned by another tenant
- **THEN** the system rejects access without exposing task, draft, asset, or media metadata

#### Scenario: Reject cross-project asset mapping
- **WHEN** a member maps a source identity to an asset, storyboard, or generation task outside the selected tenant-authorized project
- **THEN** the system rejects the operation before changing project data or reserving generation points

#### Scenario: Reject another tenant's upload
- **WHEN** task creation references an upload session or object path not owned by the current tenant
- **THEN** the system rejects task creation and creates no executable task

### Requirement: Keep media bytes in COS
The system SHALL store source video, uploaded image references, derived image assets, and generated video bytes in the existing COS bucket mechanism and SHALL keep only task state, tenant/project associations, object paths, media metadata, and required structured workflow data in the database.

#### Scenario: Upload a reference video
- **WHEN** a user uploads source video or replacement image material
- **THEN** file bytes are transferred to an immutable tenant/project-scoped COS object through the existing upload mechanism
- **AND** the database stores its verified object path and metadata rather than its bytes

#### Scenario: Persist generated media
- **WHEN** image or video generation succeeds
- **THEN** generated media bytes are written through the existing COS storage service and existing tenant/project object namespace
- **AND** workflow records reference the COS object path

#### Scenario: Keep high-frequency media payloads out of business tables
- **WHEN** the system persists task progress, prompt edits, draft changes, or generation results
- **THEN** it does not store image/video bytes, base64 payloads, or repeated media-content snapshots in high-frequency relational tables

### Requirement: Maintain main and derived SKU three-view sets
The recreation workspace SHALL support one main three-view reference set per product and multiple derived SKU sets under that product. Each set SHALL independently associate front, side and back views. Image uploads and requested image generation SHALL use the existing tenant/project-scoped COS media flow.

#### Scenario: Add multiple derived SKU sets
- **WHEN** an authorized member adds two derived SKUs to a product with a main three-view set
- **THEN** the workspace shows and previews the main set and both SKU sets separately
- **AND** adding or updating a SKU set does not overwrite the main set or another SKU's set

#### Scenario: Request a derived three-view set
- **WHEN** an authorized member explicitly requests a derived set for a SKU with an available main set and SKU-specific visual instructions
- **THEN** the system uses the main set as reference and associates the resulting COS image references only with that SKU

#### Scenario: Bind an exact product reference set
- **WHEN** a member confirms a product replacement for a shot
- **THEN** the system binds the selected main set or exact SKU set and uses only its references for that product in video generation
- **AND** an incomplete or unauthorized set is rejected without silently filling views from other sets or starting a billable generation task

### Requirement: Confirm and import recreation drafts safely
The system SHALL preserve the source-video relationship for each imported shot and SHALL only modify project storyboards after explicit user confirmation.

#### Scenario: Review before import
- **WHEN** a member edits shot boundaries, prompts, or source-to-project asset mappings in a recreation draft
- **THEN** the project storyboards remain unchanged until the member confirms import

#### Scenario: Import confirmed shots
- **WHEN** an authorized member confirms a valid recreation draft for the selected project
- **THEN** the system creates or updates project storyboards in source order with source video identity and source time range retained
- **AND** binds only assets that belong to the selected project and tenant

#### Scenario: Regenerate analysis after import
- **WHEN** a member re-runs source analysis after one or more draft shots have been imported
- **THEN** the system creates a new draft version without deleting or overwriting confirmed storyboards or their generated video results

### Requirement: Generate and review recreation shots through existing production workflow
The system SHALL route confirmed recreation storyboards through the project's existing video generation, point estimation, task tracking, and review behavior.

#### Scenario: Generate a confirmed shot
- **WHEN** an authorized member requests generation for a confirmed recreation storyboard
- **THEN** the system uses the existing project video task path, model constraints, reference compilation, and point reservation/settlement
- **AND** saves generated video bytes to COS

#### Scenario: Retry an individual generation failure
- **WHEN** generation for one recreation shot fails
- **THEN** the member can retry or revise that shot independently without changing other confirmed shots

#### Scenario: Preserve execution records
- **WHEN** analysis, replacement image generation, or video generation is performed
- **THEN** the system records tenant-scoped AI calls, usage, reservation, settlement, and task outcomes using existing accounting and execution mechanisms

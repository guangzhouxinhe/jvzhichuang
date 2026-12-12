# Spec Delta

## Purpose

为视频工作台提供按本集累计时间查找分镜画面的导航能力，并在素材缺失、时长尚未确认和版本变化时清楚说明定位依据，帮助用户从审片准确返回对应分镜编辑，而不改变视频选定或导出结果。

## ADDED Requirements

### Requirement: Ordered proportional timeline
The workbench SHALL display the complete selected episode as ordered duration-proportional segments with a time ruler, stable storyboard identities, original shot numbers, and a playhead. Filtering SHALL highlight matches without removing segments or changing their time coordinates.

#### Scenario: Nonconsecutive shot numbers and filtering
- **WHEN** an episode contains shots numbered 1, 3, and 5 and the user filters for failed shots
- **THEN** all three segments retain their order, labels, widths and start times, and matching segments are highlighted
- **AND** next-match navigation reports when no match exists

### Requirement: Honest duration and media identity
The timeline SHALL associate playback, duration and cover metadata with the same resolved media identity. It SHALL distinguish measured duration from estimated duration and historical preview from explicitly selected output. Navigation MUST NOT change the selected output or initiate generation, composition or download.

#### Scenario: Unknown duration becomes measured
- **WHEN** a segment initially uses its planned duration and its actual media duration becomes available
- **THEN** the timeline updates cumulative positions while preserving the active storyboard and local time within the new duration
- **AND** the total remains labelled estimated while any segment duration is estimated

#### Scenario: Historical fallback
- **WHEN** playback falls back to a historical result because no output is selected
- **THEN** it is marked as a historical preview and does not become an export-selected result
- **AND** unrelated result duration or cover metadata is not presented as belonging to that video

### Requirement: Cross-segment seeking
The workbench SHALL map a requested timeline time to a storyboard and local playback time. Clicking a segment title SHALL select its start. Clicking a segment body or ruler SHALL seek to the indicated time. Scrubbing SHALL pause during interaction and restore the prior playing state only after the latest valid target is ready.

#### Scenario: Local and episode position remain distinguishable
- **WHEN** the current video has a measured duration but another segment has only an estimated duration
- **THEN** the existing local seek control remains available using the current video's duration and the episode timeline is labelled estimated
- **AND** seeking through either control synchronizes the other position display without confusing local and cumulative time

#### Scenario: Seek at an internal boundary
- **WHEN** segment durations are 15, 12 and 10 seconds and the user requests time 15
- **THEN** the second storyboard is selected at local time 0
- **AND** requesting time 20 selects the second storyboard at local time 5

#### Scenario: Rapid seeks and episode switches
- **WHEN** a second seek or episode switch supersedes a pending media load
- **THEN** late events from the previous request cannot alter the current time, selection or playing state

#### Scenario: Seek to the end or cancel a drag
- **WHEN** the user seeks beyond the total duration
- **THEN** the target is clamped to the last segment's end and playback stops
- **WHEN** a scrub interaction is cancelled
- **THEN** the previous valid location is restored without resuming obsolete media

### Requirement: Missing and failed media remain explicit
The workbench SHALL preserve missing-video segments as labelled storyboard previews using a positive planned duration or an explicitly estimated five-second fallback. A real media playback failure SHALL pause with an error and retry action, not silently convert the failure into a successful preview.

#### Scenario: Sequential preview includes a missing clip
- **WHEN** playback reaches a storyboard without video
- **THEN** its placeholder and status are displayed for its estimated duration before advancing
- **AND** the final segment stops playback at the episode end

#### Scenario: Media cannot load
- **WHEN** the resolved video fails to load
- **THEN** playback pauses, the location remains visible, and the user can retry or select another segment

### Requirement: Scoped navigation restoration
The workbench SHALL restore episode, storyboard identity and local time on returning from storyboard editing within the same user, tenant and project session. It SHALL revalidate current media identity, order and duration rather than persisting signed URLs as navigation state.

#### Scenario: Insert or remove a storyboard during editing
- **WHEN** the user returns after another storyboard is inserted before the active storyboard
- **THEN** the same storyboard and valid local time remain selected at the recomputed cumulative position
- **WHEN** the active storyboard was deleted
- **THEN** the first remaining storyboard is selected at time zero with playback paused

#### Scenario: Replace media or change account
- **WHEN** the restored storyboard has a different media identity
- **THEN** its local time resets to zero and playback remains paused
- **WHEN** the authenticated user or tenant changes
- **THEN** the previous scope's navigation state is not restored

### Requirement: Accessible scalable navigation
The timeline SHALL provide zoom, fit-to-episode, keyboard seeking and visible focus without requiring dragging. Zoom SHALL preserve the active time anchor. Playback-follow scrolling SHALL yield to manual timeline browsing and resume on explicit location selection or return-to-playhead.

#### Scenario: Narrow viewport and keyboard use
- **WHEN** the workbench is used at 375px width or with keyboard-only navigation
- **THEN** the user can select shots, seek, play and return to the playhead without clipped primary controls or page-level horizontal overflow
- **AND** the timeline may scroll horizontally within its own viewport

### Requirement: Historical episode output remains separate
The workbench SHALL retain existing episode-output playback without mapping it to the current storyboard timeline until version-specific segment timing is independently supported.

#### Scenario: View a previously composed episode
- **WHEN** the user switches to episode-output mode
- **THEN** the storyboard timeline and its seeks are unavailable while the existing episode player's own seek control remains usable
- **AND** returning to storyboard mode restores the storyboard location in a paused state

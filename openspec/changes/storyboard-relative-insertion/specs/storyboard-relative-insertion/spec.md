## ADDED Requirements

### Requirement: Existing-style position menus
The system SHALL keep the existing add and copy icon buttons and show a small, theme-consistent two-option position menu on click.

#### Scenario: Choose position
- **WHEN** a user clicks add or copy on a storyboard
- **THEN** the menu offers before and after the current storyboard for that operation, without opening a large modal or immediately creating a storyboard

#### Scenario: Close and fit menu
- **WHEN** the menu is near a viewport boundary or the user presses Escape or clicks outside
- **THEN** it remains visible within the viewport while open and closes on the dismissal action

### Requirement: Transactional relative insertion
The system SHALL resolve placement on the server and atomically insert within the anchor's episode, preserving existing identities and associations.

#### Scenario: Insert before or after
- **WHEN** an authorized user creates or copies relative to a valid anchor
- **THEN** the new storyboard occupies the chosen position and subsequent ordering shifts in the same transaction without changing existing IDs or task/media bindings

#### Scenario: Invalid anchor or denied access
- **WHEN** the anchor is deleted, belongs to another project or episode, or the user lacks permission
- **THEN** no storyboard or ordering changes are committed

#### Scenario: Concurrent or repeated submission
- **WHEN** clients insert concurrently or replay the same request key
- **THEN** valid independent operations serialize without ambiguous ordering and a replay returns the original creation rather than creating a duplicate

### Requirement: Preserve copy and draft semantics
The system SHALL retain the existing copy field scope and DRAFT status without copying generation results, and SHALL preserve unrelated unsaved edits.

#### Scenario: Copy with current edits
- **WHEN** a user copies a storyboard with valid local edits
- **THEN** the copy uses the current editable payload and does not inherit selected output video or historical task state

### Requirement: Reliable navigation and compatibility
The system SHALL return the created identity, refresh affected navigation, and locate the new storyboard without invalidating unrelated draft state. Legacy creation without relative-position fields SHALL remain compatible.

#### Scenario: Insertion across page boundaries
- **WHEN** a successful insertion lies outside the loaded page
- **THEN** the client loads and locates the new ID and preserves the same order after reload

#### Scenario: Refresh failure after successful creation
- **WHEN** creation succeeds but the page refresh fails
- **THEN** the client reports that creation succeeded and offers reload, without submitting another creation

#### Scenario: Existing continuation bindings
- **WHEN** inserting changes which storyboard is adjacent
- **THEN** existing frozen source-video bindings remain unchanged and new adjacency queries use the updated ordering

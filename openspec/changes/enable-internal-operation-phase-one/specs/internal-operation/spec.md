## ADDED Requirements

### Requirement: Internal deployment disables public external flows
The system SHALL reject public registration, verification-code sending, online payment creation and WeChat/miniapp operations in internal mode, while retaining their implementation for restoration.

#### Scenario: Missing disabled service credentials
- **WHEN** internal mode is enabled without SMS, payment and CDN credentials, and required COS/CI/database/security configuration is provided
- **THEN** the backend starts and password login remains available
- **AND** disabled requests cannot cause external calls or successful fake responses

#### Scenario: Direct API access
- **WHEN** a caller directly invokes a disabled route through any security chain
- **THEN** the request is rejected regardless of frontend visibility

### Requirement: Administrator provisioning preserves identity and tenancy
The system SHALL permit only a platform administrator to create an account, using existing password encoding and auditing. Tenant creation SHALL be optional; when selected, account, tenant and owner membership SHALL be created atomically.

#### Scenario: Create account
- **WHEN** an administrator submits valid unique account data
- **THEN** only the account is created by default and the administrator session is unchanged
- **AND** no new allowance is automatically granted outside the administrator allocation path

#### Scenario: Optional independent tenant
- **WHEN** an administrator explicitly selects tenant creation during provisioning
- **THEN** the new account owns the tenant and all related writes roll back together on failure

#### Scenario: Duplicate or unauthorized provisioning
- **WHEN** provisioning is duplicated concurrently or attempted by an ordinary user
- **THEN** no duplicate user or orphan tenant is created and unauthorized changes are rejected

#### Scenario: First administrator on an empty database
- **WHEN** one initialization instance explicitly supplies one-time credentials, no platform administrator exists and the selected user does not exist
- **THEN** initialization atomically creates the initial account and role without an anonymous provisioning API
- **AND** subsequent starts never overwrite existing passwords

#### Scenario: Existing initial user or administrator
- **WHEN** no administrator exists but the selected user already exists
- **THEN** initialization grants only the role without replacing the password
- **AND** once an administrator exists the internal initialization path performs no further first-administrator creation or grants, including through legacy login bootstrap

### Requirement: Phone-based invitations require no SMS
The system SHALL use the phone number as an account and invitation identifier without claiming SMS ownership verification. Account provisioning SHALL remain restricted to administrators; invitation delivery SHALL use existing manual communication channels rather than SMS or automated messaging.

#### Scenario: Join an existing team
- **WHEN** an authorized inviter invites an administrator-provisioned account by phone number and that user signs in with a password and accepts
- **THEN** existing invitation validation creates a MEMBER relationship in the target team without creating another team or granting extra credits
- **AND** the invitation target survives login and no SMS call occurs

#### Scenario: Invitation for a phone number without an account
- **WHEN** an invitation exists for a phone number not yet provisioned
- **THEN** the UI explains that the administrator must create the account and no SMS will be sent
- **AND** the invitation can be accepted by the matching account after provisioning while valid, without restoring public registration

#### Scenario: Invitation link does not replace authentication
- **WHEN** a caller is unauthenticated, has a different phone number, or uses an expired, canceled or already accepted invitation
- **THEN** the existing authentication and invitation checks reject unauthorized acceptance without elevating roles or changing prior memberships

### Requirement: Minimal account password recovery
The system SHALL allow only authorized platform administrators to reset an account password with existing validation, CSRF protection and audit, and SHALL revoke the target account's existing sessions without exposing plaintext passwords.

#### Scenario: Administrative password reset
- **WHEN** an administrator resets a provisioned account password
- **THEN** the new password is encoded, old sessions are rejected and the operator is not logged in as the target account
- **AND** ordinary users cannot invoke this reset operation, including for accounts without team membership

### Requirement: Existing audited allocation and settlement remain intact
The system SHALL reuse administrator package grants, authenticator verification, idempotency and accounting without direct untracked balance changes.

#### Scenario: Duplicate grant and task settlement
- **WHEN** the same allocation is retried and a user executes successful or failed AI tasks
- **THEN** the allocation is credited once and reservation, settlement or refund follows existing accounting rules
- **AND** disabling payment does not disable subscription grants or task settlement

### Requirement: COS delivery retains private object authorization
The system SHALL issue private COS access URLs through shared media delivery code without requiring CDN credentials in COS mode.

#### Scenario: Media access and renewal
- **WHEN** an authorized user previews, plays, seeks or downloads an object
- **THEN** the public COS signed host is valid, expiry reflects credential lifetime and renewal works
- **AND** unauthorized tenants cannot obtain object URLs

#### Scenario: Short-lived COS credentials
- **WHEN** temporary credentials have a shorter lifetime than the requested URL duration
- **THEN** the system uses verified credential expiry to bound the URL and reported expiry, and can issue a valid new URL after credentials refresh
- **AND** renewal thresholds match the COS duration so repeated normal reads do not repeatedly write renewals

#### Scenario: Asynchronous model input
- **WHEN** an asynchronous AI task receives a signed input URL
- **THEN** its validity is selected for the task queue and read window rather than blindly inheriting a short browser URL lifetime

#### Scenario: CI processing without CDN
- **WHEN** a COS deployment submits image processing with an independent CI callback secret
- **THEN** callbacks remain authenticated and output metadata verification is retained

#### Scenario: Restore CDN mode
- **WHEN** delivery mode is restored to CDN with valid configuration
- **THEN** existing object keys and records remain usable without rewriting stored media

### Requirement: Changes remain reviewable and reversible
Implementation commits SHALL list actual added, modified and deleted files, verification and rollback conditions; each behavior change SHALL have a concise adjacent rationale comment.

#### Scenario: Review a completed batch
- **WHEN** a reviewer compares the commit body with git name-status and its diff
- **THEN** file changes agree, comments explain changed behavior, and unexecuted checks are clearly identified
- **AND** credentials and generated build artifacts are excluded

### Requirement: New deployments and migrations have distinct acceptance
The system SHALL be validated for new-deployment account, invitation, password recovery, allocation, COS and AI workflows. Existing-deployment migration SHALL additionally verify pending payments, historical media URLs, callback jobs and key compatibility before cutover.

#### Scenario: Existing payment cutover
- **WHEN** an existing deployment switches to internal operation
- **THEN** new payment initiation is stopped before existing transactions are reconciled and callback processing is retired
- **AND** passing new-deployment tests alone is insufficient evidence for migration readiness

-- Older non-archive workers could send DELETE without moving past DECLARED.
update ark_resource_operation
set status='UNKNOWN',error_code='LEGACY_DELETE_UNVERIFIED',updated_at=current_timestamp
where action='DELETE' and status='DECLARED' and archive_lifecycle_version is null;

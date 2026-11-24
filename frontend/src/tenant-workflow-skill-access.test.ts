import { describe, expect, it } from 'vitest';
import access from './access';

describe('team Skill role boundary', () => {
  const member = {
    currentUser: { userid: '1' },
    selectedTenant: {
      membership: { status: 'ACTIVE', memberType: 'MEMBER' },
      roles: ['MEMBER'],
    },
    tenantPermissions: ['MENU:AI_MANAGEMENT'],
  };
  it('allows members to read without granting editing or platform rights', () => {
    const result = access({ ...member, tenantPermissions: [] });
    expect(result.canViewAiManagement).toBe(true);
    expect(result.canViewTenantWorkflowSkills).toBe(true);
    expect(result.canManageTenantWorkflowSkills).toBe(false);
    expect(result.canEditWorkflowSkills).toBe(false);
    expect(access(member).canManageTenantWorkflowSkills).toBe(false);
  });
  it('allows only active owners or team admins to edit', () => {
    expect(
      access({
        ...member,
        selectedTenant: { ...member.selectedTenant, roles: ['ADMIN'] },
      }).canManageTenantWorkflowSkills,
    ).toBe(true);
    expect(
      access({
        ...member,
        selectedTenant: {
          membership: { status: 'ACTIVE', memberType: 'OWNER' },
        },
      }).canManageTenantWorkflowSkills,
    ).toBe(true);
    expect(
      access({
        ...member,
        bootstrap: { platform: { roles: ['PLATFORM_ADMIN'] } },
      }).canManageTenantWorkflowSkills,
    ).toBe(false);
    expect(
      access({
        ...member,
        selectedTenant: {
          membership: { status: 'REMOVED', memberType: 'OWNER' },
          roles: ['ADMIN'],
        },
      }).canManageTenantWorkflowSkills,
    ).toBe(false);
  });
});

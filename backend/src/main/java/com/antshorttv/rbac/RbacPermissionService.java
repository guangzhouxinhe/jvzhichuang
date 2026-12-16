package com.antshorttv.rbac;

import com.antshorttv.member.MemberType;
import com.antshorttv.member.MemberStatus;
import com.antshorttv.member.TenantMemberMapper;
import com.antshorttv.project.ProjectEntity;
import com.antshorttv.project.ProjectMapper;
import com.antshorttv.project.ProjectRolePermissionEntity;
import com.antshorttv.project.ProjectRolePermissionMapper;
import com.antshorttv.security.TenantContext;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class RbacPermissionService {

    private final RoleMapper roleMapper;
    private final TenantMemberMapper tenantMemberMapper;
    private final PermissionMapper permissionMapper;
    private final RolePermissionMapper rolePermissionMapper;
    private final MemberRoleMapper memberRoleMapper;
    private final ProjectMapper projectMapper;
    private final ProjectRolePermissionMapper projectRolePermissionMapper;

    public RbacPermissionService(
        RoleMapper roleMapper,
        PermissionMapper permissionMapper,
        RolePermissionMapper rolePermissionMapper,
        MemberRoleMapper memberRoleMapper,
        ProjectMapper projectMapper,
        ProjectRolePermissionMapper projectRolePermissionMapper,
        TenantMemberMapper tenantMemberMapper
    ) {
        this.roleMapper = roleMapper;
        this.tenantMemberMapper = tenantMemberMapper;
        this.permissionMapper = permissionMapper;
        this.rolePermissionMapper = rolePermissionMapper;
        this.memberRoleMapper = memberRoleMapper;
        this.projectMapper = projectMapper;
        this.projectRolePermissionMapper = projectRolePermissionMapper;
    }

    public boolean hasPermission(TenantContext context, String permissionCode) {
        return MenuAuthorization.allows(permissionCodes(context), permissionCode);
    }

    public boolean hasPermission(TenantContext context, String permissionCode, Long projectId) {
        return hasProjectPermission(context, projectId, permissionCode);
    }

    public boolean hasProjectPermission(TenantContext context, Long projectId, String permissionCode) {
        return MenuAuthorization.allows(projectPermissionCodes(context, projectId), permissionCode);
    }

    public Set<String> projectPermissionCodes(TenantContext context, Long projectId) {
        if (context == null || projectId == null) {
            return Set.of();
        }
        ProjectEntity project = projectMapper.selectByTenantIdAndId(context.tenantId(), projectId);
        if (project == null) {
            return Set.of();
        }
        if (!canAccessTeamProjects(context)) return Set.of();
        return permissionCodes(context);
    }

    // Team projects are shared; independent personal drafts retain their existing scope.
    public boolean canAccessTeamProjects(TenantContext context) {
        if (context == null) return false;
        if (context.isPlatformReader()) return true;
        var member = tenantMemberMapper.selectByTenantIdAndUserId(context.tenantId(), context.userId());
        return member != null && MemberStatus.ACTIVE.name().equals(member.getStatus());
    }

    // The caller must validate active project membership and role before using this lookup.
    public Set<String> projectRolePermissionCodes(Long tenantId, Long projectId, Long roleId) {
        List<ProjectRolePermissionEntity> rolePermissions = projectRolePermissionMapper.selectByRoleIds(
            tenantId,
            projectId,
            List.of(roleId)
        );
        List<Long> permissionIds = rolePermissions.stream()
            .map(permission -> permission.permissionId)
            .distinct()
            .toList();
        if (permissionIds.isEmpty()) {
            return Set.of();
        }
        return permissionMapper.selectBatchIds(permissionIds)
            .stream()
            .map(PermissionEntity::getCode)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public Set<String> permissionCodes(TenantContext context) {
        if (context == null) return Set.of();
        if (context.isPlatformReader()) return Set.of(MenuAuthorization.PLATFORM_TEAM_READ);
        if (MemberType.OWNER.name().equals(context.memberType())) {
            return RbacPermissions.ALL.stream()
                .map(RbacPermissionDefinition::code)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        }

        List<MemberRoleEntity> memberRoles = memberRoleMapper.selectByMemberId(context.memberId());
        List<Long> roleIds = memberRoles.stream().map(MemberRoleEntity::getRoleId).toList();
        if (roleIds.isEmpty()) {
            return Set.of();
        }

        Map<Long, RoleEntity> activeRoles = roleMapper.selectBatchIds(roleIds)
            .stream()
            .filter(role -> role != null
                && context.tenantId().equals(role.getTenantId())
                && role.getDeletedAt() == null
                && RoleStatus.ACTIVE.name().equals(role.getStatus()))
            .collect(Collectors.toMap(RoleEntity::getId, Function.identity()));
        if (activeRoles.isEmpty()) {
            return Set.of();
        }

        List<Long> permissionIds = rolePermissionMapper.selectByRoleIds(activeRoles.keySet())
            .stream()
            .map(RolePermissionEntity::getPermissionId)
            .distinct()
            .toList();
        if (permissionIds.isEmpty()) {
            return Set.of();
        }

        return permissionMapper.selectBatchIds(permissionIds)
            .stream()
            .map(PermissionEntity::getCode)
            .filter(MenuAuthorization.MENUS::contains)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public boolean canAccessAllProjects(TenantContext context) {
        if (context == null || context.isPlatformReader()) return false;
        if (MemberType.OWNER.name().equals(context.memberType())) return true;
        List<Long> roleIds = memberRoleMapper.selectByMemberId(context.memberId()).stream()
            .map(MemberRoleEntity::getRoleId).toList();
        return !roleIds.isEmpty() && roleMapper.selectBatchIds(roleIds).stream().anyMatch(role ->
            role != null && context.tenantId().equals(role.getTenantId()) && role.getDeletedAt() == null
                && RoleStatus.ACTIVE.name().equals(role.getStatus()) && Boolean.TRUE.equals(role.getProjectAccessAll()));
    }

    public Set<String> roleCodes(TenantContext context) {
        return memberRoleMapper.selectByMemberId(context.memberId()).stream()
            .map(MemberRoleEntity::getRoleId)
            .map(roleMapper::selectById)
            .filter(role -> role != null
                && context.tenantId().equals(role.getTenantId())
                && role.getDeletedAt() == null
                && RoleStatus.ACTIVE.name().equals(role.getStatus()))
            .map(RoleEntity::getCode)
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}

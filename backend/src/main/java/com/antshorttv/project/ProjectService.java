package com.antshorttv.project;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.common.MediaPage;
import com.antshorttv.member.MemberStatus;
import com.antshorttv.member.TenantMemberEntity;
import com.antshorttv.member.TenantMemberMapper;
import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.operationlog.OperationResult;
import com.antshorttv.script.ScriptEntity;
import com.antshorttv.script.ScriptMapper;
import com.antshorttv.script.ScriptVersionEntity;
import com.antshorttv.script.ScriptVersionMapper;
import com.antshorttv.script.ScriptAnalysisTaskService;
import com.antshorttv.rbac.PermissionEntity;
import com.antshorttv.rbac.PermissionMapper;
import com.antshorttv.rbac.PermissionType;
import com.antshorttv.rbac.RbacPermissionService;
import com.antshorttv.security.TenantContext;
import com.antshorttv.security.TenantContextResolver;
import com.antshorttv.user.UserEntity;
import com.antshorttv.user.UserMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.querycache.QueryResultCache queryCache = com.antshorttv.querycache.QueryResultCache.disabled();
    private static final List<DefaultProjectRole> DEFAULT_ROLES = List.of(
        new DefaultProjectRole("PROJECT_OWNER", "项目负责人", List.of("MENU:PROJECTS")),
        new DefaultProjectRole("WRITER", "编剧", List.of("MENU:PROJECTS")),
        new DefaultProjectRole("DIRECTOR", "导演", List.of("MENU:PROJECTS")),
        new DefaultProjectRole("PRODUCER", "制片", List.of("MENU:PROJECTS")),
        new DefaultProjectRole("MEMBER", "项目成员", List.of("MENU:PROJECTS"))
    );

    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.style.AssetArtStyleService artStyles;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.workflowagent.skill.AssetExtractionSkillService assetSkills;
    @org.springframework.beans.factory.annotation.Autowired
    private ProjectCosCleanup cosCleanup;
    @org.springframework.beans.factory.annotation.Autowired
    private ProjectMediaReferenceGuard mediaReferences;
    private final ProjectMapper projectMapper;
    private final ProjectMemberMapper projectMemberMapper;
    private final ProjectRoleMapper projectRoleMapper;
    private final ProjectRolePermissionMapper projectRolePermissionMapper;
    private final ProjectOperationLogMapper projectOperationLogMapper;
    private final TenantMemberMapper tenantMemberMapper;
    private final UserMapper userMapper;
    private final ScriptMapper scriptMapper;
    private final ScriptVersionMapper scriptVersionMapper;
    private final ScriptAnalysisTaskService scriptAnalysisTaskService;
    private final PermissionMapper permissionMapper;
    private final RbacPermissionService rbacPermissionService;
    private final TenantContextResolver tenantContextResolver;
    private final OperationLogService operationLogService;
    private final ProjectAccessResolver projectAccessResolver;
    private final ProjectCoverImageService coverImages;

    public ProjectService(
        ProjectMapper projectMapper,
        ProjectMemberMapper projectMemberMapper,
        ProjectRoleMapper projectRoleMapper,
        ProjectRolePermissionMapper projectRolePermissionMapper,
        ProjectOperationLogMapper projectOperationLogMapper,
        TenantMemberMapper tenantMemberMapper,
        UserMapper userMapper,
        ScriptMapper scriptMapper,
        ScriptVersionMapper scriptVersionMapper,
        ScriptAnalysisTaskService scriptAnalysisTaskService,
        PermissionMapper permissionMapper,
        RbacPermissionService rbacPermissionService,
        TenantContextResolver tenantContextResolver,
        OperationLogService operationLogService,
        ProjectAccessResolver projectAccessResolver,
        ProjectCoverImageService coverImages
    ) {
        this.projectMapper = projectMapper;
        this.projectMemberMapper = projectMemberMapper;
        this.projectRoleMapper = projectRoleMapper;
        this.projectRolePermissionMapper = projectRolePermissionMapper;
        this.projectOperationLogMapper = projectOperationLogMapper;
        this.tenantMemberMapper = tenantMemberMapper;
        this.userMapper = userMapper;
        this.scriptMapper = scriptMapper;
        this.scriptVersionMapper = scriptVersionMapper;
        this.scriptAnalysisTaskService = scriptAnalysisTaskService;
        this.permissionMapper = permissionMapper;
        this.rbacPermissionService = rbacPermissionService;
        this.tenantContextResolver = tenantContextResolver;
        this.operationLogService = operationLogService;
        this.projectAccessResolver = projectAccessResolver;
        this.coverImages = coverImages;
    }

    public MediaPage<ProjectResponse> list(Long tenantId, Integer current, Integer pageSize, String keyword,
        List<ProjectStatus> statuses) {
        MediaPage<ProjectAccessContext> page = projectAccessResolver.accessibleProjectPage(tenantId, current, pageSize, keyword, statuses);
        List<ProjectAccessContext> accesses = page.data();
        List<ProjectEntity> projects = accesses.stream().map(ProjectAccessContext::project).toList();
        if (projects.isEmpty()) {
            return new MediaPage<>(List.of(), page.current(), page.pageSize(), page.total());
        }
        Map<Long, UserEntity> owners = userMapper.selectBatchIds(
            projects.stream().map(project -> project.ownerId).filter(java.util.Objects::nonNull).distinct().toList()
        ).stream().collect(Collectors.toMap(UserEntity::getId, Function.identity()));
        Map<Long, Long> memberCounts = projectMemberMapper.selectActiveByProjectIds(
            tenantId,
            projects.stream().map(project -> project.id).toList()
        ).stream().collect(Collectors.groupingBy(member -> member.projectId, Collectors.counting()));
        Map<Long, BigDecimal> consumedPoints = projectMapper.selectConsumedPoints(
            tenantId,
            projects.stream().map(project -> project.id).toList()
        ).stream().collect(Collectors.toMap(ProjectMapper.ProjectPointUsage::projectId,
            ProjectMapper.ProjectPointUsage::consumedPoints));
        List<ProjectResponse> data = accesses
            .stream()
            .map(access -> toProjectResponse(
                access.project(),
                access,
                owners.get(access.project().ownerId),
                memberCounts.getOrDefault(access.project().id, 0L),
                consumedPoints.getOrDefault(access.project().id, BigDecimal.ZERO)
            ))
            .toList();
        return new MediaPage<>(data, page.current(), page.pageSize(), page.total());
    }

    @Transactional
    public ProjectResponse create(Long tenantId, CreateProjectRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        validateTenantMember(tenantId, request.ownerId());
        String code = normalizeCode(request.code());
        if (projectMapper.selectByTenantIdAndCode(tenantId, code) != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "项目编码已存在。");
        }

        LocalDateTime now = LocalDateTime.now();
        ProjectEntity project = new ProjectEntity();
        project.tenantId = tenantId;
        project.name = validateName(request.name());
        project.code = code;
        project.description = request.description();
        if (mediaReferences != null) mediaReferences.requireAvailable(request.coverUrl());
        coverImages.assign(project, request.coverUrl());
        project.coverSource = request.coverSource();
        project.ownerId = request.ownerId();
        project.status = ProjectStatus.NOT_STARTED.name();
        project.startDate = request.startDate();
        project.endDate = request.endDate();
        project.aspectRatio = request.aspectRatio();
        project.videoResolution = normalizeVideoResolution(request.videoResolution(), "720p");
        project.videoGenerateAudio = request.videoGenerateAudio() == null || request.videoGenerateAudio();
        project.videoWatermark = Boolean.TRUE.equals(request.videoWatermark());
        project.fileFormat = request.fileFormat();
        project.scriptType = request.scriptType();
        project.breakdownStrength = request.breakdownStrength();
        assetSkills.configureStoryboard(project, request.storyboardSkillVersion());
        project.assetExtractionSkillCode = assetSkills.validateAsset(tenantId, request.assetExtractionSkillCode(), true);
        artStyles.configure(project, request.visualStyleVersion(), request.visualStyleCode(), request.visualStyle());
        project.initialScriptContent = request.initialScriptContent();
        project.createdBy = context.userId();
        project.createdAt = now;
        project.updatedAt = now;
        projectMapper.insert(project);

        Map<String, ProjectRoleEntity> defaultRoles = createDefaultRoles(tenantId, project.id, context.userId(), now);
        addOwnerMember(tenantId, project.id, request.ownerId(), defaultRoles.get("PROJECT_OWNER").id, context.userId(), now);
        ScriptVersionEntity initialVersion = createInitialScriptIfNeeded(
            project,
            request.scriptName(),
            request.initialScriptContent(),
            context.userId(),
            now
        );
        if (initialVersion != null) {
            ScriptEntity initialScript = scriptMapper.selectById(initialVersion.getScriptId());
            try {
                scriptAnalysisTaskService.createInitialTaskIfAbsent(
                    tenantId,
                    project.id,
                    initialScript,
                    initialVersion,
                    context.userId(),
                    now
                );
            } catch (RuntimeException analysisException) {
                // Analysis is an asynchronous enhancement; project creation remains successful.
                recordProjectLog(
                    tenantId,
                    project.id,
                    context.userId(),
                    "SCRIPT_ANALYSIS_SCHEDULE_FAILED",
                    "SCRIPT_ANALYSIS",
                    initialVersion.getId(),
                    null,
                    analysisException.getMessage(),
                    servletRequest
                );
            }
        }
        recordProjectLog(tenantId, project.id, context.userId(), "PROJECT_CREATE", "PROJECT", project.id, null, project.name, servletRequest);
        operationLogService.record(context.userId(), tenantId, "CREATE_PROJECT", project.id, OperationResult.SUCCESS, servletRequest);
        return toProjectResponse(project, tenantId);
    }

    public ProjectResponse metadata(Long tenantId, Long id) {
        ProjectAccessContext access = projectAccessResolver.requireView(tenantId, id);
        ProjectEntity project = access.project();
        return toProjectResponse(project, access, userMapper.selectById(project.ownerId),
            projectMemberMapper.countActiveByProjectId(tenantId, id));
    }

    public ProjectResponse detail(Long tenantId, Long id) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProject(tenantId, id);
        return toProjectResponse(project, tenantId);
    }

    @Transactional
    public ProjectResponse update(Long tenantId, Long id, UpdateProjectRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProject(tenantId, id);
        validateWritable(project);
        String previousCover = project.coverUrl;
        if (request.storyboardSkillVersion() != null) assetSkills.configureStoryboard(project, request.storyboardSkillVersion());
        if (request.assetExtractionSkillCode() != null)
            project.assetExtractionSkillCode = assetSkills.validateAsset(tenantId, request.assetExtractionSkillCode(), true);
        project.name = validateName(request.name());
        project.description = request.description();
        if (Boolean.TRUE.equals(request.clearCover())) {
            coverImages.assign(project, null);
            project.coverSource = null;
        } else if (request.coverUrl() != null) {
            String source = ProjectCoverImageService.source(project, request.coverUrl());
            if (mediaReferences != null) mediaReferences.requireAvailable(source);
            coverImages.assign(project, source);
            if (project.coverUrl == null) project.coverSource = null;
            else if (request.coverSource() != null) project.coverSource = request.coverSource();
        }
        project.startDate = request.startDate();
        project.endDate = request.endDate();
        project.aspectRatio = request.aspectRatio();
        project.videoResolution = normalizeVideoResolution(request.videoResolution(), project.videoResolution);
        if (request.videoGenerateAudio() != null) {
            project.videoGenerateAudio = request.videoGenerateAudio();
        }
        if (request.videoWatermark() != null) {
            project.videoWatermark = request.videoWatermark();
        }
        project.fileFormat = request.fileFormat();
        project.scriptType = request.scriptType();
        project.breakdownStrength = request.breakdownStrength();
        artStyles.configure(project, request.visualStyleVersion(), request.visualStyleCode(), request.visualStyle());
        project.initialScriptContent = request.initialScriptContent();
        project.updatedAt = LocalDateTime.now();
        projectMapper.updateById(project);
        if (Boolean.TRUE.equals(request.clearCover()) || !java.util.Objects.equals(previousCover, project.coverUrl))
            projectMapper.replaceCover(project);
        else if (request.coverUrl() != null && request.coverSource() != null)
            projectMapper.updateCoverLabel(id, tenantId, request.coverSource());
        recordProjectLog(tenantId, id, context.userId(), "PROJECT_UPDATE", "PROJECT", id, null, project.name, servletRequest);
        return toProjectResponse(project, tenantId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long tenantId, Long id, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = lockProjectLifecycle(tenantId, id);
        if (!ProjectStatus.ARCHIVED.name().equals(project.status)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请先归档项目，再执行删除。");
        }
        if (projectMapper.countActiveExecutions(tenantId, id) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                "项目仍有 AI 任务正在排队或执行，请等待完成或先取消任务后再删除。");
        }
        project.deletedAt = LocalDateTime.now();
        advanceLifecycle(project, "SOFT_DELETE");
        cosCleanup.enqueue(project);
        recordProjectLog(tenantId, id, context.userId(), "PROJECT_DELETE", "PROJECT", id, null, project.name, servletRequest);
    }

    @Transactional
    public ProjectResponse updateStatus(Long tenantId, Long id, UpdateProjectStatusRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = lockProjectLifecycle(tenantId, id);
        ProjectStatus nextStatus = validateProjectStatus(request.status());
        if (ProjectStatus.ARCHIVED.name().equals(project.status)
            && nextStatus != ProjectStatus.ARCHIVED
            && !rbacPermissionService.hasPermission(context, "PROJECT:EDIT")) {
            throw new BusinessException(ErrorCode.PROJECT_ARCHIVED, "归档项目只能由租户级项目管理员恢复。");
        }
        if (nextStatus.name().equals(project.status)) return toProjectResponse(project, tenantId);
        project.status = nextStatus.name();
        advanceLifecycle(project, nextStatus == ProjectStatus.ARCHIVED ? "ARCHIVE" : null);
        recordProjectLog(tenantId, id, context.userId(), "PROJECT_STATUS_UPDATE", "PROJECT", id, null, project.status, servletRequest);
        return toProjectResponse(project, tenantId);
    }

    private ProjectEntity lockProjectLifecycle(Long tenantId, Long id) {
        ProjectEntity project = projectMapper.lockLifecycle(tenantId, id);
        if (project == null) throw new BusinessException(ErrorCode.PROJECT_NOT_FOUND, "项目不存在。");
        return project;
    }

    private void advanceLifecycle(ProjectEntity project, String cleanupReason) {
        project.updatedAt = LocalDateTime.now();
        project.lifecycleVersion++;
        if (projectMapper.updateLifecycle(project) != 1) throw new IllegalStateException("Project lifecycle update lost.");
        projectMapper.supersedeCleanupIntents(project);
        if (cleanupReason != null) projectMapper.insertCleanupIntent(project, cleanupReason);
    }

    @Transactional
    public ProjectResponse updateOwner(Long tenantId, Long id, UpdateProjectOwnerRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProject(tenantId, id);
        validateWritable(project);
        validateTenantMember(tenantId, request.ownerId());
        ProjectRoleEntity ownerRole = requireRoleByCode(tenantId, id, "PROJECT_OWNER");
        ProjectRoleEntity memberRole = requireRoleByCode(tenantId, id, "MEMBER");
        Long previousOwnerId = project.ownerId;
        ProjectMemberEntity member = projectMemberMapper.selectByProjectIdAndUserId(tenantId, id, request.ownerId());
        if (member == null) {
            addOwnerMember(tenantId, id, request.ownerId(), ownerRole.id, context.userId(), LocalDateTime.now());
        } else {
            member.roleId = ownerRole.id;
            member.status = ProjectMemberStatus.ACTIVE.name();
            member.updatedAt = LocalDateTime.now();
            projectMemberMapper.updateById(member);
        }
        if (!request.ownerId().equals(previousOwnerId)) {
            ProjectMemberEntity previousOwner = projectMemberMapper.selectActiveByProjectIdAndUserId(tenantId, id, previousOwnerId);
            if (previousOwner != null && ownerRole.id.equals(previousOwner.roleId)) {
                previousOwner.roleId = memberRole.id;
                previousOwner.updatedAt = LocalDateTime.now();
                projectMemberMapper.updateById(previousOwner);
            }
        }
        project.ownerId = request.ownerId();
        project.updatedAt = LocalDateTime.now();
        projectMapper.updateById(project);
        recordProjectLog(tenantId, id, context.userId(), "PROJECT_OWNER_UPDATE", "PROJECT", id, null, String.valueOf(request.ownerId()), servletRequest);
        return toProjectResponse(project, tenantId);
    }

    public List<ProjectMemberResponse> members(Long tenantId, Long projectId) {
        tenantContextResolver.requireActiveMember(tenantId);
        requireProject(tenantId, projectId);
        return projectMemberMapper.selectActiveByProjectId(tenantId, projectId)
            .stream()
            .map(member -> toMemberResponse(member, tenantId))
            .toList();
    }

    @Transactional
    public ProjectMemberResponse addMember(Long tenantId, Long projectId, AddProjectMemberRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProject(tenantId, projectId);
        validateWritable(project);
        validateTenantMember(tenantId, request.userId());
        ProjectRoleEntity role = request.roleId() == null
            ? requireRoleByCode(tenantId, projectId, "MEMBER")
            : requireRole(tenantId, projectId, request.roleId());
        ProjectMemberEntity existing = projectMemberMapper.selectByProjectIdAndUserId(tenantId, projectId, request.userId());
        if (existing != null && ProjectMemberStatus.ACTIVE.name().equals(existing.status)) {
            throw new BusinessException(ErrorCode.PROJECT_MEMBER_EXISTS, "项目成员已存在。");
        }
        LocalDateTime now = LocalDateTime.now();
        ProjectMemberEntity member = existing == null ? new ProjectMemberEntity() : existing;
        member.tenantId = tenantId;
        member.projectId = projectId;
        member.userId = request.userId();
        member.roleId = role.id;
        member.status = ProjectMemberStatus.ACTIVE.name();
        member.createdBy = context.userId();
        member.updatedAt = now;
        if (existing == null) {
            member.joinedAt = now;
            member.createdAt = now;
            projectMemberMapper.insert(member);
        } else {
            projectMemberMapper.updateById(member);
        }
        recordProjectLog(tenantId, projectId, context.userId(), "PROJECT_MEMBER_ADD", "PROJECT_MEMBER", member.id, null, String.valueOf(request.userId()), servletRequest);
        return toMemberResponse(member, tenantId);
    }

    @Transactional
    public void removeMember(Long tenantId, Long projectId, Long userId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProject(tenantId, projectId);
        validateWritable(project);
        ProjectMemberEntity member = requireProjectMember(tenantId, projectId, userId);
        member.status = ProjectMemberStatus.REMOVED.name();
        member.updatedAt = LocalDateTime.now();
        projectMemberMapper.updateById(member);
        recordProjectLog(tenantId, projectId, context.userId(), "PROJECT_MEMBER_REMOVE", "PROJECT_MEMBER", member.id, String.valueOf(userId), null, servletRequest);
    }

    @Transactional
    public ProjectMemberResponse updateMemberRole(Long tenantId, Long projectId, Long userId, UpdateProjectMemberRoleRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProject(tenantId, projectId);
        validateWritable(project);
        ProjectRoleEntity role = requireRole(tenantId, projectId, request.roleId());
        ProjectMemberEntity member = requireProjectMember(tenantId, projectId, userId);
        member.roleId = role.id;
        member.updatedAt = LocalDateTime.now();
        projectMemberMapper.updateById(member);
        recordProjectLog(tenantId, projectId, context.userId(), "PROJECT_MEMBER_ROLE_UPDATE", "PROJECT_MEMBER", member.id, null, String.valueOf(role.id), servletRequest);
        return toMemberResponse(member, tenantId);
    }

    public List<ProjectRoleResponse> roles(Long tenantId, Long projectId) {
        tenantContextResolver.requireActiveMember(tenantId);
        requireProject(tenantId, projectId);
        return projectRoleMapper.selectByProjectId(tenantId, projectId)
            .stream()
            .map(this::toRoleResponse)
            .toList();
    }

    @Transactional
    public ProjectRoleResponse createRole(Long tenantId, Long projectId, CreateProjectRoleRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProject(tenantId, projectId);
        validateWritable(project);
        String code = normalizeCode(request.code());
        if (projectRoleMapper.selectByProjectIdAndCode(tenantId, projectId, code) != null) {
            throw new BusinessException(ErrorCode.ROLE_NAME_DUPLICATE, "项目角色编码已存在。");
        }
        ProjectRoleEntity role = new ProjectRoleEntity();
        role.tenantId = tenantId;
        role.projectId = projectId;
        role.code = code;
        role.name = validateRoleName(request.name());
        role.description = request.description();
        role.isSystem = false;
        role.status = ProjectRoleStatus.ACTIVE.name();
        role.createdBy = context.userId();
        role.createdAt = LocalDateTime.now();
        role.updatedAt = role.createdAt;
        projectRoleMapper.insert(role);
        replaceRolePermissions(tenantId, projectId, role.id, request.permissionCodes());
        recordProjectLog(tenantId, projectId, context.userId(), "PROJECT_ROLE_CREATE", "PROJECT_ROLE", role.id, null, role.name, servletRequest);
        return toRoleResponse(role);
    }

    @Transactional
    public ProjectRoleResponse updateRole(Long tenantId, Long projectId, Long roleId, UpdateProjectRoleRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProject(tenantId, projectId);
        validateWritable(project);
        ProjectRoleEntity role = requireRole(tenantId, projectId, roleId);
        role.name = validateRoleName(request.name());
        role.description = request.description();
        role.status = request.status() == null ? role.status : validateProjectRoleStatus(request.status()).name();
        role.updatedAt = LocalDateTime.now();
        projectRoleMapper.updateById(role);
        if (request.permissionCodes() != null) {
            replaceRolePermissions(tenantId, projectId, roleId, request.permissionCodes());
        }
        recordProjectLog(tenantId, projectId, context.userId(), "PROJECT_ROLE_UPDATE", "PROJECT_ROLE", role.id, null, role.name, servletRequest);
        return toRoleResponse(role);
    }

    @Transactional
    public void deleteRole(Long tenantId, Long projectId, Long roleId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProject(tenantId, projectId);
        validateWritable(project);
        ProjectRoleEntity role = requireRole(tenantId, projectId, roleId);
        if (Boolean.TRUE.equals(role.isSystem)) {
            throw new BusinessException(ErrorCode.OWNER_ROLE_DELETE_BLOCKED, "系统项目角色不能删除。");
        }
        long memberCount = projectMemberMapper.countActiveByRoleId(tenantId, projectId, roleId);
        if (memberCount > 0) {
            throw new BusinessException(ErrorCode.ROLE_IN_USE, "当前项目角色已分配给 %d 名成员，请先完成角色调整。".formatted(memberCount));
        }
        projectRolePermissionMapper.deleteByRoleId(tenantId, projectId, roleId);
        projectRoleMapper.deleteById(roleId);
        recordProjectLog(tenantId, projectId, context.userId(), "PROJECT_ROLE_DELETE", "PROJECT_ROLE", role.id, role.name, null, servletRequest);
    }

    public List<ProjectRolePermissionResponse> rolePermissions(Long tenantId, Long projectId, Long roleId) {
        tenantContextResolver.requireActiveMember(tenantId);
        requireProject(tenantId, projectId);
        requireRole(tenantId, projectId, roleId);
        List<Long> permissionIds = projectRolePermissionMapper.selectByRoleIds(tenantId, projectId, List.of(roleId))
            .stream()
            .map(permission -> permission.permissionId)
            .distinct()
            .toList();
        if (permissionIds.isEmpty()) {
            return List.of();
        }
        return permissionMapper.selectBatchIds(permissionIds)
            .stream()
            .map(permission -> new ProjectRolePermissionResponse(
                permission.getId(),
                permission.getCode(),
                permission.getName(),
                permission.getResource(),
                permission.getAction()
            ))
            .toList();
    }

    @Transactional
    public List<ProjectRolePermissionResponse> updateRolePermissions(
        Long tenantId,
        Long projectId,
        Long roleId,
        UpdateProjectRolePermissionsRequest request,
        HttpServletRequest servletRequest
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProject(tenantId, projectId);
        validateWritable(project);
        requireRole(tenantId, projectId, roleId);
        replaceRolePermissions(tenantId, projectId, roleId, request.permissionCodes());
        recordProjectLog(tenantId, projectId, context.userId(), "PROJECT_ROLE_PERMISSION_UPDATE", "PROJECT_ROLE", roleId, null, String.valueOf(request.permissionCodes()), servletRequest);
        return rolePermissions(tenantId, projectId, roleId);
    }

    private Map<String, ProjectRoleEntity> createDefaultRoles(Long tenantId, Long projectId, Long createdBy, LocalDateTime now) {
        ensureProjectPermissions(now);
        Map<String, PermissionEntity> permissionsByCode = permissionMapper.selectByCodes(
            DEFAULT_ROLES.stream()
                .flatMap(role -> role.permissionCodes().stream())
                .distinct()
                .toList()
        ).stream().collect(Collectors.toMap(PermissionEntity::getCode, Function.identity()));
        Map<String, ProjectRoleEntity> roles = new LinkedHashMap<>();
        for (DefaultProjectRole defaultRole : DEFAULT_ROLES) {
            ProjectRoleEntity role = new ProjectRoleEntity();
            role.tenantId = tenantId;
            role.projectId = projectId;
            role.name = defaultRole.name();
            role.code = defaultRole.code();
            role.description = null;
            role.isSystem = true;
            role.status = ProjectRoleStatus.ACTIVE.name();
            role.createdBy = createdBy;
            role.createdAt = now;
            role.updatedAt = now;
            projectRoleMapper.insert(role);
            roles.put(role.code, role);
            for (String permissionCode : defaultRole.permissionCodes()) {
                PermissionEntity permission = permissionsByCode.get(permissionCode);
                if (permission != null) {
                    insertRolePermission(tenantId, projectId, role.id, permission.getId(), now);
                }
            }
        }
        return roles;
    }

    private void ensureProjectPermissions(LocalDateTime now) {
        List<ProjectPermissionSeed> seeds = List.of(
            new ProjectPermissionSeed("MENU:PROJECTS", "项目中心", "MENU_WORKSPACE", "PROJECTS")
        );
        for (ProjectPermissionSeed seed : seeds) {
            if (permissionMapper.selectByCode(seed.code()) != null) {
                continue;
            }
            PermissionEntity permission = new PermissionEntity();
            permission.setCode(seed.code());
            permission.setName(seed.name());
            permission.setType(PermissionType.MENU.name());
            permission.setResource(seed.resource());
            permission.setAction(seed.action());
            permission.setCreatedAt(now);
            permission.setUpdatedAt(now);
            try {
                permissionMapper.insert(permission);
            } catch (DuplicateKeyException ignored) {
            }
        }
    }

    private void replaceRolePermissions(Long tenantId, Long projectId, Long roleId, List<String> permissionCodes) {
        projectRolePermissionMapper.deleteByRoleId(tenantId, projectId, roleId);
        if (permissionCodes == null || permissionCodes.isEmpty()) {
            return;
        }
        List<PermissionEntity> permissions = permissionMapper.selectByCodes(permissionCodes);
        if (permissions.size() != permissionCodes.stream().distinct().count()) {
            throw new BusinessException(ErrorCode.PERMISSION_NOT_FOUND, "权限资源不存在。");
        }
        LocalDateTime now = LocalDateTime.now();
        for (PermissionEntity permission : permissions) {
            insertRolePermission(tenantId, projectId, roleId, permission.getId(), now);
        }
    }

    private void insertRolePermission(Long tenantId, Long projectId, Long roleId, Long permissionId, LocalDateTime now) {
        ProjectRolePermissionEntity entity = new ProjectRolePermissionEntity();
        entity.tenantId = tenantId;
        entity.projectId = projectId;
        entity.roleId = roleId;
        entity.permissionId = permissionId;
        entity.createdAt = now;
        try {
            projectRolePermissionMapper.insert(entity);
        } catch (DuplicateKeyException ignored) {
        }
    }

    private void addOwnerMember(Long tenantId, Long projectId, Long userId, Long roleId, Long createdBy, LocalDateTime now) {
        ProjectMemberEntity member = new ProjectMemberEntity();
        member.tenantId = tenantId;
        member.projectId = projectId;
        member.userId = userId;
        member.roleId = roleId;
        member.joinedAt = now;
        member.status = ProjectMemberStatus.ACTIVE.name();
        member.createdBy = createdBy;
        member.createdAt = now;
        member.updatedAt = now;
        projectMemberMapper.insert(member);
    }

    private ProjectEntity requireProject(Long tenantId, Long id) {
        ProjectEntity project = projectMapper.selectByTenantIdAndId(tenantId, id);
        if (project == null) {
            throw new BusinessException(ErrorCode.PROJECT_NOT_FOUND, "项目不存在。");
        }
        return project;
    }

    private ProjectRoleEntity requireRole(Long tenantId, Long projectId, Long roleId) {
        ProjectRoleEntity role = projectRoleMapper.selectByTenantProjectAndId(tenantId, projectId, roleId);
        if (role == null) {
            throw new BusinessException(ErrorCode.ROLE_NOT_FOUND, "项目角色不存在。");
        }
        return role;
    }

    private ProjectRoleEntity requireRoleByCode(Long tenantId, Long projectId, String code) {
        ProjectRoleEntity role = projectRoleMapper.selectByProjectIdAndCode(tenantId, projectId, code);
        if (role == null) {
            throw new BusinessException(ErrorCode.ROLE_NOT_FOUND, "项目角色不存在。");
        }
        return role;
    }

    private ProjectMemberEntity requireProjectMember(Long tenantId, Long projectId, Long userId) {
        ProjectMemberEntity member = projectMemberMapper.selectActiveByProjectIdAndUserId(tenantId, projectId, userId);
        if (member == null) {
            throw new BusinessException(ErrorCode.PROJECT_MEMBER_NOT_FOUND, "项目成员不存在。");
        }
        return member;
    }

    private void validateWritable(ProjectEntity project) {
        if (ProjectStatus.ARCHIVED.name().equals(project.status)) {
            throw new BusinessException(ErrorCode.PROJECT_ARCHIVED, "归档项目不允许执行该操作。");
        }
    }

    private void validateTenantMember(Long tenantId, Long userId) {
        TenantMemberEntity member = tenantMemberMapper.selectByTenantIdAndUserId(tenantId, userId);
        if (member == null || !MemberStatus.ACTIVE.name().equals(member.getStatus())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "用户必须是当前团队成员。");
        }
    }

    private ProjectResponse toProjectResponse(ProjectEntity project, Long tenantId) {
        ProjectAccessContext access = projectAccessResolver.requireView(tenantId, project.id);
        UserEntity owner = userMapper.selectById(project.ownerId);
        return toProjectResponse(project, access, owner, projectMemberMapper.countActiveByProjectId(tenantId, project.id));
    }

    private ProjectResponse toProjectResponse(
        ProjectEntity project,
        ProjectAccessContext access,
        UserEntity owner,
        long memberCount
    ) {
        return toProjectResponse(project, access, owner, memberCount, BigDecimal.ZERO);
    }

    private ProjectResponse toProjectResponse(
        ProjectEntity project,
        ProjectAccessContext access,
        UserEntity owner,
        long memberCount,
        BigDecimal consumedPoints
    ) {
        return new ProjectResponse(
            project.id,
            project.tenantId,
            project.name,
            project.code,
            project.description,
            ProjectCoverImageService.url(project),
            project.coverSource,
            ProjectCoverImageService.summaryStatus(project),
            project.ownerId,
            owner == null ? null : owner.getNickname(),
            project.status,
            project.startDate,
            project.endDate,
            project.aspectRatio,
            project.videoResolution == null ? "720p" : project.videoResolution,
            project.videoGenerateAudio == null || project.videoGenerateAudio,
            Boolean.TRUE.equals(project.videoWatermark),
            project.fileFormat,
            project.scriptType,
            project.breakdownStrength,
            project.storyboardTeamSkill == null || project.storyboardTeamSkill.isEmpty() ? StoryboardSkillVersion.resolve(project.storyboardSkillVersion).name() : project.storyboardTeamSkill,
            project.assetExtractionSkillCode == null ? com.antshorttv.workflowagent.skill.AssetExtractionSkillService.DEFAULT : project.assetExtractionSkillCode,
            project.visualStyle,
            project.visualStyleVersion == null ? "V1" : project.visualStyleVersion,
            project.visualStyleCode,
            project.initialScriptContent,
            memberCount,
            access.source(),
            access.projectRole() == null ? null : access.projectRole().code,
            access.projectRole() == null ? null : access.projectRole().name,
            access.effectivePermissions(),
            access.capabilities(),
            consumedPoints,
            project.createdAt,
            project.updatedAt
        );
    }

    private String normalizeVideoResolution(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback == null || fallback.isBlank() ? "720p" : fallback;
        }
        String normalized = value.trim().toLowerCase();
        if (!Set.of("480p", "720p", "1080p", "4k").contains(normalized)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "项目视频分辨率不受支持。");
        }
        return normalized;
    }

    private ProjectMemberResponse toMemberResponse(ProjectMemberEntity member, Long tenantId) {
        UserEntity user = userMapper.selectById(member.userId);
        ProjectRoleEntity role = member.roleId == null ? null : projectRoleMapper.selectByTenantProjectAndId(tenantId, member.projectId, member.roleId);
        return new ProjectMemberResponse(
            member.id,
            member.tenantId,
            member.projectId,
            member.userId,
            user == null ? null : user.getNickname(),
            user == null ? null : user.getMobile(),
            member.roleId,
            role == null ? null : role.name,
            role == null ? null : role.code,
            member.status,
            member.joinedAt
        );
    }

    private ProjectRoleResponse toRoleResponse(ProjectRoleEntity role) {
        return new ProjectRoleResponse(
            role.id,
            role.tenantId,
            role.projectId,
            role.name,
            role.code,
            role.description,
            role.isSystem,
            role.status,
            role.createdAt,
            role.updatedAt
        );
    }

    private void recordProjectLog(
        Long tenantId,
        Long projectId,
        Long userId,
        String operationType,
        String resourceType,
        Long resourceId,
        String beforeData,
        String afterData,
        HttpServletRequest request
    ) {
        ProjectOperationLogEntity log = new ProjectOperationLogEntity();
        log.tenantId = tenantId;
        log.projectId = projectId;
        log.userId = userId;
        log.operationType = operationType;
        log.resourceType = resourceType;
        log.resourceId = resourceId;
        log.beforeData = beforeData;
        log.afterData = afterData;
        log.ip = resolveIp(request);
        log.userAgent = request == null ? null : request.getHeader("User-Agent");
        log.createdAt = LocalDateTime.now();
        projectOperationLogMapper.insert(log);
    }

    private ScriptVersionEntity createInitialScriptIfNeeded(
        ProjectEntity project,
        String scriptName,
        String initialScriptContent,
        Long userId,
        LocalDateTime now
    ) {
        if (initialScriptContent == null || initialScriptContent.isBlank()) {
            return null;
        }

        String content = initialScriptContent.trim();

        ScriptEntity script = new ScriptEntity();
        script.setTenantId(project.tenantId);
        script.setProjectId(project.id);
        script.setTitle(scriptName == null || scriptName.isBlank() ? project.name : scriptName.trim());
        script.setSourceType("MANUAL_EDIT");
        script.setContent(content);
        script.setStatus("DRAFT");
        script.setCreatedBy(userId);
        script.setCreatedAt(now);
        script.setUpdatedAt(now);
        scriptMapper.insert(script);

        ScriptVersionEntity version = new ScriptVersionEntity();
        version.setTenantId(project.tenantId);
        version.setProjectId(project.id);
        version.setScriptId(script.getId());
        version.setVersionNo(1);
        version.setSourceType("MANUAL_EDIT");
        version.setInputSummary("项目创建初始剧本");
        version.setContent(content);
        version.setStatus("DRAFT");
        version.setCreatedBy(userId);
        version.setCreatedAt(now);
        scriptVersionMapper.insert(version);
        queryCache.invalidateProjectAfterCommit(version.getTenantId(),version.getProjectId(),
            com.antshorttv.querycache.QueryResultCache.Region.SCRIPT);

        script.setCurrentVersionId(version.getId());
        scriptMapper.updateById(script);
        return version;
    }

    private String resolveIp(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            return forwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private String validateName(String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.length() < 2 || name.length() > 200) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "项目名称需为2-200个字符。");
        }
        return name;
    }

    private String validateRoleName(String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.length() < 2 || name.length() > 100) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "项目角色名称需为2-100个字符。");
        }
        return name;
    }

    private String normalizeCode(String rawCode) {
        String code = rawCode == null ? "" : rawCode.trim().toUpperCase();
        if (!code.matches("[A-Z][A-Z0-9_]{1,49}")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "编码需为2-50位字母、数字或下划线。");
        }
        return code;
    }

    private ProjectStatus validateProjectStatus(String rawStatus) {
        try {
            return ProjectStatus.valueOf(rawStatus);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "项目状态不正确。");
        }
    }

    private ProjectRoleStatus validateProjectRoleStatus(String rawStatus) {
        try {
            return ProjectRoleStatus.valueOf(rawStatus);
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "项目角色状态不正确。");
        }
    }

    private record DefaultProjectRole(
        String code,
        String name,
        List<String> permissionCodes
    ) {
    }

    private record ProjectPermissionSeed(
        String code,
        String name,
        String resource,
        String action
    ) {
    }
}

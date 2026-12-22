package com.antshorttv.ai;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.operationlog.OperationResult;
import com.antshorttv.project.ProjectEntity;
import com.antshorttv.project.ProjectMapper;
import com.antshorttv.security.TenantContext;
import com.antshorttv.security.TenantContextResolver;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.util.List;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectAiConfigService {
    @org.springframework.beans.factory.annotation.Autowired private MemberAiSettings members;
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.project.ProjectAccessResolver access;
    @org.springframework.beans.factory.annotation.Autowired @org.springframework.context.annotation.Lazy
    private com.antshorttv.workflowagent.skill.AssetExtractionSkillService skills;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.querycache.QueryResultCache queryCache = com.antshorttv.querycache.QueryResultCache.disabled();
    private final TenantContextResolver tenantContextResolver;
    private final ProjectMapper projectMapper;
    private final ProjectAiConfigMapper projectAiConfigMapper;
    private final AiModelMapper aiModelMapper;
    private final AiModelRouter aiModelRouter;
    private final OperationLogService operationLogService;
    private final ObjectMapper objectMapper;

    public ProjectAiConfigService(
        TenantContextResolver tenantContextResolver,
        ProjectMapper projectMapper,
        ProjectAiConfigMapper projectAiConfigMapper,
        AiModelMapper aiModelMapper,
        AiModelRouter aiModelRouter,
        OperationLogService operationLogService,
        ObjectMapper objectMapper
    ) {
        this.tenantContextResolver = tenantContextResolver;
        this.projectMapper = projectMapper;
        this.projectAiConfigMapper = projectAiConfigMapper;
        this.aiModelMapper = aiModelMapper;
        this.aiModelRouter = aiModelRouter;
        this.operationLogService = operationLogService;
        this.objectMapper = objectMapper;
    }

    public ProjectAiModelsResponse availableModels(Long tenantId, Long projectId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProject(context, projectId);
        return queryCache.read(com.antshorttv.querycache.QueryResultCache.Region.MODELS,
            "public-options",ProjectAiModelsResponse.class,()->new ProjectAiModelsResponse(
                options("TEXT"),options("IMAGE"),options("VIDEO"),options("AUDIO")));
    }

    public ProjectAiConfigResponse config(Long tenantId, Long projectId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProject(context, projectId);
        ProjectAiConfigEntity config = findConfig(tenantId, projectId);
        if (config == null) {
            return new ProjectAiConfigResponse(projectId, defaultModelId("TEXT"), defaultModelId("IMAGE"), defaultModelId("VIDEO"), defaultModelId("AUDIO"));
        }
        return response(config);
    }

    @Transactional
    public ProjectAiConfigResponse save(Long tenantId, Long projectId, ProjectAiConfigRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProject(context, projectId);
        validateModel(request.textModelId(), "TEXT");
        validateModel(request.imageModelId(), "IMAGE");
        validateModel(request.videoModelId(), "VIDEO");
        validateModel(request.audioModelId(), "AUDIO");
        LocalDateTime now = LocalDateTime.now();
        ProjectAiConfigEntity config = findConfig(tenantId, projectId);
        if (config == null) {
            config = new ProjectAiConfigEntity();
            config.setTenantId(tenantId);
            config.setProjectId(projectId);
            config.setCreatedAt(now);
        }
        config.setTextModelId(request.textModelId());
        config.setImageModelId(request.imageModelId());
        config.setVideoModelId(request.videoModelId());
        config.setAudioModelId(request.audioModelId());
        config.setUpdatedAt(now);
        if (config.getId() == null) {
            projectAiConfigMapper.insert(config);
        } else {
            projectAiConfigMapper.updateById(config);
        }
        operationLogService.record(context.userId(), tenantId, "SAVE_PROJECT_AI_CONFIG", projectId, OperationResult.SUCCESS, servletRequest);
        return response(config);
    }

    public Long productionModel(Long tenant, Long project, String type) {
        return productionModel(tenant, project, tenantContextResolver.requireActiveMember(tenant).userId(), type);
    }

    public Long productionModel(Long tenant, Long project, Long user, String type) {
        Long personal = members.get(tenant,project,user).model(type);
        return personal != null ? personal : resolveModelId(tenant,project,type);
    }

    public String storyboardSkill(Long tenant, Long project, Long user) {
        String skill = members.get(tenant,project,user).skill();
        if (skill != null) return skill;
        var defaults = projectMapper.selectByTenantIdAndId(tenant,project);
        return defaults.storyboardTeamSkill != null && !defaults.storyboardTeamSkill.isBlank()
            ? defaults.storyboardTeamSkill : com.antshorttv.project.StoryboardSkillVersion.resolve(defaults.storyboardSkillVersion).name();
    }

    java.util.Map<String,Object> personal(Long tenant, Long project) {
        access.requireView(tenant,project);
        Long user = tenantContextResolver.requireActiveMember(tenant).userId();
        var choice = members.get(tenant,project,user);
        var effective = new MemberAiSettings.Choice(
            choice.textModelId()!=null ? choice.textModelId() : resolveModelId(tenant,project,"TEXT"),
            choice.imageModelId()!=null ? choice.imageModelId() : resolveModelId(tenant,project,"IMAGE"),
            choice.videoModelId()!=null ? choice.videoModelId() : resolveModelId(tenant,project,"VIDEO"),
            choice.audioModelId()!=null ? choice.audioModelId() : resolveModelId(tenant,project,"AUDIO"),
            storyboardSkill(tenant,project,user));
        return java.util.Map.of("overrides",choice,"effective",effective,"skills",skills.options(tenant,true),
            "models",availableModels(tenant,project));
    }

    @Transactional
    public java.util.Map<String,Object> savePersonal(Long tenant, Long project, MemberAiSettings.Choice choice) {
        access.requireView(tenant,project);
        Long user = tenantContextResolver.requireActiveMember(tenant).userId();
        var old = members.get(tenant,project,user);
        for (String type : List.of("TEXT","IMAGE","VIDEO","AUDIO")) {
            if (!java.util.Objects.equals(choice.model(type),old.model(type))) validateModel(choice.model(type),type);
        }
        if (choice.skill()!=null && !choice.skill().equals(old.skill())) {
            var detached = new ProjectEntity();
            detached.tenantId = tenant;
            skills.configureStoryboard(detached,choice.skill());
        }
        members.put(tenant,project,user,choice);
        return personal(tenant,project);
    }

    public Long resolveModelId(Long tenantId, Long projectId, String serviceType) {
        ProjectAiConfigEntity config = findConfig(tenantId, projectId);
        Long configured = switch (serviceType) {
            case "TEXT" -> config == null ? null : config.getTextModelId();
            case "IMAGE" -> config == null ? null : config.getImageModelId();
            case "VIDEO" -> config == null ? null : config.getVideoModelId();
            case "AUDIO", "VOICE" -> config == null ? null : config.getAudioModelId();
            default -> null;
        };
        if (configured != null) {
            return configured;
        }
        return defaultModelId(serviceType);
    }

    private List<ProjectModelOptionResponse> options(String serviceType) {
        return aiModelMapper.selectList(new LambdaQueryWrapper<AiModelEntity>()
                .eq(AiModelEntity::getServiceType, serviceType)
                .eq(AiModelEntity::getStatus, "ENABLED")
                .orderByDesc(AiModelEntity::getSort)
                .orderByDesc(AiModelEntity::getId))
            .stream()
            .filter(this::modelAvailable)
            .map(model -> new ProjectModelOptionResponse(
                model.getId(), model.getName(), model.getDescription(), safeConstraints(model)))
            .toList();
    }

    private JsonNode safeConstraints(AiModelEntity model) {
        if (!"VIDEO".equals(model.getServiceType())
            || model.getConfigJson() == null || model.getConfigJson().isBlank()) {
            return null;
        }
        try {
            JsonNode constraints = objectMapper.readTree(model.getConfigJson()).path("videoGeneration");
            return constraints.isObject() ? constraints.deepCopy() : null;
        } catch (Exception exception) {
            return null;
        }
    }

    private void validateModel(Long modelId, String serviceType) {
        if (modelId == null) {
            return;
        }
        aiModelRouter.route(modelId, serviceType);
    }

    private Long defaultModelId(String serviceType) {
        AiModelEntity model = aiModelMapper.selectOne(new LambdaQueryWrapper<AiModelEntity>()
            .eq(AiModelEntity::getServiceType, serviceType)
            .eq(AiModelEntity::getStatus, "ENABLED")
            .eq(AiModelEntity::getIsDefault, true)
            .orderByDesc(AiModelEntity::getSort)
            .last("limit 1"));
        return model == null || !modelAvailable(model) ? null : model.getId();
    }

    private boolean modelAvailable(AiModelEntity model) {
        try {
            aiModelRouter.route(model.getId(), model.getServiceType());
            return true;
        } catch (AiGatewayException exception) {
            return false;
        }
    }

    private ProjectEntity requireProject(TenantContext context, Long projectId) {
        ProjectEntity project = projectMapper.selectByTenantIdAndId(context.tenantId(), projectId);
        if (project == null) {
            throw new BusinessException(ErrorCode.PROJECT_NOT_FOUND, "项目不存在。");
        }
        return project;
    }

    private ProjectAiConfigEntity findConfig(Long tenantId, Long projectId) {
        return projectAiConfigMapper.selectOne(new LambdaQueryWrapper<ProjectAiConfigEntity>()
            .eq(ProjectAiConfigEntity::getTenantId, tenantId)
            .eq(ProjectAiConfigEntity::getProjectId, projectId)
            .last("limit 1"));
    }

    private ProjectAiConfigResponse response(ProjectAiConfigEntity config) {
        return new ProjectAiConfigResponse(
            config.getProjectId(),
            config.getTextModelId(),
            config.getImageModelId(),
            config.getVideoModelId(),
            config.getAudioModelId()
        );
    }
}

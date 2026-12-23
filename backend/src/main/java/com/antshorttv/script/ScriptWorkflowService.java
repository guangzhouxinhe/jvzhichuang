package com.antshorttv.script;

import com.antshorttv.ai.AiBusinessScene;
import com.antshorttv.ai.AiInvocationRequest;
import com.antshorttv.ai.AiInvocationResult;
import com.antshorttv.ai.AiInvocationService;
import com.antshorttv.ai.AiTextResponse;
import com.antshorttv.ai.ProjectAiConfigService;
import com.antshorttv.execution.AiExecutionResponse;
import com.antshorttv.execution.AiExecutionAttemptEntity;
import com.antshorttv.execution.AiExecutionAttemptMapper;
import com.antshorttv.execution.AiExecutionClaimLostException;
import com.antshorttv.execution.AiExecutionContext;
import com.antshorttv.execution.AiExecutionStatus;
import com.antshorttv.execution.AiExecutionTaskEntity;
import com.antshorttv.execution.AiExecutionTaskMapper;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.common.MediaPage;
import com.antshorttv.project.ProjectEntity;
import com.antshorttv.project.ProjectMapper;
import com.antshorttv.project.ProjectAccessResolver;
import com.antshorttv.project.ProjectAccessContext;
import com.antshorttv.material.MaterialFileAccessService;
import com.antshorttv.points.TeamPointService;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.security.TenantContext;
import com.antshorttv.security.TenantContextResolver;
import com.antshorttv.workflowagent.agent.EpisodeSplittingAgentBootstrap;
import com.antshorttv.workflowagent.run.WorkflowAgentRunInput;
import com.antshorttv.workflowagent.run.WorkflowAgentRunResult;
import com.antshorttv.workflowagent.run.WorkflowAgentRunner;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Service
public class ScriptWorkflowService {
    @Autowired private com.antshorttv.style.AssetArtStyleService artStyles;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.querycache.QueryResultCache queryCache = com.antshorttv.querycache.QueryResultCache.disabled();
    @org.springframework.beans.factory.annotation.Autowired private AssetNormalizationService assetNormalization;
    @org.springframework.beans.factory.annotation.Autowired private AssetNormalizationGuard normalizationGuard;
    @org.springframework.beans.factory.annotation.Autowired private AssetNameService assetNameService;
    @org.springframework.beans.factory.annotation.Autowired private AssetExtractionCoordination normalizationCoordination;
    @Autowired private AssetDeletionService assetDeletionService;
    @Autowired private StoryboardPromptCompiler storyboardPromptCompiler;
    @Autowired private com.antshorttv.material.ProjectAudioService projectAudioService;

    public AiExecutionResponse submitAssetNormalization(Long tenantId,Long projectId,HttpServletRequest request) {
        TenantContext context=tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context,projectId);
        requirePermission(context,"ELEMENT:AI_EXTRACT",projectId);
        ScriptEntity script=requireScript(tenantId,projectId);
        return submitOperation(context,projectId,AiBusinessScene.SCRIPT_CHARACTER_SCENE_RECOGNITION,
            "ASSET_NORMALIZATION",script.getId(),script.getCurrentVersionId(),Map.of(),request);
    }

    public Map<String,Object> assetNormalizationStatus(Long tenantId,Long projectId) {
        TenantContext context=tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context,projectId);
        requirePermission(context,"ELEMENT:VIEW",projectId);
        return normalizationGuard.status(tenantId,projectId);
    }

    ScriptAiOperationExecutionResult executeAssetNormalizationOperation(ScriptAiOperationEntity operation,AiExecutionContext c) {
        normalizationCoordination.acquire(operation.scriptId,c);
        var result=assetNormalization.normalize(operation.scriptId,operation.scriptVersionId,c);
        return new ScriptAiOperationExecutionResult("ASSET_NORMALIZATION",result.snapshotId(),List.of(),result.calls());
    }
    @Autowired(required = false)
    private ScriptGlobalUnderstandingRepository globalUnderstandingRepository;

    @Autowired
    private ScriptEpisodeService scriptEpisodeService;
    @Autowired
    private ScriptEpisodeSummaryRepository scriptEpisodeSummaryRepository;
    @Autowired
    private WorkflowAgentRunner workflowAgentRunner;
    @Autowired
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Autowired(required = false)
    private StoryboardAgentAdapter storyboardAgentAdapter;
    @Autowired(required = false)
    private ScopedAssetReextractionService scopedAssetReextractionService;
    @Autowired
    private StoryboardAssetReferenceRepository storyboardAssetReferenceRepository;

    private final ProjectAccessResolver projectAccessResolver;
    private final ProjectPermissionGuard projectPermissionGuard;
    private final ProjectMapper projectMapper;
    private final TenantContextResolver tenantContextResolver;
    private final ScriptMapper scriptMapper;
    private final ScriptVersionMapper scriptVersionMapper;
    private final ScriptAnalysisTaskMapper scriptAnalysisTaskMapper;
    private final ScriptAnalysisStageMapper scriptAnalysisStageMapper;
    private final ScriptAnalysisResultMapper scriptAnalysisResultMapper;
    private final ScriptAnalysisTaskService scriptAnalysisTaskService;
    private final ScriptAnalysisExecutionCoordinator scriptAnalysisExecutionCoordinator;
    private final ProjectAiConfigService projectAiConfigService;
    private final AiInvocationService aiInvocationService;
    private final MaterialFileAccessService materialFileAccessService;
    private final TeamPointService teamPointService;
    private final AssetVisualVariantService assetVisualVariantService;
    private final AssetVisualBindingService assetVisualBindingService;
    private final EpisodeAwareVisualResolver episodeAwareVisualResolver;
    private final ScriptAiOperationService scriptAiOperationService;
    private final AiExecutionAttemptMapper executionAttemptMapper;
    private final AiExecutionTaskMapper executionTaskMapper;
    private final TransactionTemplate transactionTemplate;
    private final JdbcTemplate jdbcTemplate;

    public ScriptWorkflowService(
        ProjectAccessResolver projectAccessResolver,
        ProjectPermissionGuard projectPermissionGuard,
        ProjectMapper projectMapper,
        TenantContextResolver tenantContextResolver,
        ScriptMapper scriptMapper,
        ScriptVersionMapper scriptVersionMapper,
        ScriptAnalysisTaskMapper scriptAnalysisTaskMapper,
        ScriptAnalysisStageMapper scriptAnalysisStageMapper,
        ScriptAnalysisResultMapper scriptAnalysisResultMapper,
        ScriptAnalysisTaskService scriptAnalysisTaskService,
        ScriptAnalysisExecutionCoordinator scriptAnalysisExecutionCoordinator,
        ProjectAiConfigService projectAiConfigService,
        AiInvocationService aiInvocationService,
        MaterialFileAccessService materialFileAccessService,
        TeamPointService teamPointService,
        AssetVisualVariantService assetVisualVariantService,
        AssetVisualBindingService assetVisualBindingService,
        EpisodeAwareVisualResolver episodeAwareVisualResolver,
        ScriptAiOperationService scriptAiOperationService,
        AiExecutionAttemptMapper executionAttemptMapper,
        AiExecutionTaskMapper executionTaskMapper,
        PlatformTransactionManager transactionManager,
        JdbcTemplate jdbcTemplate
    ) {
        this.projectAccessResolver = projectAccessResolver;
        this.projectPermissionGuard = projectPermissionGuard;
        this.projectMapper = projectMapper;
        this.tenantContextResolver = tenantContextResolver;
        this.scriptMapper = scriptMapper;
        this.scriptVersionMapper = scriptVersionMapper;
        this.scriptAnalysisTaskMapper = scriptAnalysisTaskMapper;
        this.scriptAnalysisStageMapper = scriptAnalysisStageMapper;
        this.scriptAnalysisResultMapper = scriptAnalysisResultMapper;
        this.scriptAnalysisTaskService = scriptAnalysisTaskService;
        this.scriptAnalysisExecutionCoordinator = scriptAnalysisExecutionCoordinator;
        this.projectAiConfigService = projectAiConfigService;
        this.aiInvocationService = aiInvocationService;
        this.materialFileAccessService = materialFileAccessService;
        this.teamPointService = teamPointService;
        this.assetVisualVariantService = assetVisualVariantService;
        this.assetVisualBindingService = assetVisualBindingService;
        this.episodeAwareVisualResolver = episodeAwareVisualResolver;
        this.scriptAiOperationService = scriptAiOperationService;
        this.executionAttemptMapper = executionAttemptMapper;
        this.executionTaskMapper = executionTaskMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.jdbcTemplate = jdbcTemplate;
    }

    public ScriptAiOperationExecutionResult executeGenerateOperation(
        ScriptAiOperationEntity operation,
        GenerateScriptRequest request,
        AiExecutionContext executionContext
    ) {
        ScriptVersionEntity completed = scriptVersionMapper.selectByExecutionId(executionContext.task().id);
        if (completed != null) {
            return new ScriptAiOperationExecutionResult("SCRIPT_VERSION", completed.getId(), List.of());
        }
        ProjectEntity project = projectMapper.selectByTenantIdAndId(operation.tenantId, operation.projectId);
        if (project == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "项目不存在。");
        }
        String title = resolveTitle(project, request);
        AiInvocationResult<AiTextResponse> invocation = invokeTextForExecution(
            executionContext,
            AiBusinessScene.SCRIPT_GENERATE,
            request.storyIdea(),
            buildScriptContent(title, request)
        );
        ScriptVersionEntity version = transactionTemplate.execute(status -> {
            requireActiveExecutionClaim(executionContext);
            ScriptVersionEntity raced = scriptVersionMapper.selectByExecutionId(executionContext.task().id);
            if (raced != null) {
                return raced;
            }
            LocalDateTime now = LocalDateTime.now();
            ScriptEntity script = scriptMapper.selectCurrentByProject(operation.tenantId, operation.projectId);
            if (script == null) {
                script = new ScriptEntity();
                script.setTenantId(operation.tenantId);
                script.setProjectId(operation.projectId);
                script.setCreatedBy(operation.createdBy);
                script.setCreatedAt(now);
            }
            script.setTitle(title);
            script.setSourceType("AI_GENERATE");
            script.setContent(invocation.content());
            script.setStatus("DRAFT");
            script.setUpdatedAt(now);
            if (script.getId() == null) {
                scriptMapper.insert(script);
            } else {
                scriptMapper.updateById(script);
            }

            ScriptVersionEntity created = new ScriptVersionEntity();
            created.setTenantId(operation.tenantId);
            created.setProjectId(operation.projectId);
            created.setScriptId(script.getId());
            created.setVersionNo(scriptVersionMapper.countByScript(operation.tenantId, script.getId()).intValue() + 1);
            created.setSourceType("AI_GENERATE");
            created.setInputSummary(request.storyIdea());
            created.setContent(invocation.content());
            created.setAiCallLogId(invocation.aiCallLogId());
            created.setExecutionId(executionContext.task().id);
            created.setStatus("DRAFT");
            created.setCreatedBy(operation.createdBy);
            created.setCreatedAt(now);
            scriptVersionMapper.insert(created);
            queryCache.invalidateProjectAfterCommit(created.getTenantId(),created.getProjectId(),
                com.antshorttv.querycache.QueryResultCache.Region.SCRIPT);
            reconcileEpisodes(script, created);
            script.setCurrentVersionId(created.getId());
            scriptMapper.updateById(script);
            markOperationResult(operation, "SCRIPT_VERSION", created.getId());
            return created;
        });
        return new ScriptAiOperationExecutionResult("SCRIPT_VERSION", version.getId(), List.of(invocation));
    }

    public ScriptAiOperationExecutionResult executeRewriteOperation(
        ScriptAiOperationEntity operation,
        RewriteScriptRequest request,
        AiExecutionContext executionContext
    ) {
        if (operation.resultId != null) {
            return new ScriptAiOperationExecutionResult(operation.resultType, operation.resultId, List.of());
        }
        ScriptEntity script = scriptMapper.selectById(operation.scriptId);
        if (script == null || !operation.tenantId.equals(script.getTenantId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "剧本不存在。");
        }
        String requirement = blankToNull(request.requirement());
        AiInvocationResult<AiTextResponse> invocation = invokeAgentTextForExecution(
            executionContext,
            AiBusinessScene.SCRIPT_REWRITE,
            request.rewriteType().trim(),
            Map.of(
                "scriptContent", script.getContent(),
                "rewriteRequirement", requirement == null ? "保持原剧情核心" : requirement
            )
        );
        ScriptVersionEntity version = transactionTemplate.execute(status -> {
            requireActiveExecutionClaim(executionContext);
            ScriptVersionEntity raced = scriptVersionMapper.selectByExecutionId(executionContext.task().id);
            if (raced != null) {
                return raced;
            }
            LocalDateTime now = LocalDateTime.now();
            script.setSourceType("AI_REWRITE");
            script.setContent(invocation.content());
            script.setStatus("DRAFT");
            script.setUpdatedAt(now);
            scriptMapper.updateById(script);
            TenantContext owner = new TenantContext(operation.createdBy, operation.tenantId, null, null);
            ScriptVersionEntity created = createVersion(
                owner,
                operation.projectId,
                script.getId(),
                "AI_REWRITE",
                request.rewriteType().trim(),
                invocation.content(),
                invocation.aiCallLogId(),
                now
            );
            created.setExecutionId(executionContext.task().id);
            scriptVersionMapper.updateById(created);
            queryCache.invalidateProjectAfterCommit(created.getTenantId(),created.getProjectId(),
                com.antshorttv.querycache.QueryResultCache.Region.SCRIPT);
            script.setCurrentVersionId(created.getId());
            scriptMapper.updateById(script);
            markOperationResult(operation, "SCRIPT_VERSION", created.getId());
            return created;
        });
        return new ScriptAiOperationExecutionResult("SCRIPT_VERSION", version.getId(), List.of(invocation));
    }

    public ScriptAiOperationExecutionResult executeStoryboardOperation(
        ScriptAiOperationEntity operation,
        StoryboardBreakdownRequest request,
        AiExecutionContext executionContext
    ) {
        if (operation.resultId != null) {
            return new ScriptAiOperationExecutionResult(operation.resultType, operation.resultId, List.of());
        }
        if (storyboardAgentAdapter == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "分镜 Workflow Agent 尚未启用。");
        }
        requireActiveExecutionClaim(executionContext);
        StoryboardAgentAdapter.Execution agent = storyboardAgentAdapter.execute(
            operation, request.episodeId(), executionContext,
            Boolean.TRUE.equals(request.overwriteMaterials()), Boolean.TRUE.equals(request.overwritePrompts()));
        markOperationResult(operation, "STORYBOARD_SET", request.episodeId());
        return new ScriptAiOperationExecutionResult(
            "STORYBOARD_SET", request.episodeId(), List.of(), agent.modelCalls());
    }


    public ScriptAiOperationExecutionResult executeScopedAssetReextractionOperation(
        ScriptAiOperationEntity operation,
        ScopedAssetReextractionRequest request,
        AiExecutionContext executionContext
    ) {
        if (scopedAssetReextractionService == null) {
            throw new IllegalStateException("资产重提取服务不可用。");
        }
        return scopedAssetReextractionService.execute(operation, request, executionContext);
    }

    public ScriptAiOperationExecutionResult executePromptOperation(
        ScriptAiOperationEntity operation,
        GeneratePromptRequest request,
        AiExecutionContext executionContext
    ) {
        if (operation.resultId != null) {
            return new ScriptAiOperationExecutionResult(operation.resultType, operation.resultId, List.of());
        }
        String targetType = normalizePromptTarget(request.targetType());
        String artRules = artStyles.rules(operation.artStyleSnapshot, targetType);
        List<String> scopes = com.antshorttv.style.AssetArtStyleService.backfillScopes(targetType, artRules);
        Map<String, AiInvocationResult<AiTextResponse>> generated = new LinkedHashMap<>();
        for (String scope : scopes) {
            PromptBackfillTarget target = promptBackfillTarget(operation.tenantId, operation.projectId, scope);
            if (target.empty()) continue;
            String rules = artStyles.rules(operation.artStyleSnapshot, scope);
            generated.put(scope, invokeTextForExecution(executionContext, AiBusinessScene.PROMPT_GENERATE,
                scope, target.request() + rules, scopes.size() > 1 ? scope : null));
        }
        transactionTemplate.executeWithoutResult(status -> {
            requireActiveExecutionClaim(executionContext);
            generated.forEach((scope, invocation) -> applyGeneratedPrompts(
                operation.tenantId, operation.projectId, scope, invocation.content()));
            markOperationResult(operation, "SCRIPT_PROMPTS", operation.projectId);
        });
        return new ScriptAiOperationExecutionResult("SCRIPT_PROMPTS", operation.projectId, List.copyOf(generated.values()));
    }

    private AiInvocationResult<AiTextResponse> invokeAgentTextForExecution(
        AiExecutionContext context,
        AiBusinessScene scene,
        String requestSummary,
        Map<String, Object> variables
    ) {
        AiExecutionTaskEntity execution = context.task();
        AiExecutionAttemptEntity attempt = executionAttemptMapper.selectById(context.claim().attemptId());
        return aiInvocationService.invokeText(AiInvocationRequest.text()
            .tenantId(execution.tenantId)
            .userId(execution.userId)
            .projectId(execution.projectId)
            .taskId(execution.businessId)
            .modelId(execution.requestedModelId)
            .scene(scene)
            .traceId(execution.traceId)
            .executionId(execution.id)
            .attemptId(context.claim().attemptId())
            .executionVersion(execution.executionVersion)
            .phase(context.claim().phase())
            .idempotencyKey(attempt.idempotencyKey)
            .requestSummary(requestSummary)
            .promptTemplateId(scene.promptTemplateId())
            .templateVariables(variables)
            .build());
    }

    private void markOperationResult(ScriptAiOperationEntity operation, String resultType, Long resultId) {
        operation.resultType = resultType;
        operation.resultId = resultId;
        operation.updatedAt = LocalDateTime.now();
        scriptAiOperationService.updateResult(operation);
    }

    private AiInvocationResult<AiTextResponse> invokeTextForExecution(
        AiExecutionContext context,
        AiBusinessScene scene,
        String requestSummary,
        String prompt
    ) {
        return invokeTextForExecution(context, scene, requestSummary, prompt, null);
    }

    private AiInvocationResult<AiTextResponse> invokeTextForExecution(
        AiExecutionContext context, AiBusinessScene scene, String requestSummary,
        String prompt, String invocationKeySuffix
    ) {
        AiExecutionTaskEntity execution = context.task();
        AiExecutionAttemptEntity attempt = executionAttemptMapper.selectById(context.claim().attemptId());
        return aiInvocationService.invokeText(AiInvocationRequest.text()
            .tenantId(execution.tenantId)
            .userId(execution.userId)
            .projectId(execution.projectId)
            .taskId(execution.businessId)
            .modelId(execution.requestedModelId)
            .scene(scene)
            .traceId(execution.traceId)
            .executionId(execution.id)
            .attemptId(context.claim().attemptId())
            .executionVersion(execution.executionVersion)
            .phase(context.claim().phase())
            .idempotencyKey(invocationKeySuffix == null ? attempt.idempotencyKey
                : attempt.idempotencyKey + ":" + invocationKeySuffix)
            .requestSummary(requestSummary)
            .userPrompt(prompt)
            .build());
    }

    private void requireActiveExecutionClaim(AiExecutionContext context) {
        AiExecutionTaskEntity latest = executionTaskMapper.selectById(context.task().id);
        if (latest == null
            || !AiExecutionStatus.RUNNING.name().equals(latest.status)
            || !context.claim().claimToken().equals(latest.claimToken)) {
            throw new AiExecutionClaimLostException(context.task().id);
        }
    }

    public AiExecutionResponse submitGenerate(
        Long tenantId,
        Long projectId,
        GenerateScriptRequest request,
        HttpServletRequest servletRequest
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "SCRIPT:AI_GENERATE", projectId);
        return submitOperation(context, projectId, AiBusinessScene.SCRIPT_GENERATE, "SCRIPT_GENERATE", null, null, request, servletRequest);
    }

    public AiExecutionResponse submitRewrite(
        Long tenantId,
        Long projectId,
        RewriteScriptRequest request,
        HttpServletRequest servletRequest
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "SCRIPT:AI_REWRITE", projectId);
        ScriptEntity script = requireScript(tenantId, projectId);
        return submitOperation(context, projectId, AiBusinessScene.SCRIPT_REWRITE, "SCRIPT_REWRITE", script.getId(), script.getCurrentVersionId(), request, servletRequest);
    }


    public AiExecutionResponse submitStoryboardBreakdown(
        Long tenantId,
        Long projectId,
        StoryboardBreakdownRequest request,
        HttpServletRequest servletRequest
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "STORYBOARD:AI_BREAKDOWN", projectId);
        ScriptEntity script = requireScript(tenantId, projectId);
        Integer episodeCount = jdbcTemplate.queryForObject("""
            select count(*) from script_episode
             where id = ? and tenant_id = ? and project_id = ? and script_id = ?
               and status = 'ACTIVE' and retired_at is null
            """, Integer.class, request.episodeId(), tenantId, projectId, script.getId());
        if (episodeCount == null || episodeCount != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择当前项目的一集有效剧集。");
        }
        return submitOperation(context, projectId, AiBusinessScene.STORYBOARD_BREAKDOWN, "STORYBOARD_BREAKDOWN", script.getId(), script.getCurrentVersionId(), request, servletRequest);
    }

    public ScopedAssetReextractionService.AssetReextractionPreflight assetReextractionPreflight(
        Long tenantId,
        Long projectId,
        String targetType
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:AI_EXTRACT", projectId);
        if (scopedAssetReextractionService == null) throw new IllegalStateException("资产重提取服务不可用。");
        return scopedAssetReextractionService.preflight(tenantId, projectId,
            requireScript(tenantId, projectId).getId(), parseAssetScope(targetType));
    }

    public AiExecutionResponse submitScopedAssetReextraction(
        Long tenantId,
        Long projectId,
        ScopedAssetReextractionRequest request,
        HttpServletRequest servletRequest
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:AI_EXTRACT", projectId);
        ScriptEntity script = requireScript(tenantId, projectId);
        parseAssetScope(request.targetType());
        parseAssetPromptPolicy(request.promptPolicy());
        return submitOperation(context, projectId, AiBusinessScene.SCOPED_ASSET_REEXTRACTION,
            "SCOPED_ASSET_REEXTRACTION", script.getId(), script.getCurrentVersionId(), request, servletRequest);
    }

    public AiExecutionResponse submitPromptGeneration(
        Long tenantId,
        Long projectId,
        GeneratePromptRequest request,
        HttpServletRequest servletRequest
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "PROMPT:AI_GENERATE", projectId);
        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        return submitOperation(
            context,
            projectId,
            AiBusinessScene.PROMPT_GENERATE,
            "PROMPT_GENERATE",
            script == null ? null : script.getId(),
            script == null ? null : script.getCurrentVersionId(),
            request,
            servletRequest
        );
    }

    private AiExecutionResponse submitOperation(
        TenantContext context,
        Long projectId,
        AiBusinessScene scene,
        String operationType,
        Long scriptId,
        Long scriptVersionId,
        Object input,
        HttpServletRequest request
    ) {
        return scriptAiOperationService.submit(
            context,
            projectId,
            scene,
            operationType,
            scriptId,
            scriptVersionId,
            input,
            requestHeaderOrUuid(request, "Idempotency-Key"),
            requestHeaderOrUuid(request, "X-Trace-Id")
        );
    }

    private String requestHeaderOrUuid(HttpServletRequest request, String name) {
        String value = request.getHeader(name);
        return value == null || value.isBlank() ? UUID.randomUUID().toString() : value.trim();
    }


    public ScriptPageWorkspaceResponse scriptPageWorkspace(Long tenantId, Long projectId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        List<ScriptVersionSummaryResponse> versions = script == null ? List.of()
            : queryCache.read(com.antshorttv.querycache.QueryResultCache.Region.SCRIPT,
                com.antshorttv.querycache.QueryResultCache.Scope.project(tenantId,projectId),List.of("versions",tenantId,projectId,script.getId()),
                new com.fasterxml.jackson.core.type.TypeReference<List<ScriptVersionSummaryResponse>>() {},
                ()->scriptVersionMapper.selectByScript(tenantId,script.getId()).stream()
                    .map(ScriptVersionSummaryResponse::from).toList());
        List<ScriptEpisodeNavigation> navigation = script == null ? List.of()
            : queryCache.read(com.antshorttv.querycache.QueryResultCache.Region.SCRIPT,
                com.antshorttv.querycache.QueryResultCache.Scope.project(tenantId,projectId),List.of("navigation",tenantId,projectId,script.getId()),
                new com.fasterxml.jackson.core.type.TypeReference<List<ScriptEpisodeNavigation>>() {},
                ()->scriptEpisodeService.currentEpisodeNavigation(tenantId,projectId,script.getId()));
        if (navigation.isEmpty()) {
            navigation = ScriptEpisodeParser.parse(script == null ? null : script.getContent()).stream()
                .map(item -> new ScriptEpisodeNavigation(item.episodeId(), item.episodeNo(), item.title(), item.summary(),
                    item.contentFingerprint(), item.generatedByRunId(), item.formalSummary()))
                .toList();
        }
        return new ScriptPageWorkspaceResponse(projectId, ScriptPageScriptResponse.from(script), versions,
            navigation.stream().map(ScriptEpisodeSummaryResponse::from).toList(),
            new EpisodeSplitWarnings().inspect(script == null ? null : script.getContent(),
                navigation.stream().map(ScriptEpisodeNavigation::withoutContent).toList()),
            analysis(tenantId, projectId, script), script == null || globalUnderstandingRepository == null ? null
                : globalUnderstandingRepository.findCurrent(tenantId, script.getId())
                    .map(ScriptGlobalUnderstandingResponse::from).orElse(null));
    }

    public ScriptVersionResponse scriptVersion(Long tenantId, Long projectId, Long versionId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        ScriptVersionEntity version = scriptVersionMapper.selectById(versionId);
        if (version == null || !tenantId.equals(version.getTenantId()) || !projectId.equals(version.getProjectId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "剧本版本不存在。");
        }
        return ScriptVersionResponse.from(version);
    }

    public ScriptEpisodeResponse scriptEpisode(Long tenantId, Long projectId, Long episodeId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        ScriptEpisodeResponse episode = scriptEpisodeService.currentEpisode(tenantId, projectId, episodeId);
        if (episode == null) throw new BusinessException(ErrorCode.NOT_FOUND, "剧集不存在。");
        return episode;
    }

    public ScriptResponse scriptContent(Long tenantId, Long projectId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        return ScriptResponse.from(scriptMapper.selectCurrentByProject(tenantId, projectId));
    }

    public AssetSettingsSummaryResponse assetSettingsSummary(Long tenantId, Long projectId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        Long scriptId = jdbcTemplate.queryForList("""
            select id from script where tenant_id = ? and project_id = ? and deleted_at is null
             order by updated_at desc limit 1
            """, Long.class, tenantId, projectId).stream().findFirst().orElse(null);
        var episodeNos = jdbcTemplate.queryForList("""
            select distinct episode_no from script_episode where tenant_id=? and project_id=? and script_id=?
              and status='ACTIVE' and retired_at is null order by episode_no
            """, Integer.class, tenantId, projectId, scriptId);
        var visuals = new SummaryVisuals();
        jdbcTemplate.query("""
            select distinct v.asset_type, v.asset_id, e.episode_no
              from asset_visual_variant_episode b
              join asset_visual_variant v on v.id=b.variant_id and v.tenant_id=b.tenant_id
                and v.project_id=b.project_id and v.asset_type=b.asset_type and v.asset_id=b.asset_id
                and v.deleted_at is null
              join script_episode e on e.id=b.episode_id and e.tenant_id=b.tenant_id and e.project_id=b.project_id
             where b.tenant_id=? and b.project_id=? and e.script_id=? and e.status='ACTIVE' and e.retired_at is null
               and b.binding_status='ACTIVE' and b.retired_at is null order by e.episode_no
            """, rs -> {
                var key = rs.getString("asset_type") + ":" + rs.getLong("asset_id");
                visuals.episodes.computeIfAbsent(key, k -> new java.util.ArrayList<>()).add(rs.getInt("episode_no"));
            }, tenantId, projectId, scriptId);
        jdbcTemplate.query("""
            select asset_type, asset_id, id, name, current_image_result_id from asset_visual_variant
             where tenant_id=? and project_id=? and deleted_at is null and is_primary=true
               and generation_status='COMPLETED' and current_image_result_id is not null and current_image_url <> ''
            """, rs -> {
                var key = rs.getString("asset_type") + ":" + rs.getLong("asset_id");
                visuals.images.put(key, new AssetPrimaryImage(rs.getLong("id"), rs.getString("name"),
                    mainImageThumbnailUrl(projectId, rs.getLong("current_image_result_id"))));
            }, tenantId, projectId);
        return new AssetSettingsSummaryResponse(projectId, episodeNos,
            characterSummaries(tenantId, projectId, scriptId, visuals), sceneSummaries(tenantId, projectId, scriptId, visuals),
            propSummaries(tenantId, projectId, scriptId, visuals));
    }

    private static class SummaryVisuals {
        final Map<String, List<Integer>> episodes = new LinkedHashMap<>();
        final Map<String, AssetPrimaryImage> images = new LinkedHashMap<>();

        AssetVisualSummary summary(String type, java.sql.ResultSet rs) throws java.sql.SQLException {
            String key = type + ":" + rs.getLong("id");
            var numbers = episodes.getOrDefault(key, List.of());
            return new AssetVisualSummary(rs.getInt("variant_count"), numbers.size(), numbers, images.get(key));
        }
    }

    public AssetVisualWorkspace assetVisualWorkspace(Long tenantId, Long projectId, String assetType, Long assetId) {
        return assetVisualWorkspace(tenantId, projectId, assetType, assetId, null, null, null);
    }

    public AssetVisualWorkspace assetVisualWorkspace(Long tenantId, Long projectId, String assetType, Long assetId,
        Integer current, Integer pageSize, Long selectedVariantId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectAccessContext access = requireProjectAccessContext(context, projectId);
        requirePermission(access, "ELEMENT:VIEW");
        return buildAssetVisualWorkspace(tenantId, projectId, normalizeElementType(assetType), assetId,
            current, pageSize, selectedVariantId);
    }

    public StoryboardWorkspacePageResponse storyboardWorkspace(Long tenantId, Long projectId, Integer episodeNo,
        Integer current, Integer pageSize) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        int safeCurrent = current == null || current < 1 ? 1 : current;
        int safePageSize = pageSize == null || pageSize < 1 ? 20 : Math.min(pageSize, 100);
        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        List<ScriptEpisodeNavigation> navigation = script == null ? List.of()
            : scriptEpisodeService.currentEpisodeNavigation(tenantId, projectId, script.getId());
        if (navigation.isEmpty()) {
            navigation = ScriptEpisodeParser.parse(script == null ? null : script.getContent()).stream()
                .map(item -> new ScriptEpisodeNavigation(item.episodeId(), item.episodeNo(), item.title(), item.summary(),
                    item.contentFingerprint(), item.generatedByRunId(), item.formalSummary()))
                .toList();
        }
        int selectedEpisode = episodeNo == null ? navigation.stream().findFirst().map(ScriptEpisodeNavigation::episodeNo)
            .orElse(1) : episodeNo;
        List<StoryboardNavigationResponse> storyboardNavigation = jdbcTemplate.query("""
            select s.id, s.shot_no, coalesce(s.storyboard_no, s.shot_no) storyboard_no,
                   (nullif(trim(s.current_video_url), '') is not null or exists (
                     select 1 from ai_video_result r join ai_video_task t on t.id = r.task_id
                       and t.tenant_id = r.tenant_id and t.project_id = r.project_id and t.deleted_at is null
                      where r.storyboard_id = s.id and r.tenant_id = s.tenant_id and r.project_id = s.project_id
                        and r.status = 'ACTIVE'
                   )) has_video
              from storyboard s where s.tenant_id = ? and s.project_id = ? and s.episode_no = ? and s.deleted_at is null
             order by s.shot_no, s.id
            """, (rs, rowNum) -> new StoryboardNavigationResponse(rs.getLong("id"), rs.getInt("shot_no"),
                rs.getInt("storyboard_no"), rs.getBoolean("has_video")), tenantId, projectId, selectedEpisode);
        List<StoryboardResponse> storyboards = storyboardPage(tenantId, projectId, selectedEpisode,
            safePageSize, (safeCurrent - 1) * safePageSize);
        return new StoryboardWorkspacePageResponse(projectId,
            navigation.stream().map(ScriptEpisodeSummaryResponse::from).toList(), selectedEpisode, safeCurrent,
            safePageSize, (long) storyboardNavigation.size(), storyboards, storyboardNavigation);
    }


    public ScriptAnalysisTaskResponse currentAnalysis(Long tenantId, Long projectId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProjectAccess(context, projectId);
        return queryCache.read(com.antshorttv.querycache.QueryResultCache.Region.ANALYSIS,
            com.antshorttv.querycache.QueryResultCache.Scope.project(tenantId,projectId),List.of(tenantId,project.id),ScriptAnalysisTaskResponse.class,()->{
                ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId,project.id);
                return analysis(tenantId,projectId,script);
            });
    }

    @Transactional
    public AiExecutionResponse retryAnalysis(Long tenantId, Long projectId, String stageCode) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "AI_SERVICE:USE", projectId);
        ScriptAnalysisTaskEntity task = scriptAnalysisTaskService.retryStage(tenantId, projectId, stageCode);
        return scriptAnalysisExecutionCoordinator.retry(task);
    }

    @Transactional
    public AiExecutionResponse reanalyze(Long tenantId, Long projectId, Long expectedModelId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "AI_SERVICE:USE", projectId);
        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        if (script == null || script.getCurrentVersionId() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前项目暂无可重新分析的剧本版本。");
        }
        return reanalyzeVersion(tenantId, projectId, script.getCurrentVersionId(), context, expectedModelId);
    }

    @Transactional
    public AiExecutionResponse reanalyzeVersion(Long tenantId, Long projectId, Long versionId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "AI_SERVICE:USE", projectId);
        return reanalyzeVersion(tenantId, projectId, versionId, context, null);
    }

    private AiExecutionResponse reanalyzeVersion(
        Long tenantId,
        Long projectId,
        Long versionId,
        TenantContext context,
        Long expectedModelId
    ) {
        ScriptVersionEntity version = scriptVersionMapper.selectById(versionId);
        if (version == null || !tenantId.equals(version.getTenantId()) || !projectId.equals(version.getProjectId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "剧本版本不存在。");
        }
        ScriptEntity script = scriptMapper.selectById(version.getScriptId());
        if (script == null || !tenantId.equals(script.getTenantId()) || !projectId.equals(script.getProjectId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "剧本不存在。");
        }
        ScriptAnalysisTaskEntity task = scriptAnalysisTaskService.createManualTask(
            tenantId,
            projectId,
            script,
            version,
            context.userId(),
            LocalDateTime.now()
        );
        if (task == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前剧本内容为空，无法重新分析。");
        }
        return scriptAnalysisExecutionCoordinator.submitManual(task, expectedModelId);
    }

    private ScriptAnalysisTaskResponse analysis(Long tenantId, Long projectId, ScriptEntity script) {
        if (script == null || script.getCurrentVersionId() == null) {
            return null;
        }
        ScriptAnalysisTaskEntity task = scriptAnalysisTaskMapper.selectLatestByVersion(
            tenantId,
            projectId,
            script.getCurrentVersionId()
        );
        return task == null ? null : analysisResponse(task);
    }

    private ScriptAnalysisTaskResponse analysisResponse(ScriptAnalysisTaskEntity task) {
        List<ScriptAnalysisStageEntity> stages = scriptAnalysisStageMapper.selectByTask(task.getId());
        Map<Long, ScriptAnalysisResultEntity> results = scriptAnalysisResultMapper.selectLatestByStageIds(
            stages.stream().map(ScriptAnalysisStageEntity::getId).toList());
        if (results == null) results = Map.of();
        Map<Long, Long> agentRuns = latestAgentRuns(stages);
        Map<Long, Map<String, Object>> fanoutSnapshots = latestFanoutSnapshots(stages);
        Map<Long, List<EpisodeFanoutUnitResponse>> fanoutUnits = fanoutUnitsBySnapshot(fanoutSnapshots);
        Map<Long, CacheUsageResponse> fanoutCache = fanoutCacheBySnapshot(fanoutSnapshots);
        Map<Long, TimingUsageResponse> fanoutTiming = fanoutTimingBySnapshot(fanoutSnapshots);
        Map<Long, EpisodeSplitProgressResponse> splitProgress = splitProgressByRun(stages, agentRuns);
        Map<Long, EpisodeFanoutProgressResponse> fanouts = new LinkedHashMap<>();
        for (ScriptAnalysisStageEntity stage : stages) {
            EpisodeFanoutProgressResponse fanout = fanoutProgress(
                fanoutSnapshots.get(stage.getId()), fanoutUnits, fanoutCache, fanoutTiming);
            if (fanout != null) fanouts.put(stage.getId(), fanout);
        }
        return ScriptAnalysisTaskResponse.from(
            task, stages, results, agentRuns, fanouts, splitProgress,
            episodePipelineStatuses(task, stages, fanouts));
    }

    private Map<Long, Long> latestAgentRuns(List<ScriptAnalysisStageEntity> stages) {
        List<Long> stageIds = stages.stream().map(ScriptAnalysisStageEntity::getId).toList();
        if (stageIds.isEmpty()) return Map.of();
        String placeholders = stageIds.stream().map(item -> "?").collect(java.util.stream.Collectors.joining(", "));
        Map<Long, Long> latest = new LinkedHashMap<>();
        jdbcTemplate.queryForList("""
            select analysis_stage_id, id from ai_workflow_agent_run
             where analysis_stage_id in (%s)
             order by analysis_stage_id, created_at desc, id desc
            """.formatted(placeholders), stageIds.toArray()).forEach(row -> latest.putIfAbsent(
                longNumber(row.get("analysis_stage_id")), longNumber(row.get("id"))));
        return latest;
    }

    private Map<Long, Map<String, Object>> latestFanoutSnapshots(List<ScriptAnalysisStageEntity> stages) {
        List<Long> stageIds = stages.stream().map(ScriptAnalysisStageEntity::getId).toList();
        if (stageIds.isEmpty()) return Map.of();
        String placeholders = stageIds.stream().map(item -> "?").collect(java.util.stream.Collectors.joining(", "));
        Map<Long, Map<String, Object>> latest = new LinkedHashMap<>();
        jdbcTemplate.queryForList("""
            select id, stage_id, status, total_units, completed_units, failed_units, episode_set_hash
              from script_analysis_fanout_snapshot
             where stage_id in (%s)
             order by stage_id, attempt_no desc, id desc
            """.formatted(placeholders), stageIds.toArray()).forEach(row -> latest.putIfAbsent(
                longNumber(row.get("stage_id")), row));
        return latest;
    }

    private EpisodeFanoutProgressResponse fanoutProgress(
        Map<String, Object> snapshot,
        Map<Long, List<EpisodeFanoutUnitResponse>> unitsBySnapshot,
        Map<Long, CacheUsageResponse> cacheBySnapshot,
        Map<Long, TimingUsageResponse> timingBySnapshot
    ) {
        if (snapshot == null) return null;
        long snapshotId = ((Number) snapshot.get("id")).longValue();
        List<EpisodeFanoutUnitResponse> units = unitsBySnapshot.getOrDefault(snapshotId, List.of());
        EpisodeFanoutUnitResponse current = units.stream()
            .filter(unit -> "RUNNING".equals(unit.status())).findFirst().orElse(null);
        String status = String.valueOf(snapshot.get("status"));
        CacheUsageResponse cache = cacheBySnapshot.getOrDefault(snapshotId, CacheUsageAggregator.aggregate(List.of()));
        TimingUsageResponse timing = timingBySnapshot.getOrDefault(snapshotId,
            new TimingUsageResponse(null, null, null, null, null, null));
        return new EpisodeFanoutProgressResponse(
            snapshotId, status,
            ((Number) snapshot.get("total_units")).intValue(),
            ((Number) snapshot.get("completed_units")).intValue(),
            ((Number) snapshot.get("failed_units")).intValue(),
            current == null ? null : current.episodeId(),
            current == null ? null : current.episodeKey(),
            units.stream().anyMatch(unit -> "FAILED".equals(unit.status())
                || "PENDING".equals(unit.status()) || "STALE".equals(unit.status())),
            "STALE".equals(status), units, cache, timing);
    }

    private Map<Long, List<EpisodeFanoutUnitResponse>> fanoutUnitsBySnapshot(
        Map<Long, Map<String, Object>> snapshots
    ) {
        List<Long> snapshotIds = snapshots.values().stream().map(row -> longNumber(row.get("id"))).toList();
        if (snapshotIds.isEmpty()) return Map.of();
        Map<Long, List<EpisodeFanoutUnitResponse>> result = new LinkedHashMap<>();
        jdbcTemplate.queryForList("""
            select snapshot_id, episode_id, episode_key, status, child_run_id, error_code, error_message
              from script_analysis_fanout_unit where snapshot_id in (%s) order by snapshot_id, id
            """.formatted(placeholders(snapshotIds)), snapshotIds.toArray()).forEach(row ->
            result.computeIfAbsent(longNumber(row.get("snapshot_id")), ignored -> new java.util.ArrayList<>()).add(
                new EpisodeFanoutUnitResponse(
                    longNumber(row.get("episode_id")), String.valueOf(row.get("episode_key")),
                    String.valueOf(row.get("status")), nullableLong(row.get("child_run_id")),
                    string(row.get("error_code")), string(row.get("error_message"))
                )));
        return result;
    }

    private Map<Long, CacheUsageResponse> fanoutCacheBySnapshot(Map<Long, Map<String, Object>> snapshots) {
        List<Long> snapshotIds = snapshots.values().stream().map(row -> longNumber(row.get("id"))).toList();
        if (snapshotIds.isEmpty()) return Map.of();
        Map<Long, List<CacheUsageAggregator.Call>> calls = new LinkedHashMap<>();
        jdbcTemplate.queryForList("""
            select unit.snapshot_id, log.prompt_tokens, log.cached_input_tokens
              from script_analysis_fanout_unit unit
              join ai_workflow_agent_run_step step on step.run_id = unit.child_run_id and step.step_type = 'MODEL'
              join ai_call_log log on log.id = step.ai_call_log_id
             where unit.snapshot_id in (%s)
            """.formatted(placeholders(snapshotIds)), snapshotIds.toArray()).forEach(row ->
            calls.computeIfAbsent(longNumber(row.get("snapshot_id")), ignored -> new java.util.ArrayList<>()).add(
                new CacheUsageAggregator.Call((Integer) row.get("prompt_tokens"),
                    (Integer) row.get("cached_input_tokens"))));
        Map<Long, CacheUsageResponse> result = new LinkedHashMap<>();
        snapshotIds.forEach(id -> result.put(id, CacheUsageAggregator.aggregate(calls.getOrDefault(id, List.of()))));
        return result;
    }

    private Map<Long, TimingUsageResponse> fanoutTimingBySnapshot(Map<Long, Map<String, Object>> snapshots) {
        List<Long> snapshotIds = snapshots.values().stream().map(row -> longNumber(row.get("id"))).toList();
        if (snapshotIds.isEmpty()) return Map.of();
        Map<Long, Long> queueMs = new LinkedHashMap<>();
        jdbcTemplate.queryForList("""
            select snapshot.id snapshot_id, execution.created_at, execution.started_at
              from script_analysis_fanout_snapshot snapshot
              join script_analysis_task task on task.id = snapshot.task_id
              left join ai_execution_task execution on execution.id = task.execution_id
             where snapshot.id in (%s)
            """.formatted(placeholders(snapshotIds)), snapshotIds.toArray()).forEach(row ->
            queueMs.put(longNumber(row.get("snapshot_id")), millis(row.get("created_at"), row.get("started_at"))));
        Map<Long, List<Map<String, Object>>> rowsBySnapshot = new LinkedHashMap<>();
        jdbcTemplate.queryForList("""
            select unit.snapshot_id, unit.id, unit.started_at unit_started, unit.finished_at unit_finished,
                   min(case when step.step_type='MODEL' then step.started_at end) first_model_started,
                   max(case when step.step_type='MODEL' then step.finished_at end) last_model_finished,
                   sum(case when step.step_type='MODEL' then coalesce(log.duration_ms, 0) else 0 end) model_ms
              from script_analysis_fanout_unit unit
              left join ai_workflow_agent_run_step step on step.run_id = unit.child_run_id
              left join ai_call_log log on log.id = step.ai_call_log_id
             where unit.snapshot_id in (%s)
             group by unit.snapshot_id, unit.id, unit.started_at, unit.finished_at
            """.formatted(placeholders(snapshotIds)), snapshotIds.toArray()).forEach(row ->
            rowsBySnapshot.computeIfAbsent(longNumber(row.get("snapshot_id")), ignored -> new java.util.ArrayList<>()).add(row));
        Map<Long, TimingUsageResponse> result = new LinkedHashMap<>();
        snapshotIds.forEach(id -> result.put(id, timingUsage(queueMs.get(id), rowsBySnapshot.getOrDefault(id, List.of()))));
        return result;
    }

    private TimingUsageResponse timingUsage(Long queueMs, List<Map<String, Object>> rows) {
        long preparation = 0L;
        long model = 0L;
        long validation = 0L;
        long total = 0L;
        boolean hasCompleted = false;
        for (Map<String, Object> row : rows) {
            Long unitTotal = millis(row.get("unit_started"), row.get("unit_finished"));
            if (unitTotal != null) {
                hasCompleted = true;
                total += unitTotal;
            }
            Long prep = millis(row.get("unit_started"), row.get("first_model_started"));
            if (prep != null) preparation += prep;
            model += longNumber(row.get("model_ms"));
            Long save = millis(row.get("last_model_finished"), row.get("unit_finished"));
            if (save != null) validation += save;
        }
        return new TimingUsageResponse(queueMs, rows.isEmpty() ? null : preparation,
            rows.isEmpty() ? null : model, rows.isEmpty() ? null : validation,
            hasCompleted ? total : null, null);
    }

    private Map<Long, EpisodeSplitProgressResponse> splitProgressByRun(
        List<ScriptAnalysisStageEntity> stages,
        Map<Long, Long> agentRuns
    ) {
        Map<Long, Long> runByStage = stages.stream()
            .filter(stage -> "EPISODE_SPLITTING".equals(stage.getStageCode()))
            .filter(stage -> agentRuns.get(stage.getId()) != null)
            .collect(java.util.stream.Collectors.toMap(ScriptAnalysisStageEntity::getId,
                stage -> agentRuns.get(stage.getId()), (left, right) -> left, LinkedHashMap::new));
        if (runByStage.isEmpty()) return Map.of();
        List<Long> runIds = runByStage.values().stream().distinct().toList();
        Map<Long, Map<String, Object>> latestByRun = new LinkedHashMap<>();
        jdbcTemplate.queryForList("""
            select parent_run_id, mode, fallback_reason, status, total_chunks, completed_chunks, failed_chunks
              from script_split_snapshot where parent_run_id in (%s)
             order by parent_run_id, created_at desc, id desc
            """.formatted(placeholders(runIds)), runIds.toArray()).forEach(row ->
            latestByRun.putIfAbsent(longNumber(row.get("parent_run_id")), row));
        Map<Long, EpisodeSplitProgressResponse> result = new LinkedHashMap<>();
        runByStage.forEach((stageId, runId) -> {
            Map<String, Object> row = latestByRun.get(runId);
            result.put(stageId, row == null ? new EpisodeSplitProgressResponse("FULL", null, 0, 0, 0, false)
                : new EpisodeSplitProgressResponse(String.valueOf(row.get("mode")), string(row.get("fallback_reason")),
                    number(row.get("total_chunks")), number(row.get("completed_chunks")), number(row.get("failed_chunks")),
                    "STALE".equals(String.valueOf(row.get("status")))));
        });
        return result;
    }

    private Long millis(Object from, Object to) {
        java.time.LocalDateTime left = dateTime(from);
        java.time.LocalDateTime right = dateTime(to);
        return left == null || right == null ? null
            : Math.max(0L, java.time.Duration.between(left, right).toMillis());
    }

    private java.time.LocalDateTime dateTime(Object value) {
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toLocalDateTime();
        return value instanceof java.time.LocalDateTime dateTime ? dateTime : null;
    }

    private String placeholders(List<Long> values) {
        return values.stream().map(value -> "?").collect(java.util.stream.Collectors.joining(", "));
    }

    private List<EpisodePipelineStatusResponse> episodePipelineStatuses(
        ScriptAnalysisTaskEntity task,
        List<ScriptAnalysisStageEntity> stages,
        Map<Long, EpisodeFanoutProgressResponse> fanouts
    ) {
        Map<Long, EpisodeFanoutUnitResponse> summaries = fanoutUnits(stages, fanouts, "EPISODE_SUMMARY");
        Map<Long, EpisodeFanoutUnitResponse> recognitions = fanoutUnits(
            stages, fanouts, "CHARACTER_SCENE_RECOGNITION");
        Map<Long, Map<String, Object>> events = new LinkedHashMap<>();
        jdbcTemplate.queryForList("""
            select event.episode_id, event.status event_status, event.execution_id,
                   event.error_message event_error, execution.status execution_status
              from episode_auto_storyboard_event event
              left join ai_execution_task execution on execution.id = event.execution_id
             where event.tenant_id = ? and event.project_id = ? and event.script_id = ?
               and execution.id is not null
             order by event.id desc
            """, task.getTenantId(), task.getProjectId(), task.getScriptId()).forEach(row ->
                events.putIfAbsent(longNumber(row.get("episode_id")), row));
        Map<Long, Long> storyboards = new LinkedHashMap<>();
        jdbcTemplate.queryForList("""
            select episode_id, min(id) storyboard_id from storyboard
             where tenant_id = ? and project_id = ? and script_id = ? and deleted_at is null
             group by episode_id
            """, task.getTenantId(), task.getProjectId(), task.getScriptId()).forEach(row ->
                storyboards.put(longNumber(row.get("episode_id")), longNumber(row.get("storyboard_id"))));
        return jdbcTemplate.queryForList("""
            select id, stable_key, episode_no from script_episode
             where tenant_id = ? and project_id = ? and script_id = ?
               and status = 'ACTIVE' and retired_at is null order by episode_no, id
            """, task.getTenantId(), task.getProjectId(), task.getScriptId()).stream().map(row -> {
                long episodeId = longNumber(row.get("id"));
                EpisodeFanoutUnitResponse summary = summaries.get(episodeId);
                EpisodeFanoutUnitResponse recognition = recognitions.get(episodeId);
                Map<String, Object> event = events.get(episodeId);
                Long storyboardId = storyboards.get(episodeId);
                String eventStatus = event == null ? null : string(event.get("event_status"));
                String executionStatus = event == null ? null : string(event.get("execution_status"));
                String storyboardStatus = storyboardId != null ? "SUCCEEDED"
                    : executionStatus != null ? executionStatus : eventStatus;
                return new EpisodePipelineStatusResponse(
                    episodeId, string(row.get("stable_key")), number(row.get("episode_no")),
                    status(summary), runId(summary), error(summary),
                    status(recognition), runId(recognition), error(recognition),
                    storyboardStatus,
                    event == null ? null : nullableLong(event.get("execution_id")), storyboardId,
                    event == null ? null : string(event.get("event_error")), event != null,
                    "PROTECTED".equals(eventStatus));
            }).toList();
    }

    private Map<Long, EpisodeFanoutUnitResponse> fanoutUnits(
        List<ScriptAnalysisStageEntity> stages,
        Map<Long, EpisodeFanoutProgressResponse> fanouts,
        String stageCode
    ) {
        return stages.stream().filter(stage -> stageCode.equals(stage.getStageCode())).findFirst()
            .map(stage -> fanouts.get(stage.getId())).map(EpisodeFanoutProgressResponse::units)
            .orElse(List.of()).stream().collect(java.util.stream.Collectors.toMap(
                EpisodeFanoutUnitResponse::episodeId, unit -> unit, (left, right) -> right,
                LinkedHashMap::new));
    }

    private String status(EpisodeFanoutUnitResponse unit) { return unit == null ? "PENDING" : unit.status(); }
    private Long runId(EpisodeFanoutUnitResponse unit) { return unit == null ? null : unit.childRunId(); }
    private String error(EpisodeFanoutUnitResponse unit) { return unit == null ? null : unit.errorMessage(); }
    private int number(Object value) { return value instanceof Number number ? number.intValue() : 0; }
    private long longNumber(Object value) { return value instanceof Number number ? number.longValue() : 0L; }
    private Long nullableLong(Object value) { return value instanceof Number number ? number.longValue() : null; }
    private String string(Object value) { return value == null ? null : String.valueOf(value); }



    @Transactional
    public Void saveCurrent(Long tenantId, Long projectId, SaveScriptRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProjectAccess(context, projectId);
        requirePermission(context, "SCRIPT:EDIT", projectId);
        LocalDateTime now = LocalDateTime.now();
        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        if (script == null) {
            script = new ScriptEntity();
            script.setTenantId(tenantId);
            script.setProjectId(projectId);
            script.setCreatedBy(context.userId());
            script.setCreatedAt(now);
        }
        script.setTitle(blankToNull(request.title()) == null ? project.name : request.title().trim());
        script.setSourceType("MANUAL_EDIT");
        script.setContent(request.content().trim());
        script.setStatus(normalizeStatus(request.status()));
        script.setUpdatedAt(now);
        if (script.getId() == null) {
            scriptMapper.insert(script);
        } else {
            scriptMapper.updateById(script);
        }
        ScriptVersionEntity version = createVersion(context, projectId, script.getId(), "MANUAL_EDIT", "手工保存剧本", script.getContent(), null, now);
        script.setCurrentVersionId(version.getId());
        scriptMapper.updateById(script);
        return null;
    }

    @Transactional
    public Void applyVersion(Long tenantId, Long projectId, Long versionId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "SCRIPT:EDIT", projectId);
        ScriptVersionEntity version = scriptVersionMapper.selectById(versionId);
        if (version == null || !tenantId.equals(version.getTenantId()) || !projectId.equals(version.getProjectId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "剧本版本不存在。");
        }
        ScriptEntity script = scriptMapper.selectById(version.getScriptId());
        if (script == null || script.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "剧本不存在。");
        }
        script.setContent(version.getContent());
        script.setSourceType(version.getSourceType());
        script.setStatus("CONFIRMED");
        script.setCurrentVersionId(version.getId());
        script.setUpdatedAt(LocalDateTime.now());
        scriptMapper.updateById(script);
        reconcileEpisodes(script, version);
        version.setStatus("APPLIED");
        scriptVersionMapper.updateById(version);
        queryCache.invalidateProjectAfterCommit(version.getTenantId(),version.getProjectId(),
            com.antshorttv.querycache.QueryResultCache.Region.SCRIPT);
        return null;
    }


    public AiExecutionResponse regenerateEpisodeSplitting(Long tenantId, Long projectId, HttpServletRequest request) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "AI_SERVICE:USE", projectId);
        requirePermission(context, "SCRIPT:EDIT", projectId);
        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        if (script == null || script.getContent() == null || script.getContent().isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前项目没有可智能拆分的剧本。");
        }
        return submitOperation(context, projectId, AiBusinessScene.SCRIPT_EPISODE_SPLIT,
            "SCRIPT_EPISODE_SPLIT", script.getId(), script.getCurrentVersionId(), Map.of(), request);
    }

    @Transactional
    public ScriptEpisodeSummaryDocument updateEpisodeSummary(
        Long tenantId,
        Long projectId,
        Long episodeId,
        SaveEpisodeSummaryRequest request
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "SCRIPT:EDIT", projectId);
        Map<String, Object> episode = requireCurrentEpisode(tenantId, projectId, episodeId);
        Long scriptId = ((Number) episode.get("script_id")).longValue();
        if (scriptEpisodeSummaryRepository.findCurrent(tenantId, scriptId, episodeId).isPresent()
            && !Boolean.TRUE.equals(request.overwrite())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "覆盖现有剧集概要前必须明确确认 overwrite。");
        }
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.node.ObjectNode content = mapper.createObjectNode();
        content.put("summary", request.summary());
        content.set("highlights", mapper.valueToTree(request.highlights()));
        if (request.endingHook() == null) content.putNull("endingHook");
        else content.put("endingHook", request.endingHook());
        scriptEpisodeSummaryRepository.upsert(new ScriptEpisodeSummaryDocument(
            null, tenantId, projectId, scriptId, episodeId, 1, content, "USER", null,
            context.userId(), context.userId(), null, null));
        return scriptEpisodeSummaryRepository.findCurrent(tenantId, scriptId, episodeId).orElseThrow();
    }

    public AiExecutionResponse regenerateEpisodeSummary(
        Long tenantId,
        Long projectId,
        Long episodeId,
        boolean overwrite,
        HttpServletRequest request
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "AI_SERVICE:USE", projectId);
        requirePermission(context, "SCRIPT:EDIT", projectId);
        Map<String, Object> episode = requireCurrentEpisode(tenantId, projectId, episodeId);
        Long scriptId = ((Number) episode.get("script_id")).longValue();
        if (scriptEpisodeSummaryRepository.findCurrent(tenantId, scriptId, episodeId).isPresent() && !overwrite) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "重新生成将覆盖现有概要，请明确确认 overwrite。");
        }
        ScriptEntity script = requireScript(tenantId, projectId);
        return submitOperation(context, projectId, AiBusinessScene.SCRIPT_EPISODE_SUMMARY,
            "SCRIPT_EPISODE_SUMMARY", scriptId, script.getCurrentVersionId(), Map.of("episodeId", episodeId), request);
    }

    public AiExecutionResponse regenerateEpisodeAssets(
        Long tenantId,
        Long projectId,
        Long episodeId,
        HttpServletRequest request
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "AI_SERVICE:USE", projectId);
        requirePermission(context, "SCRIPT:EDIT", projectId);
        Map<String, Object> episode = requireCurrentEpisode(tenantId, projectId, episodeId);
        Long scriptId = ((Number) episode.get("script_id")).longValue();
        ScriptEntity script = requireScript(tenantId, projectId);
        return submitOperation(context, projectId, AiBusinessScene.SCRIPT_CHARACTER_SCENE_RECOGNITION,
            "SCRIPT_EPISODE_ASSETS", scriptId, script.getCurrentVersionId(), Map.of("episodeId", episodeId), request);
    }

    public ScriptAiOperationExecutionResult executeEpisodeRegenerationOperation(
        ScriptAiOperationEntity operation, AiExecutionContext execution
    ) {
        requireActiveExecutionClaim(execution);
        ScriptEntity current = requireScript(operation.tenantId, operation.projectId);
        if (!java.util.Objects.equals(current.getCurrentVersionId(), operation.scriptVersionId)) {
            throw new BusinessException(ErrorCode.ANALYSIS_EPISODE_SNAPSHOT_CHANGED,
                "剧本版本已变化，请重新确认积分后提交本次生成。");
        }
        String agent = switch (operation.operationType) {
            case "SCRIPT_EPISODE_SPLIT" -> "short-drama-episode-splitting";
            case "SCRIPT_EPISODE_SUMMARY" -> "short-drama-episode-summary";
            case "SCRIPT_EPISODE_ASSETS" -> "short-drama-asset-recognition";
            default -> throw new IllegalArgumentException("Unsupported episode operation.");
        };
        JsonNode input;
        try { input = objectMapper.readTree(operation.redactedInputJson); }
        catch (JsonProcessingException exception) { throw new IllegalArgumentException(exception); }
        Long episodeId = input.hasNonNull("episodeId") ? input.path("episodeId").longValue() : null;
        if (episodeId != null) requireCurrentEpisode(operation.tenantId, operation.projectId, episodeId);
        if("SCRIPT_EPISODE_ASSETS".equals(operation.operationType)) normalizationCoordination.acquire(operation.scriptId,execution);
        Long runId="SCRIPT_EPISODE_ASSETS".equals(operation.operationType) && episodeId!=null
            ? assetNormalization.committedEpisodeAssetRun(operation,episodeId,execution):null;
        java.util.List<com.antshorttv.workflowagent.run.WorkflowAgentModelCall> calls=new java.util.ArrayList<>();
        if(runId==null) {
            var result = workflowAgentRunner.runFormal(
                "SCRIPT_EPISODE_ASSETS".equals(operation.operationType) ? frozenAssetPlan(operation)
                    : workflowAgentRunner.freezeFormal(agent, operation.tenantId, operation.projectId),
                new WorkflowAgentRunInput(agent,
                "根据当前正式剧本重新生成并覆盖本次操作对应的正式结果。",
                operation.tenantId, operation.projectId, episodeId, operation.scriptId, operation.id, null,
                operation.createdBy, execution.task().id, execution.claim().attemptId(),
                execution.task().executionVersion, execution.task().requestedModelId)
                .withTrustedToolState("SCRIPT_EPISODE_ASSETS".equals(operation.operationType)
                    ? Map.of("assetPromptPolicy", "REGENERATE_ALL") : Map.of()));
            requireActiveExecutionClaim(execution);
            runId=result.runId();
            calls.addAll(result.modelCalls());
        }
        if("SCRIPT_EPISODE_ASSETS".equals(operation.operationType)) calls.addAll(assetNormalization.normalize(operation.scriptId,operation.scriptVersionId,execution).calls());
        markOperationResult(operation, "WORKFLOW_AGENT_RUN", runId);
        return new ScriptAiOperationExecutionResult("WORKFLOW_AGENT_RUN", runId, List.of(), calls);
    }

    private com.antshorttv.workflowagent.run.WorkflowAgentExecutionPlan frozenAssetPlan(ScriptAiOperationEntity operation) {
        String saved = jdbcTemplate.queryForObject("select asset_plan_json from script_ai_operation where id=?", String.class, operation.id);
        try {
            if (saved == null) {
                var plan = workflowAgentRunner.freezeFormal("short-drama-asset-recognition", operation.tenantId, operation.projectId);
                jdbcTemplate.update("update script_ai_operation set asset_plan_json=? where id=? and asset_plan_json is null", objectMapper.writeValueAsString(plan), operation.id);
                saved = jdbcTemplate.queryForObject("select asset_plan_json from script_ai_operation where id=?", String.class, operation.id);
            }
            return objectMapper.readValue(saved, com.antshorttv.workflowagent.run.WorkflowAgentExecutionPlan.class);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("无法恢复资产提取规则。", e); }
    }

    private Map<String, Object> requireCurrentEpisode(Long tenantId, Long projectId, Long episodeId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            select id, script_id from script_episode
             where id = ? and tenant_id = ? and project_id = ?
               and status = 'ACTIVE' and retired_at is null
            """, episodeId, tenantId, projectId);
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "当前正式剧集不存在。");
        }
        return rows.get(0);
    }




    public MediaPage<AssetVisualVariantService.VariantResponse> visualVariants(
        Long tenantId, Long projectId, String assetType, Long assetId, Integer current, Integer pageSize
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:VIEW", projectId);
        return assetVisualVariantService.page(tenantId, projectId, assetType, AssetNormalizationGuard.canonicalId(jdbcTemplate,tenantId,projectId,normalizeElementType(assetType),assetId), current, pageSize);
    }

    public AssetVisualVariantService.VariantResponse createVisualVariant(
        Long tenantId, Long projectId, String assetType, Long assetId,
        AssetVisualVariantService.VariantCommand command
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:EDIT", projectId);
        if(normalizationGuard!=null) normalizationGuard.requireReady(tenantId,projectId);
        AssetVisualVariantService.VariantCommand editable = command == null ? null
            : new AssetVisualVariantService.VariantCommand(command.name(), command.appearance(), command.prompt(),
                "MANUAL", "NOT_STARTED", null, null, command.primary());
        return assetVisualVariantService.create(
            tenantId, projectId, assetType, assetId, context.userId(), editable);
    }

    public AssetVisualVariantService.VariantResponse updateVisualVariant(
        Long tenantId, Long projectId, Long variantId, AssetVisualVariantService.VariantCommand command
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:EDIT", projectId);
        if(normalizationGuard!=null) normalizationGuard.requireReady(tenantId,projectId);
        AssetVisualVariantService.VariantCommand editable = command == null ? null
            : new AssetVisualVariantService.VariantCommand(command.name(), command.appearance(), command.prompt(),
                null, null, null, null, command.primary());
        return assetVisualVariantService.update(tenantId, projectId, variantId, editable);
    }

    public void renameElement(Long tenantId, Long projectId, String elementType, Long elementId, String name) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:EDIT", projectId);
        if (normalizationGuard != null) normalizationGuard.requireReady(tenantId, projectId);
        assetNameService.renameAsset(tenantId, projectId, elementType, elementId, name);
    }

    public void renameVisualVariant(Long tenantId, Long projectId, Long variantId, String name) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:EDIT", projectId);
        if (normalizationGuard != null) normalizationGuard.requireReady(tenantId, projectId);
        assetNameService.renameVariant(tenantId, projectId, variantId, name);
    }
    public AssetVisualVariantService.VariantResponse selectPrimaryVisualVariant(
        Long tenantId, Long projectId, Long variantId
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:EDIT", projectId);
        if(normalizationGuard!=null) normalizationGuard.requireReady(tenantId,projectId);
        return assetVisualVariantService.selectPrimary(tenantId, projectId, variantId);
    }

    public void deleteVisualVariant(Long tenantId, Long projectId, Long variantId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:EDIT", projectId);
        if(normalizationGuard!=null) normalizationGuard.requireReady(tenantId,projectId);
        assetVisualVariantService.delete(tenantId, projectId, variantId);
    }

    public List<AssetVisualBindingService.BindingResponse> bindVisualVariantEpisodes(
        Long tenantId, Long projectId, Long variantId, AssetVisualBindingService.BindingCommand command
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:EDIT", projectId);
        if(normalizationGuard!=null) normalizationGuard.requireReady(tenantId,projectId);
        return assetVisualBindingService.bind(
            tenantId, projectId, variantId, context.userId(), command);
    }

    public List<AssetVisualBindingService.BindingResponse> visualVariantBindings(
        Long tenantId, Long projectId, String assetType, Long assetId
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:VIEW", projectId);
        return assetVisualBindingService.list(tenantId, projectId, assetType, AssetNormalizationGuard.canonicalId(jdbcTemplate,tenantId,projectId,normalizeElementType(assetType),assetId));
    }

    @Transactional
    public Void updateElement(Long tenantId, Long projectId, String elementType, Long elementId, UpdateScriptElementRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:EDIT", projectId);
        if(normalizationGuard!=null) normalizationGuard.requireReady(tenantId,projectId);
        switch (normalizeElementType(elementType)) {
            case "CHARACTER" -> jdbcTemplate.update("""
                update character_asset
                   set name = ?, role_type = ?, gender = ?, age_range = ?, identity = ?, personality = ?, appearance = ?, prompt = ?, status = ?, source = 'USER', updated_at = now()
                 where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
                """, request.name().trim(), defaultValue(request.roleType(), "SUPPORTING"), blankToNull(request.gender()), blankToNull(request.ageRange()), blankToNull(request.identity()), joinTags(request.personality()), blankToNull(request.appearance()), blankToNull(request.prompt()), normalizeStatus(request.status()), tenantId, projectId, elementId);
            case "SCENE" -> jdbcTemplate.update("""
                update scene_asset
                   set name = ?, scene_type = ?, time_atmosphere = ?, description = ?, visual_style = ?, prompt = ?, status = ?, source = 'USER', updated_at = now()
                 where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
                """, request.name().trim(), defaultValue(request.sceneType(), "INTERIOR"), blankToNull(request.atmosphere()), blankToNull(request.description()), blankToNull(request.visualStyle()), blankToNull(request.prompt()), normalizeStatus(request.status()), tenantId, projectId, elementId);
            case "PROP" -> jdbcTemplate.update("""
                update prop_asset
                   set name = ?, prop_type = ?, appearance = ?, plot_function = ?, related_character = ?, prompt = ?, status = ?, source = 'USER', updated_at = now()
                 where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
                """, request.name().trim(), defaultValue(request.propType(), "KEY_PROP"), blankToNull(request.appearance()), blankToNull(request.plotFunction()), blankToNull(request.relatedCharacter()), blankToNull(request.prompt()), normalizeStatus(request.status()), tenantId, projectId, elementId);
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择元素类型。");
        }
        return null;
    }


    public AssetDeletionService.Impact elementDeletionImpact(Long tenantId, Long projectId, String elementType, Long elementId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:EDIT", projectId);
        return assetDeletionService.preview(tenantId, projectId, normalizeElementType(elementType), elementId);
    }

    @Transactional
    public Void deleteElement(Long tenantId, Long projectId, String elementType, Long elementId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "ELEMENT:EDIT", projectId);
        if(normalizationGuard!=null) normalizationGuard.requireReady(tenantId,projectId);
        assetDeletionService.delete(tenantId, projectId, normalizeElementType(elementType), elementId);
        return null;
    }

    @Transactional
    public Void createStoryboard(Long tenantId, Long projectId, SaveStoryboardRequest request, HttpServletRequest servletRequest) {
        createStoryboardRow(tenantId, projectId, request);
        return null;
    }

    private Long createStoryboardRow(Long tenantId, Long projectId, SaveStoryboardRequest request) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "STORYBOARD:EDIT", projectId);
        StoryboardPromptDocuments.validate(request.promptDocument());
        var editableDocument = normalizeDialogueSpeakers(tenantId, projectId,
            assetDeletionService.retainDeletedAssetText(tenantId, projectId, request.promptDocument()));
        var documentAssets = assetNameService.lockDocumentAssets(tenantId, projectId, editableDocument);
        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        Long episodeId = lockStoryboardEpisode(tenantId, projectId, script == null ? null : script.getId(), request.episodeNo());
        Long createdId = insertStoryboard(tenantId, projectId, script == null ? null : script.getId(), episodeId, context.userId(), request.episodeNo(), request.shotNo(), request.sceneNo(), request.shotType(), request.visualDescription(), request.characters(), request.actions(), request.dialogue(), request.scene(), request.props(), request.mood(), request.durationSeconds(), request.imagePrompt(), request.videoPrompt(), normalizeStatus(request.status()));
        if (request.storyboardNo() != null || request.promptDocument() != null) {
            jdbcTemplate.update("""
                update storyboard set storyboard_no = coalesce(?, shot_no), prompt_document_json = ?, updated_at = now()
                 where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
                """, request.storyboardNo(), writeJson(assetNameService.normalizeDocument(tenantId, projectId,
                    CharacterVariantReferenceFallback.normalizeDocument(jdbcTemplate,tenantId,projectId,editableDocument), documentAssets)), tenantId, projectId,
                createdId);
            if (request.promptDocument() != null && request.promptDocument().path("version").asInt() == 3) {
                synchronizeStoryboardTools(tenantId, projectId, createdId);
            }
        }
        return createdId;
    }

    public record StoryboardInsertionResponse(Long id, Integer episodeNo, Integer shotNo, Integer position) {}

    @Transactional
    public StoryboardInsertionResponse insertStoryboard(Long tenantId, Long projectId,
        InsertStoryboardRequest request, String requestKey, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "STORYBOARD:EDIT", projectId);
        if (request == null || request.values() == null || request.anchorStoryboardId() == null
            || request.insertPosition() == null || !List.of("BEFORE", "AFTER").contains(request.insertPosition())
            || requestKey == null || requestKey.isBlank() || requestKey.length() > 128) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择分镜插入位置并提供有效请求标识。");
        }
        String fingerprint;
        try {
            fingerprint = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(objectMapper.writeValueAsBytes(request)));
        } catch (Exception exception) { throw new IllegalStateException("Cannot fingerprint insertion", exception); }
        var completed = insertionReplay(tenantId, projectId, context.userId(), requestKey, fingerprint, false);
        if (completed != null) return completed;
        // Match normal creation's asset-before-episode lock order before serializing insertion requests.
        var values = request.values();
        StoryboardPromptDocuments.validate(values.promptDocument());
        var document = normalizeDialogueSpeakers(tenantId, projectId,
            assetDeletionService.retainDeletedAssetText(tenantId, projectId, values.promptDocument()));
        assetNameService.lockDocumentAssets(tenantId, projectId, document);
        if (jdbcTemplate.queryForList("select id from project where tenant_id=? and id=? for update",
            Long.class, tenantId, projectId).isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "项目不存在。");
        }
        completed = insertionReplay(tenantId, projectId, context.userId(), requestKey, fingerprint, true);
        if (completed != null) return completed;
        var anchors = jdbcTemplate.queryForList("""
            select episode_no from storyboard where tenant_id=? and project_id=? and id=? and deleted_at is null
            """, Integer.class, tenantId, projectId, request.anchorStoryboardId());
        if (anchors.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND, "当前分镜已不存在，请刷新后重试。");
        int episodeNo = anchors.get(0);
        if (values.episodeNo() != null && values.episodeNo() != episodeNo)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "分镜所属剧集已变更，请刷新后重试。");
        var script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        Long episodeId = lockStoryboardEpisode(tenantId, projectId, script == null ? null : script.getId(), episodeNo);
        if (episodeId != null && !jdbcTemplate.queryForList("""
            select e.id from storyboard_generation_admission a join ai_execution_task e on e.id=a.execution_id
             where a.tenant_id=? and a.project_id=? and a.episode_id=? and e.status in ('PENDING','RUNNING')
             for update
            """, Long.class, tenantId, projectId, episodeId).isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该集正在生成分镜，请完成后再插入。");
        }
        var shots = jdbcTemplate.queryForList("""
            select id,shot_no,episode_id from storyboard where tenant_id=? and project_id=?
             and (script_id=? or (script_id is null and ? is null))
             and (episode_id=? or (episode_id is null and episode_no=?))
             and deleted_at is null order by shot_no,id for update
            """, tenantId, projectId, script == null ? null : script.getId(),
            script == null ? null : script.getId(), episodeId, episodeNo);
        int anchorIndex = -1;
        var numbers = new java.util.HashSet<Integer>();
        for (int i = 0; i < shots.size(); i++) {
            var row = shots.get(i);
            int number = ((Number) row.get("shot_no")).intValue();
            if (number < 1 || number >= 9999 || !numbers.add(number))
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "分镜序号重复或超出范围，请先整理该集分镜。");
            if (((Number) row.get("id")).longValue() == request.anchorStoryboardId()) {
                var storedEpisode = row.get("episode_id") instanceof Number value ? value.longValue() : null;
                if (storedEpisode != null && !java.util.Objects.equals(storedEpisode, episodeId))
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前分镜所属剧集已变更，请刷新后重试。");
                anchorIndex = i;
            }
        }
        if (anchorIndex < 0) throw new BusinessException(ErrorCode.NOT_FOUND, "当前分镜已变更，请刷新后重试。");
        int position = anchorIndex + ("AFTER".equals(request.insertPosition()) ? 1 : 0);
        int number = ((Number) shots.get(anchorIndex).get("shot_no")).intValue()
            + ("AFTER".equals(request.insertPosition()) ? 1 : 0);
        for (int i = shots.size() - 1; i >= position; i--) {
            var row = shots.get(i);
            jdbcTemplate.update("update storyboard set shot_no=shot_no+1,updated_at=now() where id=?",
                row.get("id"));
        }
        var inserted = new SaveStoryboardRequest(episodeNo, number, null, values.sceneNo(), values.shotType(),
            values.visualDescription(), values.characters(), values.actions(), values.dialogue(), values.scene(),
            values.props(), values.mood(), values.durationSeconds(), values.imagePrompt(), values.videoPrompt(),
            values.promptDocument(), "DRAFT");
        Long id = createStoryboardRow(tenantId, projectId, inserted);
        if (Boolean.TRUE.equals(request.copyAssetBindings())) {
            storyboardAssetReferenceRepository.copyActiveToNewStoryboard(
                tenantId, projectId, request.anchorStoryboardId(), id, context.userId());
        }
        jdbcTemplate.update("""
            insert into storyboard_insertion_request
             (tenant_id,project_id,user_id,request_key,request_hash,storyboard_id,episode_no,shot_no,position_index,created_at)
             values(?,?,?,?,?,?,?,?,?,now())
            """, tenantId, projectId, context.userId(), requestKey, fingerprint, id, episodeNo, number, position);
        return new StoryboardInsertionResponse(id, episodeNo, number, position);
    }

    private StoryboardInsertionResponse insertionReplay(Long tenantId, Long projectId, Long userId,
        String key, String fingerprint, boolean lock) {
        var rows = jdbcTemplate.queryForList("""
            select request_hash,storyboard_id,episode_no,shot_no,position_index from storyboard_insertion_request
             where tenant_id=? and project_id=? and user_id=? and request_key=?
            """ + (lock ? " for update" : ""), tenantId, projectId, userId, key);
        if (rows.isEmpty()) return null;
        var row = rows.get(0);
        if (!fingerprint.equals(row.get("request_hash")))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "同一插入请求不能修改参数。");
        return new StoryboardInsertionResponse(((Number) row.get("storyboard_id")).longValue(),
            ((Number) row.get("episode_no")).intValue(), ((Number) row.get("shot_no")).intValue(),
            ((Number) row.get("position_index")).intValue());
    }

    @Transactional
    public String updateStoryboard(Long tenantId, Long projectId, Long storyboardId, SaveStoryboardRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "STORYBOARD:EDIT", projectId);
        StoryboardPromptDocuments.validate(request.promptDocument());
        var editableDocument = normalizeDialogueSpeakers(tenantId, projectId,
            assetDeletionService.retainDeletedAssetText(tenantId, projectId, request.promptDocument()));
        var documentAssets = assetNameService.lockDocumentAssets(tenantId, projectId, editableDocument);
        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        var scope = jdbcTemplate.queryForList("""
            select episode_id,episode_no from storyboard
             where tenant_id=? and project_id=? and id=? and deleted_at is null
            """, tenantId, projectId, storyboardId);
        if (scope.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND, "分镜不存在。");
        Long originalEpisodeId = scope.get(0).get("episode_id") instanceof Number id ? id.longValue() : null;
        Integer originalEpisodeNo = scope.get(0).get("episode_no") instanceof Number number ? number.intValue() : null;
        // Match Agent's episode-before-storyboard order; lock both scopes when moving a shot.
        jdbcTemplate.queryForList("""
            select id from script_episode where tenant_id=? and project_id=?
               and (id=? or (script_id=? and episode_no=? and status='ACTIVE' and retired_at is null))
             order by id for update
            """, Long.class, tenantId, projectId, originalEpisodeId, script == null ? null : script.getId(),
            request.episodeNo() == null ? (originalEpisodeNo == null ? 1 : originalEpisodeNo) : request.episodeNo());
        StoryboardUpdateState existing = lockStoryboardForUpdate(tenantId, projectId, storyboardId);
        String expected = servletRequest == null ? null : servletRequest.getHeader("X-Storyboard-Edit-Version");
        if (expected != null && !expected.equals(existing.editVersion())) {
            throw new BusinessException(ErrorCode.SCRIPT_VERSION_CONFLICT, "分镜已在其他页面更新，当前修改未提交。请先保留修改，再刷新核对。");
        }
        if (!java.util.Objects.equals(originalEpisodeId, existing.episodeId())
            || !java.util.Objects.equals(originalEpisodeNo, existing.episodeNo())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "分镜所属剧集已变更，请刷新后重试。");
        }
        Integer episodeNo;
        Long episodeId;
        if (request.episodeNo() == null && existing.episodeId() != null) {
            List<Integer> canonicalNumbers = jdbcTemplate.queryForList("""
                select episode_no from script_episode
                 where tenant_id=? and project_id=? and script_id=? and id=? and retired_at is null
                 for update
                """, Integer.class, tenantId, projectId, script == null ? null : script.getId(), existing.episodeId());
            if (canonicalNumbers.isEmpty()) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "分镜所属剧集已变更，请刷新后重试。");
            }
            episodeNo = canonicalNumbers.get(0);
            episodeId = existing.episodeId();
        } else {
            episodeNo = request.episodeNo() == null ? existing.episodeNo() : request.episodeNo();
            episodeId = lockStoryboardEpisode(tenantId, projectId, script == null ? null : script.getId(), episodeNo);
        }
        Integer shotNo = request.shotNo() == null ? existing.shotNo() : request.shotNo();
        jdbcTemplate.update("""
            update storyboard
               set episode_no = ?, episode_id = ?, shot_no = ?, storyboard_no = ?,
                   scene_no = ?, shot_type = ?, visual_description = ?, characters = ?, actions = ?,
                   dialogue = ?, scene = ?, props = ?, mood = ?, duration_seconds = ?, image_prompt = ?,
                   video_prompt = ?, prompt_document_json = coalesce(?, prompt_document_json), status = ?, updated_at = now()
             where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
            """, episodeNo, episodeId, shotNo,
            request.storyboardNo() == null ? existing.storyboardNo() : request.storyboardNo(),
            mergeText(request.sceneNo(), existing.sceneNo()),
            mergeText(request.shotType(), existing.shotType()), request.visualDescription().trim(),
            mergeText(request.characters(), existing.characters()),
            mergeText(request.actions(), existing.actions()), mergeText(request.dialogue(), existing.dialogue()),
            mergeText(request.scene(), existing.scene()), mergeText(request.props(), existing.props()),
            mergeText(request.mood(), existing.mood()),
            request.durationSeconds() == null ? existing.durationSeconds() : request.durationSeconds(),
            mergeText(request.imagePrompt(), existing.imagePrompt()),
            mergeText(request.videoPrompt(), existing.videoPrompt()), writeJson(assetNameService.normalizeDocument(tenantId, projectId,
                    CharacterVariantReferenceFallback.normalizeDocument(jdbcTemplate,tenantId,projectId,editableDocument), documentAssets)),
            request.status() == null ? existing.status() : normalizeStatus(request.status()),
            tenantId, projectId, storyboardId);
        if (request.promptDocument() != null && request.promptDocument().path("version").asInt() == 3) {
            synchronizeStoryboardTools(tenantId, projectId, storyboardId);
        }
        return lockStoryboardForUpdate(tenantId, projectId, storyboardId).editVersion();
    }

    private JsonNode normalizeDialogueSpeakers(Long tenantId, Long projectId, JsonNode document) {
        if (document == null || document.isNull()) return document;
        JsonNode normalized = document.deepCopy();
        ((ObjectNode) normalized).put("manuallyEdited", true);
        if (document.path("version").asInt() != 3) return normalized;
        var names = new java.util.TreeMap<Long, String>();
        for (JsonNode node : normalized.path("nodes")) {
            if (("dialogue".equals(node.path("type").asText()) || "voice".equals(node.path("type").asText())) && node.hasNonNull("speakerId")) {
                names.put(node.path("speakerId").asLong(), "");
            }
        }
        for (Long id : names.keySet()) {
            var current = jdbcTemplate.queryForList("""
                select name from character_asset where tenant_id=? and project_id=? and id=?
                 and deleted_at is null for update
                """, String.class, tenantId, projectId, id);
            if (current.isEmpty()) throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                "台词角色不存在、已删除或不属于当前项目，请重新选择。");
            names.put(id, current.get(0));
        }
        for (JsonNode node : normalized.path("nodes")) {
            if (("dialogue".equals(node.path("type").asText()) || "voice".equals(node.path("type").asText())) && node.hasNonNull("speakerId")) {
                ((ObjectNode) node).put("speakerName", names.get(node.path("speakerId").asLong()));
            }
            if (("dialogue".equals(node.path("type").asText()) || "voice".equals(node.path("type").asText())) && "EXPLICIT".equals(node.path("voiceMode").asText())) {
                JsonNode voice = node.path("voice");
                projectAudioService.trustedMedia(tenantId, voice.path("sourceProjectId").asLong(),
                    voice.path("resourceType").asText(), voice.path("resourceId").asLong());
            }
        }
        return normalized;
    }

    private void synchronizeStoryboardTools(Long tenantId, Long projectId, Long storyboardId) {
        var row = jdbcTemplate.queryForMap("""
            select prompt_document_json,shot_plan_json from storyboard
             where tenant_id=? and project_id=? and id=? and deleted_at is null for update
            """, tenantId, projectId, storyboardId);
        JsonNode document = readJson((String) row.get("prompt_document_json"));
        JsonNode plan = StoryboardPromptDocuments.synchronizePlan(document, readJson((String) row.get("shot_plan_json")));
        var dialogue = new java.util.ArrayList<String>();
        for (JsonNode node : document.path("nodes")) {
            if ("dialogue".equals(node.path("type").asText())) dialogue.add(node.path("text").asText());
        }
        jdbcTemplate.update("""
            update storyboard set shot_plan_json=?,video_prompt=?,dialogue=?
             where tenant_id=? and project_id=? and id=? and deleted_at is null
            """, writeJson(plan), storyboardPromptCompiler.compile(document).text(), String.join("\n", dialogue),
            tenantId, projectId, storyboardId);
    }

    private StoryboardUpdateState lockStoryboardForUpdate(Long tenantId, Long projectId, Long storyboardId) {
        List<StoryboardUpdateState> rows = jdbcTemplate.query("""
            select episode_id, episode_no, shot_no, storyboard_no, scene_no, shot_type, characters, actions, visual_description, prompt_document_json,
                   dialogue, scene, props, mood, duration_seconds, image_prompt, video_prompt, status
              from storyboard
             where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
             for update
            """, (rs, rowNum) -> new StoryboardUpdateState(
                rs.getObject("episode_no", Integer.class), rs.getObject("shot_no", Integer.class),
                rs.getObject("storyboard_no", Integer.class), rs.getString("scene_no"),
                rs.getString("shot_type"), rs.getString("characters"), rs.getString("actions"),
                rs.getString("dialogue"), rs.getString("scene"), rs.getString("props"),
                rs.getString("mood"), rs.getObject("duration_seconds", Integer.class),
                rs.getString("image_prompt"), rs.getString("video_prompt"), rs.getString("status"),
                rs.getObject("episode_id", Long.class), StoryboardEditVersion.read(rs)),
            tenantId, projectId, storyboardId);
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "分镜不存在。");
        }
        return rows.get(0);
    }

    private String mergeText(String requested, String existing) {
        return requested == null ? existing : blankToNull(requested);
    }

    @Transactional
    public Void moveStoryboard(Long tenantId, Long projectId, Long storyboardId, MoveStoryboardRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "STORYBOARD:EDIT", projectId);
        jdbcTemplate.update("""
            update storyboard set shot_no = ?, updated_at = now()
             where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
            """, request.shotNo(), tenantId, projectId, storyboardId);
        return null;
    }

    @Transactional
    public Void confirmStoryboards(Long tenantId, Long projectId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "STORYBOARD:EDIT", projectId);
        jdbcTemplate.update("""
            update storyboard set status = 'CONFIRMED', updated_at = now()
             where tenant_id = ? and project_id = ? and deleted_at is null
            """, tenantId, projectId);
        return null;
    }

    @Transactional
    public Void deleteStoryboard(Long tenantId, Long projectId, Long storyboardId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requirePermission(context, "STORYBOARD:EDIT", projectId);
        jdbcTemplate.update("""
            update storyboard set deleted_at = now(), updated_at = now()
             where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
            """, tenantId, projectId, storyboardId);
        return null;
    }


    private PromptBackfillTarget promptBackfillTarget(Long tenantId, Long projectId, String targetType) {
        ObjectNode request = objectMapper.createObjectNode();
        request.put("instruction", "只返回 JSON。为以下缺少提示词的记录生成 prompt；角色使用角色设定图 Markdown 模板，场景使用静态四宫格模板，道具只描述本体，视觉形态只描述相对主体的增量。不得返回未列出的 id。每项格式为 {id,prompt}，分镜格式为 {id,imagePrompt,videoPrompt}。");
        request.put("targetType", targetType);
        int count = 0;
        if (includes(targetType, "CHARACTER")) {
            count += addMissingPromptRows(request, "characters", """
                select id, name, identity, appearance from character_asset
                 where tenant_id = ? and project_id = ? and deleted_at is null and (prompt is null or trim(prompt) = '')
                """, tenantId, projectId);
            count += addMissingVariantRows(request, "characterLooks", "CHARACTER", tenantId, projectId);
        }
        if (includes(targetType, "SCENE")) {
            count += addMissingPromptRows(request, "scenes", """
                select id, name, description, visual_style from scene_asset
                 where tenant_id = ? and project_id = ? and deleted_at is null and (prompt is null or trim(prompt) = '')
                """, tenantId, projectId);
            count += addMissingVariantRows(request, "sceneVariants", "SCENE", tenantId, projectId);
        }
        if (includes(targetType, "PROP")) {
            count += addMissingPromptRows(request, "props", """
                select id, name, appearance, plot_function from prop_asset
                 where tenant_id = ? and project_id = ? and deleted_at is null and (prompt is null or trim(prompt) = '')
                """, tenantId, projectId);
            count += addMissingVariantRows(request, "propVariants", "PROP", tenantId, projectId);
        }
        if (includes(targetType, "STORYBOARD")) {
            count += addMissingStoryboardRows(request, tenantId, projectId);
        }
        return new PromptBackfillTarget(count == 0, request.toString());
    }

    private int addMissingPromptRows(ObjectNode request, String field, String sql, Long tenantId, Long projectId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, tenantId, projectId);
        request.set(field, objectMapper.valueToTree(rows));
        return rows.size();
    }

    private int addMissingVariantRows(ObjectNode request, String field, String assetType, Long tenantId, Long projectId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            select id, asset_id as assetId, name, appearance from asset_visual_variant
             where tenant_id = ? and project_id = ? and asset_type = ? and deleted_at is null
               and is_primary = false
               and (prompt is null or trim(prompt) = '')
            """, tenantId, projectId, assetType);
        request.set(field, objectMapper.valueToTree(rows));
        return rows.size();
    }

    private int addMissingStoryboardRows(ObjectNode request, Long tenantId, Long projectId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
            select id, visual_description as visualDescription, actions
              from storyboard where tenant_id = ? and project_id = ? and deleted_at is null
               and ((image_prompt is null or trim(image_prompt) = '') or (video_prompt is null or trim(video_prompt) = ''))
            """, tenantId, projectId);
        request.set("storyboards", objectMapper.valueToTree(rows));
        return rows.size();
    }

    private void applyGeneratedPrompts(Long tenantId, Long projectId, String targetType, String content) {
        JsonNode response = parsePromptBackfillResponse(content);
        if (includes(targetType, "CHARACTER")) {
            applyPromptRows(response.path("characters"), "character_asset", tenantId, projectId);
            applyVariantPromptRows(response.path("characterLooks"), "CHARACTER", tenantId, projectId);
        }
        if (includes(targetType, "SCENE")) {
            applyPromptRows(response.path("scenes"), "scene_asset", tenantId, projectId);
            applyVariantPromptRows(response.path("sceneVariants"), "SCENE", tenantId, projectId);
        }
        if (includes(targetType, "PROP")) {
            applyPromptRows(response.path("props"), "prop_asset", tenantId, projectId);
            applyVariantPromptRows(response.path("propVariants"), "PROP", tenantId, projectId);
        }
        if (includes(targetType, "STORYBOARD")) applyStoryboardPromptRows(response.path("storyboards"), tenantId, projectId);
    }

    static JsonNode parsePromptBackfillResponse(String content) {
        if (content == null || content.isBlank()) throw new BusinessException(ErrorCode.AI_RESPONSE_INVALID, "提示词生成未返回内容。");
        String json = content.trim().replaceFirst("^```(?:json)?\\s*", "").replaceFirst("\\s*```$", "");
        try {
            JsonNode parsed = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            if (!parsed.isObject()) throw new BusinessException(ErrorCode.AI_RESPONSE_INVALID, "提示词生成结果必须是 JSON 对象。");
            return parsed;
        } catch (JsonProcessingException exception) {
            throw new BusinessException(ErrorCode.AI_RESPONSE_INVALID, "提示词生成结果不是有效 JSON。");
        }
    }

    private void applyPromptRows(JsonNode rows, String table, Long tenantId, Long projectId) {
        for (JsonNode row : rows) updatePromptIfEmpty(table, row.path("id").asLong(), row.path("prompt").asText(), tenantId, projectId);
    }

    private void applyVariantPromptRows(JsonNode rows, String assetType, Long tenantId, Long projectId) {
        for (JsonNode row : rows) {
            String prompt = row.path("prompt").asText();
            if (!prompt.isBlank() && row.path("id").canConvertToLong()) jdbcTemplate.update("""
                update asset_visual_variant set prompt = ?, updated_at = now()
                 where id = ? and tenant_id = ? and project_id = ? and asset_type = ? and deleted_at is null
                   and (prompt is null or trim(prompt) = '')
                """, prompt, row.path("id").asLong(), tenantId, projectId, assetType);
        }
    }

    private void updatePromptIfEmpty(String table, long id, String prompt, Long tenantId, Long projectId) {
        if (!prompt.isBlank() && id > 0) jdbcTemplate.update("update " + table + " set prompt = ?, updated_at = now() where id = ? and tenant_id = ? and project_id = ? and deleted_at is null and (prompt is null or trim(prompt) = '')", prompt, id, tenantId, projectId);
    }

    private void applyStoryboardPromptRows(JsonNode rows, Long tenantId, Long projectId) {
        for (JsonNode row : rows) {
            long id = row.path("id").asLong();
            updateStoryboardPromptIfEmpty("image_prompt", id, row.path("imagePrompt").asText(), tenantId, projectId);
            updateStoryboardPromptIfEmpty("video_prompt", id, row.path("videoPrompt").asText(), tenantId, projectId);
        }
    }

    private void updateStoryboardPromptIfEmpty(String column, long id, String prompt, Long tenantId, Long projectId) {
        if (!prompt.isBlank() && id > 0) jdbcTemplate.update("update storyboard set " + column + " = ?, updated_at = now() where id = ? and tenant_id = ? and project_id = ? and deleted_at is null and (" + column + " is null or trim(" + column + ") = '')", prompt, id, tenantId, projectId);
    }

    private boolean includes(String targetType, String type) {
        return "ALL".equals(targetType) || type.equals(targetType)
            || ("ASSETS".equals(targetType) && !"STORYBOARD".equals(type));
    }

    private record PromptBackfillTarget(boolean empty, String request) {}

    private ProjectEntity requireProjectAccess(TenantContext context, Long projectId) {
        return requireProjectAccessContext(context, projectId).project();
    }

    private ProjectAccessContext requireProjectAccessContext(TenantContext context, Long projectId) {
        return projectAccessResolver.requireView(context.tenantId(), projectId);
    }

    private void requirePermission(TenantContext context, String permissionCode, Long projectId) {
        projectPermissionGuard.require(context.tenantId(), projectId, permissionCode);
    }

    private void requirePermission(ProjectAccessContext access, String permissionCode) {
        projectPermissionGuard.require(access, permissionCode);
    }




    private AssetVisualWorkspace buildAssetVisualWorkspace(
        Long tenantId, Long projectId, String assetType, Long assetId, Integer current, Integer pageSize, Long selectedVariantId
    ) {
        assetId=AssetNormalizationGuard.canonicalId(jdbcTemplate,tenantId,projectId,assetType,assetId);
        Long productionSourceId=assetId;
        if("PROP".equals(assetType)) {
            var target=new PropProductionService(jdbcTemplate,objectMapper).target(tenantId,projectId,assetId,selectedVariantId,null);
            if(target.scene()) return new AssetVisualWorkspace(0,null,null,List.of(),1,20,0,Map.of(),List.of(),null,"SCENE_INCLUDED",null);
            if(selectedVariantId!=null && target.unresolved()) throw new BusinessException(ErrorCode.VALIDATION_ERROR,"视觉形象不属于该道具的制作关系。");
            assetId=target.assetId();
            if(selectedVariantId!=null && target.variantId()!=null) selectedVariantId=target.variantId();
        }
        MediaPage<AssetVisualVariantService.VariantResponse> page =
            assetVisualVariantService.page(tenantId, projectId, assetType, assetId, current, pageSize);
        AssetVisualVariantService.VariantResponse primary =
            assetVisualVariantService.primaryVariant(tenantId, projectId, assetType, assetId);
        Map<String, Long> generationSummary =
            assetVisualVariantService.generationSummary(tenantId, projectId, assetType, assetId);
        EpisodeAwareVisualResolver.ResolvedVisual resolved =
            episodeAwareVisualResolver.resolve(tenantId, projectId, assetType, productionSourceId, null);
        AssetVisualVariantService.VariantResponse selected =
            assetVisualVariantService.selectedVariant(tenantId, projectId, assetType, assetId, selectedVariantId, resolved);
        java.util.Set<Long> relevantIds = page.data().stream().map(AssetVisualVariantService.VariantResponse::id)
            .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
        if (primary != null) relevantIds.add(primary.id());
        if (selected != null) relevantIds.add(selected.id());
        return new AssetVisualWorkspace(Math.toIntExact(page.total()), primary, selected, page.data(),
            page.current(), page.pageSize(), page.total(), generationSummary,
            assetVisualVariantService.relevantEpisodeBindings(tenantId, projectId, assetType, assetId, relevantIds),
            resolved.imageUrl(), resolved.source(),
            assetVisualVariantService.resolvedImageThumbnailUrl(tenantId, projectId, resolved.imageResultId()));
    }


    private String assetImagePreviewColumns(String assetType) {
        // Keep the summary at three projected queries; never expand every asset's visual workspace.
        return """
            (select count(*) from asset_visual_variant v
              where v.tenant_id = asset.tenant_id and v.project_id = asset.project_id
                and v.asset_type = '%1$s' and v.asset_id = asset.id and v.deleted_at is null) as variant_count,
            (select v.generation_status from asset_visual_variant v
              where v.tenant_id = asset.tenant_id and v.project_id = asset.project_id
                and v.asset_type = '%1$s' and v.asset_id = asset.id and v.deleted_at is null
              order by case v.generation_status when 'GENERATING' then 0 when 'FAILED' then 1
                       when 'NOT_STARTED' then 2 else 3 end, v.is_primary desc, v.id
              limit 1) as image_generation_status,
            (select image.id from asset_visual_variant v
              join ai_image_result image on image.tenant_id = v.tenant_id and image.project_id = v.project_id
                and image.target_type = 'VISUAL_VARIANT' and image.target_id = v.id
                and image.status = 'ACTIVE' and image.is_selected = false
              where v.tenant_id = asset.tenant_id and v.project_id = asset.project_id
                and v.asset_type = '%1$s' and v.asset_id = asset.id and v.deleted_at is null
                and ((image.task_id = v.generation_task_id and v.generation_status = 'COMPLETED')
                     or image.id = v.current_image_result_id)
                and not exists (select 1 from ai_image_result confirmed
                  where confirmed.tenant_id = v.tenant_id and confirmed.project_id = v.project_id
                    and confirmed.target_type = 'VISUAL_VARIANT' and confirmed.target_id = v.id
                    and confirmed.task_id = image.task_id and confirmed.status = 'ACTIVE'
                    and confirmed.is_selected = true)
              order by v.is_primary desc, image.id desc limit 1) as pending_image_result_id
            """.formatted(assetType);
    }

    private List<CharacterAssetSummaryResponse> characterSummaries(Long tenantId, Long projectId, Long scriptId, SummaryVisuals visuals) {
        return jdbcTemplate.query("""
            select asset.id, asset.name, asset.role_type, asset.gender, asset.age_range, asset.identity,
                   asset.personality, asset.appearance, asset.prompt, asset.status, asset.merge_target_id,
                   asset.main_image_url, asset.main_image_result_id, asset.content_json, %s
              from character_asset asset
             where asset.tenant_id = ? and asset.project_id = ? and asset.deleted_at is null
               and (asset.script_id = ? or asset.script_id is null)
             order by asset.id
            """.formatted(assetImagePreviewColumns("CHARACTER")), (rs, rowNum) -> new CharacterAssetSummaryResponse(rs.getLong("id"), rs.getString("name"),
                rs.getString("role_type"), rs.getString("gender"), rs.getString("age_range"),
                rs.getString("identity"), splitTags(rs.getString("personality")), rs.getString("appearance"),
                rs.getString("prompt"), rs.getString("status"), rs.getObject("merge_target_id", Long.class),
                materialFileAccessService.publicUrl(rs.getString("main_image_url")),
                mainImageThumbnailUrl(projectId, rs.getObject("main_image_result_id", Long.class)),
                new AssetImagePreview(rs.getString("image_generation_status"),
                    mainImageThumbnailUrl(projectId, rs.getObject("pending_image_result_id", Long.class))),
                visuals.summary("CHARACTER", rs),
                characterAliasNames(rs.getString("content_json"))),
            tenantId, projectId, scriptId);
    }

    private List<String> characterAliasNames(String contentJson) {
        if (contentJson == null || contentJson.isBlank()) return List.of();
        try {
            JsonNode aliases = objectMapper.readTree(contentJson).path("aliases");
            if (!aliases.isArray()) return List.of();
            var names = new java.util.LinkedHashSet<String>();
            for (JsonNode alias : aliases) {
                JsonNode name = alias.isTextual() ? alias : alias.path("name");
                if (name.isTextual() && !name.textValue().isBlank()) names.add(name.textValue().strip());
            }
            return List.copyOf(names);
        } catch (JsonProcessingException exception) {
            return List.of();
        }
    }

    private List<SceneAssetSummaryResponse> sceneSummaries(Long tenantId, Long projectId, Long scriptId, SummaryVisuals visuals) {
        return jdbcTemplate.query("""
            select asset.id, asset.name, asset.scene_type, asset.time_atmosphere, asset.description,
                   asset.visual_style, asset.prompt, asset.status, asset.merge_target_id, asset.main_image_url,
                   asset.main_image_result_id, %s
              from scene_asset asset
             where asset.tenant_id = ? and asset.project_id = ? and asset.deleted_at is null
               and (asset.script_id = ? or asset.script_id is null)
             order by asset.id
            """.formatted(assetImagePreviewColumns("SCENE")), (rs, rowNum) -> new SceneAssetSummaryResponse(rs.getLong("id"), rs.getString("name"),
                rs.getString("scene_type"), rs.getString("time_atmosphere"), rs.getString("description"),
                rs.getString("visual_style"), rs.getString("prompt"), rs.getString("status"),
                rs.getObject("merge_target_id", Long.class), materialFileAccessService.publicUrl(rs.getString("main_image_url")),
                mainImageThumbnailUrl(projectId, rs.getObject("main_image_result_id", Long.class)),
                new AssetImagePreview(rs.getString("image_generation_status"),
                    mainImageThumbnailUrl(projectId, rs.getObject("pending_image_result_id", Long.class))),
                visuals.summary("SCENE", rs)),
            tenantId, projectId, scriptId);
    }

    private List<PropAssetSummaryResponse> propSummaries(Long tenantId, Long projectId, Long scriptId, SummaryVisuals visuals) {
        return jdbcTemplate.query("""
            select asset.id, asset.name, asset.prop_type, asset.appearance, asset.plot_function, asset.prompt,
                   asset.status, asset.merge_target_id, asset.main_image_url, asset.main_image_result_id, %s
              from prop_asset asset
             where asset.tenant_id = ? and asset.project_id = ? and asset.deleted_at is null
               and (asset.script_id = ? or asset.script_id is null)
             order by asset.id
            """.formatted(assetImagePreviewColumns("PROP")), (rs, rowNum) -> new PropAssetSummaryResponse(rs.getLong("id"), rs.getString("name"),
                rs.getString("prop_type"), rs.getString("appearance"), rs.getString("plot_function"),
                rs.getString("prompt"), rs.getString("status"), rs.getObject("merge_target_id", Long.class),
                materialFileAccessService.publicUrl(rs.getString("main_image_url")),
                mainImageThumbnailUrl(projectId, rs.getObject("main_image_result_id", Long.class)),
                new AssetImagePreview(rs.getString("image_generation_status"),
                    mainImageThumbnailUrl(projectId, rs.getObject("pending_image_result_id", Long.class))),
                visuals.summary("PROP", rs)),
            tenantId, projectId, scriptId);
    }

    private String mainImageThumbnailUrl(Long projectId, Long resultId) {
        return resultId == null ? null
            : "/api/projects/%d/ai-image-results/%d/thumbnail".formatted(projectId, resultId);
    }

    private List<StoryboardResponse> storyboardPage(Long tenantId, Long projectId, int episodeNo, int limit, int offset) {
        List<StoryboardResponse> page = jdbcTemplate.query("""
            select id, shot_no, coalesce(storyboard_no, shot_no) storyboard_no, episode_id, episode_no,
                   shot_type, visual_description, characters, scene, props, dialogue, duration_seconds, shot_plan_json,
                   prompt_document_json, material_binding_status, source_fingerprint, generated_by_run_id,
                   image_prompt, video_prompt, first_frame_url, current_video_result_id, current_video_url,
                   current_shot_result_id, current_shot_video_url, video_generation_settings_json
              from storyboard where tenant_id = ? and project_id = ? and episode_no = ? and deleted_at is null
             order by shot_no, id limit ? offset ?
            """, (rs, rowNum) -> new StoryboardResponse(rs.getLong("id"), projectId, rs.getInt("shot_no"),
                rs.getInt("storyboard_no"), rs.getObject("episode_id", Long.class), rs.getInt("episode_no"),
                rs.getString("shot_type"), rs.getString("visual_description"), rs.getString("characters"),
                rs.getString("scene"), rs.getString("props"), rs.getString("dialogue"),
                rs.getObject("duration_seconds", Integer.class),
                readJson(rs.getString("shot_plan_json")), readJson(rs.getString("prompt_document_json")),
                rs.getString("material_binding_status"), rs.getString("source_fingerprint"),
                rs.getObject("generated_by_run_id", Long.class), rs.getString("image_prompt"),
                rs.getString("video_prompt"), materialFileAccessService.publicUrl(rs.getString("first_frame_url")),
                rs.getObject("current_video_result_id", Long.class),
                materialFileAccessService.publicUrl(rs.getString("current_video_url")),
                rs.getObject("current_shot_result_id", Long.class),
                materialFileAccessService.publicUrl(rs.getString("current_shot_video_url")), List.of(), readJson(rs.getString("video_generation_settings_json")), StoryboardEditVersion.read(rs)),
            tenantId, projectId, episodeNo, limit, offset);
        Map<Long, List<StoryboardAssetReferenceResponse>> references =
            storyboardAssetReferenceRepository.listResponsesForStoryboards(
                tenantId, projectId, page.stream().map(StoryboardResponse::id).toList());
        return page.stream().map(storyboard -> storyboard.withAssetReferences(
            references.getOrDefault(storyboard.id(), List.of())).forBrowser()).toList();
    }

    private com.fasterxml.jackson.databind.JsonNode readJson(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return objectMapper.readTree(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("分镜结构化数据损坏。", exception);
        }
    }

    private String writeJson(com.fasterxml.jackson.databind.JsonNode value) {
        return value == null ? null : value.toString();
    }

    private List<String> splitTags(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split("[、,，]"))
            .map(String::trim)
            .filter(item -> !item.isBlank())
            .toList();
    }

    private ScriptEntity requireScript(Long tenantId, Long projectId) {
        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        if (script == null || script.getContent() == null || script.getContent().isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前项目暂无可用剧本。");
        }
        return script;
    }




    private ScriptVersionEntity createVersion(TenantContext context, Long projectId, Long scriptId, String sourceType, String inputSummary, String content, Long callLogId, LocalDateTime now) {
        ScriptVersionEntity version = new ScriptVersionEntity();
        version.setTenantId(context.tenantId());
        version.setProjectId(projectId);
        version.setScriptId(scriptId);
        version.setVersionNo(scriptVersionMapper.countByScript(context.tenantId(), scriptId).intValue() + 1);
        version.setSourceType(sourceType);
        version.setInputSummary(inputSummary);
        version.setContent(content);
        version.setAiCallLogId(callLogId);
        version.setStatus("DRAFT");
        version.setCreatedBy(context.userId());
        version.setCreatedAt(now);
        scriptVersionMapper.insert(version);
        queryCache.invalidateProjectAfterCommit(version.getTenantId(),version.getProjectId(),
            com.antshorttv.querycache.QueryResultCache.Region.SCRIPT);
        ScriptEntity script = scriptMapper.selectById(scriptId);
        if (script != null) {
            reconcileEpisodes(script, version);
        }
        return version;
    }

    private void reconcileEpisodes(ScriptEntity script, ScriptVersionEntity version) {
        scriptEpisodeService.reconcileAndPersist(
            script.getTenantId(),
            script.getProjectId(),
            script.getId(),
            version.getId(),
            ScriptEpisodeParser.parse(version.getContent())
        );
    }

    private Long insertStoryboard(
        Long tenantId,
        Long projectId,
        Long scriptId,
        Long episodeId,
        Long userId,
        Integer episodeNo,
        Integer shotNo,
        String sceneNo,
        String shotType,
        String visualDescription,
        String characters,
        String actions,
        String dialogue,
        String scene,
        String props,
        String mood,
        Integer durationSeconds,
        String imagePrompt,
        String videoPrompt,
        String status
    ) {
        String sql = """
            insert into storyboard
              (tenant_id, project_id, script_id, episode_id, episode_no, shot_no, scene_no, shot_type, visual_description, characters, actions, dialogue, scene, props, mood, duration_seconds, image_prompt, video_prompt, status, created_by, created_at, updated_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now())
            """;
        Object[] values = {
            tenantId,
            projectId,
            scriptId,
            episodeId,
            episodeNo == null ? 1 : episodeNo,
            shotNo == null ? nextShotNo(tenantId, projectId, episodeNo == null ? 1 : episodeNo) : shotNo,
            blankToNull(sceneNo),
            defaultValue(shotType, "中景"),
            visualDescription.trim(),
            blankToNull(characters),
            blankToNull(actions),
            blankToNull(dialogue),
            blankToNull(scene),
            blankToNull(props),
            blankToNull(mood),
            durationSeconds == null ? 5 : durationSeconds,
            blankToNull(imagePrompt),
            blankToNull(videoPrompt),
            normalizeStatus(status),
            userId
        };
        KeyHolder key = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(sql, new String[] {"id"});
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            return statement;
        }, key);
        return java.util.Objects.requireNonNull(key.getKey(), "Storyboard insert did not return an ID").longValue();
    }

    private int nextShotNo(Long tenantId, Long projectId, Integer episodeNo) {
        Integer max = jdbcTemplate.queryForObject("""
            select coalesce(max(shot_no), 0)
              from storyboard
             where tenant_id = ? and project_id = ? and episode_no = ? and deleted_at is null
            """, Integer.class, tenantId, projectId, episodeNo);
        return max == null ? 1 : max + 1;
    }

    private Long lockStoryboardEpisode(Long tenantId, Long projectId, Long scriptId, Integer episodeNo) {
        if (scriptId == null) return null;
        List<Long> ids = jdbcTemplate.queryForList("""
            select id from script_episode
             where tenant_id=? and project_id=? and script_id=? and episode_no=?
               and status='ACTIVE' and retired_at is null order by id desc limit 1 for update
            """, Long.class, tenantId, projectId, scriptId, episodeNo == null ? 1 : episodeNo);
        return ids.isEmpty() ? null : ids.get(0);
    }

    private String normalizeElementType(String elementType) {
        String value = elementType == null ? "" : elementType.trim().toUpperCase(Locale.ROOT);
        if (!List.of("CHARACTER", "SCENE", "PROP").contains(value)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择元素类型。");
        }
        return value;
    }

    private String normalizePromptTarget(String targetType) {
        String value = targetType == null ? "" : targetType.trim().toUpperCase(Locale.ROOT);
        if (!List.of("ALL", "CHARACTER", "SCENE", "PROP", "STORYBOARD").contains(value)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择提示词生成对象。");
        }
        return value;
    }

    private AssetRecognitionScope parseAssetScope(String targetType) {
        try {
            return AssetRecognitionScope.valueOf(targetType == null ? "" : targetType.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择 ALL、CHARACTER、SCENE 或 PROP 资产范围。");
        }
    }

    private AssetPromptPolicy parseAssetPromptPolicy(String promptPolicy) {
        try {
            return AssetPromptPolicy.valueOf(promptPolicy == null ? "" : promptPolicy.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "提示词策略必须为 FILL_EMPTY 或 REGENERATE_ALL。");
        }
    }

    private String elementTable(String elementType) {
        return switch (elementType) {
            case "CHARACTER" -> "character_asset";
            case "SCENE" -> "scene_asset";
            case "PROP" -> "prop_asset";
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择元素类型。");
        };
    }

    private String normalizeStatus(String status) {
        String value = status == null || status.isBlank() ? "DRAFT" : status.trim().toUpperCase(Locale.ROOT);
        if (!List.of("DRAFT", "CONFIRMED", "APPLIED", "PENDING_REVIEW").contains(value)) {
            return "DRAFT";
        }
        return value;
    }

    private record StoryboardUpdateState(
        Integer episodeNo,
        Integer shotNo,
        Integer storyboardNo,
        String sceneNo,
        String shotType,
        String characters,
        String actions,
        String dialogue,
        String scene,
        String props,
        String mood,
        Integer durationSeconds,
        String imagePrompt,
        String videoPrompt,
        String status,
        Long episodeId,
        String editVersion
    ) {
    }

    private String joinTags(List<String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        String joined = values.stream()
            .map(item -> item == null ? "" : item.trim())
            .filter(item -> !item.isBlank())
            .reduce((left, right) -> left + "、" + right)
            .orElse("");
        return joined.isBlank() ? null : joined;
    }

    private String defaultValue(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String trimSummary(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= 1000 ? trimmed : trimmed.substring(0, 1000);
    }

    private String resolveTitle(ProjectEntity project, GenerateScriptRequest request) {
        return request.title() == null || request.title().isBlank()
            ? project.name
            : request.title().trim();
    }

    private String buildScriptContent(String title, GenerateScriptRequest request) {
        int episodeCount = request.episodeCount() == null ? 12 : request.episodeCount();
        int duration = request.duration() == null ? 90 : request.duration();
        String style = request.styleRequirement() == null || request.styleRequirement().isBlank()
            ? "强冲突、快节奏"
            : request.styleRequirement().trim();
        return """
            剧名：《%s》
            题材：%s
            规格：%d集，每集约%d秒
            风格：%s

            故事简介：
            %s。故事围绕主角回归、身份反转和情感拉扯展开，以快节奏冲突推动每集结尾钩子。

            核心看点：
            1. 三秒进入冲突，快速建立主角困境。
            2. 每集结尾保留反转钩子。
            3. 人物关系持续升级，适合短剧连续追看。

            第1集
            场景一：雨夜，林家老宅门口。
            主角拖着行李箱站在铁门外，雨水顺着发梢落下。
            主角：三年前你们把我赶出去，今天我回来，只拿回属于我的东西。

            场景二：宴会厅。
            宾客的笑声戛然而止，旧日熟人在人群后方认出主角。
            旧日熟人：这不可能，她怎么会回来？

            本集钩子：
            主角拿出旧股权协议，协议末页却出现关键人物的签名。
            """.formatted(title, request.genre(), episodeCount, duration, style, request.storyIdea());
    }
}

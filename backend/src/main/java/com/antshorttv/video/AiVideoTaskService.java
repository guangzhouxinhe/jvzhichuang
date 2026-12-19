package com.antshorttv.video;

import com.antshorttv.accounting.AiExecutionCostSummary;
import com.antshorttv.accounting.AiAccountingJson;
import com.antshorttv.accounting.AiUsageAccountingService;
import com.antshorttv.accounting.AiUsageCommand;
import com.antshorttv.accounting.AiUsageContext;
import com.antshorttv.accounting.AiUsageMetric;
import com.antshorttv.ai.AiCapability;
import com.antshorttv.ai.AiGatewayException;
import com.antshorttv.ai.AiInvocationRequest;
import com.antshorttv.ai.AiInvocationResult;
import com.antshorttv.ai.AiModelRoute;
import com.antshorttv.ai.AiModelRouter;
import com.antshorttv.ai.ProjectAiConfigService;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.common.MediaPage;
import com.antshorttv.common.MediaPageQueries;
import com.antshorttv.common.PageBounds;
import com.antshorttv.execution.AiExecutionCreateCommand;
import com.antshorttv.execution.AiExecutionClaim;
import com.antshorttv.execution.AiExecutionClaimService;
import com.antshorttv.execution.AiExecutionPools;
import com.antshorttv.execution.AiExecutionPoolType;
import com.antshorttv.execution.AiExecutionLeaseKeeper;
import com.antshorttv.execution.AiExecutionAttemptEntity;
import com.antshorttv.execution.AiExecutionAttemptMapper;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.execution.AiExecutionTaskEntity;
import com.antshorttv.execution.AiExecutionTaskMapper;
import com.antshorttv.material.MaterialFileAccessService;
import com.antshorttv.material.StoryboardCharacterVoiceService;
import com.antshorttv.material.VideoMaterialEntity;
import com.antshorttv.material.VideoMaterialMapper;
import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.operationlog.OperationResult;
import com.antshorttv.points.AiPointReservationEntity;
import com.antshorttv.points.AiPointReservationMapper;
import com.antshorttv.points.AiPointSettlementService;
import com.antshorttv.points.AiSettlementOutcome;
import com.antshorttv.points.PointAccountingService;
import com.antshorttv.project.ProjectEntity;
import com.antshorttv.project.ProjectAccessResolver;
import com.antshorttv.project.ProjectOperationLogEntity;
import com.antshorttv.project.ProjectOperationLogMapper;
import com.antshorttv.project.ProjectProductionAdmission;
import com.antshorttv.script.StoryboardEntity;
import com.antshorttv.script.StoryboardMapper;
import com.antshorttv.script.StoryboardPromptCompiler;
import com.antshorttv.script.StoryboardAssetReferenceEntity;
import com.antshorttv.script.StoryboardAssetReferenceRepository;
import com.antshorttv.security.TenantContext;
import com.antshorttv.security.TenantContextResolver;
import com.antshorttv.storage.ObjectStorageService;
import com.antshorttv.storage.ObjectStorageKeyFactory;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class AiVideoTaskService {
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.ai.VideoQueryRecoveryService videoQueryRecovery;
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.script.PropProductionService propProduction;
    private static final Logger LOGGER = LoggerFactory.getLogger(AiVideoTaskService.class);
    private static final List<String> CANCELABLE_STATUSES = List.of("PENDING", "SUBMITTING", "GENERATING");
    private static final List<Integer> SUPPORTED_DURATIONS = List.of(5, 8, 10);
    private static final List<String> SUPPORTED_ASPECT_RATIOS = List.of("9:16", "16:9", "1:1");

    @org.springframework.beans.factory.annotation.Autowired private VideoTaskPresentation videoPresentation;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.project.ProjectMediaReferenceGuard projectMediaReferences;
    private SeedanceAvatarRecoveryService avatarRecovery;
    private com.antshorttv.avatar.ArkAssetPool avatarAssets;
    private org.springframework.jdbc.core.JdbcTemplate avatarJdbc;
    private com.antshorttv.rbac.RbacPermissionService avatarPermissions;
    private ModelAccessibleVideoUrlResolver avatarUrls;
    @org.springframework.beans.factory.annotation.Autowired private PointAccountingService pointAccounting;
    @org.springframework.beans.factory.annotation.Autowired
    void setAvatarRecovery(SeedanceAvatarRecoveryService recovery, com.antshorttv.avatar.ArkAssetPool assets,
        org.springframework.jdbc.core.JdbcTemplate jdbc, com.antshorttv.rbac.RbacPermissionService permissions,ModelAccessibleVideoUrlResolver urls) {
        this.avatarRecovery=recovery;this.avatarAssets=assets;this.avatarJdbc=jdbc;this.avatarPermissions=permissions;this.avatarUrls=urls;
    }
    private final ProjectAccessResolver projectAccessResolver;
    private final StoryboardMapper storyboardMapper;
    private final AiVideoTaskMapper aiVideoTaskMapper;
    private final AiVideoTaskReferenceMapper referenceMapper;
    private final AiVideoResultMapper aiVideoResultMapper;
    private final VideoMaterialMapper materialMapper;
    private final ProjectOperationLogMapper projectOperationLogMapper;
    private final TenantContextResolver tenantContextResolver;
    private final OperationLogService operationLogService;
    private final MaterialFileAccessService materialFileAccessService;
    private final ObjectStorageService objectStorageService;
    private final ObjectStorageKeyFactory objectStorageKeyFactory;
    private final AiTaskExecutionSupport executionSupport;
    private final AiVideoProviderAdapter providerAdapter;
    private final SeedanceArkVideoProviderAdapter seedanceArkProviderAdapter;
    private final StoryboardPromptCompiler promptCompiler;
    private final AvailableVideoReferences availableVideoReferences;
    private final AiVideoCoverService videoCoverService;
    private final StoryboardAssetReferenceRepository storyboardReferenceRepository;
    private final VideoTaskReferenceResolver referenceResolver;
    private final CharacterVoiceVideoReferences characterVoiceReferences;
    @org.springframework.beans.factory.annotation.Autowired private VideoContinuationReferences continuationReferences;
    @org.springframework.beans.factory.annotation.Autowired private VideoContinuationSnapshot continuationSnapshots;
    private final VideoReferenceSubsetSelector referenceSubsetSelector;
    private final SeedanceVideoRequestValidator seedanceValidator;
    private final com.antshorttv.ai.AiInvocationService invocationService;
    private final ProjectAiConfigService projectAiConfigService;
    private final AiModelRouter aiModelRouter;
    private final AiExecutionService executionService;
    private final AiExecutionTaskMapper executionTaskMapper;
    private final AiExecutionAttemptMapper executionAttemptMapper;
    private final AiUsageAccountingService usageAccountingService;
    private final ObjectMapper objectMapper;
    private final AiPointReservationMapper reservationMapper;
    private final AiPointSettlementService pointSettlementService;
    private final AiExecutionClaimService claimService;
    private final AiExecutionPools executionPools;
    private final AiExecutionLeaseKeeper leaseKeeper;
    private final TransactionTemplate transactions;
    private final Duration claimTimeout;
    private final int taskTimeoutMinutes;
    private final int pollRetryLimit;
    private final int dueTaskBatchSize;
    private final boolean mockProviderEnabled;

    public AiVideoTaskService(
        ProjectAccessResolver projectAccessResolver,
        StoryboardMapper storyboardMapper,
        AiVideoTaskMapper aiVideoTaskMapper,
        AiVideoTaskReferenceMapper referenceMapper,
        AiVideoResultMapper aiVideoResultMapper,
        VideoMaterialMapper materialMapper,
        ProjectOperationLogMapper projectOperationLogMapper,
        TenantContextResolver tenantContextResolver,
        OperationLogService operationLogService,
        MaterialFileAccessService materialFileAccessService,
        ObjectStorageService objectStorageService,
        ObjectStorageKeyFactory objectStorageKeyFactory,
        AiTaskExecutionSupport executionSupport,
        AiVideoProviderAdapter providerAdapter,
        SeedanceArkVideoProviderAdapter seedanceArkProviderAdapter,
        StoryboardPromptCompiler promptCompiler,
        AvailableVideoReferences availableVideoReferences,
        AiVideoCoverService videoCoverService,
        StoryboardAssetReferenceRepository storyboardReferenceRepository,
        VideoTaskReferenceResolver referenceResolver,
        CharacterVoiceVideoReferences characterVoiceReferences,
        VideoReferenceSubsetSelector referenceSubsetSelector,
        SeedanceVideoRequestValidator seedanceValidator,
        com.antshorttv.ai.AiInvocationService invocationService,
        ProjectAiConfigService projectAiConfigService,
        AiModelRouter aiModelRouter,
        AiExecutionService executionService,
        AiExecutionTaskMapper executionTaskMapper,
        AiExecutionAttemptMapper executionAttemptMapper,
        AiUsageAccountingService usageAccountingService,
        ObjectMapper objectMapper,
        AiPointReservationMapper reservationMapper,
        AiPointSettlementService pointSettlementService,
        AiExecutionClaimService claimService,
        AiExecutionPools executionPools,
        AiExecutionLeaseKeeper leaseKeeper,
        PlatformTransactionManager transactionManager,
        @Value("${ai.execution.claim-timeout:PT10M}") Duration claimTimeout,
        @Value("${ai.video.task-timeout-minutes:20}") int taskTimeoutMinutes,
        @Value("${ai.video.poll-retry-limit:3}") int pollRetryLimit,
        @Value("${ai.video.due-task-batch-size:20}") int dueTaskBatchSize,
        @Value("${ai.testing.mock-provider-enabled:false}") boolean mockProviderEnabled
    ) {
        this.projectAccessResolver = projectAccessResolver;
        this.storyboardMapper = storyboardMapper;
        this.aiVideoTaskMapper = aiVideoTaskMapper;
        this.referenceMapper = referenceMapper;
        this.aiVideoResultMapper = aiVideoResultMapper;
        this.materialMapper = materialMapper;
        this.projectOperationLogMapper = projectOperationLogMapper;
        this.tenantContextResolver = tenantContextResolver;
        this.operationLogService = operationLogService;
        this.materialFileAccessService = materialFileAccessService;
        this.objectStorageService = objectStorageService;
        this.objectStorageKeyFactory = objectStorageKeyFactory;
        this.executionSupport = executionSupport;
        this.providerAdapter = providerAdapter;
        this.seedanceArkProviderAdapter = seedanceArkProviderAdapter;
        this.promptCompiler = promptCompiler;
        this.availableVideoReferences = availableVideoReferences;
        this.videoCoverService = videoCoverService;
        this.storyboardReferenceRepository = storyboardReferenceRepository;
        this.referenceResolver = referenceResolver;
        this.characterVoiceReferences = characterVoiceReferences;
        this.referenceSubsetSelector = referenceSubsetSelector;
        this.seedanceValidator = seedanceValidator;
        this.invocationService = invocationService;
        this.projectAiConfigService = projectAiConfigService;
        this.aiModelRouter = aiModelRouter;
        this.executionService = executionService;
        this.executionTaskMapper = executionTaskMapper;
        this.executionAttemptMapper = executionAttemptMapper;
        this.usageAccountingService = usageAccountingService;
        this.objectMapper = objectMapper;
        this.reservationMapper = reservationMapper;
        this.pointSettlementService = pointSettlementService;
        this.claimService = claimService;
        this.executionPools = executionPools;
        this.leaseKeeper = leaseKeeper;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.claimTimeout = claimTimeout;
        this.taskTimeoutMinutes = taskTimeoutMinutes;
        this.pollRetryLimit = pollRetryLimit;
        this.dueTaskBatchSize = dueTaskBatchSize;
        this.mockProviderEnabled = mockProviderEnabled;
    }

    public List<AiVideoTaskResponse> list(Long tenantId, Long projectId, String status, Long storyboardId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        return videoViews(aiVideoTaskMapper.selectByProject(tenantId, projectId, null, storyboardId))
            .stream().filter(view -> status==null || status.isBlank() || status.equals(view.task().status))
            .map(view -> AiVideoTaskResponse.from(view.task(), aiVideoResultMapper.selectByTask(tenantId, projectId, view.resultTaskId())))
            .toList();
    }

    public AiVideoTaskResponse detail(Long tenantId, Long projectId, Long taskId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        AiVideoTaskEntity task = requireTask(tenantId, projectId, taskId);
        return previewResponses(tenantId, projectId, List.of(task)).get(0);
    }

    public MediaPage<AiVideoTaskResponse> list(
        Long tenantId, Long projectId, String status, Long storyboardId, Integer current, Integer pageSize
    ) {
        requireProjectAccess(tenantContextResolver.requireActiveMember(tenantId), projectId);
        var query = MediaPageQueries.<AiVideoTaskEntity>projectQuery(tenantId, projectId).isNull("deleted_at")
            .isNull("avatar_recovery_source_task_id");
        if (status != null && !status.isBlank()) query.apply("id in (select t.id from ai_video_task t left join ai_execution_task e on e.id=t.execution_id and e.tenant_id=t.tenant_id "
            +VideoTaskPresentation.JOIN+" where ("+VideoTaskPresentation.DOMAIN_STATE+")={0})",status);
        if (storyboardId != null) query.eq("storyboard_id", storyboardId);
        var page = MediaPageQueries.select(aiVideoTaskMapper, query, PageBounds.of(current, pageSize), q -> q
            .select(AiVideoTaskEntity.class, f -> !Set.of("prompt", "compiled_prompt", "negative_prompt", "first_frame_url",
                "last_frame_url", "reference_images", "provider_result_metadata_json").contains(f.getColumn()))
            .orderByDesc("created_at", "id"));
        return new MediaPage<>(previewResponses(tenantId, projectId, page.data()), page.current(), page.pageSize(), page.total());
    }

    public MediaPage<AiVideoResultResponse> results(
        Long tenantId, Long projectId, Long taskId, Long storyboardId, Integer current, Integer pageSize
    ) {
        requireProjectAccess(tenantContextResolver.requireActiveMember(tenantId), projectId);
        if (taskId != null) taskId=videoViews(List.of(requireTask(tenantId, projectId, taskId))).get(0).resultTaskId();
        var query = MediaPageQueries.<AiVideoResultEntity>projectQuery(tenantId, projectId).eq("status", "ACTIVE");
        if (taskId != null) query.eq("task_id", taskId);
        if (storyboardId != null) query.eq("storyboard_id", storyboardId);
        query.inSql("task_id", "select id from ai_video_task where deleted_at is null");
        return MediaPageQueries.select(aiVideoResultMapper, query, PageBounds.of(current, pageSize)).map(AiVideoResultResponse::fromBrowser);
    }

    private List<AiVideoTaskResponse> previewResponses(Long tenantId, Long projectId, List<AiVideoTaskEntity> tasks) {
        if (tasks.isEmpty()) return List.of();
        var views=videoViews(tasks);
        var ids = views.stream().map(VideoTaskPresentation.View::resultTaskId).toList();
        var representatives = aiVideoResultMapper.selectList(MediaPageQueries.<AiVideoResultEntity>representativeQuery(
            "ai_video_result", tenantId, projectId, ids, "ACTIVE", "is_selected"));
        var grouped = representatives.stream().collect(java.util.stream.Collectors.groupingBy(result -> result.taskId));
        var counts = MediaPageQueries.resultCounts(aiVideoResultMapper, tenantId, projectId, ids, "ACTIVE", "task_id");
        return views.stream().map(view -> AiVideoTaskResponse.from(view.task(),
            grouped.getOrDefault(view.resultTaskId(), List.of()), counts.getOrDefault(view.resultTaskId(), 0L))).toList();
    }

    @Transactional(readOnly = true)
    public JsonNode freezeContinuation(Long tenantId, Long projectId, CreateAiVideoTaskRequest request) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProjectAccess(context, projectId);
        if (!avatarPermissions.hasProjectPermission(context, projectId, "STORYBOARD:EDIT")
            || !avatarPermissions.hasProjectPermission(context, projectId, "AI_VIDEO_TASK:CREATE")
            || !avatarPermissions.hasProjectPermission(context, projectId, "AI_SERVICE:USE"))
            throw new BusinessException(ErrorCode.FORBIDDEN, "Video continuation requires storyboard and generation permissions.");
        StoryboardEntity storyboard = requireStoryboard(tenantId, projectId, request.storyboardId());
        AiModelRoute route = resolveVideoModel(tenantId, projectId, request.modelId());
        if (!supportsContinuation(route)) throw new BusinessException(ErrorCode.VALIDATION_ERROR,
            "Selected model does not support continuation video references.");
        var prepared = prepareContinuationBase(project, storyboard, route, request);
        var frozen = objectMapper.createObjectNode().put("tenantId", tenantId).put("projectId", projectId)
            .put("createdBy", context.userId()).put("providerCode", route.provider().getCode());
        frozen.set("request", objectMapper.valueToTree(request));
        frozen.set("firstFrameImageId", objectMapper.valueToTree(
            request.firstFrameImageId() == null ? storyboard.firstFrameImageId : request.firstFrameImageId()));
        try {
            frozen.set("snapshot", objectMapper.readTree(prepared.snapshotJson()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("Unable to freeze video request.", exception);
        }
        return frozen;
    }

    public AiVideoTaskResponse createFrozenContinuation(Long tenantId, Long projectId, JsonNode frozen,
        VideoContinuationSettingsService.Settings configuration) {
        var persist = prepareFrozenContinuation(tenantId, projectId, frozen, configuration);
        return transactions.execute(status -> {
            pointAccounting.lockAccount(tenantId);
            ProjectProductionAdmission.lockWritable(avatarJdbc, tenantId, projectId);
            return persist.get();
        });
    }

    java.util.function.Supplier<AiVideoTaskResponse> prepareFrozenContinuation(Long tenantId, Long projectId,
        JsonNode frozen, VideoContinuationSettingsService.Settings configuration) {
        return prepareFrozenContinuation(tenantId, projectId, frozen, configuration, true);
    }

    java.util.function.Supplier<AiVideoTaskResponse> prepareFrozenContinuation(Long tenantId, Long projectId,
        JsonNode frozen, VideoContinuationSettingsService.Settings configuration, boolean consumeSingleShotTail) {
        return prepareFrozenContinuation(tenantId, projectId, frozen, configuration, consumeSingleShotTail, null, null);
    }

    java.util.function.Supplier<AiVideoTaskResponse> prepareFrozenContinuation(Long tenantId, Long projectId,
        JsonNode frozen, VideoContinuationSettingsService.Settings configuration, boolean consumeSingleShotTail,
        Long runId, Runnable runGuard) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        if (frozen == null || frozen.path("tenantId").asLong() != tenantId
            || frozen.path("projectId").asLong() != projectId || frozen.path("createdBy").asLong() != context.userId())
            throw new BusinessException(ErrorCode.FORBIDDEN, "Frozen request scope does not match.");
        if (!avatarPermissions.hasProjectPermission(context, projectId, "STORYBOARD:EDIT")
            || !avatarPermissions.hasProjectPermission(context, projectId, "AI_VIDEO_TASK:CREATE")
            || !avatarPermissions.hasProjectPermission(context, projectId, "AI_SERVICE:USE"))
            throw new BusinessException(ErrorCode.FORBIDDEN, "Video generation permission is required.");
        var request = objectMapper.convertValue(frozen.path("request"), CreateAiVideoTaskRequest.class);
        var storyboard = requireStoryboard(tenantId, projectId, request.storyboardId());
        var route = resolveVideoModel(tenantId, projectId, frozen.path("snapshot").path("modelId").asLong());
        if (!supportsContinuation(route) || !route.provider().getCode().equals(frozen.path("providerCode").asText()))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Frozen video model route changed.");
        var snapshot = continuationSnapshots.bind(tenantId, projectId, storyboard.id, route.model(),
            frozen.path("snapshot"), configuration);
        JsonNode executionSnapshot = runId != null && avatarAssets != null && isSeedance(route)
            ? avatarAssets.prepareRunImages(tenantId, projectId, runId, storyboard.id, snapshot, runGuard) : snapshot;
        if (executionSnapshot == null) return null;
        // Signed URL renewal must not change the identity of a frozen shot request.
        String identity = hash(tenantId + ":" + projectId + ":" + storyboard.id + ":" + frozen + ":" + configuration);
        var refreshed = avatarUrls.refreshSnapshotUrls(executionSnapshot,tenantId,projectId);
        List<VideoTaskReferenceResolver.ResolvedReference> references = objectMapper.convertValue(refreshed.path("references"),
            new com.fasterxml.jackson.core.type.TypeReference<List<VideoTaskReferenceResolver.ResolvedReference>>() {});
        String firstFrameUrl = references.stream().filter(value -> "IMAGE".equals(value.reference().mediaType()))
            .map(VideoTaskReferenceResolver.ResolvedReference::browserDisplayUrl).filter(java.util.Objects::nonNull)
            .findFirst().orElse(null);
        storyboard.firstFrameImageId = frozen.path("firstFrameImageId").isNumber()
            ? frozen.path("firstFrameImageId").asLong() : null;
        var prepared = new PreparedVideoRequest(refreshed.path("compiledPrompt").asText(), firstFrameUrl,
            refreshed.path("duration").asInt(), refreshed.path("ratio").asText(), refreshed.path("resolution").asText(),
            refreshed.path("generateAudio").asBoolean(), refreshed.path("watermark").asBoolean(), refreshed.toString(),
            identity, refreshed.path("billingDurationSeconds").asInt(), references);
        return () -> {
            // Frozen inputs do not read live prop policy; recheck current authorization before persisting.
            requireProjectAccess(context, projectId);
            if (!avatarPermissions.hasProjectPermission(context, projectId, "STORYBOARD:EDIT")
                || !avatarPermissions.hasProjectPermission(context, projectId, "AI_VIDEO_TASK:CREATE")
                || !avatarPermissions.hasProjectPermission(context, projectId, "AI_SERVICE:USE"))
                throw new BusinessException(ErrorCode.FORBIDDEN, "Video generation permission is required.");
            requireStoryboard(tenantId, projectId, storyboard.id);
            return persistPreparedTask(context, projectId, storyboard, route, request, prepared, null, false, consumeSingleShotTail);
        };
    }

    @Transactional
    public AiVideoTaskResponse create(
        Long tenantId,
        Long projectId,
        CreateAiVideoTaskRequest request,
        HttpServletRequest servletRequest
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = requireProjectAccess(context, projectId);
        if(propProduction!=null) propProduction.lockProject(tenantId,projectId);
        StoryboardEntity storyboard = requireStoryboard(tenantId, projectId, request.storyboardId());
        AiModelRoute route = resolveVideoModel(tenantId, projectId, request.modelId());
        PreparedVideoRequest prepared = prepareVideoRequest(project, storyboard, route, request);
        return persistPreparedTask(context, projectId, storyboard, route, request, prepared, servletRequest, true, true);
    }

    private AiVideoTaskResponse persistPreparedTask(TenantContext context, Long projectId, StoryboardEntity storyboard,
        AiModelRoute route, CreateAiVideoTaskRequest request, PreparedVideoRequest prepared,
        HttpServletRequest servletRequest, boolean ordinaryRequest, boolean consumeSingleShotTail) {
        Long tenantId = storyboard.tenantId;
        String requestHash = prepared.requestHash();
        AiVideoTaskEntity duplicate = aiVideoTaskMapper.selectActiveDuplicate(tenantId, projectId, context.userId(), requestHash);
        if (duplicate == null && ordinaryRequest && isSeedance(route)) {
            duplicate = legacySeedanceDuplicate(tenantId, projectId, context.userId(), storyboard.id, requestHash);
        }
        if (duplicate != null) {
            return response(duplicate);
        }
        if (ordinaryRequest) {
            pointAccounting.lockAccount(tenantId);
            ProjectProductionAdmission.lockWritable(avatarJdbc, tenantId, projectId);
        }
        LocalDateTime now = LocalDateTime.now();

        AiVideoTaskEntity task = new AiVideoTaskEntity();
        task.tenantId = tenantId;
        task.projectId = projectId;
        task.storyboardId = storyboard.id;
        task.modelId = route.model().getId();
        task.providerCode = route.provider().getCode();
        task.model = route.model().getModelCode();
        task.prompt = request.prompt().trim();
        task.compiledPrompt = prepared.compiledPrompt();
        task.negativePrompt = blankToNull(request.negativePrompt());
        task.firstFrameImageId = request.firstFrameImageId() == null ? storyboard.firstFrameImageId : request.firstFrameImageId();
        task.firstFrameUrl = prepared.firstFrameUrl();
        task.lastFrameImageId = request.lastFrameImageId();
        task.lastFrameUrl = blankToNull(request.lastFrameUrl());
        requireAvailableFrames(task);
        if (route.adapter() instanceof HappyWanVideoProviderAdapter) {
            task.lastFrameUrl = task.lastFrameUrl == null || Boolean.TRUE.equals(request.textOnly())
                ? null : materialFileAccessService.publicUrl(task.lastFrameUrl);
        }
        task.durationSeconds = prepared.durationSeconds();
        task.aspectRatio = prepared.aspectRatio();
        task.resolution = prepared.resolution();
        task.generateAudio = prepared.generateAudio();
        task.watermark = prepared.watermark();
        task.requestSnapshotJson = prepared.snapshotJson();
        task.motionStrength = request.motionStrength() == null || request.motionStrength().isBlank() ? "MEDIUM" : request.motionStrength();
        task.cameraMovement = blankToNull(request.cameraMovement());
        task.randomSeed = request.randomSeed();
        task.requestHash = requestHash;
        task.pollRetryCount = 0;
        task.status = AiVideoTaskStatus.PENDING.name();
        task.createdBy = context.userId();
        task.createdAt = now;
        task.updatedAt = now;
        task.nextPollAt = now;
        aiVideoTaskMapper.insert(task);
        persistReferences(task, prepared.references(), now);
        if(avatarAssets!=null && !(route.adapter() instanceof SandAiVideoProviderAdapter)
            && !(route.adapter() instanceof HappyWanVideoProviderAdapter)
            && !(route.adapter() instanceof GptProtoVideoProviderAdapter)) {
            if(consumeSingleShotTail) avatarAssets.pinVideo(task.id,videoSnapshot(task));
            else avatarAssets.pinVideo(task.id,videoSnapshot(task),false);
        }

        AiExecutionTaskEntity execution = executionService.createWithReservation(
            new AiExecutionCreateCommand(
                tenantId,
                context.userId(),
                projectId,
                "ai_video_generate",
                "VIDEO",
                "AI_VIDEO_TASK",
                task.id,
                task.modelId,
                videoSnapshot(task).has(ReferenceAudioPlan.SNAPSHOT_FIELD) ? ReferenceAudioPlan.PHASE : "VIDEO_SUBMIT",
                "video-task:" + task.id,
                UUID.randomUUID().toString(),
                true,
                "{\"storyboardId\":%d}".formatted(task.storyboardId)
            ),
            videoAuthorizedUsage(task, prepared.billingDurationSeconds()),
            videoDimensions(task)
        );
        task.executionId = execution.id;
        aiVideoTaskMapper.updateById(task);
        recordOperation(context, projectId, "CREATE_AI_VIDEO_TASK", task.id, servletRequest);
        recordProjectLog(context, projectId, "AI_VIDEO_TASK_CREATE", "AI_VIDEO_TASK", task.id, null, task.status, servletRequest);
        return response(task);
    }

    public AiVideoTaskResponse poll(Long tenantId, Long projectId, Long taskId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        AiVideoTaskEntity task = requireTask(tenantId, projectId, taskId);
        scheduleTask(task, context.userId());
        recordOperation(context, projectId, "POLL_AI_VIDEO_TASK", task.id, servletRequest);
        return response(requireTask(tenantId, projectId, taskId));
    }

    public void pollDueTasks() {
        LocalDateTime now = LocalDateTime.now();
        recoverExpiredVideoClaims(now);
        scheduleBatch(aiVideoTaskMapper.selectDueSubmissions(now, dueTaskBatchSize),
            AiExecutionPoolType.VIDEO_SUBMIT, task -> {
                AiExecutionClaim claim = admitSubmission(task);
                if (claim != null) submitTask(task, claim);
            });
        scheduleBatch(aiVideoTaskMapper.selectDueQueries(now, dueTaskBatchSize),
            AiExecutionPoolType.VIDEO_QUERY, task -> runQueryCandidate(task, task.createdBy));
    }

    private void scheduleTask(AiVideoTaskEntity task, Long userId) {
        if (!isActiveTask(task)) return;
        if (blankToNull(task.externalTaskId) == null) {
            if (AiVideoTaskStatus.PENDING.name().equals(task.status)) scheduleSubmission(task);
            return;
        }
        AiExecutionPools.Slot slot = executionPools.tryAcquire(AiExecutionPoolType.VIDEO_QUERY);
        if (slot == null) return;
        try (slot) {
            AiVideoTaskEntity owned = claimQueryTask(task, false);
            if (owned == null) return;
            try {
                slot.submit(() -> {
                    try { processTask(owned, userId); }
                    finally { clearDomainClaim(owned); }
                });
            } catch (java.util.concurrent.RejectedExecutionException rejected) {
                clearDomainClaim(owned);
                LOGGER.debug("Video query executor unavailable for task {}", task.id, rejected);
            }
        }
    }

    private void scheduleBatch(List<AiVideoTaskEntity> tasks, AiExecutionPoolType type,
        Consumer<AiVideoTaskEntity> work) {
        var candidates = new ConcurrentLinkedQueue<>(tasks);
        for (int worker = 0; worker < tasks.size() && !candidates.isEmpty(); worker++) {
            AiExecutionPools.Slot slot = executionPools.tryAcquire(type);
            if (slot == null) return;
            try (slot) {
                // Candidates remain unclaimed until a reserved worker reaches them.
                slot.submit(() -> {
                    AiVideoTaskEntity task;
                    while (slot.canContinue() && (task = candidates.poll()) != null) {
                        try {
                            work.accept(task);
                        } catch (RuntimeException exception) {
                            LOGGER.warn("Video {} processing failed for task {}", type, task.id, exception);
                        }
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException rejected) {
                LOGGER.debug("Video executor unavailable for {}", type, rejected);
                return;
            }
        }
    }

    private AiVideoTaskEntity claimQueryTask(AiVideoTaskEntity task, boolean respectNextPoll) {
        AiTaskExecutionSupport.ClaimResult claim = executionSupport.claimAiVideoTask(
            task.id, task.status, "VIDEO_QUERY", Duration.ofMinutes(taskTimeoutMinutes));
        if (!claim.claimed()) return null;
        AiVideoTaskEntity owned = requireOwnedTask(task.id, claim);
        if ((respectNextPoll || HappyWanVideoProviderAdapter.CODE.equals(owned.providerCode))
            && owned.nextPollAt != null && owned.nextPollAt.isAfter(LocalDateTime.now())) {
            clearDomainClaim(owned);
            return null;
        }
        // Move a selected task behind its peers before processing it.
        aiVideoTaskMapper.update(null, new UpdateWrapper<AiVideoTaskEntity>()
            .set("next_poll_at", LocalDateTime.now().plusSeconds(10))
            .eq("id", owned.id).eq("execution_token", owned.executionToken));
        return owned;
    }

    private AiVideoTaskEntity requireOwnedTask(Long taskId, AiTaskExecutionSupport.ClaimResult claim) {
        AiVideoTaskEntity owned = aiVideoTaskMapper.selectById(taskId);
        if (owned == null || !java.util.Objects.equals(owned.executionToken, claim.executionToken())
            || !java.util.Objects.equals(owned.executionVersion, claim.executionVersion())) {
            throw new IllegalStateException("Video task execution claim was lost: " + taskId);
        }
        return owned;
    }

    private void runQueryCandidate(AiVideoTaskEntity task, Long userId) {
        AiVideoTaskEntity owned = claimQueryTask(task, true);
        if (owned == null) return;
        try { processTask(owned, userId); }
        finally { clearDomainClaim(owned); }
    }

    private AiExecutionClaim admitSubmission(AiVideoTaskEntity task) {
        if (finishArchivedQueuedVideo(task)) return null;
        var execution=executionTaskMapper.selectById(task.executionId);
        if (execution != null && ReferenceAudioPlan.PHASE.equals(execution.phase)) return null;
        if(videoQueryRecovery!=null && videoQueryRecovery.active(execution))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,"Query recovery cannot submit another video.");
        AiExecutionClaim claim = transactions.execute(status -> {
            // Lock the domain row first, matching cancellation's lock order.
            AiTaskExecutionSupport.ClaimResult domain = executionSupport.claimAiVideoTask(
                task.id, "PENDING", "VIDEO_SUBMIT", claimTimeout);
            if (!domain.claimed()) return null;
            applyDomainClaim(task, domain, "VIDEO_SUBMIT");
            var currentExecution = executionTaskMapper.selectById(task.executionId);
            if (currentExecution != null && ReferenceAudioPlan.PHASE.equals(currentExecution.phase)) {
                clearDomainClaim(task);
                return null;
            }
            AiExecutionClaim admitted = claimService.claim(task.executionId, UUID.randomUUID().toString(),
                LocalDateTime.now(), claimTimeout);
            if (admitted == null) {
                clearDomainClaim(task);
                return null;
            }
            task.requestSnapshotJson = requireOwnedTask(task.id, domain).requestSnapshotJson;
            if (!preparesArkReferences(task)) {
                task.status = "SUBMITTING";
                task.submittedAt = LocalDateTime.now();
                task.updatedAt = task.submittedAt;
                saveOwnedTask(task);
                executionTaskMapper.update(null, new UpdateWrapper<AiExecutionTaskEntity>()
                    .set("retryable", false).eq("id", task.executionId)
                    .eq("claim_token", admitted.claimToken()));
            }
            return admitted;
        });
        if (claim == null) {
            aiVideoTaskMapper.update(null, new UpdateWrapper<AiVideoTaskEntity>()
                .set("next_poll_at", LocalDateTime.now().plusSeconds(10))
                .eq("id", task.id).eq("status", "PENDING").isNull("execution_token"));
            return null;
        }
        return claim;
    }

    private boolean finishArchivedQueuedVideo(AiVideoTaskEntity candidate) {
        if (!preparesArkReferences(candidate) || candidate.executionId == null
            || avatarJdbc.queryForObject("""
                select count(*) from project where id=? and tenant_id=? and deleted_at is null and status<>'ARCHIVED'
                """, Long.class, candidate.projectId, candidate.tenantId) != 0L) return false;
        return Boolean.TRUE.equals(transactions.execute(status -> {
            pointAccounting.lockAccount(candidate.tenantId);
            if (ProjectProductionAdmission.lockAndCheckWritable(avatarJdbc, candidate.tenantId, candidate.projectId)) {
                return false;
            }
            // Do not wait on a worker that may already own the row and need the points account to settle.
            var task = aiVideoTaskMapper.selectOne(new QueryWrapper<AiVideoTaskEntity>()
                .eq("id", candidate.id).eq("status", "PENDING").isNull("execution_token")
                .isNull("external_task_id").isNull("external_status").isNull("submitted_at")
                .isNull("video_submit_attempt_id").isNull("deleted_at").last("for update skip locked"));
            if (task == null) return true;
            var execution = executionService.requireTaskForUpdate(task.executionId);
            if (!"PENDING".equals(execution.status) || !"VIDEO_SUBMIT".equals(execution.phase)
                || execution.claimToken != null || executionAttemptMapper.selectCount(new QueryWrapper<AiExecutionAttemptEntity>()
                    .eq("execution_id", task.executionId)
                    .and(evidence -> evidence.eq("provider_contacted", true)
                        .or().isNotNull("ai_call_log_id").or().eq("transport_outcome", "SUBMITTING"))) != 0L) {
                return true;
            }
            var domain = executionSupport.claimAiVideoTask(task.id, "PENDING", "VIDEO_SUBMIT", claimTimeout);
            if (!domain.claimed()) return true;
            applyDomainClaim(task, domain, "VIDEO_SUBMIT");
            var attempt = startExecutionAttempt(task, "VIDEO_SUBMIT");
            finishUnsubmittedVideo(task, null, attempt, "PROJECT_ARCHIVED", "项目已归档或删除，未提交视频。");
            return true;
        }));
    }

    private boolean preparesArkReferences(AiVideoTaskEntity task) {
        return avatarAssets != null && com.antshorttv.ai.VolcengineProviderCodes.isArk(task.providerCode);
    }

    private void beginVideoSubmission(AiVideoTaskEntity task, AiExecutionClaim claim) {
        LocalDateTime now = LocalDateTime.now();
        transactions.executeWithoutResult(status -> {
            com.antshorttv.project.ProjectProductionAdmission.lockWritable(avatarJdbc, task.tenantId, task.projectId);
            if (aiVideoTaskMapper.update(null, new UpdateWrapper<AiVideoTaskEntity>()
                .set("status", "SUBMITTING").set("submitted_at", now).set("updated_at", now)
                .set("video_submit_attempt_id", claim.attemptId())
                .eq("id", task.id).eq("execution_token", task.executionToken)
                .eq("execution_version", task.executionVersion).eq("status", "PENDING")
                .gt("execution_timeout_at", now).isNull("external_task_id").isNull("deleted_at")) != 1
                || executionTaskMapper.update(null, new UpdateWrapper<AiExecutionTaskEntity>()
                    .set("retryable", false).eq("id", task.executionId).eq("status", "RUNNING")
                    .eq("claim_token", claim.claimToken()).eq("execution_version", claim.executionVersion())
                    .gt("claim_expires_at", now)) != 1) {
                throw new com.antshorttv.execution.AiExecutionClaimLostException(task.executionId);
            }
        });
        task.status = "SUBMITTING";
        task.videoSubmitAttemptId = claim.attemptId();
        task.submittedAt = now;
        task.updatedAt = now;
    }

    private void scheduleSubmission(AiVideoTaskEntity task) {
        AiExecutionPools.Slot slot = executionPools.tryAcquire(AiExecutionPoolType.VIDEO_SUBMIT);
        if (slot == null) return;
        try (slot) {
            AiExecutionClaim claim = admitSubmission(task);
            if (claim == null) return;
            try {
                slot.submit(() -> submitTask(task, claim));
            } catch (java.util.concurrent.RejectedExecutionException rejected) {
                transactions.executeWithoutResult(status -> {
                    claimService.defer(claim, "Video submission executor unavailable.", LocalDateTime.now());
                    task.status = "PENDING";
                    saveOwnedTask(task);
                    clearDomainClaim(task);
                });
                LOGGER.debug("Video submission executor unavailable for task {}", task.id, rejected);
            }
        }
    }

    private void applyDomainClaim(AiVideoTaskEntity task, AiTaskExecutionSupport.ClaimResult claim, String phase) {
        task.executionToken = claim.executionToken();
        task.executionVersion = claim.executionVersion();
        task.executionPhase = phase;
    }

    private void saveOwnedTask(AiVideoTaskEntity task) {
        if (aiVideoTaskMapper.update(task, new UpdateWrapper<AiVideoTaskEntity>()
            .eq("id", task.id).eq("execution_token", task.executionToken)
            .eq("execution_version", task.executionVersion).isNull("deleted_at")) != 1) {
            throw new IllegalStateException("Video task execution claim was lost: " + task.id);
        }
    }

    private void clearDomainClaim(AiVideoTaskEntity task) {
        aiVideoTaskMapper.update(null, new UpdateWrapper<AiVideoTaskEntity>()
            .set("execution_token", null).set("execution_phase", null)
            .set("heartbeat_at", null).set("execution_timeout_at", null)
            .eq("id", task.id).eq("execution_token", task.executionToken)
            .eq("execution_version", task.executionVersion));
    }

    private void recoverExpiredVideoClaims(LocalDateTime now) {
        // Queued cancellation and pre-call preparation have not submitted a video.
        aiVideoTaskMapper.update(null, new UpdateWrapper<AiVideoTaskEntity>()
            .set("execution_token", null).set("execution_phase", null)
            .set("heartbeat_at", null).set("execution_timeout_at", null)
            .eq("status", "PENDING").isNull("external_task_id").le("execution_timeout_at", now));
        aiVideoTaskMapper.update(null, new UpdateWrapper<AiVideoTaskEntity>()
            .set("execution_token", null).set("execution_phase", null)
            .set("heartbeat_at", null).set("execution_timeout_at", null)
            .isNotNull("external_task_id").le("execution_timeout_at", now));
        for (AiVideoTaskEntity task : aiVideoTaskMapper.selectList(new QueryWrapper<AiVideoTaskEntity>()
            .eq("status", "SUBMITTING").isNull("external_task_id")
            .le("execution_timeout_at", now).last("limit " + dueTaskBatchSize))) {
            transactions.executeWithoutResult(status -> {
                int claimed = aiVideoTaskMapper.update(null, new UpdateWrapper<AiVideoTaskEntity>()
                    .set("status", "FAILED").set("external_status", "SUBMIT_UNKNOWN")
                    .set("error_message", "视频提交结果未知，请核查服务商记录后重试。")
                    .set("completed_at", now).set("execution_token", null)
                    .set("execution_timeout_at", null).eq("id", task.id)
                    .eq("status", "SUBMITTING").isNull("external_task_id")
                    .le("execution_timeout_at", now));
                if (claimed == 1 && task.executionId != null) {
                    var execution = executionService.requireTaskForUpdate(task.executionId);
                    executionAttemptMapper.update(null, new UpdateWrapper<AiExecutionAttemptEntity>()
                        .set("status", "TIMED_OUT").set("error_code", "EXECUTION_TIMEOUT")
                        .set("finished_at", now).eq("execution_id", execution.id)
                        .eq("execution_version", execution.executionVersion).eq("phase", "VIDEO_SUBMIT")
                        .eq(task.videoSubmitAttemptId != null, "id", task.videoSubmitAttemptId)
                        .eq("status", "STARTED"));
                    settleExecution(task, AiSettlementOutcome.TRANSPORT_UNKNOWN, null, null, "FAILED");
                }
            });
        }
    }

    public AiVideoTaskResponse cancel(Long tenantId, Long projectId, Long taskId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        AiVideoTaskEntity snapshot = requireTask(tenantId, projectId, taskId);
        var view=videoViews(List.of(snapshot)).get(0);
        if (avatarRecovery != null && AiVideoTaskStatus.FAILED.name().equals(snapshot.status)
            && "AVATAR_PREPARING".equals(view.task().executionPhase)) {
            if (avatarRecovery.cancelVideoPreparation(tenantId, projectId, taskId)) {
                recordOperation(context, projectId, "CANCEL_AI_VIDEO_TASK", taskId, servletRequest);
                return response(snapshot);
            }
            // A concurrent handoff may have committed the child while cancellation was waiting.
            view=videoViews(List.of(snapshot)).get(0);
        }
        if(!view.resultTaskId().equals(taskId)) {
            cancel(tenantId,projectId,view.resultTaskId(),servletRequest);
            return response(snapshot);
        }
        if (AiVideoTaskStatus.CANCELED.name().equals(view.task().status)) {
            return response(snapshot);
        }
        if (!CANCELABLE_STATUSES.contains(snapshot.status)) {
            throw new BusinessException(ErrorCode.AI_VIDEO_TASK_STATUS_INVALID, "当前任务状态不可取消。");
        }
        if (HappyWanVideoProviderAdapter.CODE.equals(snapshot.providerCode)
            && !AiVideoTaskStatus.PENDING.name().equals(snapshot.status)) {
            throw new BusinessException(ErrorCode.AI_VIDEO_TASK_STATUS_INVALID, "HappyWan 已提交或正在提交，请等待上游结果。");
        }
        AiTaskExecutionSupport.ClaimResult claim = executionSupport.claimAiVideoTask(
            snapshot.id, snapshot.status, "VIDEO_CANCEL", claimTimeout);
        if (!claim.claimed()) {
            throw new BusinessException(ErrorCode.AI_VIDEO_TASK_STATUS_INVALID, "任务正在处理，请稍后取消。");
        }
        AiVideoTaskEntity task = requireOwnedTask(snapshot.id, claim);
        try {
            cancelAcceptedSeedanceTask(task);
        } catch (RuntimeException exception) {
            clearDomainClaim(task);
            throw exception;
        }
        task.status = AiVideoTaskStatus.CANCELED.name();
        task.externalStatus = "CANCELED";
        task.completedAt = LocalDateTime.now();
        task.updatedAt = task.completedAt;
        transactions.executeWithoutResult(status -> {
            saveOwnedTask(task);
            settleExecution(task, task.externalTaskId == null ? AiSettlementOutcome.PRE_CALL_CANCELED
                : AiSettlementOutcome.TRANSPORT_UNKNOWN, null, null, "CANCELED");
            clearDomainClaim(task);
        });
        recordOperation(context, projectId, "CANCEL_AI_VIDEO_TASK", task.id, servletRequest);
        return response(task);
    }

    private void cancelAcceptedSeedanceTask(AiVideoTaskEntity task) {
        if (!com.antshorttv.ai.VolcengineProviderCodes.isArk(task.providerCode)
            || task.externalTaskId == null || task.externalTaskId.isBlank()) {
            return;
        }
        AiExecutionAttemptEntity attempt = startExecutionAttempt(task, "VIDEO_CANCEL");
        try {
            AiInvocationResult<AiVideoProviderAdapter.VideoResult> invocation = invocationService.invokeProviderNative(
                invocationRequest(task, attempt),
                "externalTaskId=" + task.externalTaskId,
                route -> {
                    com.antshorttv.ai.AiVideoRouteIdentity.require(task.providerRouteFingerprint, route);
                    seedanceArkProviderAdapter.cancel(
                        route.providerConfig(), route.model(), task.externalTaskId, attempt.idempotencyKey);
                    return com.antshorttv.ai.AiProviderExecutionOutcome.completed(
                        new AiVideoProviderAdapter.VideoResult("CANCELED", null, null), null);
                }
            );
            finishExecutionAttempt(attempt, invocation, "SUCCEEDED", false, null, null);
        } catch (AiGatewayException exception) {
            finishExecutionAttempt(attempt, exception, "FAILED", true);
            throw exception;
        }
    }

    @Transactional
    public AiVideoTaskResponse regenerate(Long tenantId, Long projectId, Long taskId, HttpServletRequest servletRequest) {
        AiVideoTaskEntity source = requireTask(tenantId, projectId, taskId);
        if(avatarRecovery!=null) {
            var recovering=avatarRecovery.get(tenantId,projectId,taskId);
            if(recovering!=null) {
                if(recovering.get("retryTaskId") instanceof Number child) {
                    var recovered=requireTask(tenantId,projectId,child.longValue());
                    if(!taskId.equals(recovered.avatarRecoverySourceTaskId))
                        throw new BusinessException(ErrorCode.AI_VIDEO_TASK_STATUS_INVALID,"关联的视频任务已不可用。");
                    if(CANCELABLE_STATUSES.contains(recovered.status)) return response(recovered);
                    source=recovered;
                }
                if(java.util.Set.of("PENDING","RUNNING").contains(recovering.get("status")))
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR,"当前分镜正在自动准备虚拟人像素材，请等待恢复完成。");
            }
        }
        JsonNode sourceSnapshot = videoSnapshot(source);
        CreateAiVideoTaskRequest request = new CreateAiVideoTaskRequest(
            source.storyboardId,
            source.modelId,
            source.prompt,
            source.negativePrompt,
            source.firstFrameImageId,
            HappyWanVideoProviderAdapter.CODE.equals(source.providerCode) && !sourceSnapshot.path("references").isEmpty()
                ? null : source.firstFrameUrl,
            source.lastFrameImageId,
            source.lastFrameUrl,
            source.durationSeconds,
            source.aspectRatio,
            source.resolution,
            source.generateAudio,
            source.watermark,
            source.cameraMovement,
            source.motionStrength,
            source.randomSeed,
            sourceSnapshot.path("explicitTextOnly").asBoolean(
                sourceSnapshot.path("textOnly").asBoolean(false) && !sourceSnapshot.path("skipUnavailableImages").asBoolean(false)),
            sourceSnapshot.path("skipUnavailableImages").asBoolean(false)
        );
        AiVideoTaskResponse response = create(tenantId, projectId, request, servletRequest);
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        recordProjectLog(context, projectId, "AI_VIDEO_TASK_REGENERATE", "AI_VIDEO_TASK", response.id(), String.valueOf(taskId), response.status(), servletRequest);
        return response;
    }

    /** Creates a separate billed attempt from frozen inputs; never recompiles the current storyboard. */
    public Long createAvatarRecoveryTask(long recoveryId,String token,JsonNode snapshot) {
        var job=avatarJdbc.queryForMap("select * from seedance_avatar_recovery where id=? and source_task_id is not null",recoveryId);
        if(job.get("retry_task_id") instanceof Number existing)return existing.longValue();
        requireAvatarRecoveryClaim(job,token);
        AiVideoTaskEntity source=requireTask(((Number)job.get("tenant_id")).longValue(),((Number)job.get("project_id")).longValue(),((Number)job.get("source_task_id")).longValue());
        var previous=org.springframework.security.core.context.SecurityContextHolder.getContext();
        var security=org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        security.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
            new com.antshorttv.authsession.AuthenticatedUser(source.createdBy,"","avatar-recovery:"+recoveryId,LocalDateTime.now().plusMinutes(1)),null,java.util.List.of()));
        org.springframework.security.core.context.SecurityContextHolder.setContext(security);
        try {
            TenantContext context=tenantContextResolver.requireActiveMember(source.tenantId);
            requireProjectAccess(context,source.projectId);
            if(!avatarPermissions.hasProjectPermission(context,source.projectId,"AI_VIDEO_TASK:CREATE")
                || !avatarPermissions.hasProjectPermission(context,source.projectId,"AI_SERVICE:USE"))
                throw new BusinessException(ErrorCode.FORBIDDEN,"原任务发起人已无视频生成权限。");
            requireStoryboard(source.tenantId,source.projectId,source.storyboardId);
            resolveVideoModel(source.tenantId,source.projectId,source.modelId);
            // Presigning can refresh COS instance credentials over the network.
            JsonNode refreshed=avatarUrls.refreshSnapshotUrls(snapshot,source.tenantId,source.projectId);
            return transactions.execute(status -> persistAvatarRecoveryTask(recoveryId,token,source,context,refreshed));
        } finally {org.springframework.security.core.context.SecurityContextHolder.setContext(previous);}
    }

    private void requireAvatarRecoveryClaim(java.util.Map<String,Object> job,String token) {
        if(!token.equals(job.get("claim_token")) || !"RUNNING".equals(job.get("status"))
            || !(job.get("claim_until") instanceof java.sql.Timestamp until)
            || !until.toLocalDateTime().isAfter(LocalDateTime.now()))
            throw new com.antshorttv.avatar.ArkAssetPool.Waiting("恢复任务执行租约已失效。");
    }

    private Long persistAvatarRecoveryTask(long recoveryId,String token,AiVideoTaskEntity source,TenantContext context,JsonNode snapshot) {
            pointAccounting.lockAccount(source.tenantId);
            ProjectProductionAdmission.lockWritable(avatarJdbc,source.tenantId,source.projectId);
            var job=avatarJdbc.queryForMap("""
                select * from seedance_avatar_recovery where id=? and tenant_id=? and project_id=?
                    and source_task_id=? and created_by=? for update
                """,recoveryId,source.tenantId,source.projectId,source.id,source.createdBy);
            if(job.get("retry_task_id") instanceof Number existing)return existing.longValue();
            requireAvatarRecoveryClaim(job,token);
            LocalDateTime now=LocalDateTime.now();
            var task=objectMapper.convertValue(source,AiVideoTaskEntity.class);
            task.id=null;task.executionId=null;task.videoSubmitAttemptId=null;task.avatarRecoverySourceTaskId=source.id;
            task.externalTaskId=null;task.externalStatus=null;task.status="PENDING";task.errorMessage=null;
            task.providerRouteFingerprint=null;
            task.providerResultMetadataJson=null;task.requestSnapshotJson=snapshot.toString();task.requestHash=hash(task.requestSnapshotJson);
            task.executionToken=null;task.executionPhase=null;task.executionVersion=0;task.claimedAt=null;
            task.heartbeatAt=null;task.executionTimeoutAt=null;task.retryable=null;
            task.submittedAt=null;task.startedAt=null;task.completedAt=null;task.lastPollAt=null;task.pollRetryCount=0;
            task.createdAt=now;task.updatedAt=now;task.nextPollAt=now;task.deletedAt=null;
            requireAvailableFrames(task);
            aiVideoTaskMapper.insert(task);
            avatarAssets.pinVideo(task.id,snapshot);
            for(var original:referenceMapper.selectList(new QueryWrapper<AiVideoTaskReferenceEntity>().eq("task_id",source.id).orderByAsc("sort_order","id"))) {
                var ref=objectMapper.convertValue(original,AiVideoTaskReferenceEntity.class);
                ref.id=null;ref.taskId=task.id;ref.createdAt=now;
                for(JsonNode prepared:snapshot.path("references")) {
                    if(ref.mediaIndex!=null && ref.mediaType.equalsIgnoreCase(prepared.path("reference").path("mediaType").asText())
                        && prepared.path("reference").path("mediaIndex").asInt(-1)==ref.mediaIndex) {
                        String asset=prepared.path("providerAssetId").asText("");
                        ref.providerUrl=asset.isBlank()?prepared.path("providerUrl").asText(ref.providerUrl):"asset://"+asset.replaceFirst("^asset://", "");
                    }
                }
                if (projectMediaReferences != null) projectMediaReferences.requireAvailable(ref.objectStoragePath, ref.providerUrl);
                referenceMapper.insert(ref);
            }
            int maximum=snapshot.path("billingDurationSeconds").asInt(source.durationSeconds==null?5:source.durationSeconds);
            AiExecutionTaskEntity execution=executionService.createWithReservation(new AiExecutionCreateCommand(
                task.tenantId,task.createdBy,task.projectId,"ai_video_generate","VIDEO","AI_VIDEO_TASK",task.id,task.modelId,
                "VIDEO_SUBMIT","avatar-recovery:"+source.id,UUID.randomUUID().toString(),true,
                "{\"storyboardId\":%d,\"recoverySourceTaskId\":%d}".formatted(task.storyboardId,source.id)),
                videoAuthorizedUsage(task,maximum),videoDimensions(task));
            task.executionId=execution.id;aiVideoTaskMapper.updateById(task);
            avatarJdbc.update("update seedance_avatar_recovery set status='SUCCEEDED',phase='已创建关联重试视频',retry_task_id=?,error_message=null,updated_at=now() where id=? and claim_token=?",task.id,recoveryId,token);
            recordProjectLog(context,task.projectId,"AI_VIDEO_AVATAR_RECOVERY","AI_VIDEO_TASK",task.id,String.valueOf(source.id),task.status,null);
            return task.id;
    }

    @Transactional
    public void deleteTask(Long tenantId, Long projectId, Long taskId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        AiVideoTaskEntity task = requireTask(tenantId, projectId, taskId);
        if (isActiveTask(task)) {
            throw new BusinessException(ErrorCode.AI_VIDEO_TASK_STATUS_INVALID, "请先取消进行中的视频任务再删除。");
        }
        task.deletedAt = LocalDateTime.now();
        task.updatedAt = task.deletedAt;
        aiVideoTaskMapper.updateById(task);
        recordOperation(context, projectId, "DELETE_AI_VIDEO_TASK", task.id, servletRequest);
    }

    public List<AiVideoResultResponse> results(Long tenantId, Long projectId, Long taskId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        requireTask(tenantId, projectId, taskId);
        return aiVideoResultMapper.selectByTask(tenantId, projectId, taskId)
            .stream()
            .map(AiVideoResultResponse::from)
            .toList();
    }

    @Transactional
    public AiVideoResultResponse saveMaterial(Long tenantId, Long projectId, Long resultId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        AiVideoResultEntity result = requireResult(tenantId, projectId, resultId);
        if (result.materialId != null) {
            return AiVideoResultResponse.from(result);
        }
        LocalDateTime now = LocalDateTime.now();
        VideoMaterialEntity material = new VideoMaterialEntity();
        material.setTenantId(tenantId);
        material.setProjectId(projectId);
        material.setMaterialType("VIDEO");
        material.setSourceType("AI_GENERATED");
        material.setSourceTaskId(result.taskId);
        material.setSourceResultId(result.id);
        material.setName("分镜视频-" + result.storyboardId + "-" + result.id);
        material.setUrl(result.videoUrl);
        material.setCoverUrl(result.coverUrl);
        material.setDurationSeconds(result.durationSeconds);
        material.setWidth(result.width);
        material.setHeight(result.height);
        material.setFormat(result.format);
        material.setFileSize(result.fileSize);
        material.setStatus("ACTIVE");
        material.setCreatedBy(context.userId());
        material.setCreatedAt(now);
        material.setUpdatedAt(now);
        materialMapper.insert(material);

        result.materialId = material.getId();
        result.updatedAt = now;
        aiVideoResultMapper.updateById(result);
        recordOperation(context, projectId, "SAVE_AI_VIDEO_RESULT_MATERIAL", result.id, servletRequest);
        return AiVideoResultResponse.from(result);
    }

    @Transactional
    public AiVideoResultResponse bindStoryboard(Long tenantId, Long projectId, Long resultId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        AiVideoResultEntity result = requireResult(tenantId, projectId, resultId);
        StoryboardEntity storyboard = requireStoryboard(tenantId, projectId, result.storyboardId);
        LocalDateTime now = LocalDateTime.now();
        for (AiVideoResultEntity item : aiVideoResultMapper.selectByTask(tenantId, projectId, result.taskId)) {
            if (Boolean.TRUE.equals(item.isSelected)) {
                item.isSelected = false;
                item.updatedAt = now;
                aiVideoResultMapper.updateById(item);
            }
        }
        result.isSelected = true;
        result.updatedAt = now;
        aiVideoResultMapper.updateById(result);

        storyboard.currentVideoResultId = result.id;
        storyboard.currentVideoMaterialId = result.materialId;
        storyboard.currentVideoUrl = result.videoUrl;
        storyboard.updatedAt = now;
        storyboardMapper.updateById(storyboard);
        recordOperation(context, projectId, "BIND_AI_VIDEO_RESULT_STORYBOARD", result.id, servletRequest);
        return AiVideoResultResponse.fromBrowser(result);
    }

    @Transactional
    public void deleteResult(Long tenantId, Long projectId, Long resultId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        AiVideoResultEntity result = requireResult(tenantId, projectId, resultId);
        StoryboardEntity storyboard = requireStoryboard(tenantId, projectId, result.storyboardId);
        if (result.id.equals(storyboard.currentVideoResultId)) {
            throw new BusinessException(ErrorCode.AI_VIDEO_RESULT_IN_USE, "当前视频已被分镜引用，不能静默删除。");
        }
        result.status = AiVideoResultStatus.DELETED.name();
        result.updatedAt = LocalDateTime.now();
        aiVideoResultMapper.updateById(result);
        recordOperation(context, projectId, "DELETE_AI_VIDEO_RESULT", result.id, servletRequest);
    }

    public AiVideoResultResponse download(Long tenantId, Long projectId, Long resultId, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        AiVideoResultEntity result = requireResult(tenantId, projectId, resultId);
        recordOperation(context, projectId, "DOWNLOAD_AI_VIDEO_RESULT", result.id, servletRequest);
        return AiVideoResultResponse.from(result);
    }

    private List<VideoTaskPresentation.View> videoViews(List<AiVideoTaskEntity> tasks) {
        return videoPresentation==null ? tasks.stream().map(t->new VideoTaskPresentation.View(t,t.id)).toList() : videoPresentation.views(tasks);
    }

    private AiVideoTaskResponse response(AiVideoTaskEntity task) {
        var view=videoViews(List.of(task)).get(0);
        return AiVideoTaskResponse.from(view.task(), aiVideoResultMapper.selectByTask(task.tenantId, task.projectId, view.resultTaskId()));
    }

    private PreparedVideoRequest prepareLegacyRequest(
        StoryboardEntity storyboard,
        AiModelRoute route,
        CreateAiVideoTaskRequest request
    ) {
        continuationReferences.requireLegacyCompatible(storyboard.tenantId, storyboard.projectId, storyboard.id);
        JsonNode document = null;
        if (storyboard.promptDocumentJson != null && !storyboard.promptDocumentJson.isBlank()) {
            try {
                document = objectMapper.readTree(storyboard.promptDocumentJson);
            } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "分镜提示词文档不正确。");
            }
            promptCompiler.compile(document, List.of());
            for (JsonNode node : StoryboardCharacterVoiceService.voiceNodesForVideo(document)) {
                if ("EXPLICIT".equals(node.path("voiceMode").asText())) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                        "台词已指定音色，所选视频模型不支持参考音色，请选择支持参考音频的 Seedance 模型。");
                }
            }
        }
        if (!Boolean.FALSE.equals(request.generateAudio()) && characterVoiceReferences.hasVoices(
            storyboard.tenantId, storyboard.projectId, storyboard.id, document)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                "所选视频模型不支持角色参考音色，请选择支持参考音频的 Seedance 模型。");
        }
        if (Boolean.TRUE.equals(request.textOnly())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                "所选视频模型暂不支持纯文生视频，请选择 Seedance 模型。");
        }
        validateLegacyCreateRequest(request);
        String firstFrameUrl = resolveFirstFrameUrl(storyboard, request);
        int duration = request.durationSeconds() == null ? 5 : request.durationSeconds();
        String resolution = request.resolution() == null || request.resolution().isBlank()
            ? "STANDARD" : request.resolution().trim();
        return new PreparedVideoRequest(
            request.prompt().trim(),
            materialFileAccessService.publicUrl(firstFrameUrl),
            duration,
            request.aspectRatio(),
            resolution,
            request.generateAudio() == null || request.generateAudio(),
            Boolean.TRUE.equals(request.watermark()),
            null,
            requestHash(request, route.model().getId(), firstFrameUrl),
            duration,
            List.of()
        );
    }

    private PreparedVideoRequest prepareSeedanceRequest(
        ProjectEntity project,
        StoryboardEntity storyboard,
        AiModelRoute route,
        CreateAiVideoTaskRequest request
    ) {
        return prepareSeedanceRequest(project, storyboard, route, request, true);
    }

    private PreparedVideoRequest prepareVideoRequest(
        ProjectEntity project, StoryboardEntity storyboard, AiModelRoute route, CreateAiVideoTaskRequest request
    ) {
        if (supportsContinuation(route) || route.adapter() instanceof SandAiVideoProviderAdapter
            || route.adapter() instanceof HappyWanVideoProviderAdapter) {
            return prepareSeedanceRequest(project, storyboard, route, request);
        }
        return prepareLegacyRequest(storyboard, route, request);
    }

    private PreparedVideoRequest prepareContinuationBase(ProjectEntity project, StoryboardEntity storyboard,
        AiModelRoute route, CreateAiVideoTaskRequest request) {
        return prepareSeedanceRequest(project, storyboard, route, request, false);
    }

    private PreparedVideoRequest prepareSeedanceRequest(ProjectEntity project, StoryboardEntity storyboard,
        AiModelRoute route, CreateAiVideoTaskRequest request, boolean includeCurrentContinuation) {
        boolean happyWan = route.adapter() instanceof HappyWanVideoProviderAdapter;
        boolean explicitTextOnly = Boolean.TRUE.equals(request.textOnly());
        boolean textOnly = explicitTextOnly;
        boolean skipUnavailableImages = Boolean.TRUE.equals(request.skipUnavailableImages());
        List<StoryboardAssetReferenceEntity> formalRows = textOnly ? List.of() : storyboardReferenceRepository.listActive(
            storyboard.tenantId, storyboard.projectId, storyboard.id);
        List<Map<String, Object>> omittedReferences = new ArrayList<>();
        Map<Long,Long> propVariantRemap=new java.util.HashMap<>();
        Map<Long,String> scenePropMentions=new java.util.HashMap<>();
        List<StoryboardPromptCompiler.BindingReference> formalBindings = new ArrayList<>();
        for (StoryboardAssetReferenceEntity row : formalRows) {
            if ("PROP".equals(row.assetType) && row.assetId!=null && propProduction!=null) {
                var target=propProduction.target(storyboard.tenantId,storyboard.projectId,row.assetId,
                    row.variantId,storyboard.episodeId);
                if(target.scene()) {
                    row.resolutionStatus = "SCENE_INCLUDED";
                    var policy=propProduction.policy(storyboard.tenantId,storyboard.projectId,row.assetId);
                    boolean scenePresent=false;
                    for(JsonNode sceneId:policy.path("sceneIds")) if(formalRows.stream().anyMatch(r -> "SCENE".equals(r.assetType) && r.assetId!=null && r.assetId==sceneId.asLong())) scenePresent=true;
                    if(!scenePresent) throw new BusinessException(ErrorCode.VALIDATION_ERROR,"场景内道具需要先绑定对应场景参考图。");
                    if(row.variantId!=null) scenePropMentions.put(row.variantId,row.sourceName==null?policy.path("sourceName").asText():row.sourceName);
                    continue;
                }
                if(!propProduction.policy(storyboard.tenantId,storyboard.projectId,row.assetId).isEmpty()) {
                    if(target.unresolved()||target.variantId()==null) throw new BusinessException(ErrorCode.VALIDATION_ERROR,"道具关键版本未确定，请先选择正确的视觉形象。");
                    if(row.variantId!=null) propVariantRemap.put(row.variantId,target.variantId());
                    row.variantId=target.variantId();row.resolutionStatus="RESOLVED";
                }
            }
            if (!"RESOLVED".equals(row.resolutionStatus) || row.variantId == null) {
                if (skipUnavailableImages) {
                    omittedReferences.add(objectMapper.convertValue(new VideoReferenceSubsetSelector.OmittedReference(
                        "IMAGE", "ASSET_VISUAL_VARIANT", row.variantId, row.variantId, row.assetType, row.assetId,
                        row.sourceName, row.referenceRole, row.sortOrder, "IMAGE_UNAVAILABLE"),
                        new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {}));
                    continue;
                }
                throw new BusinessException(ErrorCode.AI_VIDEO_STORYBOARD_FIRST_FRAME_REQUIRED,
                    "参考图片尚不可用，请先生成或重新绑定图片，或确认跳过缺图继续生成。");
            }
            formalBindings.add(new StoryboardPromptCompiler.BindingReference(
                row.assetType, row.assetId, row.variantId, row.sourceName,
                row.referenceRole, row.sortOrder));
        }
        StoryboardPromptCompiler.CompiledPrompt compiled;
        JsonNode effectiveDocument = null;
        try {
            if (textOnly) {
                compiled = new StoryboardPromptCompiler.CompiledPrompt(request.prompt(), List.of());
            } else {
                JsonNode document;
                if (storyboard.promptDocumentJson == null || storyboard.promptDocumentJson.isBlank()) {
                    var textDocument = objectMapper.createObjectNode().put("version", 2);
                    textDocument.putArray("nodes").addObject().put("type", "text").put("text", request.prompt());
                    document = textDocument;
                } else {
                    document = objectMapper.readTree(storyboard.promptDocumentJson);
                }
                effectiveDocument = document;
                for (JsonNode node : document.path("nodes")) {
                    if(node instanceof com.fasterxml.jackson.databind.node.ObjectNode mention && "mention".equals(node.path("type").asText())
                        && "FORMAL".equals(node.path("bindingSource").asText()) && "IMAGE".equals(node.path("mediaType").asText())) {
                        long original = node.path("sourceId").asLong();
                        if (scenePropMentions.containsKey(original)) {
                            mention.removeAll();
                            mention.put("type", "text").put("text", scenePropMentions.get(original));
                            continue;
                        }
                        if (document.path("version").asInt() == 3 || node.hasNonNull("assetId")) {
                            var candidates = formalRows.stream().filter(row -> node.hasNonNull("assetId")
                                ? Objects.equals(row.assetId, node.path("assetId").asLong())
                                    && Objects.equals(row.assetType, node.path("assetType").asText())
                                : Objects.equals(row.variantId, propVariantRemap.getOrDefault(original, original))).toList();
                            long preferred = node.path("variantId").asLong(original);
                            long effectiveVariant = propVariantRemap.getOrDefault(preferred, preferred);
                            var current = candidates.stream().filter(row -> Objects.equals(row.variantId, effectiveVariant))
                                .findFirst().orElse(null);
                            if (current == null && !candidates.isEmpty() && candidates.stream().map(row -> row.variantId).distinct().count() == 1L) {
                                current = candidates.get(0);
                            }
                            if (current == null || "SCENE_INCLUDED".equals(current.resolutionStatus)) {
                                String name = node.path("displayName").asText();
                                mention.removeAll();
                                mention.put("type", "text").put("text", name);
                                continue;
                            }
                            if ("RESOLVED".equals(current.resolutionStatus) && current.variantId != null) {
                                mention.put("sourceId", current.variantId).put("variantId", current.variantId);
                            }
                        } else if (propVariantRemap.containsKey(original)) {
                            mention.put("sourceId", propVariantRemap.get(original));
                        }
                    }
                    if (!skipUnavailableImages && "mention".equals(node.path("type").asText())
                        && "IMAGE".equals(node.path("mediaType").asText())
                        && "FORMAL".equals(node.path("bindingSource").asText())
                        && formalBindings.stream().noneMatch(binding -> binding.variantId() == node.path("sourceId").asLong())) {
                        throw new BusinessException(ErrorCode.AI_VIDEO_STORYBOARD_FIRST_FRAME_REQUIRED,
                            "参考图片尚不可用，请先生成或重新绑定图片，或确认跳过缺图继续生成。");
                    }
                }
                if (skipUnavailableImages) {
                    var selection = availableVideoReferences.compile(storyboard.tenantId, storyboard.projectId, document, formalBindings);
                    compiled = selection.compiled();
                    omittedReferences.addAll(selection.omitted().stream().map(item -> objectMapper.convertValue(item,
                        new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {})).toList());
                } else {
                    compiled = promptCompiler.compile(document, formalBindings);
                }
            }
        } catch (BusinessException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "分镜提示词文档不正确。");
        }
        boolean gptProto = route.adapter() instanceof GptProtoVideoProviderAdapter;
        var inputs = new ArrayList<>(compiled.references());
        if (gptProto && !textOnly && (request.firstFrameImageId() != null || blankToNull(request.firstFrameUrl()) != null
            || blankToNull(storyboard.firstFrameUrl) != null)
            && inputs.stream().noneMatch(r -> "STORYBOARD_FIRST_FRAME".equals(r.sourceType()) && storyboard.id.equals(r.sourceId()))) {
            int index = inputs.stream().filter(r -> "IMAGE".equals(r.mediaType()))
                .mapToInt(StoryboardPromptCompiler.Reference::mediaIndex).max().orElse(0) + 1;
            inputs.add(new StoryboardPromptCompiler.Reference("IMAGE", index, "图片" + index, "first_frame",
                "STORYBOARD_FIRST_FRAME", storyboard.id, null, null, null, "分镜首帧", index));
        }
        List<VideoTaskReferenceResolver.ResolvedReference> resolvedReferences = referenceResolver.resolve(
            storyboard.tenantId, storyboard.projectId, inputs);
        boolean sandAi = route.adapter() instanceof SandAiVideoProviderAdapter;
        if ((sandAi || happyWan) && includeCurrentContinuation) {
            continuationReferences.requireLegacyCompatible(storyboard.tenantId, storyboard.projectId, storyboard.id);
        }
        var continuation = includeCurrentContinuation && !sandAi && !happyWan
            ? continuationReferences.append(storyboard.tenantId, storyboard.projectId, storyboard.id, resolvedReferences)
            : new VideoContinuationReferences.Augmentation(resolvedReferences, null);
        resolvedReferences = continuation.references();
        int duration = request.durationSeconds() == null
            ? (storyboard.durationSeconds == null ? 5 : storyboard.durationSeconds)
            : request.durationSeconds();
        String aspectRatio = firstNonBlank(request.aspectRatio(), project.aspectRatio, "9:16");
        if (!(happyWan ? HappyWanVideoProviderAdapter.RATIOS
            : sandAi ? List.of("21:9", "16:9", "4:3", "1:1", "3:4", "9:16") : SUPPORTED_ASPECT_RATIOS).contains(aspectRatio)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "项目视频比例不受支持。");
        }
        boolean gptProtoHappyWan = gptProto && GptProtoVideoProviderAdapter.HAPPY.equals(route.model().getModelCode());
        String resolution = sandAi ? "1080p" : firstNonBlank(request.resolution(),
            gptProtoHappyWan ? "1080p" : project.videoResolution, "720p").toLowerCase();
        if (sandAi && (duration < 4 || duration > 30)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Magi-2 视频时长必须为 4 至 30 秒。");
        }
        boolean generateAudio = request.generateAudio() == null
            ? project.videoGenerateAudio == null || project.videoGenerateAudio
            : request.generateAudio();
        if (!generateAudio && effectiveDocument != null) {
            for (JsonNode node : StoryboardCharacterVoiceService.voiceNodesForVideo(effectiveDocument)) {
                if ("EXPLICIT".equals(node.path("voiceMode").asText())) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                        "台词已指定音色，请开启生成音频或取消指定音色后再提交。");
                }
            }
        }
        boolean watermark = request.watermark() == null
            ? Boolean.TRUE.equals(project.videoWatermark)
            : request.watermark();
        var characterVoices = generateAudio && !(happyWan && textOnly)
            ? characterVoiceReferences.append(storyboard.tenantId, storyboard.projectId, storyboard.id, resolvedReferences, effectiveDocument)
            : new CharacterVoiceVideoReferences.Augmentation(resolvedReferences, List.of());
        resolvedReferences = characterVoices.references();
        JsonNode constraints = seedanceValidator.constraints(route.model());
        if (effectiveDocument != null && effectiveDocument.path("version").asInt() == 3) {
            BigDecimal plannedDuration = BigDecimal.ZERO;
            for (JsonNode node : effectiveDocument.path("nodes")) {
                if ("duration".equals(node.path("type").asText())) {
                    plannedDuration = plannedDuration.add(node.path("seconds").decimalValue());
                }
            }
            int allowedDuration = duration == -1 ? constraints.path("duration").path("max").asInt() : duration;
            if (plannedDuration.compareTo(BigDecimal.valueOf(allowedDuration)) > 0) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "镜头时长合计 " + plannedDuration.stripTrailingZeros().toPlainString()
                        + " 秒超过生成时长 " + allowedDuration + " 秒，请调整时长标签或生成设置。");
            }
        }
        VideoReferenceSubsetSelector.Selection selection = referenceSubsetSelector.select(
            resolvedReferences, constraints);
        List<VideoTaskReferenceResolver.ResolvedReference> references = continuation.selectedReferences(
            characterVoices.selectedReferences(selection.kept()));
        boolean useFrames = happyWan && !explicitTextOnly && references.isEmpty()
            && (blankToNull(request.firstFrameUrl()) != null || blankToNull(request.lastFrameUrl()) != null);
        String compiledPrompt = continuation.prompt(characterVoices.prompt(compiled.text(), references), references);
        if(propProduction!=null) {
            for(var row:formalRows) if("SCENE".equals(row.assetType) && row.assetId!=null)
                compiledPrompt+=propProduction.sceneContext(storyboard.tenantId,storyboard.projectId,row.assetId);
        }
        omittedReferences.addAll(selection.omitted().stream()
            .map(item -> objectMapper.convertValue(item,
                new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {}))
            .toList());
        String firstFrameUrl = references.stream()
            .filter(item -> "IMAGE".equals(item.reference().mediaType()))
            .findFirst()
            .map(VideoTaskReferenceResolver.ResolvedReference::browserDisplayUrl)
            .filter(value -> value != null && !value.isBlank())
            .orElse(null);
        if (useFrames && blankToNull(request.firstFrameUrl()) != null) {
            firstFrameUrl = materialFileAccessService.publicUrl(request.firstFrameUrl().trim());
        }
        var audioPlan = ReferenceAudioPlan.prepare(references, constraints.path("audio"));
        seedanceValidator.validate(route.model(), duration, resolution, audioPlan.projected());
        if (route.adapter() instanceof GptProtoVideoProviderAdapter adapter) {
            adapter.validate(route.model().getModelCode(), duration, resolution, aspectRatio, watermark);
            if (request.lastFrameImageId() != null && blankToNull(request.lastFrameUrl()) == null
                || blankToNull(request.lastFrameUrl()) != null && (references.size() != 1
                    || !"IMAGE".equals(references.get(0).reference().mediaType()) || !request.lastFrameUrl().startsWith("https://"))) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "尾帧需要可访问的图片地址，并且只能搭配一张首帧图。");
            }
            if (references.stream().anyMatch(r -> r.providerUrl() == null || !r.providerUrl().startsWith("https://"))) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "GPTProto 参考素材需要可访问的 HTTPS 链接。");
            }
        }
        if (sandAi && references.stream().anyMatch(item -> item.providerUrl() == null || !item.providerUrl().startsWith("https://"))) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Magi-2 参考素材需要可访问的 HTTPS 链接。");
        }
        int billingDuration = duration == -1
            ? constraints.path("duration").path("max").asInt()
            : duration;

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("modelId", route.model().getId());
        snapshot.put("endpointId", route.model().getModelCode());
        snapshot.put("compiledPrompt", compiledPrompt);
        if (effectiveDocument != null) snapshot.put("promptDocument", effectiveDocument);
        if (continuation.clip() != null) snapshot.put("continuation", continuation.clip());
        snapshot.put("characterVoices", characterVoices.assignments());
        snapshot.put("duration", duration);
        snapshot.put("billingDurationSeconds", billingDuration);
        snapshot.put("ratio", aspectRatio);
        snapshot.put("resolution", resolution);
        snapshot.put("generateAudio", generateAudio);
        snapshot.put("watermark", watermark);
        snapshot.put("referenceLimits", Map.of(
            "image", constraints.path("image").path("maxCount").asInt(0),
            "video", constraints.path("video").path("maxCount").asInt(0),
            "audio", constraints.path("audio").path("maxCount").asInt(0)));
        snapshot.put("textOnly", references.isEmpty() && !useFrames);
        snapshot.put("explicitTextOnly", explicitTextOnly);
        if (useFrames) {
            snapshot.put("firstFrame", blankToNull(request.firstFrameUrl()));
            snapshot.put("lastFrame", blankToNull(request.lastFrameUrl()));
        }
        snapshot.put("skipUnavailableImages", skipUnavailableImages);
        if (!audioPlan.changes().isEmpty()) snapshot.put(ReferenceAudioPlan.SNAPSHOT_FIELD, audioPlan.changes());
        JsonNode frozenReferences = objectMapper.valueToTree(references);
        if (gptProto && blankToNull(request.lastFrameUrl()) != null) snapshot.put("lastFrameUrl", request.lastFrameUrl());
        if (sandAi || happyWan || gptProto) for (JsonNode item : frozenReferences) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) item).remove("providerAssetId");
        }
        snapshot.put("references", sandAi || happyWan || gptProto ? frozenReferences : references);
        snapshot.put("omittedReferences", omittedReferences);
        String snapshotJson;
        try {
            snapshotJson = objectMapper.writeValueAsString(snapshot);
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to serialize video request snapshot.", exception);
        }
        return new PreparedVideoRequest(
            compiledPrompt, firstFrameUrl, duration, aspectRatio, resolution, generateAudio, watermark,
            snapshotJson, seedanceRequestHash(storyboard.id, objectMapper.valueToTree(snapshot)), billingDuration, references);
    }

    private String seedanceRequestHash(Long storyboardId, JsonNode snapshot) {
        JsonNode identity = snapshot.deepCopy();
        for (JsonNode reference : identity.path("references")) {
            if (!(reference instanceof com.fasterxml.jackson.databind.node.ObjectNode item)) continue;
            if (!item.path("sourceDescriptor").path("identity").asText("").isBlank()) {
                item.remove(List.of("providerUrl", "browserDisplayUrl"));
                // Explicit historical handles do not prove a same-source mapping.
                if (item.path("providerAssetId").asText("").isBlank() || item.path("sourceMappingVerified").asBoolean()) {
                    item.remove(List.of("providerAssetId", "resourceId", "resourceGeneration", "providerProject", "providerScope"));
                }
            }
            item.remove("sourceMappingVerified");
        }
        try {
            Object canonical = objectMapper.convertValue(identity, Object.class);
            return hash(storyboardId + ":" + objectMapper.writer()
                .with(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writeValueAsString(canonical));
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("Unable to identify video request snapshot.", exception);
        }
    }

    private AiVideoTaskEntity legacySeedanceDuplicate(Long tenantId, Long projectId, Long userId,
        Long storyboardId, String requestHash) {
        var candidates = aiVideoTaskMapper.selectList(new QueryWrapper<AiVideoTaskEntity>()
            .eq("tenant_id", tenantId).eq("project_id", projectId).eq("created_by", userId)
            .eq("storyboard_id", storyboardId).isNull("avatar_recovery_source_task_id").isNull("deleted_at")
            .in("status", List.of("PENDING", "SUBMITTING", "GENERATING")).orderByDesc("created_at"));
        for (var candidate : candidates) {
            if (candidate.requestSnapshotJson == null || !hash(candidate.requestSnapshotJson).equals(candidate.requestHash)) continue;
            try {
                if (requestHash.equals(seedanceRequestHash(storyboardId, objectMapper.readTree(candidate.requestSnapshotJson))))
                    return candidate;
            } catch (com.fasterxml.jackson.core.JsonProcessingException malformed) {
                // Unreadable historical evidence cannot establish duplicate identity.
            }
        }
        return null;
    }

    private void requireAvailableFrames(AiVideoTaskEntity task) {
        if (projectMediaReferences == null) return;
        projectMediaReferences.requireAvailable(task.firstFrameUrl, task.lastFrameUrl);
        projectMediaReferences.requireImageResultAvailable(task.firstFrameImageId);
        projectMediaReferences.requireImageResultAvailable(task.lastFrameImageId);
    }

    private void persistReferences(
        AiVideoTaskEntity task,
        List<VideoTaskReferenceResolver.ResolvedReference> references,
        LocalDateTime now
    ) {
        for (VideoTaskReferenceResolver.ResolvedReference resolved : references) {
            StoryboardPromptCompiler.Reference source = resolved.reference();
            AiVideoTaskReferenceEntity entity = new AiVideoTaskReferenceEntity();
            entity.tenantId = task.tenantId;
            entity.projectId = task.projectId;
            entity.taskId = task.id;
            entity.storyboardId = task.storyboardId;
            entity.mediaType = source.mediaType();
            entity.mediaIndex = source.mediaIndex();
            entity.providerRole = source.providerRole();
            entity.sourceType = source.sourceType();
            entity.sourceId = source.sourceId();
            entity.variantId = source.variantId();
            entity.displayName = resolved.displayName() == null ? source.displayName() : resolved.displayName();
            entity.compiledLabel = source.compiledLabel();
            entity.objectStoragePath = resolved.objectStoragePath();
            entity.providerUrl = resolved.providerUrl();
            entity.format = resolved.format();
            entity.fileSize = resolved.fileSize();
            entity.width = resolved.width();
            entity.height = resolved.height();
            entity.durationSeconds = resolved.durationSeconds();
            entity.fps = resolved.fps();
            entity.sortOrder = source.sortOrder();
            entity.createdAt = now;
            if (projectMediaReferences != null) projectMediaReferences.requireAvailable(entity.objectStoragePath, entity.providerUrl);
            referenceMapper.insert(entity);
        }
    }

    private void validateLegacyCreateRequest(CreateAiVideoTaskRequest request) {
        int duration = request.durationSeconds() == null ? 5 : request.durationSeconds();
        if (!SUPPORTED_DURATIONS.contains(duration)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择正确的视频时长。");
        }
        if (!SUPPORTED_ASPECT_RATIOS.contains(request.aspectRatio())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择视频比例。");
        }
    }

    private boolean supportsContinuation(AiModelRoute route) {
        return isSeedance(route) || route.adapter() instanceof GptProtoVideoProviderAdapter;
    }

    private boolean isSeedance(AiModelRoute route) {
        return com.antshorttv.ai.VolcengineProviderCodes.isArk(route.provider().getCode())
            && route.model().getCode() != null
            && route.model().getCode().startsWith("SEEDANCE_");
    }

    private String firstNonBlank(String first, String second, String fallback) {
        if (first != null && !first.isBlank()) return first.trim();
        if (second != null && !second.isBlank()) return second.trim();
        return fallback;
    }

    private String resolveFirstFrameUrl(StoryboardEntity storyboard, CreateAiVideoTaskRequest request) {
        String firstFrameUrl = blankToNull(request.firstFrameUrl());
        if (firstFrameUrl == null) {
            firstFrameUrl = blankToNull(storyboard.firstFrameUrl);
        }
        if (firstFrameUrl == null) {
            throw new BusinessException(ErrorCode.AI_VIDEO_STORYBOARD_FIRST_FRAME_REQUIRED, "请先生成或上传分镜首帧图。");
        }
        return firstFrameUrl;
    }

    private AiModelRoute resolveVideoModel(Long tenantId, Long projectId, Long requestedModelId) {
        Long modelId = requestedModelId == null
            ? projectAiConfigService.resolveModelId(tenantId, projectId, "VIDEO")
            : requestedModelId;
        return aiModelRouter.route(modelId, AiCapability.VIDEO);
    }

    private void submitTask(AiVideoTaskEntity task, AiExecutionClaim claim) {
        AiExecutionAttemptEntity attempt = executionAttemptMapper.selectById(claim.attemptId());
        try (AiExecutionLeaseKeeper.Lease lease = leaseKeeper.keepAlive(claim)) {
            claimService.requireActive(claim);
            if (preparesArkReferences(task)) {
                try {
                    var snapshot = videoSnapshot(task);
                    try {
                        avatarAssets.requireVideoPins(task.id, snapshot);
                    } catch (com.antshorttv.avatar.ArkAssetPool.Waiting stale) {
                        lease.assertOwned();
                        if (!LocalDateTime.now().isBefore(task.createdAt.plusMinutes(taskTimeoutMinutes)))
                            throw new com.antshorttv.avatar.ArkAssetPool.Waiting("等待参考素材准备超时，视频未提交。");
                        boolean preparing = avatarAssets.prepareQueuedVideoImages(task.id, task.executionToken, snapshot);
                        try {
                            var adopted = avatarAssets.adoptReadyVideoImages(task.id, task.executionToken, snapshot);
                            if (snapshot.equals(adopted)) throw stale;
                            task.requestSnapshotJson = adopted.toString();
                        } catch (com.antshorttv.avatar.ArkAssetPool.Waiting pending) {
                            if (!preparing) throw pending;
                            lease.assertOwned();
                            LocalDateTime now = LocalDateTime.now();
                            transactions.executeWithoutResult(status -> {
                                if (aiVideoTaskMapper.update(null, new UpdateWrapper<AiVideoTaskEntity>()
                                    .set("next_poll_at", now.plusSeconds(10)).set("updated_at", now)
                                    .eq("id", task.id).eq("status", "PENDING").eq("execution_token", task.executionToken)
                                    .gt("execution_timeout_at", now).isNull("deleted_at")) != 1)
                                    throw new com.antshorttv.execution.AiExecutionClaimLostException(task.executionId);
                                claimService.defer(claim, "正在准备视频原参考素材。", now);
                                clearDomainClaim(task);
                            });
                            return;
                        }
                    }
                    lease.assertOwned();
                    beginVideoSubmission(task, claim);
                } catch (com.antshorttv.avatar.ArkAssetPool.Waiting | com.antshorttv.avatar.ArkImageSourceIdentity.SourceChanged unavailable) {
                    finishUnsubmittedVideo(task, claim, attempt, "VIDEO_REFERENCE_UNAVAILABLE", unavailable.getMessage());
                    return;
                } catch (BusinessException blocked) {
                    if (blocked.getErrorCode() != ErrorCode.PROJECT_ARCHIVED) throw blocked;
                    finishUnsubmittedVideo(task, claim, attempt, "PROJECT_ARCHIVED", blocked.getMessage());
                    return;
                }
            }
            AiInvocationResult<AiVideoProviderAdapter.VideoResult> invocation = invocationService.invokeProviderNative(
                invocationRequest(task, attempt),
                "taskId=%d,storyboardId=%d".formatted(task.id, task.storyboardId),
                route -> {
                    transactions.executeWithoutResult(status -> {
                        claimService.requireActive(claim);
                        task.providerRouteFingerprint = com.antshorttv.ai.AiVideoRouteIdentity.capture(route);
                        saveOwnedTask(task);
                    });
                    return shouldUseLocalMock(route.providerConfig()) ? com.antshorttv.ai.AiProviderExecutionOutcome.accepted(
                        "mock-submit-" + task.id, "mock-video-" + UUID.randomUUID(), Duration.ofSeconds(10),
                        com.antshorttv.ai.AiProviderReconciliationStatus.NOT_REQUIRED)
                        : submitProviderTask(route, task, attempt.idempotencyKey);
                }
            );
            lease.assertOwned();
            transactions.executeWithoutResult(status -> {
                task.externalTaskId = invocation.externalTaskId();
                task.externalStatus = "ACCEPTED";
                task.status = AiVideoTaskStatus.GENERATING.name();
                task.startedAt = LocalDateTime.now();
                task.nextPollAt = HappyWanVideoProviderAdapter.CODE.equals(task.providerCode)
                    ? task.startedAt.plus(invocation.pollAfter()) : task.startedAt;
                task.updatedAt = task.startedAt;
                saveOwnedTask(task);
                claimService.handoffExternal(claim, task.startedAt);
                updateExecutionPhase(task.executionId, "VIDEO_QUERY", 10);
                finishExecutionAttempt(attempt, invocation, "SUCCEEDED", false, null, null);
                clearDomainClaim(task);
            });
        } catch (com.antshorttv.execution.AiExecutionClaimLostException lost) {
            LOGGER.debug("Video submission claim lost for task {}", task.id, lost);
        } catch (RuntimeException exception) {
            LOGGER.warn("Video submission failed for task {}", task.id, exception);
            if ("PENDING".equals(task.status)) {
                // Leave the retryable claim to expire; no video call has begun.
                return;
            }
            transactions.executeWithoutResult(status -> {
                task.status = "FAILED";
                task.externalStatus = "SUBMIT_UNKNOWN";
                task.errorMessage = "服务商提交失败：" + exception.getMessage();
                task.completedAt = LocalDateTime.now();
                task.updatedAt = task.completedAt;
                saveOwnedTask(task);
                Long callLogId = exception instanceof AiGatewayException gateway ? gateway.getAiCallLogId() : null;
                if (exception instanceof AiGatewayException gateway) {
                    finishExecutionAttempt(attempt, gateway, "FAILED", false);
                } else {
                    finishExecutionAttempt(attempt, null, "FAILED", false, "VIDEO_SUBMIT_UNKNOWN", exception.getMessage());
                }
                // A timeout or transport failure cannot prove that the provider rejected the request.
                boolean rejected = exception instanceof AiGatewayException gateway
                    && gateway.getErrorCode() != ErrorCode.AI_PROVIDER_TIMEOUT
                    && gateway.getErrorCode() != ErrorCode.AI_RESPONSE_INVALID
                    && gateway.getErrorCode() != ErrorCode.AI_PROVIDER_ERROR;
                settleExecution(task, rejected ? AiSettlementOutcome.PROVIDER_REJECTION
                    : AiSettlementOutcome.TRANSPORT_UNKNOWN, attempt.id, callLogId, "FAILED");
                clearDomainClaim(task);
                if(rejected && avatarRecovery!=null) {
                    task.externalStatus="REJECTED";
                    aiVideoTaskMapper.update(null,new UpdateWrapper<AiVideoTaskEntity>().set("external_status","REJECTED").eq("id",task.id));
                    if(exception instanceof AiGatewayException gateway && SeedanceRealPersonRejection.matches(gateway.getErrorCode(),task.errorMessage))avatarRecovery.enqueue(task);
                }
            });
        }
    }

    private void finishUnsubmittedVideo(AiVideoTaskEntity task, AiExecutionClaim claim, AiExecutionAttemptEntity attempt,
        String code, String message) {
        transactions.executeWithoutResult(status -> {
            claimService.requireActive(claim);
            task.status = "FAILED";
            task.externalStatus = "NOT_SUBMITTED";
            task.errorMessage = message;
            task.completedAt = LocalDateTime.now();
            task.updatedAt = task.completedAt;
            saveOwnedTask(task);
            finishExecutionAttempt(attempt, null, "FAILED", false, code, message);
            settleExecution(task, AiSettlementOutcome.PRE_CALL_CANCELED, attempt.id, null, "FAILED");
            executionTaskMapper.update(null, new UpdateWrapper<AiExecutionTaskEntity>()
                .set("error_code", code).set("error_message", message).eq("id", task.executionId));
            clearDomainClaim(task);
        });
    }

    private void processTask(AiVideoTaskEntity task, Long userId) {
        AiExecutionAttemptEntity attempt = startExecutionAttempt(task, "VIDEO_QUERY");
        LocalDateTime now = LocalDateTime.now();
        var execution=executionTaskMapper.selectById(task.executionId);
        boolean recovery=videoQueryRecovery!=null&&videoQueryRecovery.active(execution);
        if(recovery) {
            try {videoQueryRecovery.requireQuery(execution);}
            catch(BusinessException invalid) {
                stopInvalidQueryRecovery(task,execution,attempt,null,invalid.getMessage());
                return;
            }
        }
        if (!recovery && isTimedOut(task, now)) {
            transactions.executeWithoutResult(status -> {
                failTask(task, "视频生成超时。", userId, now);
                protectUnknownQuery(task);
                finishExecutionAttempt(attempt, null, "TIMED_OUT", false, "AI_PROVIDER_TIMEOUT", "视频生成超时。");
                settleExecution(task, AiSettlementOutcome.TIMED_OUT, attempt.id, null, "TIMED_OUT");
            });
            return;
        }
        AiInvocationResult<AiVideoProviderAdapter.VideoResult> invocation = null;
        try {
            if(recovery)videoQueryRecovery.requireQuery(execution);
            invocation = queryProviderTask(task, attempt);
            if(recovery)requireQueryRecoveryOwner(task,execution,false);
            task.lastPollAt = now;
            AiVideoProviderAdapter.VideoResult providerResult = invocation.response();
            boolean succeeded = providerResult != null && "SUCCEEDED".equals(providerResult.status());
            boolean failed = providerResult != null && "FAILED".equals(providerResult.status());
            if (succeeded || failed) {
                AiInvocationResult<AiVideoProviderAdapter.VideoResult> observed = invocation;
                transactions.executeWithoutResult(status -> {
                    if(recovery)requireQueryRecoveryOwner(task,execution,true);
                    rememberProviderBilling(task, attempt.id, observed);
                    recordUsageAndCost(task, attempt.id, observed);
                });
            }
            // Download/upload can take minutes and must not hold a database connection.
            GeneratedVideoResult result = succeeded
                && aiVideoResultMapper.selectByTask(task.tenantId, task.projectId, task.id).isEmpty()
                ? prepareGeneratedResult(task, providerResult) : null;
            AiInvocationResult<AiVideoProviderAdapter.VideoResult> observed = invocation;
            transactions.executeWithoutResult(status -> {
                if(recovery)requireQueryRecoveryOwner(task,execution,true);
                if (succeeded) {
                    if (providerResult.durationSeconds() != null) {
                        task.durationSeconds = providerResult.durationSeconds().intValue();
                    }
                    task.status = AiVideoTaskStatus.SUCCEEDED.name();
                    task.externalStatus = "SUCCEEDED";
                    task.completedAt = now;
                    task.updatedAt = now;
                    task.nextPollAt = null;
                    saveOwnedTask(task);
                    if (result != null) {
                        aiVideoResultMapper.insert(result.video());
                        videoCoverService.publish(result.cover());
                    }
                    finishExecutionAttempt(attempt, observed, "SUCCEEDED", false, null, null);
                    settleExecution(task, AiSettlementOutcome.SUCCESS, attempt.id, observed.aiCallLogId(), "SUCCEEDED");
                } else if (failed) {
                    failTask(task, providerResult.errorMessage() == null ? "视频生成失败。"
                        : providerResult.errorMessage(), userId, now);
                    invocationService.markBusinessFailure(observed.aiCallLogId(), ErrorCode.AI_PROVIDER_ERROR, task.errorMessage);
                    finishExecutionAttempt(attempt, observed, "FAILED", false, "AI_PROVIDER_ERROR", task.errorMessage);
                    settleExecution(task, HappyWanVideoProviderAdapter.CODE.equals(task.providerCode)
                        ? AiSettlementOutcome.PROVIDER_REJECTION : AiSettlementOutcome.PROVIDER_BILLED_FAILURE,
                        attempt.id, observed.aiCallLogId(), "FAILED");
                    if(avatarRecovery!=null)avatarRecovery.enqueue(task);
                } else {
                    task.externalStatus = "RUNNING";
                    Duration delay = observed.pollAfter() == null ? Duration.ofSeconds(10) : observed.pollAfter();
                    task.nextPollAt = LocalDateTime.now().plus(delay);
                    task.updatedAt = now;
                    saveOwnedTask(task);
                    finishExecutionAttempt(attempt, observed, "SUCCEEDED", false, null, null);
                }
            });
        } catch (AiGatewayException exception) {
            if(recovery && stopChangedQueryRecovery(task,execution,attempt,null))return;
            transactions.executeWithoutResult(status -> {
                if(recovery)requireQueryRecoveryOwner(task,execution,true);
                int nextRetryCount = task.pollRetryCount == null ? 1 : task.pollRetryCount + 1;
                task.pollRetryCount = nextRetryCount;
                task.lastPollAt = now;
                task.updatedAt = now;
                if (nextRetryCount >= pollRetryLimit) {
                    failTask(task, "外部任务查询失败：" + exception.getMessage(), userId, now);
                    protectUnknownQuery(task);
                    finishExecutionAttempt(attempt, exception, "FAILED", false);
                    settleExecution(task, AiSettlementOutcome.TRANSPORT_UNKNOWN,
                        attempt.id, exception.getAiCallLogId(), "FAILED");
                } else {
                    task.nextPollAt = now.plusSeconds(pollRetryDelay(task, nextRetryCount));
                    saveOwnedTask(task);
                    finishExecutionAttempt(attempt, exception, "FAILED", true);
                }
            });
        } catch (Exception exception) {
            AiInvocationResult<AiVideoProviderAdapter.VideoResult> observed = invocation;
            if(recovery && stopChangedQueryRecovery(task,execution,attempt,observed))return;
            transactions.executeWithoutResult(status -> {
                if(recovery)requireQueryRecoveryOwner(task,execution,true);
                if (observed != null) {
                    invocationService.markBusinessFailure(observed.aiCallLogId(), ErrorCode.AI_RESPONSE_INVALID, exception.getMessage());
                }
                finishExecutionAttempt(attempt, observed, "FAILED", true, "AI_RESPONSE_INVALID", exception.getMessage());
                int nextRetryCount = task.pollRetryCount == null ? 1 : task.pollRetryCount + 1;
                task.pollRetryCount = nextRetryCount;
                task.lastPollAt = now;
                task.updatedAt = now;
                if (nextRetryCount >= pollRetryLimit) {
                    failTask(task, "视频结果处理失败：" + exception.getMessage(), userId, now);
                    if(observed==null || observed.response()==null || !java.util.Set.of("SUCCEEDED","FAILED").contains(observed.response().status()))protectUnknownQuery(task);
                    settleExecution(task, recovery && observed==null?AiSettlementOutcome.TRANSPORT_UNKNOWN:AiSettlementOutcome.BUSINESS_FAILURE, attempt.id,
                        observed == null ? null : observed.aiCallLogId(), "FAILED");
                } else {
                    task.status = "GENERATING";
                    task.nextPollAt = now.plusSeconds(pollRetryDelay(task, nextRetryCount));
                    saveOwnedTask(task);
                }
            });
        }
    }

    private void requireQueryRecoveryOwner(AiVideoTaskEntity task,AiExecutionTaskEntity execution,boolean lock) {
        if(lock)videoQueryRecovery.requireCurrentForUpdate(execution);
        else videoQueryRecovery.requireCurrent(execution);
        var current=requireOwnedTask(task.id,new AiTaskExecutionSupport.ClaimResult(true,task.executionToken,task.executionVersion,null));
        var latest=executionTaskMapper.selectById(execution.id);
        if(!Set.of("PENDING","RUNNING").contains(latest.status))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,"Video query recovery execution stopped: "+execution.id);
        if(!java.util.Objects.equals(task.externalTaskId,current.externalTaskId)
            ||!java.util.Objects.equals(task.requestSnapshotJson,current.requestSnapshotJson)
            ||!java.util.Objects.equals(task.providerRouteFingerprint,current.providerRouteFingerprint))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,"Video query recovery input changed.");
    }

    private boolean stopChangedQueryRecovery(AiVideoTaskEntity task,AiExecutionTaskEntity execution,
        AiExecutionAttemptEntity attempt,AiInvocationResult<?> observed) {
        try {requireQueryRecoveryOwner(task,execution,false);return false;}
        catch(BusinessException invalid) {
            stopInvalidQueryRecovery(task,execution,attempt,observed,invalid.getMessage());return true;
        }
    }

    private void stopInvalidQueryRecovery(AiVideoTaskEntity task,AiExecutionTaskEntity execution,
        AiExecutionAttemptEntity attempt,AiInvocationResult<?> observed,String message) {
        transactions.executeWithoutResult(status->{
            // Never save the stale domain object after its binding fails validation.
            aiVideoTaskMapper.selectOne(new QueryWrapper<AiVideoTaskEntity>().eq("id",task.id).last("for update"));
            requireOwnedTask(task.id,new AiTaskExecutionSupport.ClaimResult(true,task.executionToken,task.executionVersion,null));
            var latest=executionService.requireTaskForUpdate(execution.id);
            boolean canceled="CANCELED".equals(latest.status);
            if(!java.util.Objects.equals(latest.executionVersion,execution.executionVersion)
                ||!java.util.Objects.equals(latest.claimToken,execution.claimToken)
                ||!canceled&&!Set.of("PENDING","RUNNING").contains(latest.status))
                throw new IllegalStateException("Video query recovery execution stopped: "+execution.id);
            LocalDateTime now=LocalDateTime.now();
            if(aiVideoTaskMapper.update(null,new UpdateWrapper<AiVideoTaskEntity>()
                .set("status","FAILED").set("external_status","QUERY_UNKNOWN").set("error_message",message)
                .set("completed_at",now).set("updated_at",now).set("next_poll_at",null)
                .eq("id",task.id).eq("execution_token",task.executionToken)
                .eq("execution_version",task.executionVersion).isNull("deleted_at"))!=1)
                throw new IllegalStateException("Video task execution claim was lost: "+task.id);
            finishExecutionAttempt(attempt,observed,"FAILED",false,"VIDEO_QUERY_RECOVERY_INVALID",message);
            if(!canceled)executionTaskMapper.update(null,new UpdateWrapper<AiExecutionTaskEntity>()
                .set("status","FAILED").set("completed_at",now).set("updated_at",now)
                .set("error_code","VIDEO_QUERY_RECOVERY_INVALID").set("error_message",message).eq("id",execution.id));
        });
    }

    private AiInvocationResult<AiVideoProviderAdapter.VideoResult> queryProviderTask(
        AiVideoTaskEntity task,
        AiExecutionAttemptEntity attempt
    ) {
        requireOwnedTask(task.id,new AiTaskExecutionSupport.ClaimResult(true,task.executionToken,task.executionVersion,null));
        return invocationService.invokeProviderNative(
            invocationRequest(task, attempt),
            "externalTaskId=" + task.externalTaskId,
            route -> {
                requireOwnedTask(task.id,new AiTaskExecutionSupport.ClaimResult(true,task.executionToken,task.executionVersion,null));
                var execution=executionTaskMapper.selectById(task.executionId);
                if(videoQueryRecovery!=null&&videoQueryRecovery.active(execution)) {
                    videoQueryRecovery.requireQuery(execution);
                    requireQueryRecoveryOwner(task,execution,false);
                }
                com.antshorttv.ai.AiVideoRouteIdentity.require(task.providerRouteFingerprint, route);
                return mockProviderEnabled && (task.externalTaskId == null || task.externalTaskId.startsWith("mock-video-"))
                ? com.antshorttv.ai.AiProviderExecutionOutcome.completed(
                    new AiVideoProviderAdapter.VideoResult(
                        "SUCCEEDED", null, null,
                        "{\"resolution\":\"720p\",\"ratio\":\"%s\",\"duration\":%d,\"fps\":24,\"generateAudio\":true}"
                            .formatted(task.aspectRatio, task.durationSeconds == null || task.durationSeconds == -1 ? 5 : task.durationSeconds),
                        BigDecimal.valueOf(task.durationSeconds == null || task.durationSeconds == -1 ? 5 : task.durationSeconds),
                        "720p", task.aspectRatio, 1L, BigDecimal.valueOf(24), "default", true, 1L, 1L),
                    "mock-query-" + task.id
                )
                    : pollProviderTask(route, task.externalTaskId, attempt.idempotencyKey);
            }
        );
    }

    private com.antshorttv.ai.AiProviderExecutionOutcome<AiVideoProviderAdapter.VideoResult> submitProviderTask(
        AiModelRoute route,
        AiVideoTaskEntity task,
        String idempotencyKey
    ) throws Exception {
        if (route.adapter() instanceof GptProtoVideoProviderAdapter gptProto) {
            task.requestSnapshotJson = avatarUrls.refreshSnapshotUrls(videoSnapshot(task), task.tenantId, task.projectId).toString();
            return gptProto.submit(route.model(), task);
        }
        var snapshot = videoSnapshot(task);
        if (!(route.adapter() instanceof SandAiVideoProviderAdapter) && avatarUrls != null && snapshot.path("audioAdapted").asBoolean()) {
            task.requestSnapshotJson = avatarUrls.refreshSnapshotUrls(snapshot, task.tenantId, task.projectId).toString();
        }
        if (route.adapter() instanceof HappyWanVideoProviderAdapter happyWan) {
            AiVideoTaskEntity outbound = objectMapper.convertValue(task, AiVideoTaskEntity.class);
            if (avatarUrls != null) {
                outbound.requestSnapshotJson = avatarUrls.refreshSnapshotUrls(snapshot, task.tenantId, task.projectId).toString();
                outbound.firstFrameUrl = snapshot.hasNonNull("firstFrame") ? avatarUrls.resolve(snapshot.path("firstFrame").asText()) : null;
                outbound.lastFrameUrl = snapshot.hasNonNull("lastFrame") ? avatarUrls.resolve(snapshot.path("lastFrame").asText()) : null;
            }
            return happyWan.submit(route.providerConfig(), route.model(), outbound);
        }
        if (route.adapter() instanceof SandAiVideoProviderAdapter sandAi) {
            task.requestSnapshotJson = avatarUrls.refreshSnapshotUrls(videoSnapshot(task), task.tenantId, task.projectId).toString();
            return sandAi.submit(route.providerConfig(), route.model(), task, idempotencyKey);
        }
        if (com.antshorttv.ai.VolcengineProviderCodes.isArk(route.provider().getCode())) {
            return seedanceArkProviderAdapter.submit(route.providerConfig(), route.model(), task, idempotencyKey);
        }
        return providerAdapter.submit(route.providerConfig(), route.model(), task, idempotencyKey);
    }

    private com.antshorttv.ai.AiProviderExecutionOutcome<AiVideoProviderAdapter.VideoResult> pollProviderTask(
        AiModelRoute route,
        String externalTaskId,
        String idempotencyKey
    ) throws Exception {
        if (route.adapter() instanceof GptProtoVideoProviderAdapter gptProto) {
            return gptProto.poll(externalTaskId);
        }
        if (route.adapter() instanceof HappyWanVideoProviderAdapter happyWan) {
            return happyWan.poll(route.providerConfig(), externalTaskId);
        }
        if (route.adapter() instanceof SandAiVideoProviderAdapter sandAi) {
            return sandAi.poll(route.providerConfig(), route.model(), externalTaskId, idempotencyKey);
        }
        if (com.antshorttv.ai.VolcengineProviderCodes.isArk(route.provider().getCode())) {
            return seedanceArkProviderAdapter.poll(route.providerConfig(), route.model(), externalTaskId, idempotencyKey);
        }
        return providerAdapter.poll(route.providerConfig(), route.model(), externalTaskId, idempotencyKey);
    }

    private void protectUnknownQuery(AiVideoTaskEntity task) {
        if((com.antshorttv.ai.VolcengineProviderCodes.isArk(task.providerCode) || SandAiVideoProviderAdapter.CODE.equals(task.providerCode)
            || HappyWanVideoProviderAdapter.CODE.equals(task.providerCode)
            || GptProtoVideoProviderAdapter.CODE.equals(task.providerCode)) && task.externalTaskId!=null) {
            task.externalStatus="QUERY_UNKNOWN";saveOwnedTask(task);
        }
    }

    private long pollRetryDelay(AiVideoTaskEntity task, int retryCount) {
        return (HappyWanVideoProviderAdapter.CODE.equals(task.providerCode)
            ? HappyWanVideoProviderAdapter.POLL_INTERVAL.toSeconds() : 10L) * retryCount;
    }

    private void failTask(AiVideoTaskEntity task, String errorMessage, Long userId, LocalDateTime now) {
        task.status = AiVideoTaskStatus.FAILED.name();
        task.externalStatus = "FAILED";
        task.errorMessage = errorMessage;
        task.completedAt = now;
        task.updatedAt = now;
        task.nextPollAt = null;
        saveOwnedTask(task);
    }

    private GeneratedVideoResult prepareGeneratedResult(
        AiVideoTaskEntity task,
        AiVideoProviderAdapter.VideoResult providerResult
    ) throws Exception {
        LocalDateTime now = LocalDateTime.now();
        AiVideoResultEntity result = new AiVideoResultEntity();
        result.tenantId = task.tenantId;
        result.projectId = task.projectId;
        result.taskId = task.id;
        result.executionId = task.executionId;
        result.storyboardId = task.storyboardId;
        result.storagePath = objectStorageKeyFactory.projectOriginal(
            task.tenantId,
            task.projectId,
            "videos",
            task.id,
            "result",
            now.toLocalDate(),
            "mp4"
        );
        com.antshorttv.storage.StoredObject pulled = null;
        if (AiVideoProviderAdapter.supportsCosPull(task.providerCode)) {
            task.executionPhase = "STORE";
            task.heartbeatAt = now;
            task.executionTimeoutAt = now.plusMinutes(45);
            if (aiVideoTaskMapper.update(null, new UpdateWrapper<AiVideoTaskEntity>()
                .set("execution_phase", task.executionPhase).set("heartbeat_at", now)
                .set("execution_timeout_at", task.executionTimeoutAt)
                .eq("id", task.id).eq("execution_token", task.executionToken)
                .eq("execution_version", task.executionVersion).isNull("deleted_at")) != 1) {
                throw new IllegalStateException("Video task execution claim was lost: " + task.id);
            }
            updateExecutionPhase(task.executionId, "STORE", 90);
            pulled = objectStorageService.pullGeneratedVideo(providerResult.videoUrl(), result.storagePath);
        }
        long fileSize = pulled == null ? writeVideoFile(result.storagePath, providerResult.videoUrl()) : pulled.size();
        result.videoUrl = materialFileAccessService.publicUrl(result.storagePath);
        ArkVideoSourceLink source = ArkVideoSourceLink.read(videoJson(task.providerResultMetadataJson));
        if (source != null) {
            result.sourceVideoUrl = source.url();
            result.sourceVideoExpiresAt = LocalDateTime.ofInstant(source.expiresAt(), ZoneOffset.UTC);
        }
        result.durationSeconds = providerResult.durationSeconds() == null
            ? BigDecimal.valueOf(task.durationSeconds == null ? 5 : task.durationSeconds)
            : providerResult.durationSeconds();
        int baseHeight = switch (providerResult.resolution() == null ? task.resolution : providerResult.resolution()) {
            case "480p" -> 480;
            case "1080p" -> 1080;
            case "4k" -> 2160;
            default -> 720;
        };
        String ratio = providerResult.ratio() == null ? task.aspectRatio : providerResult.ratio();
        if ("16:9".equals(ratio)) {
            result.width = baseHeight * 16 / 9;
            result.height = baseHeight;
        } else if ("1:1".equals(ratio)) {
            result.width = baseHeight;
            result.height = baseHeight;
        } else {
            result.width = baseHeight;
            result.height = baseHeight * 16 / 9;
        }
        result.fileSize = fileSize;
        result.format = "mp4";
        result.isSelected = false;
        result.status = AiVideoResultStatus.ACTIVE.name();
        result.createdAt = now;
        result.updatedAt = now;
        return new GeneratedVideoResult(result, videoCoverService.prepare(task, result));
    }

    private record GeneratedVideoResult(AiVideoResultEntity video, com.antshorttv.aiimage.AiImageResultEntity cover) {}

    private long writeVideoFile(String storagePath, String externalVideoUrl) throws Exception {
        Path file = Files.createTempFile("ant-short-tv-ai-video-", ".mp4");
        try {
            long size;
            if (externalVideoUrl == null || externalVideoUrl.isBlank()) {
                byte[] placeholder = placeholderMp4Bytes();
                Files.write(file, placeholder);
                size = placeholder.length;
            } else {
                size = providerAdapter.downloadTo(externalVideoUrl, file);
            }
            objectStorageService.uploadFile(storagePath, file, "video/mp4");
            return size;
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private byte[] placeholderMp4Bytes() {
        return new byte[] {
            0, 0, 0, 24, 102, 116, 121, 112, 109, 112, 52, 50, 0, 0, 0, 0,
            109, 112, 52, 50, 105, 115, 111, 109, 0, 0, 0, 8, 109, 100, 97, 116
        };
    }

    private String requestHash(CreateAiVideoTaskRequest request, Long modelId, String firstFrameUrl) {
        String source = String.join("|",
            String.valueOf(modelId),
            String.valueOf(request.storyboardId()),
            normalizeHashPart(request.prompt()),
            normalizeHashPart(request.negativePrompt()),
            normalizeHashPart(firstFrameUrl),
            normalizeHashPart(request.lastFrameUrl()),
            String.valueOf(request.durationSeconds() == null ? 5 : request.durationSeconds()),
            normalizeHashPart(request.aspectRatio()),
            normalizeHashPart(request.resolution()),
            normalizeHashPart(request.cameraMovement()),
            normalizeHashPart(request.motionStrength()),
            String.valueOf(request.randomSeed())
        );
        return hash(source);
    }

    private String hash(String source) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private String normalizeHashPart(String value) {
        return value == null ? "" : value.trim();
    }

    private boolean shouldUseLocalMock(com.antshorttv.ai.AiProviderConfigEntity providerConfig) {
        if (!mockProviderEnabled) {
            return false;
        }
        String baseUrl = blankToNull(providerConfig.getBaseUrl());
        return baseUrl == null || baseUrl.startsWith("mock://") || baseUrl.contains("example.com");
    }

    private boolean isActiveTask(AiVideoTaskEntity task) {
        return CANCELABLE_STATUSES.contains(task.status);
    }

    private boolean isTimedOut(AiVideoTaskEntity task, LocalDateTime now) {
        LocalDateTime startedAt = task.submittedAt == null ? task.createdAt : task.submittedAt;
        return startedAt != null && Duration.between(startedAt, now).toMinutes() >= taskTimeoutMinutes;
    }

    private ProjectEntity requireProjectAccess(TenantContext context, Long projectId) {
        return projectAccessResolver.requireView(context.tenantId(), projectId).project();
    }

    private StoryboardEntity requireStoryboard(Long tenantId, Long projectId, Long storyboardId) {
        StoryboardEntity storyboard = storyboardMapper.selectActive(tenantId, projectId, storyboardId);
        if (storyboard == null) {
            throw new BusinessException(ErrorCode.AI_VIDEO_STORYBOARD_NOT_FOUND, "分镜不存在。");
        }
        return storyboard;
    }

    private AiVideoTaskEntity requireTask(Long tenantId, Long projectId, Long taskId) {
        AiVideoTaskEntity task = aiVideoTaskMapper.selectActive(tenantId, projectId, taskId);
        if (task == null) {
            throw new BusinessException(ErrorCode.AI_VIDEO_TASK_NOT_FOUND, "视频任务不存在。");
        }
        return task;
    }

    private AiVideoResultEntity requireResult(Long tenantId, Long projectId, Long resultId) {
        AiVideoResultEntity result = aiVideoResultMapper.selectActive(tenantId, projectId, resultId);
        if (result == null) {
            throw new BusinessException(ErrorCode.AI_VIDEO_RESULT_NOT_FOUND, "视频结果不存在。");
        }
        return result;
    }

    private AiExecutionAttemptEntity startExecutionAttempt(AiVideoTaskEntity task, String phase) {
        AiExecutionTaskEntity execution = executionTaskMapper.selectById(task.executionId);
        int executionVersion = execution.executionVersion == null ? 1 : execution.executionVersion;
        Long count = executionAttemptMapper.selectCount(new QueryWrapper<AiExecutionAttemptEntity>()
            .eq("execution_id", task.executionId)
            .eq("phase", phase)
            .eq("execution_version", executionVersion));
        int attemptNo = count.intValue() + 1;
        AiExecutionAttemptEntity attempt = new AiExecutionAttemptEntity();
        attempt.executionId = task.executionId;
        attempt.executionVersion = executionVersion;
        attempt.phase = phase;
        attempt.attemptNo = attemptNo;
        attempt.status = "STARTED";
        attempt.idempotencyKey = "execution:%d:v%d:%s:%d".formatted(
            task.executionId, executionVersion, phase, attemptNo
        );
        attempt.providerContacted = false;
        attempt.retryable = false;
        attempt.retryCount = Math.max(0, attemptNo - 1);
        attempt.startedAt = LocalDateTime.now();
        executionAttemptMapper.insert(attempt);
        return attempt;
    }

    private AiInvocationRequest invocationRequest(AiVideoTaskEntity task, AiExecutionAttemptEntity attempt) {
        AiExecutionTaskEntity execution = executionTaskMapper.selectById(task.executionId);
        return AiInvocationRequest.capability(AiCapability.VIDEO)
            .tenantId(task.tenantId)
            .userId(task.createdBy)
            .projectId(task.projectId)
            .taskId(task.id)
            .modelId(task.modelId)
            .businessSceneCode("ai_video_generate")
            .traceId(execution.traceId)
            .executionId(task.executionId)
            .attemptId(attempt.id)
            .executionVersion(attempt.executionVersion)
            .phase(attempt.phase)
            .idempotencyKey(attempt.idempotencyKey)
            .requestSummary("taskId=%d,storyboardId=%d".formatted(task.id, task.storyboardId))
            .build();
    }

    private void finishExecutionAttempt(
        AiExecutionAttemptEntity attempt,
        AiInvocationResult<?> invocation,
        String status,
        boolean retryable,
        String errorCode,
        String errorMessage
    ) {
        UpdateWrapper<AiExecutionAttemptEntity> update = new UpdateWrapper<AiExecutionAttemptEntity>()
            .set("status", status)
            .set("provider_contacted", invocation != null)
            .set("provider_contacted_at", invocation == null ? null : LocalDateTime.now())
            .set("provider_id", invocation == null ? null : invocation.providerId())
            .set("model_id", invocation == null ? null : invocation.resolvedModelId())
            .set("provider_request_id", invocation == null ? null : invocation.providerRequestId())
            .set("external_task_id", invocation == null ? null : invocation.externalTaskId())
            .set("ai_call_log_id", invocation == null ? null : invocation.aiCallLogId())
            .set("transport_outcome", invocation == null ? null : invocation.transportOutcome())
            .set("business_outcome", invocation == null ? null : invocation.businessOutcome())
            .set("retryable", retryable)
            .set("error_code", errorCode)
            .set("error_message", errorMessage)
            .set("finished_at", LocalDateTime.now())
            .eq("id", attempt.id);
        executionAttemptMapper.update(null, update);
    }

    private void finishExecutionAttempt(
        AiExecutionAttemptEntity attempt,
        AiGatewayException exception,
        String status,
        boolean retryable
    ) {
        executionAttemptMapper.update(null, new UpdateWrapper<AiExecutionAttemptEntity>()
            .set("status", status)
            .set("provider_contacted", exception.getAiCallLogId() != null)
            .set("ai_call_log_id", exception.getAiCallLogId())
            .set("transport_outcome", "FAILED")
            .set("business_outcome", "NOT_REACHED")
            .set("retryable", retryable)
            .set("error_code", exception.getErrorCode().name())
            .set("error_message", exception.getMessage())
            .set("finished_at", LocalDateTime.now())
            .eq("id", attempt.id));
    }

    private void recordUsageAndCost(
        AiVideoTaskEntity task,
        Long attemptId,
        AiInvocationResult<?> invocation
    ) {
        LocalDateTime observedAt = LocalDateTime.now();
        AiUsageContext context = new AiUsageContext(
            task.tenantId,
            task.executionId,
            billingCorrelation(task, "billingAttemptId", attemptId),
            billingCorrelation(task, "billingCallLogId", invocation.aiCallLogId()),
            invocation.resolvedModelId()
        );
        boolean tokenBilling = usesVideoTokens(task);
        if (tokenBilling) {
            AiVideoProviderAdapter.VideoResult result = (AiVideoProviderAdapter.VideoResult) invocation.response();
            if (result != null && result.completionTokens() != null && result.completionTokens() > 0) {
                Map<String, String> dimensions = new LinkedHashMap<>(videoDimensions(task));
                if (result.resolution() != null) dimensions.put("resolution", result.resolution().toLowerCase(java.util.Locale.ROOT));
                usageAccountingService.recordIfAbsent(AiUsageCommand.providerReported(context,
                    AiUsageMetric.OUTPUT_TOKEN, result.completionTokens().toString(), dimensions, observedAt));
            }
        } else if (invocation.response() instanceof AiVideoProviderAdapter.VideoResult result
            && "SUCCEEDED".equals(result.status())) {
            usageAccountingService.recordIfAbsent(AiUsageCommand.requestDerived(
                context, AiUsageMetric.CALL, "1", Map.of(), observedAt));
            if (HappyWanVideoProviderAdapter.CODE.equals(task.providerCode)) {
                BigDecimal billed = happyWanBilledSeconds(task);
                if (billed != null) usageAccountingService.recordIfAbsent(AiUsageCommand.providerReported(context,
                    AiUsageMetric.VIDEO_SECOND, billed.toPlainString(), videoDimensions(task), observedAt));
            } else {
                usageAccountingService.recordIfAbsent(AiUsageCommand.resultMeasured(context, AiUsageMetric.VIDEO_SECOND,
                    result.durationSeconds() == null ? String.valueOf(task.durationSeconds) : result.durationSeconds().toPlainString(),
                    videoDimensions(task), observedAt));
            }
        }
        AiExecutionCostSummary cost = usageAccountingService.priceExecution(task.executionId,
            tokenBilling ? Set.of(AiUsageMetric.OUTPUT_TOKEN) : Set.of(AiUsageMetric.CALL, AiUsageMetric.VIDEO_SECOND));
        try {
            executionTaskMapper.update(null, new UpdateWrapper<AiExecutionTaskEntity>()
                .set("usage_cost_status", cost.status().name())
                .set("provider_cost_summary_json", objectMapper.writeValueAsString(cost.totalsByCurrency()))
                .eq("id", task.executionId));
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to persist video cost summary.", exception);
        }
    }

    private boolean usesVideoTokens(AiVideoTaskEntity task) {
        AiPointReservationEntity reservation = reservationMapper.selectByExecutionId(task.executionId);
        // Authorization was validated against both frozen price versions when the task was created.
        return reservation != null && AiAccountingJson.read(reservation.authorizedUsageJson)
            .containsKey(AiUsageMetric.OUTPUT_TOKEN.name());
    }

    public com.antshorttv.points.AiPointEstimatePlan pointEstimateRequest(
        Long tenantId, Long projectId, JsonNode input
    ) {
        var body = input.deepCopy();
        if (body instanceof com.fasterxml.jackson.databind.node.ObjectNode object) object.remove("promptDocument");
        return pointEstimate(tenantId, projectId, objectMapper.convertValue(body, CreateAiVideoTaskRequest.class),
            input.path("promptDocument"));
    }

    @Transactional(readOnly = true)
    public com.antshorttv.points.AiPointEstimatePlan pointEstimateFrozenContinuation(
        Long tenantId, Long projectId, JsonNode frozen, VideoContinuationSettingsService.Settings configuration
    ) {
        return pointEstimateFrozenContinuation(tenantId, projectId, frozen, configuration, false);
    }

    @Transactional(readOnly = true)
    public com.antshorttv.points.AiPointEstimatePlan pointEstimatePendingContinuation(
        Long tenantId, Long projectId, JsonNode frozen
    ) {
        return pointEstimateFrozenContinuation(tenantId, projectId, frozen,
            new VideoContinuationSettingsService.Settings(false, null, false), true);
    }

    private com.antshorttv.points.AiPointEstimatePlan pointEstimateFrozenContinuation(
        Long tenantId, Long projectId, JsonNode frozen, VideoContinuationSettingsService.Settings configuration,
        boolean pendingTail
    ) {
        var context = tenantContextResolver.requireActiveMember(tenantId);
        requireProjectAccess(context, projectId);
        if (frozen == null || frozen.path("tenantId").asLong() != tenantId
            || frozen.path("projectId").asLong() != projectId || frozen.path("createdBy").asLong() != context.userId())
            throw new BusinessException(ErrorCode.FORBIDDEN, "Frozen request scope does not match.");
        if (!avatarPermissions.hasProjectPermission(context, projectId, "STORYBOARD:EDIT")
            || !avatarPermissions.hasProjectPermission(context, projectId, "AI_VIDEO_TASK:CREATE")
            || !avatarPermissions.hasProjectPermission(context, projectId, "AI_SERVICE:USE"))
            throw new BusinessException(ErrorCode.FORBIDDEN, "Video generation permission is required.");
        var storyboard = requireStoryboard(tenantId, projectId, frozen.path("request").path("storyboardId").asLong());
        var route = resolveVideoModel(tenantId, projectId, frozen.path("snapshot").path("modelId").asLong());
        if (!supportsContinuation(route) || !route.provider().getCode().equals(frozen.path("providerCode").asText()))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Frozen video model route changed.");
        var snapshot = continuationSnapshots.bind(tenantId, projectId, storyboard.id, route.model(),
            frozen.path("snapshot"), configuration);
        if (pendingTail) {
            var rules = seedanceValidator.constraints(route.model()).path("video");
            int count = 1;
            BigDecimal total = BigDecimal.valueOf(2);
            for (var reference : snapshot.path("references")) {
                if (!"VIDEO".equals(reference.path("reference").path("mediaType").asText())) continue;
                count++;
                total = total.add(reference.path("durationSeconds").decimalValue());
            }
            int dimension = rules.path("maxDimension").asInt();
            BigDecimal fps = rules.path("maxFps").decimalValue();
            if (dimension <= 0 || fps.signum() <= 0 || count > rules.path("maxCount").asInt()
                || total.compareTo(rules.path("maxTotalDurationSeconds").decimalValue()) > 0
                || rules.path("minDurationSeconds").decimalValue().compareTo(BigDecimal.valueOf(2)) > 0
                || rules.path("maxDurationSeconds").decimalValue().compareTo(BigDecimal.valueOf(2)) < 0)
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Model cannot accept the pending two-second reference.");
            // Pricing-only upper bound, never persisted or submitted as a real reference.
            var tail = snapshot.withArray("references").addObject();
            tail.putObject("reference").put("mediaType", "VIDEO");
            tail.put("width", dimension).put("height", dimension).put("fps", fps).put("durationSeconds", 2);
        }
        var task = new AiVideoTaskEntity();
        task.providerCode = route.provider().getCode();
        task.resolution = snapshot.path("resolution").asText();
        task.aspectRatio = snapshot.path("ratio").asText();
        task.requestSnapshotJson = snapshot.toString();
        return new com.antshorttv.points.AiPointEstimatePlan("生成分镜视频", route.model().getId(),
            videoAuthorizedUsage(task, snapshot.path("billingDurationSeconds").asInt()), videoDimensions(task), true).paidOnly();
    }

    public com.antshorttv.points.AiPointEstimatePlan pointEstimate(
        Long tenantId, Long projectId, CreateAiVideoTaskRequest request
    ) {
        return pointEstimate(tenantId, projectId, request, null);
    }

    private com.antshorttv.points.AiPointEstimatePlan pointEstimate(
        Long tenantId, Long projectId, CreateAiVideoTaskRequest request, JsonNode promptDocument
    ) {
        ProjectEntity project = requireProjectAccess(tenantContextResolver.requireActiveMember(tenantId), projectId);
        StoryboardEntity storyboard = requireStoryboard(tenantId, projectId, request.storyboardId());
        if (promptDocument != null && promptDocument.isObject()) storyboard.promptDocumentJson = promptDocument.toString();
        AiModelRoute route = resolveVideoModel(tenantId, projectId, request.modelId());
        PreparedVideoRequest prepared = prepareVideoRequest(project, storyboard, route, request);
        AiVideoTaskEntity task = new AiVideoTaskEntity();
        task.providerCode = route.provider().getCode();
        task.resolution = prepared.resolution();
        task.aspectRatio = prepared.aspectRatio();
        task.requestSnapshotJson = prepared.snapshotJson();
        return new com.antshorttv.points.AiPointEstimatePlan("生成分镜视频", route.model().getId(),
            videoAuthorizedUsage(task, prepared.billingDurationSeconds()), videoDimensions(task), true).paidOnly();
    }

    public com.antshorttv.points.AiPointEstimatePlan pointEstimateExisting(Long tenantId, Long projectId, Long taskId) {
        requireProjectAccess(tenantContextResolver.requireActiveMember(tenantId), projectId);
        AiVideoTaskEntity task = requireTask(tenantId, projectId, taskId);
        AiModelRoute route = resolveVideoModel(tenantId, projectId, task.modelId);
        int maximumDuration = task.durationSeconds == -1
            ? videoSnapshot(task).path("billingDurationSeconds").asInt(
                seedanceValidator.constraints(route.model()).path("duration").path("max").asInt())
            : task.durationSeconds;
        return new com.antshorttv.points.AiPointEstimatePlan("重新生成视频", task.modelId,
            videoAuthorizedUsage(task, maximumDuration), videoDimensions(task), true).paidOnly();
    }

    public Map<AiUsageMetric, BigDecimal> videoAuthorizedUsage(AiVideoTaskEntity task, int maximumDuration) {
        if (HappyWanVideoProviderAdapter.CODE.equals(task.providerCode)) {
            BigDecimal seconds = BigDecimal.valueOf(maximumDuration);
            for (JsonNode ref : videoSnapshot(task).path("references")) {
                if ("VIDEO".equals(ref.path("reference").path("mediaType").asText())) {
                    seconds = seconds.add(ref.path("durationSeconds").decimalValue());
                }
            }
            return Map.of(AiUsageMetric.CALL, BigDecimal.ONE, AiUsageMetric.VIDEO_SECOND,
                seconds.setScale(0, java.math.RoundingMode.CEILING));
        }
        if (!com.antshorttv.ai.VolcengineProviderCodes.isArk(task.providerCode)) {
            return Map.of(AiUsageMetric.CALL, BigDecimal.ONE,
                AiUsageMetric.VIDEO_SECOND, BigDecimal.valueOf(maximumDuration));
        }
        int shortEdge = switch (task.resolution.toLowerCase(java.util.Locale.ROOT)) {
            case "480p" -> 480;
            case "720p" -> 720;
            case "1080p" -> 1080;
            case "4k" -> 2160;
            default -> throw new IllegalArgumentException("视频分辨率没有安全的积分预占上限。");
        };
        double ratio = 3; // Adaptive ratio is bounded by Seedance's supported aspect ratios.
        if (task.aspectRatio != null && task.aspectRatio.matches("[1-9][0-9]*:[1-9][0-9]*")) {
            String[] parts = task.aspectRatio.split(":");
            double requested = Double.parseDouble(parts[0]) / Double.parseDouble(parts[1]);
            ratio = Math.max(requested, 1 / requested);
        }
        if (maximumDuration <= 0 || maximumDuration > 60 || ratio > 3) {
            throw new IllegalArgumentException("视频生成请求没有安全的积分预占上限。");
        }
        // A square at the longest edge, rounded up by one 64px block, conservatively bounds
        // output pixels. References are added separately; actual billing always uses reported tokens.
        long edge = ((long) Math.ceil(shortEdge * ratio) / 64 + 1) * 64;
        BigDecimal pixelFrames = BigDecimal.valueOf(edge).pow(2)
            .multiply(BigDecimal.valueOf(24L * maximumDuration));
        for (JsonNode item : videoSnapshot(task).path("references")) {
            if (!"VIDEO".equalsIgnoreCase(item.path("reference").path("mediaType").asText())) continue;
            int width = item.path("width").asInt();
            int height = item.path("height").asInt();
            BigDecimal duration = item.path("durationSeconds").decimalValue();
            BigDecimal fps = item.path("fps").decimalValue().max(BigDecimal.valueOf(24));
            if (width <= 0 || height <= 0 || duration.signum() <= 0) {
                throw new IllegalArgumentException("参考视频缺少计费预占所需的尺寸或时长。");
            }
            BigDecimal referencePixels = BigDecimal.valueOf((width / 64L + 1) * 64)
                .multiply(BigDecimal.valueOf((height / 64L + 1) * 64))
                .max(BigDecimal.valueOf(edge).pow(2)).max(BigDecimal.valueOf(1280L * 1280));
            pixelFrames = pixelFrames.add(referencePixels.multiply(duration).multiply(fps));
        }
        return Map.of(AiUsageMetric.OUTPUT_TOKEN,
            pixelFrames.divide(BigDecimal.valueOf(1024), 0, java.math.RoundingMode.CEILING));
    }

    public Map<String, String> videoDimensions(AiVideoTaskEntity task) {
        boolean referenceVideo = false;
        for (JsonNode item : videoSnapshot(task).path("references")) {
            if ("VIDEO".equalsIgnoreCase(item.path("reference").path("mediaType").asText())) referenceVideo = true;
        }
        return Map.of("resolution", com.antshorttv.ai.VolcengineProviderCodes.isArk(task.providerCode)
                ? task.resolution.toLowerCase(java.util.Locale.ROOT) : task.resolution,
            "aspectRatio", task.aspectRatio, "referenceVideo", String.valueOf(referenceVideo));
    }

    private JsonNode videoSnapshot(AiVideoTaskEntity task) {
        return videoJson(task.requestSnapshotJson);
    }

    private JsonNode videoJson(String json) {
        try {
            return json == null || json.isBlank() ? objectMapper.createObjectNode() : objectMapper.readTree(json);
        } catch (Exception exception) {
            throw new IllegalStateException("视频计费快照无法读取。", exception);
        }
    }

    private Map<AiUsageMetric, BigDecimal> videoActualUsage(AiVideoTaskEntity task, AiSettlementOutcome outcome) {
        if (HappyWanVideoProviderAdapter.CODE.equals(task.providerCode)) {
            BigDecimal seconds = happyWanBilledSeconds(task);
            return seconds == null ? Map.of() : Map.of(AiUsageMetric.CALL, BigDecimal.ONE, AiUsageMetric.VIDEO_SECOND, seconds);
        }
        if (!usesVideoTokens(task)) {
            return outcome == AiSettlementOutcome.SUCCESS ? Map.of(AiUsageMetric.CALL, BigDecimal.ONE,
                AiUsageMetric.VIDEO_SECOND, BigDecimal.valueOf(task.durationSeconds)) : Map.of();
        }
        JsonNode metadata = videoJson(task.providerResultMetadataJson);
        JsonNode tokens = metadata.path("completionTokens");
        String measuredResolution = metadata.path("resolution").asText("");
        if (!tokens.isIntegralNumber() || !tokens.canConvertToLong() || tokens.longValue() <= 0
            || (!measuredResolution.isBlank() && !measuredResolution.equalsIgnoreCase(task.resolution))) return Map.of();
        return Map.of(AiUsageMetric.OUTPUT_TOKEN, BigDecimal.valueOf(tokens.longValue()));
    }

    private BigDecimal happyWanBilledSeconds(AiVideoTaskEntity task) {
        JsonNode metadata = videoJson(task.providerResultMetadataJson);
        return task.resolution.equalsIgnoreCase(metadata.path("resolution").asText())
            ? HappyWanVideoProviderAdapter.positive(metadata.path("billedVideoSeconds")) : null;
    }

    private void rememberProviderBilling(AiVideoTaskEntity task, Long attemptId,
        AiInvocationResult<AiVideoProviderAdapter.VideoResult> invocation) {
        JsonNode previous = videoJson(task.providerResultMetadataJson);
        var metadata = (com.fasterxml.jackson.databind.node.ObjectNode) videoJson(invocation.response().metadataJson());
        if (invocation.response().completionTokens() != null) metadata.put("completionTokens", invocation.response().completionTokens());
        if (invocation.response().resolution() != null) metadata.put("resolution", invocation.response().resolution());
        if (com.antshorttv.ai.VolcengineProviderCodes.isArk(task.providerCode)
            && "SUCCEEDED".equals(invocation.response().status())) {
            ArkVideoSourceLink source = ArkVideoSourceLink.capture(
                invocation.response().videoUrl(), metadata, previous, Instant.now());
            if (source != null) source.writeTo(metadata);
        }
        metadata.put("billingAttemptId", previous.path("billingAttemptId").asLong(attemptId));
        metadata.put("billingCallLogId", previous.path("billingCallLogId").asLong(invocation.aiCallLogId()));
        task.providerResultMetadataJson = metadata.toString();
        saveOwnedTask(task);
    }

    private Long billingCorrelation(AiVideoTaskEntity task, String field, Long fallback) {
        JsonNode value = videoJson(task.providerResultMetadataJson).path(field);
        return value.isIntegralNumber() ? Long.valueOf(value.longValue()) : fallback;
    }

    private void updateExecutionPhase(Long executionId, String phase, int progress) {
        executionTaskMapper.update(null, new UpdateWrapper<AiExecutionTaskEntity>()
            .set("phase", phase)
            .set("progress", progress)
            .set("updated_at", LocalDateTime.now())
            .eq("id", executionId));
    }

    private void settleExecution(
        AiVideoTaskEntity task,
        AiSettlementOutcome outcome,
        Long attemptId,
        Long callLogId,
        String status
    ) {
        if (task.executionId == null) return;
        AiPointReservationEntity reservation = reservationMapper.selectByExecutionId(task.executionId);
        var execution=executionTaskMapper.selectById(task.executionId);
        boolean recovery=videoQueryRecovery!=null&&videoQueryRecovery.active(execution);
        if (reservation != null && ("RESERVED".equals(reservation.status)
            ||recovery&&"SETTLEMENT_REVIEW_REQUIRED".equals(reservation.status))) {
            if(recovery)videoQueryRecovery.requireCurrent(execution);
            Map<AiUsageMetric, BigDecimal> usage = videoActualUsage(task, outcome);
            AiSettlementOutcome billingOutcome = (usesVideoTokens(task)
                || HappyWanVideoProviderAdapter.CODE.equals(task.providerCode)) && usage.isEmpty()
                && outcome != AiSettlementOutcome.PRE_CALL_CANCELED && outcome != AiSettlementOutcome.PROVIDER_REJECTION
                ? AiSettlementOutcome.TRANSPORT_UNKNOWN : outcome;
            Long billedAttemptId = billingCorrelation(task, "billingAttemptId", attemptId);
            Long billedCallLogId = billingCorrelation(task, "billingCallLogId", callLogId);
            pointSettlementService.finalizeOutcome(reservation.id, billingOutcome, usage, billedAttemptId, billedCallLogId,
                "execution:%d:attempt:%s:call:%s:%s".formatted(task.executionId, billedAttemptId, billedCallLogId,
                    billingOutcome.name().toLowerCase()));
        }
        LocalDateTime now = LocalDateTime.now();
        UpdateWrapper<AiExecutionTaskEntity> update = new UpdateWrapper<AiExecutionTaskEntity>()
            .set("status", status).set("result_type", "AI_VIDEO_TASK").set("result_id", task.id)
            .set("completed_at", now).set("updated_at", now)
            .set("claim_token", null).set("claim_expires_at", null).eq("id", task.executionId);
        if ("SUCCEEDED".equals(status)) update.set("progress", 100);
        AiPointReservationEntity settled = reservationMapper.selectByExecutionId(task.executionId);
        if (settled != null) {
            update.set("point_settlement_status", settled.status)
                .set("reserved_points", settled.reservedPoints).set("settled_points", settled.settledPoints)
                .set("released_points", settled.releasedPoints);
        }
        executionTaskMapper.update(null, update);
    }

    private void recordOperation(TenantContext context, Long projectId, String operation, Long resourceId, HttpServletRequest request) {
        operationLogService.record(context.userId(), context.tenantId(), operation, resourceId, OperationResult.SUCCESS, request);
        recordProjectLog(context, projectId, operation, "AI_VIDEO", resourceId, null, null, request);
    }

    private void recordProjectLog(
        TenantContext context,
        Long projectId,
        String operationType,
        String resourceType,
        Long resourceId,
        String beforeData,
        String afterData,
        HttpServletRequest request
    ) {
        ProjectOperationLogEntity log = new ProjectOperationLogEntity();
        log.tenantId = context.tenantId();
        log.projectId = projectId;
        log.userId = context.userId();
        log.operationType = operationType;
        log.resourceType = resourceType;
        log.resourceId = resourceId;
        log.beforeData = beforeData;
        log.afterData = afterData;
        log.ip = request == null ? null : request.getRemoteAddr();
        log.userAgent = request == null ? null : request.getHeader("User-Agent");
        log.createdAt = LocalDateTime.now();
        projectOperationLogMapper.insert(log);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private record PreparedVideoRequest(
        String compiledPrompt,
        String firstFrameUrl,
        int durationSeconds,
        String aspectRatio,
        String resolution,
        boolean generateAudio,
        boolean watermark,
        String snapshotJson,
        String requestHash,
        int billingDurationSeconds,
        List<VideoTaskReferenceResolver.ResolvedReference> references
    ) {
    }
}

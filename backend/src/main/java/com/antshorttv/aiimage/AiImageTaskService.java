package com.antshorttv.aiimage;

import com.antshorttv.ai.AiModelRoute;
import com.antshorttv.ai.AiModelRouter;
import com.antshorttv.ai.ProjectAiConfigService;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.common.MediaPage;
import com.antshorttv.common.MediaPageQueries;
import com.antshorttv.common.PageBounds;
import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.operationlog.OperationResult;
import com.antshorttv.accounting.AiUsageMetric;
import com.antshorttv.execution.AiExecutionCreateCommand;
import com.antshorttv.execution.AiExecutionResponseMapper;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.execution.AiExecutionStatus;
import com.antshorttv.execution.AiExecutionTaskEntity;
import com.antshorttv.points.AiPointReservationEntity;
import com.antshorttv.points.AiPointReservationMapper;
import com.antshorttv.points.AiPointSettlementService;
import com.antshorttv.points.AiSettlementOutcome;
import com.antshorttv.project.ProjectEntity;
import com.antshorttv.project.ProjectMapper;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.security.TenantContext;
import com.antshorttv.security.TenantContextResolver;
import com.antshorttv.script.AssetVisualVariantService;
import com.antshorttv.script.EpisodeAwareVisualResolver;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.servlet.http.HttpServletRequest;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.List;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AiImageTaskService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.project.ProjectMediaReferenceGuard projectMediaReferences;
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.script.AssetGenerationSpecService generationSpecs;
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.script.AssetNormalizationGuard normalizationGuard;
    private static final List<String> VIDEO_COVER_TABLES = List.of("ai_video_result", "material", "shot_compose_result", "episode_video_version");
    private static final List<String> TASK_TYPES = List.of("CHARACTER", "SCENE", "PROP", "STORYBOARD_FIRST_FRAME");
    private static final List<String> TARGET_TYPES = List.of("CHARACTER", "SCENE", "STORYBOARD", "VISUAL_VARIANT");
    private static final List<String> ASPECT_RATIOS = List.of("1:1", "3:4", "4:3", "9:16", "16:9");

    private final TenantContextResolver tenantContextResolver;
    private final ProjectMapper projectMapper;
    private final ProjectPermissionGuard projectPermissionGuard;
    private final AiModelRouter aiModelRouter;
    private final ProjectAiConfigService projectAiConfigService;
    private final AiImageTaskMapper taskMapper;
    private final AiImageResultMapper resultMapper;
    private final MaterialMapper materialMapper;
    private final AiExecutionService executionService;
    private final AiExecutionResponseMapper executionResponseMapper;
    private final AiPointSettlementService pointSettlementService;
    private final AiPointReservationMapper pointReservationMapper;
    private final AiImageStorageService storageService;
    private final JdbcTemplate jdbcTemplate;
    private final OperationLogService operationLogService;
    private final AssetVisualVariantService assetVisualVariantService;
    private final EpisodeAwareVisualResolver episodeAwareVisualResolver;

    public AiImageTaskService(
        TenantContextResolver tenantContextResolver,
        ProjectMapper projectMapper,
        ProjectPermissionGuard projectPermissionGuard,
        AiModelRouter aiModelRouter,
        ProjectAiConfigService projectAiConfigService,
        AiImageTaskMapper taskMapper,
        AiImageResultMapper resultMapper,
        MaterialMapper materialMapper,
        AiExecutionService executionService,
        AiExecutionResponseMapper executionResponseMapper,
        AiPointSettlementService pointSettlementService,
        AiPointReservationMapper pointReservationMapper,
        AiImageStorageService storageService,
        JdbcTemplate jdbcTemplate,
        OperationLogService operationLogService,
        AssetVisualVariantService assetVisualVariantService,
        EpisodeAwareVisualResolver episodeAwareVisualResolver
    ) {
        this.tenantContextResolver = tenantContextResolver;
        this.projectMapper = projectMapper;
        this.projectPermissionGuard = projectPermissionGuard;
        this.aiModelRouter = aiModelRouter;
        this.projectAiConfigService = projectAiConfigService;
        this.taskMapper = taskMapper;
        this.resultMapper = resultMapper;
        this.materialMapper = materialMapper;
        this.executionService = executionService;
        this.executionResponseMapper = executionResponseMapper;
        this.pointSettlementService = pointSettlementService;
        this.pointReservationMapper = pointReservationMapper;
        this.storageService = storageService;
        this.jdbcTemplate = jdbcTemplate;
        this.operationLogService = operationLogService;
        this.assetVisualVariantService = assetVisualVariantService;
        this.episodeAwareVisualResolver = episodeAwareVisualResolver;
    }

    public List<AiImageTaskResponse> list(Long tenantId, Long projectId, String taskType, String status) {
        TenantContext context = requireProject(tenantId, projectId);
        return taskMapper.selectByProject(context.tenantId(), projectId, taskType, status)
            .stream()
            .map(this::toResponse)
            .toList();
    }

    public AiImageTaskResponse detail(Long tenantId, Long projectId, Long taskId) {
        requireProject(tenantId, projectId);
        var task = requireTask(tenantId, projectId, taskId);
        var response = previewResponses(tenantId, projectId, List.of(task)).get(0);
        return task.getExecutionId() == null ? response
            : response.withExecution(executionResponseMapper.toResponse(executionService.requireTask(task.getExecutionId())));
    }

    public MediaPage<AiImageTaskResponse> list(
        Long tenantId, Long projectId, String taskType, String status, Integer current, Integer pageSize
    ) {
        requireProject(tenantId, projectId);
        var query = MediaPageQueries.<AiImageTaskEntity>projectQuery(tenantId, projectId).isNull("deleted_at");
        if (taskType != null && !taskType.isBlank()) query.eq("task_type", taskType);
        if (status != null && !status.isBlank()) {
            if ("RUNNING".equals(status)) query.in("status", "RUNNING", "SETTLING", "RENDERING");
            else query.eq("status", status);
        }
        var page = MediaPageQueries.select(taskMapper, query, PageBounds.of(current, pageSize), q -> q
            .select(AiImageTaskEntity.class, f -> !List.of("prompt", "negative_prompt", "reference_images").contains(f.getColumn()))
            .orderByDesc("created_at", "id"));
        return new MediaPage<>(previewResponses(tenantId, projectId, page.data()), page.current(), page.pageSize(), page.total());
    }

    public MediaPage<AiImageResultResponse> results(
        Long tenantId, Long projectId, Long taskId, String targetType, Long targetId, Integer current, Integer pageSize
    ) {
        requireProject(tenantId, projectId);
        if (taskId != null) requireTask(tenantId, projectId, taskId);
        var query = MediaPageQueries.<AiImageResultEntity>projectQuery(tenantId, projectId).eq("status", "ACTIVE");
        if (taskId != null) query.eq("task_id", taskId);
        if (targetType != null && !targetType.isBlank()) query.eq("target_type", targetType);
        if (targetId != null) query.eq("target_id", targetId);
        if ("VISUAL_VARIANT".equals(targetType) && targetId != null && taskId == null) {
            query.and(q -> q.isNull("task_id").or()
                .inSql("task_id", "select id from ai_image_task where deleted_at is null"));
        } else {
            query.inSql("task_id", "select id from ai_image_task where deleted_at is null");
        }
        return MediaPageQueries.select(resultMapper, query, PageBounds.of(current, pageSize)).map(AiImageResultResponse::from);
    }

    private List<AiImageTaskResponse> previewResponses(Long tenantId, Long projectId, List<AiImageTaskEntity> tasks) {
        if (tasks.isEmpty()) return List.of();
        var ids = tasks.stream().map(AiImageTaskEntity::getId).toList();
        var results = resultMapper.selectList(MediaPageQueries.<AiImageResultEntity>representativeQuery(
            "ai_image_result", tenantId, projectId, ids, "ACTIVE", "is_selected"));
        var grouped = results.stream().collect(java.util.stream.Collectors.groupingBy(AiImageResultEntity::getTaskId));
        var counts = MediaPageQueries.resultCounts(resultMapper, tenantId, projectId, ids, "ACTIVE", "task_id");
        return tasks.stream().map(task -> AiImageTaskResponse.from(task,
            grouped.getOrDefault(task.getId(), List.of()), counts.getOrDefault(task.getId(), 0L))).toList();
    }

    @Transactional
    public AiImageTaskResponse create(Long tenantId, Long projectId, CreateAiImageTaskRequest request, HttpServletRequest servletRequest) {
        TenantContext context = requireProject(tenantId, projectId);
        return createInternal(
            tenantId, projectId, context.userId(), request,
            requestKey(servletRequest), traceId(servletRequest), servletRequest);
    }

    @Transactional
    AiImageTaskResponse createForBatch(
        Long tenantId,
        Long projectId,
        Long userId,
        CreateAiImageTaskRequest request,
        String idempotencyKey,
        String traceId
    ) {
        return createForBatch(tenantId, projectId, userId, request, idempotencyKey, traceId, false);
    }

    @Transactional
    AiImageTaskResponse createForBatch(
        Long tenantId, Long projectId, Long userId, CreateAiImageTaskRequest request,
        String idempotencyKey, String traceId, boolean missingOnly
    ) {
        ProjectEntity project = projectMapper.selectByTenantIdAndId(tenantId, projectId);
        if (project == null) {
            throw new BusinessException(ErrorCode.PROJECT_NOT_FOUND, "项目不存在。");
        }
        return createInternal(
            tenantId, projectId, userId, request, idempotencyKey, traceId, null, missingOnly);
    }

    private AiImageTaskResponse createInternal(
        Long tenantId,
        Long projectId,
        Long userId,
        CreateAiImageTaskRequest request,
        String idempotencyKey,
        String traceId,
        HttpServletRequest servletRequest
    ) {
        return createInternal(tenantId, projectId, userId, request, idempotencyKey, traceId, servletRequest, false);
    }

    private AiImageTaskResponse createInternal(
        Long tenantId, Long projectId, Long userId, CreateAiImageTaskRequest request,
        String idempotencyKey, String traceId, HttpServletRequest servletRequest, boolean missingOnly
    ) {
        if(normalizationGuard!=null && java.util.Set.of("CHARACTER","SCENE","PROP").contains(request.taskType())) normalizationGuard.requireReady(tenantId,projectId);
        var generationSpec = generationSpecs == null ? new com.antshorttv.script.AssetGenerationSpecService.Spec(null,null,null)
            : generationSpecs.read(tenantId, projectId, request.targetType(), request.targetId());
        request = new CreateAiImageTaskRequest(request.taskType(), request.targetType(), request.targetId(), request.modelId(),
            request.prompt(), request.negativePrompt() == null ? generationSpec.negativePrompt() : request.negativePrompt(),
            request.referenceImages(), generationSpec.ratio(request.aspectRatio()), request.imageCount(), request.style(), request.quality(), request.seed(),
            request.usePrimaryReference(), request.uploadedReferenceIds(), request.gptOptions());
        validateRequest(request);
        AiImageTaskEntity existing = taskMapper.selectByIdempotency(tenantId, idempotencyKey);
        if (existing != null) {
            return toResponse(existing);
        }
        if (missingOnly && jdbcTemplate.queryForList("""
            select id from asset_visual_variant
             where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
               and generation_status in ('NOT_STARTED', 'NOT_GENERATED', 'FAILED')
               and current_image_result_id is null and coalesce(trim(current_image_url), '') = ''
             for update
            """, Long.class, tenantId, projectId, request.targetId()).isEmpty()) {
            return null;
        }
        ResolvedImageModel resolved = resolveImageModel(tenantId, projectId, request.modelId());
        var options = resolved.options(request.gptOptions());
        AssetVisualVariantService.GenerationInput variantInput = "VISUAL_VARIANT".equals(request.targetType())
            ? (servletRequest == null ? assetVisualVariantService.prepareGeneration(tenantId, projectId, request.targetId())
                : previewVariantGeneration(tenantId, projectId, request)) : null;
        String taskType = request.taskType().trim();
        LocalDateTime now = LocalDateTime.now();

        AiImageTaskEntity task = new AiImageTaskEntity();
        task.setTenantId(tenantId);
        task.setProjectId(projectId);
        task.setTaskType(taskType);
        task.setTargetType(request.targetType().trim());
        task.setTargetId(request.targetId());
        task.setModelId(resolved.modelId());
        task.setProviderCode(resolved.providerCode());
        task.setModel(resolved.modelName());
        task.setPrompt(variantInput == null ? request.prompt().trim() : variantInput.prompt());
        task.setNegativePrompt(blankToNull(request.negativePrompt()));
        task.setReferenceImages(ReferenceImagesCodec.encode(variantInput == null
            ? resolveReferenceImages(tenantId, projectId, request) : variantInput.referenceImages()));
        requireAvailableReferences(task);
        task.setAspectRatio(request.aspectRatio().trim());
        task.setImageCount(request.imageCount());
        task.setStyle(generationSpec.complete() ? blankToNull(request.style()) : resolveStyle(tenantId, projectId, request.style()));
        task.setQuality(options != null ? options.quality() :
            blankToNull(request.quality()) == null ? "STANDARD" : request.quality().trim());
        if (options != null) task.setGptResolution(options.resolution());
        task.setSeed(blankToNull(request.seed()));
        task.setStatus(AiImageTaskStatus.PENDING.name());
        task.setClientIdempotencyKey(idempotencyKey);
        task.setCreatedBy(userId);
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        taskMapper.insert(task);
        if ("VISUAL_VARIANT".equals(task.getTargetType())) {
            Long previousTaskId = assetVisualVariantService.replaceGenerationOwner(
                tenantId, projectId, task.getTargetId(), task.getId());
            supersedeVisualVariantTask(previousTaskId);
        }

        AiExecutionTaskEntity execution = executionService.createWithReservation(
            new AiExecutionCreateCommand(
                tenantId,
                userId,
                projectId,
                "ai_image_generate",
                "IMAGE",
                "AI_IMAGE_TASK",
                task.getId(),
                resolved.modelId(),
                "SUBMIT",
                idempotencyKey,
                traceId,
                true,
                null
            ),
            Map.of(
                AiUsageMetric.CALL, BigDecimal.ONE,
                AiUsageMetric.IMAGE, BigDecimal.valueOf(request.imageCount()),
                AiUsageMetric.INPUT_IMAGE, BigDecimal.valueOf(Math.max(0, ReferenceImagesCodec.decode(task.getReferenceImages()).size() - 1))
            ),
            imageDimensions(task)
        );
        task.setExecutionId(execution.id);
        taskMapper.updateById(task);

        operationLogService.record(userId, tenantId, "CREATE_AI_IMAGE_TASK", task.getId(), OperationResult.SUCCESS, servletRequest);
        return toResponse(task);
    }

    @Transactional
    public AiImageTaskResponse regenerate(Long tenantId, Long projectId, Long taskId, HttpServletRequest servletRequest) {
        TenantContext context = requireProject(tenantId, projectId);
        AiImageTaskEntity source = requireTask(tenantId, projectId, taskId);
        String idempotencyKey = requestKey(servletRequest);
        AiImageTaskEntity existing = taskMapper.selectByIdempotency(tenantId, idempotencyKey);
        if (existing != null) {
            return toResponse(existing);
        }
        ResolvedImageModel resolved = resolveImageModel(tenantId, projectId, source.getModelId());
        LocalDateTime now = LocalDateTime.now();
        AiImageTaskEntity task = new AiImageTaskEntity();
        task.setTenantId(source.getTenantId());
        task.setProjectId(source.getProjectId());
        task.setTaskType(source.getTaskType());
        task.setTargetType(source.getTargetType());
        task.setTargetId(source.getTargetId());
        task.setModelId(resolved.modelId());
        task.setProviderCode(resolved.providerCode());
        task.setModel(resolved.modelName());
        task.setPrompt(source.getPrompt());
        task.setNegativePrompt(source.getNegativePrompt());
        task.setReferenceImages(source.getReferenceImages());
        requireAvailableReferences(task);
        task.setAspectRatio(source.getAspectRatio());
        task.setImageCount(source.getImageCount());
        var sourceSpec = generationSpecs == null ? new com.antshorttv.script.AssetGenerationSpecService.Spec(null,null,null)
            : generationSpecs.read(tenantId, projectId, source.getTargetType(), source.getTargetId());
        task.setStyle(sourceSpec.complete() ? source.getStyle() : resolveStyle(tenantId, projectId, source.getStyle()));
        task.setQuality(source.getQuality());
        task.setGptResolution(source.getGptResolution());
        task.setSeed(source.getSeed());
        task.setStatus(AiImageTaskStatus.PENDING.name());
        task.setClientIdempotencyKey(idempotencyKey);
        task.setCreatedBy(context.userId());
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        taskMapper.insert(task);

        AiExecutionTaskEntity execution = executionService.regenerateWithReservation(
            source.getExecutionId(),
            task.getId(),
            resolved.modelId(),
            idempotencyKey,
            traceId(servletRequest),
            Map.of(
                AiUsageMetric.CALL, BigDecimal.ONE,
                AiUsageMetric.IMAGE, BigDecimal.valueOf(task.getImageCount()),
                AiUsageMetric.INPUT_IMAGE, BigDecimal.valueOf(Math.max(0, ReferenceImagesCodec.decode(task.getReferenceImages()).size() - 1))
            ),
            imageDimensions(task)
        );
        task.setExecutionId(execution.id);
        taskMapper.updateById(task);

        if ("VISUAL_VARIANT".equals(task.getTargetType())) {
            Long previousTaskId = assetVisualVariantService.replaceGenerationOwner(
                tenantId, projectId, task.getTargetId(), task.getId());
            supersedeVisualVariantTask(previousTaskId);
        }

        operationLogService.record(context.userId(), tenantId, "REGENERATE_AI_IMAGE_TASK", task.getId(), OperationResult.SUCCESS, servletRequest);
        return toResponse(task);
    }

    private void requireAvailableReferences(AiImageTaskEntity task) {
        if (projectMediaReferences != null) {
            projectMediaReferences.requireAvailable(ReferenceImagesCodec.decode(task.getReferenceImages()).toArray(String[]::new));
        }
    }

    private void supersedeVisualVariantTask(Long taskId) {
        if (taskId == null) return;
        AiImageTaskEntity previous = taskMapper.selectById(taskId);
        if (previous == null || previous.getExecutionId() == null
            || !AiImageTaskStatus.isInProgress(previous.getStatus())) {
            return;
        }
        AiExecutionTaskEntity execution = executionService.requireTask(previous.getExecutionId());
        if (!List.of(AiExecutionStatus.PENDING.name(), AiExecutionStatus.RUNNING.name()).contains(execution.status)) {
            return;
        }
        var cancellation = executionService.cancelWithDisposition(execution.id);
        execution = cancellation.task();
        settleCancellation(execution, cancellation.beforeProviderCall(), "superseded");
        previous.setStatus(AiImageTaskStatus.CANCELED.name());
        previous.setErrorMessage("已被同一视觉形象的新生成任务替代。");
        previous.setCompletedAt(LocalDateTime.now());
        previous.setUpdatedAt(previous.getCompletedAt());
        taskMapper.updateById(previous);
    }

    @Transactional
    public AiImageTaskResponse cancel(Long tenantId, Long projectId, Long taskId, HttpServletRequest servletRequest) {
        TenantContext context = requireProject(tenantId, projectId);
        AiImageTaskEntity task = requireTask(tenantId, projectId, taskId);
        boolean failed = AiImageTaskStatus.FAILED.name().equals(task.getStatus());
        if (!AiImageTaskStatus.isInProgress(task.getStatus()) && !failed) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前任务状态不可取消。");
        }
        AiExecutionTaskEntity execution = executionService.requireTask(task.getExecutionId());
        if (failed && !List.of(AiExecutionStatus.PENDING.name(), AiExecutionStatus.RUNNING.name()).contains(execution.status)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前任务状态不可取消。");
        }
        var cancellation = executionService.cancelWithDisposition(execution.id);
        if (!failed) {
            settleCancellation(cancellation.task(), cancellation.beforeProviderCall(), "cancel");
            task.setStatus(AiImageTaskStatus.CANCELED.name());
            task.setCompletedAt(LocalDateTime.now());
            task.setUpdatedAt(task.getCompletedAt());
            taskMapper.updateById(task);
        }
        operationLogService.record(context.userId(), tenantId, "CANCEL_AI_IMAGE_TASK", task.getId(), OperationResult.SUCCESS, servletRequest);
        return toResponse(task);
    }

    private void settleCancellation(
        AiExecutionTaskEntity execution, boolean beforeProviderCall, String reason
    ) {
        AiPointReservationEntity reservation = pointReservationMapper.selectByExecutionId(execution.id);
        if (reservation == null) return;
        AiPointReservationEntity settled = pointSettlementService.finalizeOutcome(
            reservation.id,
            beforeProviderCall ? AiSettlementOutcome.PRE_CALL_CANCELED : AiSettlementOutcome.TRANSPORT_UNKNOWN,
            Map.of(), null, null,
            "execution:%d:v%d:%s".formatted(execution.id, execution.executionVersion, reason));
        executionService.updateSettlementSummary(settled);
    }

    @Transactional
    public void delete(Long tenantId, Long projectId, Long taskId, HttpServletRequest servletRequest) {
        TenantContext context = requireProject(tenantId, projectId);
        AiImageTaskEntity task = requireTask(tenantId, projectId, taskId);
        task.setDeletedAt(LocalDateTime.now());
        task.setUpdatedAt(task.getDeletedAt());
        taskMapper.updateById(task);
        operationLogService.record(context.userId(), tenantId, "DELETE_AI_IMAGE_TASK", task.getId(), OperationResult.SUCCESS, servletRequest);
    }

    @Transactional
    public AiImageResultResponse saveMaterial(Long tenantId, Long projectId, Long resultId, HttpServletRequest servletRequest) {
        TenantContext context = requireProject(tenantId, projectId);
        AiImageResultEntity result = requireResult(tenantId, projectId, resultId);
        if (result.getMaterialId() == null) {
            MaterialEntity material = new MaterialEntity();
            material.setTenantId(tenantId);
            material.setProjectId(projectId);
            material.setMaterialType("IMAGE");
            material.setSourceType("AI_GENERATED");
            material.setSourceTaskId(result.getTaskId());
            material.setName("AI图片结果-" + result.getId());
            material.setUrl(result.getImageUrl());
            material.setStoragePath(result.getStoragePath());
            material.setMimeType(result.getMimeType() == null ? "image/png" : result.getMimeType());
            material.setFileSize(result.getFileSize());
            material.setWidth(result.getWidth());
            material.setHeight(result.getHeight());
            material.setCreatedBy(context.userId());
            material.setCreatedAt(LocalDateTime.now());
            materialMapper.insert(material);
            result.setMaterialId(material.getId());
            result.setUpdatedAt(LocalDateTime.now());
            resultMapper.updateById(result);
            operationLogService.record(context.userId(), tenantId, "SAVE_AI_IMAGE_MATERIAL", result.getId(), OperationResult.SUCCESS, servletRequest);
        }
        return AiImageResultResponse.from(result);
    }

    public ResultResource originalResource(Long projectId, Long resultId) {
        AiImageResultEntity result = requireResourceResult(projectId, resultId);
        projectPermissionGuard.require(result.getTenantId(), projectId, "AI_IMAGE_TASK:VIEW");
        return new ResultResource(result, storageService.resource(result));
    }

    public ResultResource thumbnailResource(Long projectId, Long resultId) {
        AiImageResultEntity result = requireResourceResult(projectId, resultId);
        projectPermissionGuard.require(result.getTenantId(), projectId, "AI_IMAGE_TASK:VIEW");
        return new ResultResource(result, storageService.thumbnailResource(result));
    }

    @Transactional
    public AiImageResultResponse selectResult(Long tenantId, Long projectId, Long resultId, HttpServletRequest servletRequest) {
        TenantContext context = requireProject(tenantId, projectId);
        AiImageResultEntity selected = requireResult(tenantId, projectId, resultId);
        if ("VISUAL_VARIANT".equals(selected.getTargetType()) && normalizationGuard != null)
            normalizationGuard.requireReady(tenantId, projectId);
        for (AiImageResultEntity item : resultMapper.selectActiveByTarget(tenantId, projectId, selected.getTargetType(), selected.getTargetId())) {
            item.setIsSelected(item.getId().equals(selected.getId()));
            item.setUpdatedAt(LocalDateTime.now());
            resultMapper.updateById(item);
        }
        selected.setIsSelected(true);
        bindSelectedResult(selected);
        operationLogService.record(context.userId(), tenantId, "SELECT_AI_IMAGE_RESULT", selected.getId(), OperationResult.SUCCESS, servletRequest);
        return AiImageResultResponse.from(selected);
    }

    @Transactional
    public void deleteResult(Long tenantId, Long projectId, Long resultId, boolean force, HttpServletRequest servletRequest) {
        TenantContext context = requireProject(tenantId, projectId);
        AiImageResultEntity result = requireResult(tenantId, projectId, resultId);
        if (isResultReferenced(result) && !force) {
            throw new BusinessException(ErrorCode.AI_IMAGE_RESULT_IN_USE, "当前图片已被引用。");
        }
        if (force) {
            clearBusinessBinding(result);
        }
        result.setIsSelected(false);
        result.setStatus(AiImageResultStatus.DELETED.name());
        result.setUpdatedAt(LocalDateTime.now());
        resultMapper.updateById(result);
        operationLogService.record(context.userId(), tenantId, "DELETE_AI_IMAGE_RESULT", result.getId(), OperationResult.SUCCESS, servletRequest);
    }

    private void bindSelectedResult(AiImageResultEntity result) {
        switch (result.getTargetType()) {
            case "CHARACTER" -> jdbcTemplate.update("""
                update character_asset
                   set main_image_url = ?, main_image_result_id = ?, updated_at = now()
                 where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
                """, result.getImageUrl(), result.getId(), result.getTenantId(), result.getProjectId(), result.getTargetId());
            case "SCENE" -> jdbcTemplate.update("""
                update scene_asset
                   set main_image_url = ?, main_image_result_id = ?, updated_at = now()
                 where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
                """, result.getImageUrl(), result.getId(), result.getTenantId(), result.getProjectId(), result.getTargetId());
            case "STORYBOARD" -> jdbcTemplate.update("""
                update storyboard
                   set first_frame_image_url = ?, first_frame_result_id = ?, updated_at = now()
                 where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
                """, result.getImageUrl(), result.getId(), result.getTenantId(), result.getProjectId(), result.getTargetId());
            case "VISUAL_VARIANT" -> {
                AssetVisualVariantService.VariantResponse variant = assetVisualVariantService.bindUploadedImage(
                    result.getTenantId(), result.getProjectId(), result.getTargetId(), result.getId(), result.getImageUrl());
                if (variant.primary()) {
                    bindLegacyPrimary(variant, result);
                }
            }
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择关联对象。");
        }
    }

    private void bindLegacyPrimary(
        AssetVisualVariantService.VariantResponse variant, AiImageResultEntity result
    ) {
        String table = switch (variant.assetType()) {
            case "CHARACTER" -> "character_asset";
            case "SCENE" -> "scene_asset";
            case "PROP" -> "prop_asset";
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR, "视觉形象关联的资产类型无效。");
        };
        jdbcTemplate.update("update " + table
                + " set main_image_url = ?, main_image_result_id = ?, updated_at = now()"
                + " where tenant_id = ? and project_id = ? and id = ? and deleted_at is null",
            result.getImageUrl(), result.getId(), result.getTenantId(), result.getProjectId(), variant.assetId());
    }

    private boolean isResultReferenced(AiImageResultEntity result) {
        return switch (result.getTargetType()) {
            case "CHARACTER" -> countReferences("character_asset", "main_image_result_id", result) > 0;
            case "SCENE" -> countReferences("scene_asset", "main_image_result_id", result) > 0;
            case "STORYBOARD" -> countReferences("storyboard", "first_frame_result_id", result) > 0;
            case "VISUAL_VARIANT" -> countReferences("asset_visual_variant", "current_image_result_id", result) > 0;
            case "VIDEO_COVER", "PROCESSED_VIDEO_COVER" -> VIDEO_COVER_TABLES.stream().anyMatch(table -> {
                Integer count = jdbcTemplate.queryForObject(
                    "select count(*) from " + table + " where tenant_id=? and project_id=? and cover_url=? and status='ACTIVE'"
                        + ("material".equals(table) ? " and deleted_at is null" : ""),
                    Integer.class, result.getTenantId(), result.getProjectId(), result.getImageUrl());
                return count != null && count > 0;
            });
            default -> false;
        };
    }

    private int countReferences(String table, String column, AiImageResultEntity result) {
        Integer count = jdbcTemplate.queryForObject(
            "select count(*) from %s where tenant_id = ? and project_id = ? and id = ? and %s = ? and deleted_at is null".formatted(table, column),
            Integer.class,
            result.getTenantId(),
            result.getProjectId(),
            result.getTargetId(),
            result.getId()
        );
        return count == null ? 0 : count;
    }

    private void clearBusinessBinding(AiImageResultEntity result) {
        switch (result.getTargetType()) {
            case "VIDEO_COVER", "PROCESSED_VIDEO_COVER" -> VIDEO_COVER_TABLES.forEach(table -> jdbcTemplate.update(
                "update " + table + " set cover_url=null, updated_at=now() where tenant_id=? and project_id=? and cover_url=?",
                result.getTenantId(), result.getProjectId(), result.getImageUrl()));
            case "CHARACTER" -> jdbcTemplate.update("""
                update character_asset
                   set main_image_url = null, main_image_result_id = null, updated_at = now()
                 where tenant_id = ? and project_id = ? and id = ? and main_image_result_id = ?
                """, result.getTenantId(), result.getProjectId(), result.getTargetId(), result.getId());
            case "SCENE" -> jdbcTemplate.update("""
                update scene_asset
                   set main_image_url = null, main_image_result_id = null, updated_at = now()
                 where tenant_id = ? and project_id = ? and id = ? and main_image_result_id = ?
                """, result.getTenantId(), result.getProjectId(), result.getTargetId(), result.getId());
            case "STORYBOARD" -> jdbcTemplate.update("""
                update storyboard
                   set first_frame_image_url = null, first_frame_result_id = null, updated_at = now()
                 where tenant_id = ? and project_id = ? and id = ? and first_frame_result_id = ?
                """, result.getTenantId(), result.getProjectId(), result.getTargetId(), result.getId());
            case "VISUAL_VARIANT" -> assetVisualVariantService.discardGeneratedResult(
                result.getTenantId(), result.getProjectId(), result.getTargetId(), result.getId());
            default -> {
            }
        }
    }

    private TenantContext requireProject(Long tenantId, Long projectId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        ProjectEntity project = projectMapper.selectByTenantIdAndId(tenantId, projectId);
        if (project == null) {
            throw new BusinessException(ErrorCode.PROJECT_NOT_FOUND, "项目不存在。");
        }
        return context;
    }

    private ResolvedImageModel resolveImageModel(Long tenantId, Long projectId, Long requestedModelId) {
        Long modelId = requestedModelId == null
            ? projectAiConfigService.productionModel(tenantId, projectId, "IMAGE")
            : requestedModelId;
        AiModelRoute route = aiModelRouter.route(modelId, "IMAGE");
        return new ResolvedImageModel(route.model().getId(), route.provider().getCode(), route.model().getName(), route.model().getModelCode());
    }

    private String resolveStyle(Long tenantId, Long projectId, String requestedStyle) {
        String explicit = blankToNull(requestedStyle);
        if (explicit != null) return explicit;
        ProjectEntity project = projectMapper.selectByTenantIdAndId(tenantId, projectId);
        return project == null ? null : blankToNull(project.visualStyle);
    }

    ResolvedImageModel validateBatchModel(Long tenantId, Long projectId, Long requestedModelId) {
        return resolveImageModel(tenantId, projectId, requestedModelId);
    }

    record ResolvedImageModel(Long modelId, String providerCode, String modelName, String code) {
        GptImageOptions options(GptImageOptions requested) {
            return GptImageOptions.forModel(providerCode, code, requested);
        }
    }

    public record ResultResource(AiImageResultEntity result, Resource resource) {
    }

    private AiImageTaskEntity requireTask(Long tenantId, Long projectId, Long taskId) {
        AiImageTaskEntity task = taskMapper.selectOne(new LambdaQueryWrapper<AiImageTaskEntity>()
            .eq(AiImageTaskEntity::getTenantId, tenantId)
            .eq(AiImageTaskEntity::getProjectId, projectId)
            .eq(AiImageTaskEntity::getId, taskId)
            .isNull(AiImageTaskEntity::getDeletedAt));
        if (task == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "图片任务不存在。");
        }
        return task;
    }

    private AiImageResultEntity requireResult(Long tenantId, Long projectId, Long resultId) {
        AiImageResultEntity result = resultMapper.selectById(resultId);
        if (result == null || !tenantId.equals(result.getTenantId()) || !projectId.equals(result.getProjectId())
            || !AiImageResultStatus.ACTIVE.name().equals(result.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "图片结果不存在。");
        }
        return result;
    }

    private AiImageResultEntity requireResourceResult(Long projectId, Long resultId) {
        AiImageResultEntity result = resultMapper.selectById(resultId);
        if (result == null || !projectId.equals(result.getProjectId())
            || !AiImageResultStatus.ACTIVE.name().equals(result.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "图片结果不存在。");
        }
        return result;
    }

    private void validateRequest(CreateAiImageTaskRequest request) {
        if (!TASK_TYPES.contains(request.taskType())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择任务类型。");
        }
        if (!TARGET_TYPES.contains(request.targetType())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择关联对象。");
        }
        if (request.aspectRatio() == null || !ASPECT_RATIOS.contains(request.aspectRatio())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择图片比例。");
        }
        if ((request.referenceImages() != null && request.referenceImages().size() > 4)
            || (request.uploadedReferenceIds() != null && request.uploadedReferenceIds().size() > 4)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "参考图最多上传 4 张。");
        }
    }

    private AssetVisualVariantService.GenerationInput previewVariantGeneration(
        Long tenantId, Long projectId, CreateAiImageTaskRequest request
    ) {
        var input = request.usePrimaryReference() == null
            ? assetVisualVariantService.previewGeneration(tenantId, projectId, request.targetId(), request.prompt())
            : assetVisualVariantService.previewGeneration(tenantId, projectId, request.targetId(), request.prompt(), request.usePrimaryReference());
        var uploadedIds = request.uploadedReferenceIds();
        if (uploadedIds == null || uploadedIds.isEmpty()) return input;
        if (input.referenceImages().size() + uploadedIds.size() > 4) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "参考图最多 4 张（含主图）。");
        }
        var references = new java.util.ArrayList<>(input.referenceImages());
        for (Long id : uploadedIds) {
            if (id == null) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "参考图不存在或不可用。");
            var image = requireResult(tenantId, projectId, id);
            if (!"VISUAL_VARIANT_REFERENCE".equals(image.getTargetType()) || !request.targetId().equals(image.getTargetId())) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "参考图不存在或不可用。");
            }
            references.add("/api/projects/" + projectId + "/ai-image-results/" + id + "/download");
        }
        return new AssetVisualVariantService.GenerationInput(input.prompt(), references);
    }

    private List<String> resolveReferenceImages(
        Long tenantId, Long projectId, CreateAiImageTaskRequest request
    ) {
        if (request.referenceImages() != null && !request.referenceImages().isEmpty()) {
            return request.referenceImages();
        }
        if (!"STORYBOARD".equals(request.targetType())) {
            return List.of();
        }
        List<Map<String, Object>> storyboards = jdbcTemplate.queryForList("""
            select script_id, episode_no, characters, scene, visual_description, image_prompt
              from storyboard
             where tenant_id = ? and project_id = ? and id = ? and deleted_at is null
             limit 1
            """, tenantId, projectId, request.targetId());
        if (storyboards.isEmpty()) return List.of();
        Map<String, Object> storyboard = storyboards.get(0);
        Long scriptId = storyboard.get("script_id") instanceof Number value ? value.longValue() : null;
        Integer episodeNo = storyboard.get("episode_no") instanceof Number value ? value.intValue() : null;
        Long episodeId = null;
        if (scriptId != null && episodeNo != null) {
            List<Long> episodeIds = jdbcTemplate.query("""
                select id from script_episode
                 where tenant_id = ? and project_id = ? and script_id = ? and episode_no = ?
                   and status = 'ACTIVE' and retired_at is null
                 limit 1
                """, (rs, rowNum) -> rs.getLong(1), tenantId, projectId, scriptId, episodeNo);
            episodeId = episodeIds.isEmpty() ? null : episodeIds.get(0);
        }
        java.util.LinkedHashSet<String> urls = new java.util.LinkedHashSet<>();
        String characters = storyboard.get("characters") == null ? "" : storyboard.get("characters").toString();
        for (String character : characters.split("[,，、;；]")) {
            addResolvedAssetUrl(urls, tenantId, projectId, "CHARACTER", character, episodeId);
        }
        String scene = storyboard.get("scene") == null ? "" : storyboard.get("scene").toString();
        addResolvedAssetUrl(urls, tenantId, projectId, "SCENE", scene, episodeId);
        String propSource = (storyboard.get("visual_description") == null ? "" : storyboard.get("visual_description").toString())
            + " " + (storyboard.get("image_prompt") == null ? "" : storyboard.get("image_prompt").toString());
        for (Map<String, Object> prop : jdbcTemplate.queryForList("""
            select id, name from prop_asset
             where tenant_id = ? and project_id = ? and deleted_at is null order by id
            """, tenantId, projectId)) {
            String propName = String.valueOf(prop.get("name"));
            if (!propName.isBlank() && propSource.contains(propName)) {
                addResolvedAssetUrl(urls, tenantId, projectId, "PROP", propName, episodeId);
            }
        }
        return urls.stream().limit(4).toList();
    }

    private void addResolvedAssetUrl(
        java.util.Set<String> urls,
        Long tenantId,
        Long projectId,
        String assetType,
        String name,
        Long episodeId
    ) {
        if (name == null || name.isBlank()) return;
        String table = switch (assetType) {
            case "CHARACTER" -> "character_asset";
            case "SCENE" -> "scene_asset";
            case "PROP" -> "prop_asset";
            default -> throw new IllegalArgumentException("Unsupported asset type: " + assetType);
        };
        List<Long> ids = jdbcTemplate.query("select id from " + table
                + " where tenant_id = ? and project_id = ? and lower(name) = lower(?) and deleted_at is null limit 1",
            (rs, rowNum) -> rs.getLong(1), tenantId, projectId, name.trim());
        if (ids.isEmpty()) return;
        EpisodeAwareVisualResolver.ResolvedVisual resolved = episodeAwareVisualResolver.resolve(
            tenantId, projectId, assetType, ids.get(0), episodeId);
        if (resolved.imageUrl() != null && !resolved.imageUrl().isBlank()) {
            urls.add(resolved.imageUrl());
        }
    }

    private AiImageTaskResponse toResponse(AiImageTaskEntity task) {
        AiImageTaskResponse response = AiImageTaskResponse.from(task, resultMapper.selectActiveByTask(task.getId()));
        return task.getExecutionId() == null
            ? response
            : response.withExecution(executionResponseMapper.toResponse(executionService.requireTask(task.getExecutionId())));
    }

    private String requestKey(HttpServletRequest request) {
        String value = request.getHeader("Idempotency-Key");
        return value == null || value.isBlank() ? UUID.randomUUID().toString() : value.trim();
    }

    private String traceId(HttpServletRequest request) {
        String value = request.getHeader("X-Trace-Id");
        return value == null || value.isBlank() ? UUID.randomUUID().toString() : value.trim();
    }

    public com.antshorttv.points.AiPointEstimatePlan pointEstimateRequest(
        Long tenantId, Long projectId, com.fasterxml.jackson.databind.JsonNode input
    ) {
        CreateAiImageTaskRequest request = new com.fasterxml.jackson.databind.ObjectMapper().convertValue(input, CreateAiImageTaskRequest.class);
        if (request.imageCount() == null || request.imageCount() < 1 || request.imageCount() > 4) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "图片数量必须为 1–4 张。");
        }
        var generationSpec = generationSpecs == null ? new com.antshorttv.script.AssetGenerationSpecService.Spec(null,null,null)
            : generationSpecs.read(tenantId, projectId, request.targetType(), request.targetId());
        request = new CreateAiImageTaskRequest(request.taskType(), request.targetType(), request.targetId(), request.modelId(),
            request.prompt(), request.negativePrompt() == null ? generationSpec.negativePrompt() : request.negativePrompt(),
            request.referenceImages(), generationSpec.ratio(request.aspectRatio()), request.imageCount(), request.style(), request.quality(), request.seed(),
            request.usePrimaryReference(), request.uploadedReferenceIds(), request.gptOptions());
        validateRequest(request);
        return pointEstimate(tenantId, projectId, request);
    }

    public com.antshorttv.points.AiPointEstimatePlan pointEstimateBatch(Long tenantId, Long projectId,
        Long modelId, String aspectRatio, int imageCount, String name, GptImageOptions requested) {
        var model = resolveImageModel(tenantId, projectId, modelId);
        var options = model.options(requested);
        return new com.antshorttv.points.AiPointEstimatePlan(name, model.modelId(), Map.of(
            AiUsageMetric.CALL, BigDecimal.ONE, AiUsageMetric.IMAGE, BigDecimal.valueOf(imageCount),
            AiUsageMetric.INPUT_IMAGE, BigDecimal.ZERO),
            GptImageOptions.dimensions(aspectRatio, options == null ? "STANDARD" : options.quality(),
                options == null ? null : options.resolution()), false);
    }

    public com.antshorttv.points.AiPointEstimatePlan pointEstimate(
        Long tenantId, Long projectId, CreateAiImageTaskRequest request
    ) {
        requireProject(tenantId, projectId);
        ResolvedImageModel model = resolveImageModel(tenantId, projectId, request.modelId());
        var options = model.options(request.gptOptions());
        var references = "VISUAL_VARIANT".equals(request.targetType())
            ? previewVariantGeneration(tenantId, projectId, request).referenceImages()
            : resolveReferenceImages(tenantId, projectId, request);
        return new com.antshorttv.points.AiPointEstimatePlan("生成图片", model.modelId(), Map.of(
            AiUsageMetric.CALL, BigDecimal.ONE,
            AiUsageMetric.IMAGE, BigDecimal.valueOf(request.imageCount()),
            AiUsageMetric.INPUT_IMAGE, BigDecimal.valueOf(Math.max(0, references.size() - 1))),
            GptImageOptions.dimensions(request.aspectRatio().trim(), options != null ? options.quality() :
                blankToNull(request.quality()) == null ? "STANDARD" : request.quality().trim(),
                options == null ? null : options.resolution()), false);
    }

    public com.antshorttv.points.AiPointEstimatePlan pointEstimateExisting(Long tenantId, Long projectId, Long taskId) {
        requireProject(tenantId, projectId);
        AiImageTaskEntity task = requireTask(tenantId, projectId, taskId);
        ResolvedImageModel model = resolveImageModel(tenantId, projectId, task.getModelId());
        return new com.antshorttv.points.AiPointEstimatePlan("重新生成图片", model.modelId(), Map.of(
            AiUsageMetric.CALL, BigDecimal.ONE,
            AiUsageMetric.IMAGE, BigDecimal.valueOf(task.getImageCount()),
            AiUsageMetric.INPUT_IMAGE, BigDecimal.valueOf(Math.max(0, ReferenceImagesCodec.decode(task.getReferenceImages()).size() - 1))),
            imageDimensions(task), false);
    }

    private Map<String, String> imageDimensions(AiImageTaskEntity task) {
        return GptImageOptions.dimensions(task.getAspectRatio(), task.getQuality(), task.getGptResolution());
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}

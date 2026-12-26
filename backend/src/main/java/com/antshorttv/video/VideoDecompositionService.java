package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.common.MediaPage;
import com.antshorttv.common.PageBounds;
import com.antshorttv.rbac.RbacPermissionService;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.execution.AiExecutionTaskEntity;
import com.antshorttv.execution.AiExecutionTaskMapper;
import com.antshorttv.ai.AiBusinessScene;
import com.antshorttv.ai.AiGatewayException;
import com.antshorttv.ai.AiModelEntity;
import com.antshorttv.ai.AiModelMapper;
import com.antshorttv.ai.AiModelRouter;
import com.antshorttv.ai.PromptTemplateRenderer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.script.ScriptEntity;
import com.antshorttv.script.ScriptMapper;
import com.antshorttv.script.ScriptVersionEntity;
import com.antshorttv.script.ScriptVersionMapper;
import com.antshorttv.security.TenantContext;
import com.antshorttv.security.TenantContextResolver;
import com.antshorttv.storage.MediaUploadSessionService;
import com.antshorttv.storage.VerifiedMediaUpload;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VideoDecompositionService {
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.querycache.QueryResultCache queryCache = com.antshorttv.querycache.QueryResultCache.disabled();
    private static final BigDecimal MAX_DURATION_SECONDS = BigDecimal.valueOf(1800);
    private static final List<String> SUPPORTED_MIME_TYPES = List.of("video/mp4", "video/quicktime", "video/x-msvideo");
    private static final List<String> SUPPORTED_EXTENSIONS = List.of(".mp4", ".mov", ".avi");

    private final TenantContextResolver tenantContextResolver;
    private final AiModelMapper aiModelMapper;
    private final AiModelRouter aiModelRouter;
    private final ProjectPermissionGuard projectPermissionGuard;
    private final RbacPermissionService permissionService;
    private final VideoDecompositionBatchMapper batchMapper;
    private final VideoDecompositionEpisodeMapper episodeMapper;
    private final VideoDecompositionAnalysisMapper analysisMapper;
    private final VideoDecompositionAttemptMapper attemptMapper;
    private final VideoDecompositionScriptResultRepository resultRepository;
    private final ScriptMapper scriptMapper;
    private final ScriptVersionMapper scriptVersionMapper;
    private final MediaUploadSessionService uploadSessionService;
    private final AiExecutionService executionService;
    private final AiExecutionTaskMapper executionTaskMapper;
    private final PromptTemplateRenderer promptTemplateRenderer;
    private final ObjectMapper objectMapper;

    public VideoDecompositionService(
        TenantContextResolver tenantContextResolver,
        AiModelMapper aiModelMapper,
        AiModelRouter aiModelRouter,
        ProjectPermissionGuard projectPermissionGuard,
        RbacPermissionService permissionService,
        VideoDecompositionBatchMapper batchMapper,
        VideoDecompositionEpisodeMapper episodeMapper,
        VideoDecompositionAnalysisMapper analysisMapper,
        VideoDecompositionAttemptMapper attemptMapper,
        VideoDecompositionScriptResultRepository resultRepository,
        ScriptMapper scriptMapper,
        ScriptVersionMapper scriptVersionMapper,
        MediaUploadSessionService uploadSessionService,
        AiExecutionService executionService,
        AiExecutionTaskMapper executionTaskMapper,
        PromptTemplateRenderer promptTemplateRenderer,
        ObjectMapper objectMapper
    ) {
        this.tenantContextResolver = tenantContextResolver;
        this.aiModelMapper = aiModelMapper;
        this.aiModelRouter = aiModelRouter;
        this.projectPermissionGuard = projectPermissionGuard;
        this.permissionService = permissionService;
        this.batchMapper = batchMapper;
        this.episodeMapper = episodeMapper;
        this.analysisMapper = analysisMapper;
        this.attemptMapper = attemptMapper;
        this.resultRepository = resultRepository;
        this.scriptMapper = scriptMapper;
        this.scriptVersionMapper = scriptVersionMapper;
        this.uploadSessionService = uploadSessionService;
        this.executionService = executionService;
        this.executionTaskMapper = executionTaskMapper;
        this.promptTemplateRenderer = promptTemplateRenderer;
        this.objectMapper = objectMapper;
    }

    public List<VideoDecompositionModelResponse> availableModels(Long tenantId) {
        tenantContextResolver.requireActiveMember(tenantId);
        return aiModelMapper.selectList(new LambdaQueryWrapper<AiModelEntity>()
                .eq(AiModelEntity::getServiceType, "VIDEO_UNDERSTANDING")
                .eq(AiModelEntity::getStatus, "ENABLED")
                .orderByDesc(AiModelEntity::getSort)
                .orderByDesc(AiModelEntity::getId))
            .stream()
            .filter(model -> {
                try {
                    aiModelRouter.route(model.getId(), "VIDEO_UNDERSTANDING");
                    return true;
                } catch (AiGatewayException exception) {
                    return false;
                }
            })
            .map(model -> new VideoDecompositionModelResponse(
                model.getId(), model.getName(), model.getModelCode(), model.getServiceType(),
                model.getStatus(), model.getIsDefault()))
            .toList();
    }

    public List<VideoDecompositionBatchResponse> list(Long tenantId, Long projectId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        if (projectId != null) {
            requireProjectAccess(context, projectId, "PROJECT:VIEW");
        }
        LambdaQueryWrapper<VideoDecompositionBatchEntity> wrapper = new LambdaQueryWrapper<VideoDecompositionBatchEntity>()
            .eq(VideoDecompositionBatchEntity::getRecreation, false)
            .eq(VideoDecompositionBatchEntity::getTenantId, tenantId)
            .isNull(VideoDecompositionBatchEntity::getDeletedAt)
            .orderByDesc(VideoDecompositionBatchEntity::getCreatedAt);
        if (projectId != null) {
            wrapper.eq(VideoDecompositionBatchEntity::getProjectId, projectId);
        }
        return batchMapper.selectList(wrapper).stream()
            .filter(batch -> projectId != null || batch.getProjectId() == null || canViewProject(context, batch.getProjectId()))
            .map(batch -> batchResponse(batch, episodeMapper.selectByBatch(tenantId, batch.getId())))
            .toList();
    }

    public VideoDecompositionBatchResponse detail(Long tenantId, Long batchId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        VideoDecompositionBatchEntity batch = requireBatch(tenantId, batchId);
        requireProjectAccessIfBound(context, batch.getProjectId(), "PROJECT:VIEW");
        return batchResponse(batch, episodeMapper.selectByBatch(tenantId, batchId));
    }

    public MediaPage<VideoDecompositionBatchResponse> list(Long tenantId, Long projectId, Integer current, Integer pageSize) {
        var context = tenantContextResolver.requireActiveMember(tenantId);
        if (projectId != null) requireProjectAccess(context, projectId, "PROJECT:VIEW");
        boolean wide = permissionService.canAccessTeamProjects(context);
        var bounds = PageBounds.of(current, pageSize);
        long total = batchMapper.countVisible(tenantId, context.userId(), wide, projectId);
        if (bounds.offset() >= total) return new MediaPage<>(List.of(), bounds.current(), bounds.pageSize(), total);
        var batches = batchMapper.selectVisiblePage(tenantId, context.userId(), wide, projectId, bounds);
        var ids = batches.stream().map(VideoDecompositionBatchEntity::getId).toList();
        if (ids.isEmpty()) return new MediaPage<>(List.of(), bounds.current(), bounds.pageSize(), total);
        var statistics = batchMapper.selectStatistics(tenantId, ids).stream()
            .collect(java.util.stream.Collectors.toMap(s -> s.batchId, s -> s));
        return new MediaPage<>(batches.stream().map(batch -> VideoDecompositionBatchResponse.summary(batch, statistics.get(batch.getId())))
            .toList(), bounds.current(), bounds.pageSize(), total);
    }

    @Transactional
    public VideoDecompositionBatchResponse create(Long tenantId, CreateVideoDecompositionBatchRequest request, HttpServletRequest servletRequest) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        return detail(tenantId, enqueue(context, request, null).getBatchId());
    }

    VideoDecompositionEpisodeEntity enqueue(TenantContext context, CreateVideoDecompositionBatchRequest request, Long recreationProject) {
        Long tenantId = context.tenantId();
        validateVideos(context, request.videos(), recreationProject);
        VideoDecompositionEpisodeEntity first = null;

        LocalDateTime now = LocalDateTime.now();
        VideoDecompositionBatchEntity batch = new VideoDecompositionBatchEntity();
        batch.setTenantId(tenantId);
        batch.setProjectId(recreationProject);
        batch.setRecreation(recreationProject != null);
        batch.setName(request.name().trim());
        batch.setModelId(request.modelId());
        batch.setStatus("PENDING_ANALYSIS");
        batch.setTotalEpisodes(request.videos().size());
        batch.setCompletedEpisodes(0);
        batch.setFailedEpisodes(0);
        batch.setCreatedBy(context.userId());
        batch.setCreatedAt(now);
        batch.setUpdatedAt(now);
        batchMapper.insert(batch);

        for (int index = 0; index < request.videos().size(); index++) {
            VideoUploadMetadataRequest video = request.videos().get(index);
            VideoDecompositionEpisodeEntity episode = new VideoDecompositionEpisodeEntity();
            episode.setBatchId(batch.getId());
            episode.setTenantId(tenantId);
            episode.setProjectId(recreationProject);
            episode.setRecreation(recreationProject != null);
            if (index == 0) first = episode;
            episode.setEpisodeNo(index + 1);
            episode.setSourceFileName(video.fileName().trim());
            episode.setStoragePath(video.storagePath().trim());
            episode.setMimeType(blankToNull(video.mimeType()));
            episode.setFileSize(video.fileSize());
            episode.setDurationSeconds(video.durationSeconds());
            episode.setStatus("PENDING_ANALYSIS");
            episode.setAnalysisVersion(0);
            episode.setDraftStatus("NOT_STARTED");
            episode.setDraftVersion(0);
            episode.setCreatedBy(context.userId());
            episode.setCreatedAt(now);
            episode.setUpdatedAt(now);
            episodeMapper.insert(episode);
            createAttempt(episode.getId(), 1, "VIDEO_ANALYSIS", "PENDING", now);
        }

        return first;
    }

    @Transactional
    public VideoDecompositionEpisodeResponse retry(Long tenantId, Long episodeId, RetryVideoDecompositionEpisodeRequest request) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        VideoDecompositionEpisodeEntity episode = requireEpisode(tenantId, episodeId);
        requireProjectAccessIfBound(context, episode.getProjectId(), "AI_SERVICE:USE");
        String phase = normalizePhase(request == null ? null : request.phase());
        return retryAnalysis(episode, phase);
    }

    VideoDecompositionEpisodeResponse retryAnalysis(VideoDecompositionEpisodeEntity episode, String phase) {
        Long tenantId = episode.getTenantId();
        Long episodeId = episode.getId();
        if (!VideoDecompositionRetryPolicy.allows(
            episode.getStatus(), episode.getRetryable(), episode.getExecutionToken(),
            resultRepository.findByEpisode(tenantId, episodeId).isPresent()
        )) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前拆剧任务状态不可重试。");
        }
        int attemptNo = nextAttemptNo(episodeId, phase);
        executionService.reserveTechnicalRetry(episode.getExecutionId(), attemptNo);
        LocalDateTime now = LocalDateTime.now();
        episode.setStatus("PENDING_ANALYSIS");
        episode.setErrorCode(null);
        episode.setErrorMessage(null);
        episode.setExecutionToken(null);
        episode.setExecutionPhase(null);
        episode.setHeartbeatAt(null);
        episode.setExecutionTimeoutAt(null);
        episode.setRetryable(false);
        episode.setUpdatedAt(now);
        episodeMapper.updateById(episode);
        createAttempt(episodeId, attemptNo, phase, "PENDING", now);
        recalculateBatch(tenantId, episode.getBatchId());
        return VideoDecompositionEpisodeResponse.from(episode);
    }

    public VideoDecompositionEpisodeDetailResponse episodeDetail(Long tenantId, Long episodeId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        VideoDecompositionEpisodeEntity episode = requireEpisode(tenantId, episodeId);
        requireProjectAccessIfBound(context, episode.getProjectId(), "PROJECT:VIEW");
        VideoDecompositionAnalysisEntity analysis = analysisMapper.selectLatest(episodeId);
        VideoDecompositionScriptResult result = resultRepository.findByEpisode(tenantId, episodeId).orElse(null);
        List<VideoDecompositionAttemptResponse> attempts = attemptMapper.selectList(
                new LambdaQueryWrapper<VideoDecompositionAttemptEntity>()
                    .eq(VideoDecompositionAttemptEntity::getEpisodeId, episodeId)
                    .orderByDesc(VideoDecompositionAttemptEntity::getStartedAt))
            .stream()
            .map(VideoDecompositionAttemptResponse::from)
            .toList();
        return new VideoDecompositionEpisodeDetailResponse(
            episodeResponse(episode),
            result == null ? null : result.content(),
            result == null ? null : result.formatVersion(),
            episode.getDraftContent(),
            currentScriptVersionId(tenantId, episode.getProjectId()),
            analysis == null ? null : analysis.getRawResponse(),
            analysis == null ? null : analysis.getNormalizedJson(),
            attempts
        );
    }

    public VideoDecompositionScreenplayEpisodeResponse screenplay(Long tenantId, Long episodeId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        VideoDecompositionEpisodeEntity episode = requireEpisode(tenantId, episodeId);
        requireProjectAccessIfBound(context, episode.getProjectId(), "PROJECT:VIEW");
        VideoDecompositionScriptResult result = resultRepository.findByEpisode(tenantId, episodeId).orElse(null);
        return new VideoDecompositionScreenplayEpisodeResponse(
            episodeResponse(episode), result == null ? null : result.content(),
            result == null ? null : result.formatVersion());
    }

    public VideoDecompositionBatchScreenplaysResponse allScreenplays(Long tenantId, Long batchId) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        VideoDecompositionBatchEntity batch = requireBatch(tenantId, batchId);
        requireProjectAccessIfBound(context, batch.getProjectId(), "PROJECT:VIEW");
        List<VideoDecompositionEpisodeEntity> episodes = episodeMapper.selectByBatch(tenantId, batchId);
        Map<Long, VideoDecompositionScriptResult> results = resultRepository.listByBatch(tenantId, batchId)
            .stream().collect(java.util.stream.Collectors.toMap(VideoDecompositionScriptResult::episodeId, value -> value));
        Map<Long, Integer> executionProgress = executionProgress(tenantId, episodes);
        VideoDecompositionBatchProgress progress = VideoDecompositionBatchProgress.fromEpisodes(
            episodes, episode -> executionProgress.get(episode.getExecutionId()));
        return new VideoDecompositionBatchScreenplaysResponse(
            batch.getId(), batch.getName(), progress.status(), progress.percentage(), progress.total(),
            progress.succeeded(), progress.failed(), progress.processing(), progress.pending(),
            episodes.stream().map(episode -> {
                VideoDecompositionScriptResult result = results.get(episode.getId());
                return new VideoDecompositionScreenplayEpisodeResponse(
                    VideoDecompositionEpisodeResponse.from(episode, executionProgress.get(episode.getExecutionId())),
                    result == null ? null : result.content(),
                    result == null ? null : result.formatVersion()
                );
            }).toList()
        );
    }

    @Transactional
    public VideoDecompositionEpisodeResponse updateDraft(
        Long tenantId,
        Long episodeId,
        UpdateVideoDecompositionDraftRequest request
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        VideoDecompositionEpisodeEntity episode = requireEpisode(tenantId, episodeId);
        requireProjectAccessIfBound(context, episode.getProjectId(), "AI_SERVICE:USE");
        rejectImmutableResultMutation(tenantId, episodeId);
        requireDraftVersion(episode, request.expectedDraftVersion());

        episode.setDraftContent(request.draftContent().trim());
        episode.setDraftStatus("PENDING_REVIEW");
        episode.setDraftVersion(safeVersion(episode.getDraftVersion()) + 1);
        episode.setStatus("PENDING_REVIEW");
        episode.setErrorCode(null);
        episode.setErrorMessage(null);
        episode.setRetryable(false);
        episode.setUpdatedAt(LocalDateTime.now());
        episodeMapper.updateById(episode);
        recalculateBatch(tenantId, episode.getBatchId());
        return VideoDecompositionEpisodeResponse.from(episode);
    }

    @Transactional
    public VideoDecompositionEpisodeResponse confirmDraft(
        Long tenantId,
        Long episodeId,
        ConfirmVideoDecompositionDraftRequest request
    ) {
        TenantContext context = tenantContextResolver.requireActiveMember(tenantId);
        VideoDecompositionEpisodeEntity episode = requireEpisode(tenantId, episodeId);
        rejectImmutableResultMutation(tenantId, episodeId);
        requireProjectAccess(context, request.projectId(), "AI_SERVICE:USE");
        if (episode.getProjectId() != null && !episode.getProjectId().equals(request.projectId())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该拆剧单集已绑定其他项目。");
        }
        requireDraftVersion(episode, request.expectedDraftVersion());

        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, request.projectId());
        Long currentVersionId = script == null ? null : script.getCurrentVersionId();
        if (request.expectedCurrentScriptVersionId() != null
            && !request.expectedCurrentScriptVersionId().equals(currentVersionId)) {
            throw new BusinessException(ErrorCode.SCRIPT_VERSION_CONFLICT, "当前剧本版本已变化，请刷新后再确认导入。");
        }

        LocalDateTime now = LocalDateTime.now();
        if (episode.getProjectId() == null) {
            episode.setProjectId(request.projectId());
            VideoDecompositionBatchEntity batch = requireBatch(tenantId, episode.getBatchId());
            if (batch.getProjectId() == null) {
                batch.setProjectId(request.projectId());
                batch.setUpdatedAt(now);
                batchMapper.updateById(batch);
            }
        }
        if (script == null) {
            script = createVideoImportScript(context, episode, request.draftContent().trim(), now);
        }
        ScriptVersionEntity version = createVideoImportVersion(context, episode, script.getId(), request.draftContent().trim(), now);
        if (currentVersionId == null) {
            script.setContent(request.draftContent().trim());
            script.setSourceType("VIDEO_IMPORT");
            script.setCurrentVersionId(version.getId());
            script.setUpdatedAt(now);
            scriptMapper.updateById(script);
        }

        episode.setDraftContent(request.draftContent().trim());
        episode.setDraftStatus("CONFIRMED");
        episode.setStatus("CONFIRMED");
        episode.setConfirmedScriptVersionId(version.getId());
        episode.setRetryable(false);
        episode.setUpdatedAt(now);
        episodeMapper.updateById(episode);
        recalculateBatch(tenantId, episode.getBatchId());
        return VideoDecompositionEpisodeResponse.from(episode);
    }

    private void validateVideos(TenantContext context, List<VideoUploadMetadataRequest> videos, Long project) {
        for (VideoUploadMetadataRequest video : videos) {
            String storagePath = video.storagePath().trim();
            VerifiedMediaUpload verified;
            try {
                verified = project == null ? uploadSessionService.requireCompleted(
                    context.userId(), context.tenantId(), video.uploadSessionToken())
                    : uploadSessionService.requireCompleted(context.userId(), context.tenantId(), project, video.uploadSessionToken());
            } catch (IllegalArgumentException exception) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, exception.getMessage());
            }
            if (!storagePath.equals(verified.objectKey()) || !video.fileSize().equals(verified.size())
                || (video.mimeType() != null && !video.mimeType().equalsIgnoreCase(verified.contentType()))) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "视频上传校验信息不一致。");
            }
            validateVideoFile(video.fileName(), video.mimeType(), video.fileSize(), video.durationSeconds());
        }
    }

    private void validateVideoFile(String fileName, String mimeType, Long fileSize, BigDecimal durationSeconds) {
        if (fileSize == null || fileSize < 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "视频文件不能为空。");
        }
        if (durationSeconds != null && durationSeconds.compareTo(MAX_DURATION_SECONDS) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "视频时长不能超过 30 分钟。");
        }
        String safeMimeType = mimeType == null ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
        String safeFileName = fileName == null ? "" : fileName.trim().toLowerCase(Locale.ROOT);
        boolean supportedMime = safeMimeType.isBlank() || SUPPORTED_MIME_TYPES.contains(safeMimeType);
        boolean supportedExtension = SUPPORTED_EXTENSIONS.stream().anyMatch(safeFileName::endsWith);
        if (!supportedMime || !supportedExtension) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "仅支持 mp4、mov、avi 视频。");
        }
    }

    private String extension(String fileName) {
        String safe = fileName == null ? "" : fileName.trim().toLowerCase(Locale.ROOT);
        return SUPPORTED_EXTENSIONS.stream()
            .filter(safe::endsWith)
            .findFirst()
            .orElse(".mp4");
    }

    private void createAttempt(Long episodeId, int attemptNo, String phase, String status, LocalDateTime now) {
        VideoDecompositionEpisodeEntity episode = episodeMapper.selectById(episodeId);
        VideoDecompositionAttemptEntity attempt = new VideoDecompositionAttemptEntity();
        attempt.setEpisodeId(episodeId);
        attempt.setExecutionId(episode == null ? null : episode.getExecutionId());
        attempt.setAttemptNo(attemptNo);
        attempt.setPhase(phase);
        attempt.setStatus(status);
        attempt.setStartedAt(now);
        attemptMapper.insert(attempt);
    }

    private void recalculateBatch(Long tenantId, Long batchId) {
        List<VideoDecompositionEpisodeEntity> episodes = episodeMapper.selectByBatch(tenantId, batchId);
        VideoDecompositionBatchProgress progress = VideoDecompositionBatchProgress.fromEpisodes(
            episodes, this::persistedExecutionProgress);
        VideoDecompositionBatchEntity batch = batchMapper.selectById(batchId);
        if (batch == null || !tenantId.equals(batch.getTenantId()) || batch.getDeletedAt()!=null)
            throw new BusinessException(ErrorCode.NOT_FOUND, "批次不存在。");
        batch.setFailedEpisodes(progress.failed());
        batch.setCompletedEpisodes(progress.succeeded());
        batch.setStatus(progress.status());
        batch.setUpdatedAt(LocalDateTime.now());
        batchMapper.updateById(batch);
    }

    private int nextAttemptNo(Long episodeId, String phase) {
        Long count = attemptMapper.selectCount(new LambdaQueryWrapper<VideoDecompositionAttemptEntity>()
            .eq(VideoDecompositionAttemptEntity::getEpisodeId, episodeId)
            .eq(VideoDecompositionAttemptEntity::getPhase, phase));
        return count.intValue() + 1;
    }

    private ScriptEntity createVideoImportScript(
        TenantContext context,
        VideoDecompositionEpisodeEntity episode,
        String draftContent,
        LocalDateTime now
    ) {
        ScriptEntity script = new ScriptEntity();
        script.setTenantId(context.tenantId());
        script.setProjectId(episode.getProjectId());
        script.setTitle("视频拆剧剧本");
        script.setSourceType("VIDEO_IMPORT");
        script.setContent(draftContent);
        script.setStatus("DRAFT");
        script.setCreatedBy(context.userId());
        script.setCreatedAt(now);
        script.setUpdatedAt(now);
        scriptMapper.insert(script);
        return script;
    }

    private ScriptVersionEntity createVideoImportVersion(
        TenantContext context,
        VideoDecompositionEpisodeEntity episode,
        Long scriptId,
        String draftContent,
        LocalDateTime now
    ) {
        ScriptVersionEntity version = new ScriptVersionEntity();
        version.setTenantId(context.tenantId());
        version.setProjectId(episode.getProjectId());
        version.setScriptId(scriptId);
        version.setVersionNo(scriptVersionMapper.countByScript(context.tenantId(), scriptId).intValue() + 1);
        version.setSourceType("VIDEO_IMPORT");
        version.setInputSummary("视频拆剧批次%d 第%d集 单集%d".formatted(
            episode.getBatchId(),
            episode.getEpisodeNo(),
            episode.getId()
        ));
        version.setContent(draftContent);
        version.setStatus("DRAFT");
        version.setCreatedBy(context.userId());
        version.setCreatedAt(now);
        scriptVersionMapper.insert(version);
        queryCache.invalidateProjectAfterCommit(version.getTenantId(),version.getProjectId(),
            com.antshorttv.querycache.QueryResultCache.Region.SCRIPT);
        return version;
    }

    private Long currentScriptVersionId(Long tenantId, Long projectId) {
        ScriptEntity script = scriptMapper.selectCurrentByProject(tenantId, projectId);
        return script == null ? null : script.getCurrentVersionId();
    }

    private void requireDraftVersion(VideoDecompositionEpisodeEntity episode, Integer expectedDraftVersion) {
        if (expectedDraftVersion == null) {
            return;
        }
        if (!expectedDraftVersion.equals(safeVersion(episode.getDraftVersion()))) {
            throw new BusinessException(ErrorCode.SCRIPT_VERSION_CONFLICT, "拆剧草稿已变化，请刷新后再操作。");
        }
    }

    private int safeVersion(Integer version) {
        return version == null ? 0 : version;
    }

    private VideoDecompositionBatchEntity requireBatch(Long tenantId, Long batchId) {
        VideoDecompositionBatchEntity batch = batchMapper.selectOne(new LambdaQueryWrapper<VideoDecompositionBatchEntity>()
            .eq(VideoDecompositionBatchEntity::getTenantId, tenantId)
            .eq(VideoDecompositionBatchEntity::getId, batchId)
            .isNull(VideoDecompositionBatchEntity::getDeletedAt));
        if (batch == null || Boolean.TRUE.equals(batch.getRecreation())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "拆剧批次不存在。");
        }
        return batch;
    }

    private VideoDecompositionEpisodeEntity requireEpisode(Long tenantId, Long episodeId) {
        VideoDecompositionEpisodeEntity episode = episodeMapper.selectOne(new LambdaQueryWrapper<VideoDecompositionEpisodeEntity>()
            .eq(VideoDecompositionEpisodeEntity::getTenantId, tenantId)
            .eq(VideoDecompositionEpisodeEntity::getId, episodeId));
        if (episode == null || Boolean.TRUE.equals(episode.getRecreation())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "拆剧单集不存在。");
        }
        return episode;
    }

    private void requireProjectAccess(TenantContext context, Long projectId, String permissionCode) {
        projectPermissionGuard.require(context.tenantId(), projectId, permissionCode);
    }

    private void requireProjectAccessIfBound(TenantContext context, Long projectId, String permissionCode) {
        if (projectId != null) {
            requireProjectAccess(context, projectId, permissionCode);
        }
    }

    private boolean canViewProject(TenantContext context, Long projectId) {
        if (projectId == null) {
            return true;
        }
        try {
            requireProjectAccess(context, projectId, "PROJECT:VIEW");
            return true;
        } catch (BusinessException exception) {
            return false;
        }
    }

    private String normalizePhase(String phase) {
        String value = phase == null || phase.isBlank() ? "VIDEO_ANALYSIS" : phase.trim().toUpperCase(Locale.ROOT);
        if (!"VIDEO_ANALYSIS".equals(value)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "重试阶段不正确。");
        }
        return value;
    }

    private String executionSnapshot(VideoDecompositionEpisodeEntity episode) {
        try {
            return objectMapper.writeValueAsString(Map.of(
                "episodeId", episode.getId(),
                "screenplayPrompt", promptTemplateRenderer.render(
                    AiBusinessScene.VIDEO_UNDERSTANDING.promptTemplateId(),
                    Map.of("episodeNo", episode.getEpisodeNo())
                )
            ));
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to snapshot video decomposition prompt.", exception);
        }
    }

    private VideoDecompositionBatchResponse batchResponse(
        VideoDecompositionBatchEntity batch,
        List<VideoDecompositionEpisodeEntity> episodes
    ) {
        Map<Long, Integer> progress = executionProgress(batch.getTenantId(), episodes);
        return VideoDecompositionBatchResponse.from(
            batch, episodes,
            episode -> VideoDecompositionEpisodeResponse.from(episode, progress.get(episode.getExecutionId())),
            episode -> progress.get(episode.getExecutionId()));
    }

    private Map<Long, Integer> executionProgress(Long tenantId, List<VideoDecompositionEpisodeEntity> episodes) {
        List<Long> ids = episodes.stream().map(VideoDecompositionEpisodeEntity::getExecutionId)
            .filter(java.util.Objects::nonNull).distinct().toList();
        Map<Long, Integer> progress = new java.util.HashMap<>();
        if (!ids.isEmpty()) {
            executionTaskMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AiExecutionTaskEntity>()
                .select("id", "progress")
                .eq("tenant_id", tenantId)
                .in("id", ids))
                .forEach(task -> progress.put(task.id, task.progress));
        }
        return progress;
    }

    private VideoDecompositionEpisodeResponse episodeResponse(VideoDecompositionEpisodeEntity episode) {
        return VideoDecompositionEpisodeResponse.from(episode, persistedExecutionProgress(episode));
    }

    private Integer persistedExecutionProgress(VideoDecompositionEpisodeEntity episode) {
        AiExecutionTaskEntity execution = episode.getExecutionId() == null
            ? null : executionTaskMapper.selectById(episode.getExecutionId());
        return execution == null ? null : execution.progress;
    }

    private void rejectImmutableResultMutation(Long tenantId, Long episodeId) {
        if (resultRepository.findByEpisode(tenantId, episodeId).isPresent()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "生成的剧本为只读结果，不支持编辑或确认导入。");
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}

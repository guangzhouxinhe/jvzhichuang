package com.antshorttv.script;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

record ScriptResponse(
    Long id,
    Long projectId,
    String title,
    String sourceType,
    String content,
    String status,
    Long currentVersionId,
    LocalDateTime updatedAt
) {
    static ScriptResponse from(ScriptEntity entity) {
        if (entity == null) {
            return null;
        }
        return new ScriptResponse(
            entity.getId(),
            entity.getProjectId(),
            entity.getTitle(),
            entity.getSourceType(),
            entity.getContent(),
            entity.getStatus(),
            entity.getCurrentVersionId(),
            entity.getUpdatedAt()
        );
    }
}

record ScriptVersionResponse(
    Long id,
    Long scriptId,
    Integer versionNo,
    String sourceType,
    String inputSummary,
    String content,
    String status,
    LocalDateTime createdAt
) {
    static ScriptVersionResponse from(ScriptVersionEntity entity) {
        return new ScriptVersionResponse(
            entity.getId(),
            entity.getScriptId(),
            entity.getVersionNo(),
            entity.getSourceType(),
            entity.getInputSummary(),
            entity.getContent(),
            entity.getStatus(),
            entity.getCreatedAt()
        );
    }
}

record CharacterAssetResponse(
    Long id,
    String name,
    String roleType,
    String gender,
    String ageRange,
    String identity,
    List<String> personality,
    String appearance,
    String prompt,
    String status,
    Long mergeTargetId,
    AssetVisualWorkspace visual
) {
}

record SceneAssetResponse(
    Long id,
    String name,
    String sceneType,
    String atmosphere,
    String description,
    String visualStyle,
    String prompt,
    String status,
    Long mergeTargetId,
    AssetVisualWorkspace visual
) {
}

record PropAssetResponse(
    Long id,
    String name,
    String propType,
    String appearance,
    String plotFunction,
    String prompt,
    String status,
    Long mergeTargetId,
    AssetVisualWorkspace visual
) {
}

record AssetVisualWorkspace(
    int variantCount,
    AssetVisualVariantService.VariantResponse primaryVariant,
    AssetVisualVariantService.VariantResponse selectedVariant,
    List<AssetVisualVariantService.VariantResponse> variants,
    int current,
    int pageSize,
    long total,
    Map<String, Long> generationSummary,
    List<AssetVisualBindingService.BindingResponse> episodeBindings,
    String resolvedImageUrl,
    String resolvedImageSource,
    String resolvedImageThumbnailUrl
) {
}

record StoryboardResponse(
    Long id,
    Long projectId,
    Integer shotNo,
    Integer storyboardNo,
    Long episodeId,
    Integer episodeNo,
    String shotType,
    String visualDescription,
    String characters,
    String scene,
    String props,
    String dialogue,
    Integer durationSeconds,
    com.fasterxml.jackson.databind.JsonNode shotPlan,
    com.fasterxml.jackson.databind.JsonNode promptDocument,
    String materialBindingStatus,
    String sourceFingerprint,
    Long generatedByRunId,
    String imagePrompt,
    String videoPrompt,
    String firstFrameUrl,
    Long currentVideoResultId,
    String currentVideoUrl,
    Long currentShotResultId,
    String currentShotVideoUrl,
    List<StoryboardAssetReferenceResponse> assetReferences,
    com.fasterxml.jackson.databind.JsonNode videoGenerationSettings,
    String editVersion
) {
    static StoryboardResponse from(StoryboardEntity entity) {
        return new StoryboardResponse(
            entity.id,
            entity.projectId,
            entity.shotNo,
            entity.storyboardNo == null ? entity.shotNo : entity.storyboardNo,
            entity.episodeId,
            entity.episodeNo,
            null,
            entity.visualDescription,
            entity.characters,
            entity.scene,
            null,
            null,
            entity.durationSeconds,
            parseJson(entity.shotPlanJson),
            parseJson(entity.promptDocumentJson),
            entity.materialBindingStatus,
            entity.sourceFingerprint,
            entity.generatedByRunId,
            entity.imagePrompt,
            entity.videoPrompt,
            entity.firstFrameUrl,
            entity.currentVideoResultId,
            entity.currentVideoUrl,
            entity.currentShotResultId,
            entity.currentShotVideoUrl,
            List.of(), parseJson(entity.videoGenerationSettingsJson), null
        );
    }

    @com.fasterxml.jackson.annotation.JsonProperty("firstFrameThumbnailUrl")
    public String firstFrameThumbnailUrl() {
        return com.antshorttv.material.MediaCoverDeliveryService.storyboardFirstFrameUrl(projectId, id, firstFrameUrl);
    }

    StoryboardResponse withAssetReferences(List<StoryboardAssetReferenceResponse> references) {
        return new StoryboardResponse(
            id, projectId, shotNo, storyboardNo, episodeId, episodeNo, shotType, visualDescription,
            characters, scene, props, dialogue, durationSeconds, shotPlan, promptDocument,
            materialBindingStatus, sourceFingerprint, generatedByRunId, imagePrompt, videoPrompt,
            firstFrameUrl, currentVideoResultId, currentVideoUrl, currentShotResultId, currentShotVideoUrl,
            references == null ? List.of() : references, videoGenerationSettings, editVersion);
    }

    StoryboardResponse forBrowser() {
        return new StoryboardResponse(
            id, projectId, shotNo, storyboardNo, episodeId, episodeNo, shotType, visualDescription,
            characters, scene, props, dialogue, durationSeconds, shotPlan, promptDocument,
            materialBindingStatus, sourceFingerprint, generatedByRunId, imagePrompt, videoPrompt,
            firstFrameUrl, currentVideoResultId,
            playbackUrl("ai-video-results", currentVideoResultId, currentVideoUrl), currentShotResultId,
            playbackUrl("shot-compose-results", currentShotResultId, currentShotVideoUrl), assetReferences, videoGenerationSettings, editVersion);
    }

    private String playbackUrl(String resourceType, Long resultId, String storedUrl) {
        if (resultId == null || storedUrl == null || storedUrl.isBlank()) return storedUrl;
        return "/api/projects/%d/%s/%d/playback".formatted(projectId, resourceType, resultId);
    }

    private static com.fasterxml.jackson.databind.JsonNode parseJson(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            return null;
        }
    }
}

record ScriptVersionSummaryResponse(
    Long id,
    Long scriptId,
    Integer versionNo,
    String sourceType,
    String inputSummary,
    String status,
    LocalDateTime createdAt
) {
    static ScriptVersionSummaryResponse from(ScriptVersionEntity entity) {
        return new ScriptVersionSummaryResponse(
            entity.getId(), entity.getScriptId(), entity.getVersionNo(), entity.getSourceType(),
            entity.getInputSummary(), entity.getStatus(), entity.getCreatedAt());
    }
}

record ScriptPageWorkspaceResponse(
    Long projectId,
    ScriptPageScriptResponse script,
    List<ScriptVersionSummaryResponse> versions,
    List<ScriptEpisodeSummaryResponse> episodes,
    List<EpisodeSplitWarnings.Warning> episodeWarnings,
    ScriptAnalysisTaskResponse analysis,
    ScriptGlobalUnderstandingResponse globalUnderstanding
) {}

record ScriptPageScriptResponse(
    Long id, Long projectId, String title, String sourceType, String status,
    Long currentVersionId, LocalDateTime updatedAt
) {
    static ScriptPageScriptResponse from(ScriptEntity entity) {
        return entity == null ? null : new ScriptPageScriptResponse(entity.getId(), entity.getProjectId(),
            entity.getTitle(), entity.getSourceType(), entity.getStatus(), entity.getCurrentVersionId(), entity.getUpdatedAt());
    }
}

record ScriptEpisodeSummaryResponse(
    Long episodeId, Integer episodeNo, String title, String summary, String contentFingerprint,
    Long generatedByRunId, ScriptEpisodeSummaryDocument formalSummary
) {
    static ScriptEpisodeSummaryResponse from(ScriptEpisodeResponse episode) {
        return new ScriptEpisodeSummaryResponse(episode.episodeId(), episode.episodeNo(), episode.title(),
            episode.summary(), episode.contentFingerprint(), episode.generatedByRunId(), episode.formalSummary());
    }

    static ScriptEpisodeSummaryResponse from(ScriptEpisodeNavigation episode) {
        return new ScriptEpisodeSummaryResponse(episode.episodeId(), episode.episodeNo(), episode.title(),
            episode.summary(), episode.contentFingerprint(), episode.generatedByRunId(), episode.formalSummary());
    }
}

record AssetImagePreview(String generationStatus, String pendingImageThumbnailUrl) {}

record AssetPrimaryImage(long id, String name, String thumbnail) {}
record AssetVisualSummary(int variantCount, int episodeCount, List<Integer> episodeNos, AssetPrimaryImage primaryImage) {}

record CharacterAssetSummaryResponse(
    Long id, String name, String roleType, String gender, String ageRange, String identity,
    List<String> personality, String appearance, String prompt, String status, Long mergeTargetId,
    String mainImageUrl, String mainImageThumbnailUrl, AssetImagePreview imagePreview, AssetVisualSummary visualSummary,
    List<String> aliases
) {}

record SceneAssetSummaryResponse(
    Long id, String name, String sceneType, String atmosphere, String description, String visualStyle,
    String prompt, String status, Long mergeTargetId, String mainImageUrl, String mainImageThumbnailUrl, AssetImagePreview imagePreview, AssetVisualSummary visualSummary
) {}

record PropAssetSummaryResponse(
    Long id, String name, String propType, String appearance, String plotFunction, String prompt,
    String status, Long mergeTargetId, String mainImageUrl, String mainImageThumbnailUrl, AssetImagePreview imagePreview, AssetVisualSummary visualSummary
) {}

record AssetSettingsSummaryResponse(
    Long projectId,
    List<Integer> episodeNos,
    List<CharacterAssetSummaryResponse> characters,
    List<SceneAssetSummaryResponse> scenes,
    List<PropAssetSummaryResponse> props
) {}

record StoryboardWorkspacePageResponse(
    Long projectId,
    List<ScriptEpisodeSummaryResponse> episodes,
    Integer episodeNo,
    Integer current,
    Integer pageSize,
    Long total,
    List<StoryboardResponse> storyboards,
    List<StoryboardNavigationResponse> storyboardNavigation
) {}

record StoryboardNavigationResponse(Long id, Integer shotNo, Integer storyboardNo, boolean hasVideo) {}


record ScriptGlobalUnderstandingResponse(
    Long id,
    Integer schemaVersion,
    com.fasterxml.jackson.databind.JsonNode content,
    String analyzedContentHash,
    Long lastAgentRunId,
    java.time.LocalDateTime updatedAt
) {
    static ScriptGlobalUnderstandingResponse from(ScriptGlobalUnderstandingDocument document) {
        if (document == null) {
            return null;
        }
        return new ScriptGlobalUnderstandingResponse(
            document.id(), document.schemaVersion(), document.content(),
            document.analyzedContentHash(), document.lastAgentRunId(), document.updatedAt());
    }
}

record ScriptAnalysisTaskResponse(
    Long id,
    Long scriptVersionId,
    String status,
    String currentStage,
    Integer overallProgress,
    String currentAction,
    String errorCode,
    String errorMessage,
    List<ScriptAnalysisStageResponse> stages,
    List<EpisodePipelineStatusResponse> episodes
) {
    static ScriptAnalysisTaskResponse from(
        ScriptAnalysisTaskEntity task,
        List<ScriptAnalysisStageEntity> stages,
        Map<Long, ScriptAnalysisResultEntity> resultsByStageId
    ) {
        return from(task, stages, resultsByStageId, Map.of(), Map.of());
    }

    static ScriptAnalysisTaskResponse from(
        ScriptAnalysisTaskEntity task,
        List<ScriptAnalysisStageEntity> stages,
        Map<Long, ScriptAnalysisResultEntity> resultsByStageId,
        Map<Long, Long> agentRunsByStageId
    ) {
        return from(task, stages, resultsByStageId, agentRunsByStageId, Map.of());
    }

    static ScriptAnalysisTaskResponse from(
        ScriptAnalysisTaskEntity task,
        List<ScriptAnalysisStageEntity> stages,
        Map<Long, ScriptAnalysisResultEntity> resultsByStageId,
        Map<Long, Long> agentRunsByStageId,
        Map<Long, EpisodeFanoutProgressResponse> fanoutByStageId
    ) {
        return from(task, stages, resultsByStageId, agentRunsByStageId, fanoutByStageId, Map.of());
    }

    static ScriptAnalysisTaskResponse from(
        ScriptAnalysisTaskEntity task,
        List<ScriptAnalysisStageEntity> stages,
        Map<Long, ScriptAnalysisResultEntity> resultsByStageId,
        Map<Long, Long> agentRunsByStageId,
        Map<Long, EpisodeFanoutProgressResponse> fanoutByStageId,
        Map<Long, EpisodeSplitProgressResponse> splitProgressByStageId
    ) {
        return from(task, stages, resultsByStageId, agentRunsByStageId, fanoutByStageId,
            splitProgressByStageId, List.of());
    }

    static ScriptAnalysisTaskResponse from(
        ScriptAnalysisTaskEntity task,
        List<ScriptAnalysisStageEntity> stages,
        Map<Long, ScriptAnalysisResultEntity> resultsByStageId,
        Map<Long, Long> agentRunsByStageId,
        Map<Long, EpisodeFanoutProgressResponse> fanoutByStageId,
        Map<Long, EpisodeSplitProgressResponse> splitProgressByStageId,
        List<EpisodePipelineStatusResponse> episodes
    ) {
        if (task == null) {
            return null;
        }
        return new ScriptAnalysisTaskResponse(
            task.getId(),
            task.getScriptVersionId(),
            task.getStatus(),
            task.getCurrentStage(),
            task.getOverallProgress(),
            task.getCurrentAction(),
            task.getErrorCode(),
            task.getErrorMessage(),
            stages.stream().map(stage -> ScriptAnalysisStageResponse.from(
                stage, resultsByStageId.get(stage.getId()), agentRunsByStageId.get(stage.getId()),
                fanoutByStageId.get(stage.getId()), splitProgressByStageId.get(stage.getId()))).toList(),
            episodes
        );
    }
}

record ScriptAnalysisStageResponse(
    Long id,
    String stageCode,
    Integer stageOrder,
    String status,
    Integer progressPercent,
    Integer completedUnits,
    Integer totalUnits,
    String currentAction,
    String errorCode,
    String errorMessage,
    Boolean retryable,
    Long agentRunId,
    String resultJson,
    String providerRequestId,
    Long aiCallLogId,
    Long durationMs,
    String resultErrorCode,
    String resultErrorMessage,
    Boolean resultRetryable,
    EpisodeFanoutProgressResponse fanout,
    EpisodeSplitProgressResponse splitProgress
) {
    static ScriptAnalysisStageResponse from(ScriptAnalysisStageEntity stage, ScriptAnalysisResultEntity result) {
        return from(stage, result, null, null, null);
    }

    static ScriptAnalysisStageResponse from(
        ScriptAnalysisStageEntity stage,
        ScriptAnalysisResultEntity result,
        Long agentRunId
    ) {
        return from(stage, result, agentRunId, null, null);
    }

    static ScriptAnalysisStageResponse from(
        ScriptAnalysisStageEntity stage,
        ScriptAnalysisResultEntity result,
        Long agentRunId,
        EpisodeFanoutProgressResponse fanout
    ) {
        return from(stage, result, agentRunId, fanout, null);
    }

    static ScriptAnalysisStageResponse from(
        ScriptAnalysisStageEntity stage,
        ScriptAnalysisResultEntity result,
        Long agentRunId,
        EpisodeFanoutProgressResponse fanout,
        EpisodeSplitProgressResponse splitProgress
    ) {
        return new ScriptAnalysisStageResponse(
            stage.getId(),
            stage.getStageCode(),
            stage.getStageOrder(),
            stage.getStatus(),
            stage.getProgressPercent(),
            stage.getCompletedUnits(),
            stage.getTotalUnits(),
            stage.getCurrentAction(),
            stage.getErrorCode(),
            stage.getErrorMessage(),
            stage.getRetryable(),
            agentRunId,
            result == null ? null : result.getNormalizedJson(),
            result == null ? null : result.getProviderRequestId(),
            result == null ? null : result.getAiCallLogId(),
            result == null ? null : result.getDurationMs(),
            result == null ? null : result.getErrorCode(),
            result == null ? null : result.getErrorMessage(),
            result == null ? null : result.getRetryable(),
            fanout,
            splitProgress
        );
    }
}

record EpisodeFanoutProgressResponse(
    Long snapshotId,
    String status,
    Integer total,
    Integer completed,
    Integer failed,
    Long currentEpisodeId,
    String currentEpisodeKey,
    Boolean retryable,
    Boolean stale,
    List<EpisodeFanoutUnitResponse> units,
    CacheUsageResponse cache,
    TimingUsageResponse timing
) {}

record CacheUsageResponse(
    Integer knownCalls,
    Integer unknownCalls,
    Long promptTokens,
    Long cachedInputTokens,
    Double hitRate
) {}

record TimingUsageResponse(
    Long queueMs,
    Long preparationMs,
    Long modelMs,
    Long validationSaveMs,
    Long totalMs,
    Long firstByteMs
) {}

record EpisodeSplitProgressResponse(
    String mode,
    String fallbackReason,
    Integer totalChunks,
    Integer completedChunks,
    Integer failedChunks,
    Boolean stale
) {}

record EpisodeFanoutUnitResponse(
    Long episodeId,
    String episodeKey,
    String status,
    Long childRunId,
    String errorCode,
    String errorMessage
) {}

record EpisodePipelineStatusResponse(
    Long episodeId,
    String episodeKey,
    Integer episodeNo,
    String summaryStatus,
    Long summaryRunId,
    String summaryError,
    String recognitionStatus,
    Long recognitionRunId,
    String recognitionError,
    String storyboardStatus,
    Long storyboardExecutionId,
    Long storyboardId,
    String storyboardError,
    Boolean autoTriggered,
    Boolean protectedExisting
) {}

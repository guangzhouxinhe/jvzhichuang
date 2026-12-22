package com.antshorttv.script;

import com.antshorttv.ai.AiBusinessScene;
import com.antshorttv.ai.ProjectAiConfigService;
import com.antshorttv.accounting.AiUsageMetric;
import com.antshorttv.execution.AiExecutionCreateCommand;
import com.antshorttv.execution.AiExecutionResponse;
import com.antshorttv.execution.AiExecutionResponseMapper;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.execution.AiExecutionTaskEntity;
import com.antshorttv.security.TenantContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ScriptAiOperationService {
    @org.springframework.beans.factory.annotation.Autowired private ManualStoryboardService manual;
    @org.springframework.beans.factory.annotation.Autowired private PropProductionService propProduction;
    @org.springframework.beans.factory.annotation.Autowired private AssetNormalizationGuard normalizationGuard;
    @org.springframework.beans.factory.annotation.Autowired
    private AssetExtractionCoordination assetCoordination;
    @org.springframework.beans.factory.annotation.Autowired private com.antshorttv.style.AssetArtStyleService artStyles;
    private final ScriptAiOperationMapper operationMapper;
    private final AiExecutionService executionService;
    private final AiExecutionResponseMapper responseMapper;
    private final ProjectAiConfigService projectAiConfigService;
    private final ObjectMapper objectMapper;
    private final StoryboardGenerationAdmissionRepository storyboardAdmission;

    ScriptAiOperationService(
        ScriptAiOperationMapper operationMapper,
        AiExecutionService executionService,
        AiExecutionResponseMapper responseMapper,
        ProjectAiConfigService projectAiConfigService,
        ObjectMapper objectMapper,
        StoryboardGenerationAdmissionRepository storyboardAdmission
    ) {
        this.operationMapper = operationMapper;
        this.executionService = executionService;
        this.responseMapper = responseMapper;
        this.projectAiConfigService = projectAiConfigService;
        this.objectMapper = objectMapper;
        this.storyboardAdmission = storyboardAdmission;
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    AiExecutionResponse submit(
        TenantContext context,
        Long projectId,
        AiBusinessScene scene,
        String operationType,
        Long scriptId,
        Long scriptVersionId,
        Object resumableInput,
        String idempotencyKey,
        String traceId
    ) {
        return submitPrepared(context,projectId,scene,operationType,scriptId,scriptVersionId,resumableInput,idempotencyKey,traceId,null);
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    AiExecutionResponse submitPrepared(TenantContext context, Long projectId, AiBusinessScene scene, String operationType,
        Long scriptId, Long scriptVersionId, Object resumableInput, String idempotencyKey, String traceId,
        ManualStoryboardService.Frozen frozen) {
        if (normalizationGuard!=null && (scene==AiBusinessScene.STORYBOARD_BREAKDOWN || scene==AiBusinessScene.PROMPT_GENERATE))
            normalizationGuard.requireReady(context.tenantId(),projectId);
        if(propProduction!=null) propProduction.lockProject(context.tenantId(),projectId);
        if (resumableInput instanceof ScopedAssetReextractionRequest request) {
            resumableInput = new ScopedAssetReextractionRequest(
                request.targetType().trim().toUpperCase(java.util.Locale.ROOT),
                request.promptPolicy().trim().toUpperCase(java.util.Locale.ROOT));
        }
        ScriptAiOperationEntity existing = operationMapper.selectByIdempotency(
            context.tenantId(), operationType, idempotencyKey
        );
        if (existing != null && existing.executionId != null) {
            if (java.util.Set.of("STORYBOARD_BREAKDOWN","SCOPED_ASSET_REEXTRACTION","ASSET_NORMALIZATION","PROP_SIMPLIFICATION",CharacterPromptSimilarityService.OPERATION,StoryboardPromptOptimizeService.OPERATION).contains(operationType)
                && (!java.util.Objects.equals(existing.createdBy,context.userId())
                    || !java.util.Objects.equals(existing.projectId,projectId)
                    || !java.util.Objects.equals(existing.scriptId,scriptId)
                    || !java.util.Objects.equals(existing.redactedInputJson,writeJson(resumableInput)))) {
                throw new com.antshorttv.common.BusinessException(com.antshorttv.common.ErrorCode.VALIDATION_ERROR,
                    "该幂等标识已用于其他资产提取请求，请使用新的请求标识。");
            }
            return responseMapper.toResponse(executionService.requireTask(existing.executionId));
        }

        if (resumableInput instanceof StoryboardBreakdownRequest request && frozen == null) {
            var episode = manual.scope(context.tenantId(),projectId,scriptId,scriptVersionId).episode(request.episodeId());
            if (episode.busy()!=null) throw new com.antshorttv.common.BusinessException(
                com.antshorttv.common.ErrorCode.VALIDATION_ERROR,episode.busy());
            if ((episode.existing() || episode.video()) && !Boolean.TRUE.equals(request.overwritePrompts()))
                throw new com.antshorttv.common.BusinessException(com.antshorttv.common.ErrorCode.VALIDATION_ERROR,
                    "本集已有分镜或视频，请单独确认覆盖。");
            frozen=manual.freeze(context,projectId,scriptVersionId,request.options());
        }
        String frozenArtStyle = artStyles != null && ("SCOPED_ASSET_REEXTRACTION".equals(operationType)
            || "PROMPT_GENERATE".equals(operationType)) ? artStyles.snapshot(context.tenantId(), projectId) : null;
        Long frozenModel = frozen!=null ? frozen.options().textModelId() : resumableInput instanceof StoryboardPromptOptimizeInput optimization
            ? optimization.modelId() : projectAiConfigService.resolveModelId(context.tenantId(), projectId, "TEXT");
        String assetFingerprint = null;
        if (java.util.Set.of("SCOPED_ASSET_REEXTRACTION","ASSET_NORMALIZATION","SCRIPT_EPISODE_ASSETS").contains(operationType))
            manual.requireIdle(context.tenantId(),projectId,true);
        if (java.util.Set.of("SCOPED_ASSET_REEXTRACTION","ASSET_NORMALIZATION").contains(operationType)) {
            if (frozenModel == null) throw new IllegalStateException("资产重提取缺少冻结文本模型。");
            String fingerprintInput = writeJson(resumableInput);
            if ("SCOPED_ASSET_REEXTRACTION".equals(operationType) && frozenArtStyle != null
                && !artStyles.rules(frozenArtStyle, "ALL").isBlank())
                fingerprintInput += "\nartStyleSnapshot:" + frozenArtStyle;
            assetFingerprint = assetCoordination.fingerprint(context.tenantId(),projectId,scriptId,
                context.userId(),scriptVersionId,frozenModel,fingerprintInput);
            Long admitted = assetCoordination.admit(context.tenantId(),projectId,scriptId,assetFingerprint);
            if(admitted!=null) return responseMapper.toResponse(executionService.requireTaskForUpdate(admitted));
        }

        StoryboardGenerationAdmissionRepository.Admission admission = null;
        String admissionOrigin = "MANUAL";
        if (AiBusinessScene.STORYBOARD_BREAKDOWN == scene
            && resumableInput instanceof StoryboardBreakdownRequest storyboardRequest) {
            admission = storyboardAdmission.admit(
                context.tenantId(), projectId, storyboardRequest.episodeId(), admissionOrigin);
            if (admission.executionId() != null) {
                AiExecutionTaskEntity admitted = executionService.requireTask(admission.executionId());
                if ("PENDING".equals(admitted.status) || "RUNNING".equals(admitted.status)) {
                    throw new com.antshorttv.common.BusinessException(com.antshorttv.common.ErrorCode.VALIDATION_ERROR,"本集已有分镜任务。");
                }
                storyboardAdmission.reopen(context.tenantId(), projectId,
                    storyboardRequest.episodeId(), admission.sourceFingerprint(), admitted.id,
                    admissionOrigin);
            }
        }

        LocalDateTime now = LocalDateTime.now();
        ScriptAiOperationEntity operation = new ScriptAiOperationEntity();
        operation.tenantId = context.tenantId();
        operation.projectId = projectId;
        operation.operationType = operationType;
        operation.scriptId = scriptId;
        operation.scriptVersionId = scriptVersionId;
        operation.redactedInputJson = writeJson(resumableInput);
        operation.idempotencyKey = idempotencyKey;
        operation.status = "PENDING";
        operation.createdBy = context.userId();
        operation.createdAt = now;
        operation.updatedAt = now;
        operation.artStyleSnapshot = frozenArtStyle;
        operationMapper.insert(operation);
        if (frozen!=null) manual.save(operation.id,frozen);

        Long modelId = frozenModel;
        AiExecutionTaskEntity execution = executionService.createWithReservation(
            new AiExecutionCreateCommand(
                context.tenantId(),
                context.userId(),
                projectId,
                scene.code(),
                "TEXT",
                "SCRIPT_AI_OPERATION",
                operation.id,
                modelId,
                "SUBMIT",
                idempotencyKey,
                traceId,
                true,
                // The full editor snapshot lives in script_ai_operation (LONGTEXT), not the task's TEXT field.
                resumableInput instanceof StoryboardPromptOptimizeInput prompt && prompt.revision()!=null
                    ? writeJson(Map.of("storyboardId",prompt.storyboardId(),"skillCode",prompt.skillCode(),
                        "skillRevision",prompt.skillRevision()))
                    : operation.redactedInputJson
            ),
            Map.of(AiUsageMetric.CALL, BigDecimal.ONE),
            Map.of("operationType", operationType)
        );
        operation.executionId = execution.id;
        operation.updatedAt = LocalDateTime.now();
        operationMapper.updateById(operation);
        if(assetFingerprint!=null) assetCoordination.attach(context.tenantId(),projectId,scriptId,execution.id,assetFingerprint);
        if (admission != null && resumableInput instanceof StoryboardBreakdownRequest storyboardRequest) {
            storyboardAdmission.attach(context.tenantId(), projectId, storyboardRequest.episodeId(),
                admission.sourceFingerprint(), execution.id);
        }
        return responseMapper.toResponse(execution);
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Script operation input cannot be serialized.", exception);
        }
    }

    void updateResult(ScriptAiOperationEntity operation) {
        operationMapper.updateById(operation);
    }
}

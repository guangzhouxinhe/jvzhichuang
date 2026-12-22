package com.antshorttv.script;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.common.MediaPage;
import com.antshorttv.common.TenantRequestSupport;
import com.antshorttv.execution.AiExecutionResponse;
import com.antshorttv.workflowagent.run.WorkflowAgentRunResult;
import com.antshorttv.rbac.RequireProjectPermission;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@RestController
@RequestMapping("/api/projects/{projectId}")
public class ScriptWorkflowController {

    private final ScriptWorkflowService scriptWorkflowService;
    private final StoryboardBatchService storyboardBatchService;
    private final StoryboardAssetReferenceService storyboardAssetReferenceService;

    public ScriptWorkflowController(
        ScriptWorkflowService scriptWorkflowService,
        StoryboardBatchService storyboardBatchService,
        StoryboardAssetReferenceService storyboardAssetReferenceService
    ) {
        this.scriptWorkflowService = scriptWorkflowService;
        this.storyboardBatchService = storyboardBatchService;
        this.storyboardAssetReferenceService = storyboardAssetReferenceService;
    }


    @GetMapping("/script-page-workspace")
    @RequireProjectPermission("PROJECT:VIEW")
    public ApiResponse<ScriptPageWorkspaceResponse> scriptPageWorkspace(
        @PathVariable Long projectId, HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.scriptPageWorkspace(tenantId(request), projectId));
    }

    @GetMapping("/script-content")
    @RequireProjectPermission("PROJECT:VIEW")
    public ApiResponse<ScriptResponse> scriptContent(
        @PathVariable Long projectId, HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.scriptContent(tenantId(request), projectId));
    }

    @GetMapping("/script-versions/{versionId}")
    @RequireProjectPermission("PROJECT:VIEW")
    public ApiResponse<ScriptVersionResponse> scriptVersion(
        @PathVariable Long projectId, @PathVariable Long versionId, HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.scriptVersion(tenantId(request), projectId, versionId));
    }

    @GetMapping("/script-episodes/{episodeId}")
    @RequireProjectPermission("PROJECT:VIEW")
    public ApiResponse<ScriptEpisodeResponse> scriptEpisode(
        @PathVariable Long projectId, @PathVariable Long episodeId, HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.scriptEpisode(tenantId(request), projectId, episodeId));
    }


    @GetMapping("/asset-settings-summary")
    @RequireProjectPermission("PROJECT:VIEW")
    public ApiResponse<AssetSettingsSummaryResponse> assetSettingsSummary(
        @PathVariable Long projectId, HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.assetSettingsSummary(tenantId(request), projectId));
    }

    @GetMapping("/storyboard-workspace")
    @RequireProjectPermission("PROJECT:VIEW")
    public ApiResponse<StoryboardWorkspacePageResponse> storyboardWorkspace(
        @PathVariable Long projectId,
        @RequestParam(required = false) Integer episodeNo,
        @RequestParam(required = false) Integer current,
        @RequestParam(required = false) Integer pageSize,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.storyboardWorkspace(
            tenantId(request), projectId, episodeNo, current, pageSize));
    }

    @GetMapping("/script-analysis/current")
    @RequireProjectPermission("PROJECT:VIEW")
    public ApiResponse<ScriptAnalysisTaskResponse> currentAnalysis(
        @PathVariable Long projectId,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.currentAnalysis(tenantId(request), projectId));
    }

    @PostMapping("/script-analysis/current/retry/{stageCode}")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> retryAnalysis(
        @PathVariable Long projectId,
        @PathVariable String stageCode,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.retryAnalysis(tenantId(request), projectId, stageCode));
    }

    @PostMapping("/script-analysis/current/reanalyze")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> reanalyze(
        @PathVariable Long projectId,
        @RequestParam(required = false) Long expectedModelId,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.reanalyze(tenantId(request), projectId, expectedModelId));
    }

    @PostMapping("/script-analysis/versions/{versionId}/reanalyze")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> reanalyzeVersion(
        @PathVariable Long projectId,
        @PathVariable Long versionId,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.reanalyzeVersion(tenantId(request), projectId, versionId));
    }

    @PostMapping("/scripts/ai-generate")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> generate(
        @PathVariable Long projectId,
        @Valid @RequestBody GenerateScriptRequest body,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.submitGenerate(tenantId(request), projectId, body, request));
    }

    @PostMapping("/scripts/ai-rewrite")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> rewrite(
        @PathVariable Long projectId,
        @Valid @RequestBody RewriteScriptRequest body,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.submitRewrite(tenantId(request), projectId, body, request));
    }

    @PutMapping("/scripts/current")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<Void> saveCurrent(
        @PathVariable Long projectId,
        @Valid @RequestBody SaveScriptRequest body,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.saveCurrent(tenantId(request), projectId, body, request));
    }

    @PutMapping("/scripts/versions/{versionId}/apply")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<Void> applyVersion(
        @PathVariable Long projectId,
        @PathVariable Long versionId,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.applyVersion(tenantId(request), projectId, versionId, request));
    }


    @GetMapping("/asset-normalization")
    @RequireProjectPermission("ELEMENT:VIEW")
    public ApiResponse<java.util.Map<String,Object>> assetNormalizationStatus(@PathVariable Long projectId,HttpServletRequest request) {
        return ApiResponse.success(scriptWorkflowService.assetNormalizationStatus(tenantId(request),projectId));
    }

    @PostMapping("/asset-normalization")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> normalizeAssets(@PathVariable Long projectId,HttpServletRequest request) {
        return accepted(scriptWorkflowService.submitAssetNormalization(tenantId(request),projectId,request));
    }

    @GetMapping("/asset-reextraction/preflight")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ApiResponse<ScopedAssetReextractionService.AssetReextractionPreflight> assetReextractionPreflight(
        @PathVariable Long projectId,
        @RequestParam String targetType,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.assetReextractionPreflight(
            tenantId(request), projectId, targetType));
    }

    @PostMapping("/asset-reextraction")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> scopedAssetReextraction(
        @PathVariable Long projectId,
        @Valid @RequestBody ScopedAssetReextractionRequest body,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.submitScopedAssetReextraction(
            tenantId(request), projectId, body, request));
    }

    @PostMapping("/script-analysis/current/regenerate-episodes")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> regenerateEpisodes(
        @PathVariable Long projectId,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.regenerateEpisodeSplitting(
            tenantId(request), projectId, request));
    }

    @PutMapping("/episodes/{episodeId}/summary")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<ScriptEpisodeSummaryDocument> updateEpisodeSummary(
        @PathVariable Long projectId,
        @PathVariable Long episodeId,
        @Valid @RequestBody SaveEpisodeSummaryRequest body,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.updateEpisodeSummary(
            tenantId(request), projectId, episodeId, body));
    }

    @PostMapping("/episodes/{episodeId}/summary/regenerate")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> regenerateEpisodeSummary(
        @PathVariable Long projectId,
        @PathVariable Long episodeId,
        @Valid @RequestBody RegenerateEpisodeSummaryRequest body,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.regenerateEpisodeSummary(
            tenantId(request), projectId, episodeId, Boolean.TRUE.equals(body.overwrite()), request));
    }

    @PostMapping("/episodes/{episodeId}/assets/regenerate")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> regenerateEpisodeAssets(
        @PathVariable Long projectId,
        @PathVariable Long episodeId,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.regenerateEpisodeAssets(
            tenantId(request), projectId, episodeId, request));
    }




    @GetMapping("/script-elements/{elementType}/{elementId}/visual-variants")
    @RequireProjectPermission("ELEMENT:VIEW")
    public ApiResponse<MediaPage<AssetVisualVariantService.VariantResponse>> visualVariants(
        @PathVariable Long projectId,
        @PathVariable String elementType,
        @PathVariable Long elementId,
        HttpServletRequest request,
        @RequestParam(required = false) Integer current,
        @RequestParam(required = false) Integer pageSize
    ) {
        return ApiResponse.success(scriptWorkflowService.visualVariants(
            tenantId(request), projectId, elementType, elementId, current, pageSize));
    }

    @GetMapping("/script-elements/{elementType}/{elementId}/visual-workspace")
    @RequireProjectPermission("ELEMENT:VIEW")
    public ApiResponse<AssetVisualWorkspace> assetVisualWorkspace(
        @PathVariable Long projectId, @PathVariable String elementType, @PathVariable Long elementId,
        HttpServletRequest request,
        @RequestParam(required = false) Integer current,
        @RequestParam(required = false) Integer pageSize,
        @RequestParam(required = false) Long selectedVariantId
    ) {
        return ApiResponse.success(scriptWorkflowService.assetVisualWorkspace(
            tenantId(request), projectId, elementType, elementId, current, pageSize, selectedVariantId));
    }

    @PostMapping("/script-elements/{elementType}/{elementId}/visual-variants")
    @RequireProjectPermission("ELEMENT:EDIT")
    public ApiResponse<AssetVisualVariantService.VariantResponse> createVisualVariant(
        @PathVariable Long projectId,
        @PathVariable String elementType,
        @PathVariable Long elementId,
        @RequestBody AssetVisualVariantService.VariantCommand body,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.createVisualVariant(
            tenantId(request), projectId, elementType, elementId, body));
    }

    @PutMapping("/visual-variants/{variantId}")
    @RequireProjectPermission("ELEMENT:EDIT")
    public ApiResponse<AssetVisualVariantService.VariantResponse> updateVisualVariant(
        @PathVariable Long projectId,
        @PathVariable Long variantId,
        @RequestBody AssetVisualVariantService.VariantCommand body,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.updateVisualVariant(
            tenantId(request), projectId, variantId, body));
    }

    @PutMapping("/script-elements/{elementType}/{elementId}/name")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<Void> renameElement(
        @PathVariable Long projectId,
        @PathVariable String elementType,
        @PathVariable Long elementId,
        @RequestBody RenameAssetRequest body,
        HttpServletRequest request
    ) {
        scriptWorkflowService.renameElement(tenantId(request), projectId, elementType, elementId, body.name());
        return ApiResponse.success(null);
    }

    @PutMapping("/visual-variants/{variantId}/name")
    @RequireProjectPermission("ELEMENT:EDIT")
    public ApiResponse<Void> renameVisualVariant(
        @PathVariable Long projectId,
        @PathVariable Long variantId,
        @RequestBody RenameAssetRequest body,
        HttpServletRequest request
    ) {
        scriptWorkflowService.renameVisualVariant(tenantId(request), projectId, variantId, body.name());
        return ApiResponse.success(null);
    }
    @PutMapping("/visual-variants/{variantId}/primary")
    @RequireProjectPermission("ELEMENT:EDIT")
    public ApiResponse<AssetVisualVariantService.VariantResponse> selectPrimaryVisualVariant(
        @PathVariable Long projectId,
        @PathVariable Long variantId,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.selectPrimaryVisualVariant(
            tenantId(request), projectId, variantId));
    }

    @DeleteMapping("/visual-variants/{variantId}")
    @RequireProjectPermission("ELEMENT:EDIT")
    public ApiResponse<Void> deleteVisualVariant(
        @PathVariable Long projectId,
        @PathVariable Long variantId,
        HttpServletRequest request
    ) {
        scriptWorkflowService.deleteVisualVariant(tenantId(request), projectId, variantId);
        return ApiResponse.success(null);
    }

    @PutMapping("/visual-variants/{variantId}/episode-bindings")
    @RequireProjectPermission("ELEMENT:EDIT")
    public ApiResponse<java.util.List<AssetVisualBindingService.BindingResponse>> bindVisualVariantEpisodes(
        @PathVariable Long projectId,
        @PathVariable Long variantId,
        @RequestBody AssetVisualBindingService.BindingCommand body,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.bindVisualVariantEpisodes(
            tenantId(request), projectId, variantId, body));
    }

    @GetMapping("/script-elements/{elementType}/{elementId}/episode-bindings")
    @RequireProjectPermission("ELEMENT:VIEW")
    public ApiResponse<java.util.List<AssetVisualBindingService.BindingResponse>> visualVariantBindings(
        @PathVariable Long projectId,
        @PathVariable String elementType,
        @PathVariable Long elementId,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.visualVariantBindings(
            tenantId(request), projectId, elementType, elementId));
    }

    @PutMapping("/script-elements/{elementType}/{elementId}")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<Void> updateElement(
        @PathVariable Long projectId,
        @PathVariable String elementType,
        @PathVariable Long elementId,
        @Valid @RequestBody UpdateScriptElementRequest body,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.updateElement(tenantId(request), projectId, elementType, elementId, body, request));
    }


    @GetMapping("/script-elements/{elementType}/{elementId}/deletion-impact")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<AssetDeletionService.Impact> elementDeletionImpact(
        @PathVariable Long projectId, @PathVariable String elementType,
        @PathVariable Long elementId, HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.elementDeletionImpact(tenantId(request), projectId, elementType, elementId));
    }

    @DeleteMapping("/script-elements/{elementType}/{elementId}")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<Void> deleteElement(
        @PathVariable Long projectId,
        @PathVariable String elementType,
        @PathVariable Long elementId,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.deleteElement(tenantId(request), projectId, elementType, elementId, request));
    }

    @PostMapping("/storyboards/ai-breakdown")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> breakdownStoryboards(
        @PathVariable Long projectId,
        @Valid @RequestBody StoryboardBreakdownRequest body,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.submitStoryboardBreakdown(tenantId(request), projectId, body, request));
    }

    @GetMapping("/storyboards/scope")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ApiResponse<ManualStoryboardService.Scope> scope(@PathVariable Long projectId,HttpServletRequest request) {
        return ApiResponse.success(storyboardBatchService.scope(tenantId(request),projectId));
    }

    @PostMapping("/storyboards/preview")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ApiResponse<StoryboardOptions> preview(@PathVariable Long projectId,@RequestBody StoryboardOptions options,HttpServletRequest request) {
        return ApiResponse.success(storyboardBatchService.preview(tenantId(request),projectId,options));
    }

    @PostMapping("/storyboard-batches")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<StoryboardBatchResponse>> createStoryboardBatch(
        @PathVariable Long projectId,
        @Valid @RequestBody CreateStoryboardBatchRequest body,
        HttpServletRequest request
    ) {
        StoryboardBatchResponse batch = storyboardBatchService.create(
            tenantId(request), projectId, body,
            request.getHeader("Idempotency-Key"), request.getHeader("X-Trace-Id"));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.success(batch));
    }

    @GetMapping("/storyboard-batches/latest")
    @RequireProjectPermission("STORYBOARD:VIEW")
    public ApiResponse<StoryboardBatchResponse> latestStoryboardBatch(
        @PathVariable Long projectId,
        HttpServletRequest request
    ) {
        return ApiResponse.success(storyboardBatchService.latest(tenantId(request), projectId));
    }

    @GetMapping("/storyboard-batches/{batchId}")
    @RequireProjectPermission("STORYBOARD:VIEW")
    public ApiResponse<StoryboardBatchResponse> storyboardBatch(
        @PathVariable Long projectId,
        @PathVariable Long batchId,
        HttpServletRequest request
    ) {
        return ApiResponse.success(storyboardBatchService.get(tenantId(request), projectId, batchId));
    }

    @PostMapping("/storyboards")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<Void> createStoryboard(
        @PathVariable Long projectId,
        @Valid @RequestBody SaveStoryboardRequest body,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.createStoryboard(tenantId(request), projectId, body, request));
    }

    @PostMapping("/storyboards/insert")
    @RequireProjectPermission("STORYBOARD:EDIT")
    public ApiResponse<ScriptWorkflowService.StoryboardInsertionResponse> insertStoryboard(
        @PathVariable Long projectId,
        @Valid @RequestBody InsertStoryboardRequest body,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.insertStoryboard(tenantId(request), projectId,
            body, request.getHeader("Idempotency-Key"), request));
    }

    @PutMapping("/storyboards/{storyboardId}")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<String> updateStoryboard(
        @PathVariable Long projectId,
        @PathVariable Long storyboardId,
        @Valid @RequestBody SaveStoryboardRequest body,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.updateStoryboard(tenantId(request), projectId, storyboardId, body, request));
    }

    @GetMapping("/storyboards/{storyboardId}/asset-references")
    @RequireProjectPermission("STORYBOARD:VIEW")
    public ApiResponse<java.util.List<StoryboardAssetReferenceResponse>> storyboardAssetReferences(
        @PathVariable Long projectId,
        @PathVariable Long storyboardId,
        HttpServletRequest request
    ) {
        return ApiResponse.success(storyboardAssetReferenceService.list(
            tenantId(request), projectId, storyboardId));
    }

    @PutMapping("/storyboards/{storyboardId}/asset-references")
    @RequireProjectPermission("STORYBOARD:EDIT")
    public ApiResponse<java.util.List<StoryboardAssetReferenceResponse>> replaceStoryboardAssetReferences(
        @PathVariable Long projectId,
        @PathVariable Long storyboardId,
        @Valid @RequestBody ReplaceStoryboardAssetReferencesRequest body,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        var saved = storyboardAssetReferenceService.replace(tenantId(request), projectId, storyboardId, body,
            request.getHeader(StoryboardEditVersion.HEADER));
        response.setHeader(StoryboardEditVersion.HEADER, saved.editVersion());
        return ApiResponse.success(saved.references());
    }

    @PutMapping("/storyboards/{storyboardId}/move")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<Void> moveStoryboard(
        @PathVariable Long projectId,
        @PathVariable Long storyboardId,
        @Valid @RequestBody MoveStoryboardRequest body,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.moveStoryboard(tenantId(request), projectId, storyboardId, body, request));
    }

    @PutMapping("/storyboards/confirm")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<Void> confirmStoryboards(
        @PathVariable Long projectId,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.confirmStoryboards(tenantId(request), projectId, request));
    }

    @DeleteMapping("/storyboards/{storyboardId}")
    @RequireProjectPermission("SCRIPT:EDIT")
    public ApiResponse<Void> deleteStoryboard(
        @PathVariable Long projectId,
        @PathVariable Long storyboardId,
        HttpServletRequest request
    ) {
        return ApiResponse.success(scriptWorkflowService.deleteStoryboard(tenantId(request), projectId, storyboardId, request));
    }

    @PostMapping("/prompts/ai-generate")
    @RequireProjectPermission("AI_SERVICE:USE")
    public ResponseEntity<ApiResponse<AiExecutionResponse>> generatePrompts(
        @PathVariable Long projectId,
        @Valid @RequestBody GeneratePromptRequest body,
        HttpServletRequest request
    ) {
        return accepted(scriptWorkflowService.submitPromptGeneration(tenantId(request), projectId, body, request));
    }

    private ResponseEntity<ApiResponse<AiExecutionResponse>> accepted(AiExecutionResponse execution) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.success(execution));
    }

    private Long tenantId(HttpServletRequest request) {
        return TenantRequestSupport.tenantId(request);
    }
}

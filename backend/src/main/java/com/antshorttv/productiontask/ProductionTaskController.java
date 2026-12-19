package com.antshorttv.productiontask;

import com.antshorttv.common.ApiResponse;
import com.antshorttv.aiimage.AiImageTaskService;
import com.antshorttv.video.AiVideoTaskService;
import com.antshorttv.review.ReviewWorkbenchService;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.execution.AiExecutionAccessService;
import com.antshorttv.points.AiPointEstimateService;
import com.antshorttv.video.VideoDecompositionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.util.UUID;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@com.antshorttv.rbac.RequirePermission("MENU:PRODUCTION_TASKS")
@RestController
@RequestMapping("/api/tenants/{tenantId}/production-tasks")
public class ProductionTaskController {
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.freecreation.FreeCreationService freeCreations;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.avatar.VirtualAvatarService avatars;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.video.SubtitleEraseTaskService subtitleErasure;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.video.VideoEnhanceTaskService enhancement;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.ai.AsyncImageStorageRecoveryService storageRecovery;
    @org.springframework.beans.factory.annotation.Autowired
    private com.antshorttv.ai.VideoQueryRecoveryService queryRecovery;
    private final ProductionTaskService service;
    private final AiImageTaskService images;
    private final AiVideoTaskService videos;
    private final ReviewWorkbenchService reviews;
    private final AiExecutionService executions;
    private final AiExecutionAccessService executionAccess;
    private final VideoDecompositionService decomposition;
    private final AiPointEstimateService estimates;
    private final ObjectMapper mapper;
    public ProductionTaskController(ProductionTaskService service,AiImageTaskService images,AiVideoTaskService videos,ReviewWorkbenchService reviews,
        AiExecutionService executions,AiExecutionAccessService executionAccess,VideoDecompositionService decomposition,
        ObjectMapper mapper,AiPointEstimateService estimates) {
        this.service=service;this.images=images;this.videos=videos;this.reviews=reviews;
        this.executions=executions;this.executionAccess=executionAccess;this.decomposition=decomposition;this.mapper=mapper;this.estimates=estimates;
    }
    @GetMapping public ApiResponse<ProductionTaskService.Page> list(@PathVariable long tenantId,@ModelAttribute ProductionTaskQuery query) {
        return ApiResponse.success(service.list(tenantId,query));
    }
    @GetMapping("/summary") public ApiResponse<ProductionTaskService.Summary> summary(@PathVariable long tenantId,@ModelAttribute ProductionTaskQuery query) {
        return ApiResponse.success(service.summary(tenantId,query));
    }
    @GetMapping("/{taskKey}") public ApiResponse<Map<String,Object>> detail(@PathVariable long tenantId,@PathVariable String taskKey) {
        return ApiResponse.success(service.detail(tenantId,taskKey));
    }
    @GetMapping("/{taskKey}/content") public ApiResponse<Map<String,Object>> content(@PathVariable long tenantId,@PathVariable String taskKey) {
        return ApiResponse.success(service.content(tenantId,taskKey));
    }
    @GetMapping("/{taskKey}/content/{sectionKey}") public ApiResponse<Map<String,Object>> contentSection(@PathVariable long tenantId,@PathVariable String taskKey,
        @PathVariable String sectionKey,@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="1") int page,
        @RequestParam(defaultValue="20") int pageSize) {
        return ApiResponse.success(service.contentSection(tenantId,taskKey,sectionKey,offset,page,pageSize));
    }
    @GetMapping("/{taskKey}/children") public ApiResponse<ProductionTaskService.Page> children(@PathVariable long tenantId,@PathVariable String taskKey,@ModelAttribute ProductionTaskQuery query) {
        return ApiResponse.success(service.children(tenantId,taskKey,query));
    }
    @GetMapping("/{taskKey}/recovery/dispatch")
    public ApiResponse<DispatchPreview> scriptDispatchPreview(
        @PathVariable long tenantId,@PathVariable String taskKey) {
        var scope=service.scriptDispatchPreview(tenantId,taskKey);
        if (scope.episodeIds().isEmpty()) return ApiResponse.success(new DispatchPreview(0,BigDecimal.ZERO,null));
        var operations=scope.episodeIds().stream().map(episode -> new AiPointEstimateService.Operation(
            "/api/projects/"+scope.projectId()+"/storyboards/ai-breakdown",mapper.createObjectNode().put("episodeId",episode))).toList();
        var estimate=estimates.estimate(tenantId,operations);
        return ApiResponse.success(new DispatchPreview(operations.size(),estimate.estimatedPoints(),estimate.availablePoints()));
    }
    @PostMapping("/{taskKey}/recovery/dispatch")
    public ApiResponse<Map<String,Object>> scriptDispatchControl(@PathVariable long tenantId,@PathVariable String taskKey,
        @RequestBody DispatchControl body) {
        if (body.version()==null || body.revision()==null || body.paused()==null) throw ProductionTaskService.invalid();
        return ApiResponse.success(service.controlScriptDispatch(tenantId,taskKey,body.version(),body.revision(),body.paused(),body.reason()));
    }
    @PostMapping("/{taskKey}/recovery/settlement")
    public ApiResponse<Map<String,Object>> scriptSettlementReview(@PathVariable long tenantId,@PathVariable String taskKey,
        @RequestBody SettlementReview body) {
        if (body.executionId()==null || body.confirmSettlement()==null) throw ProductionTaskService.invalid();
        return ApiResponse.success(service.reviewScriptSettlement(tenantId,taskKey,body.executionId(),body.note(),body.confirmSettlement()));
    }
    public record DispatchPreview(int episodes, BigDecimal estimatedPoints, BigDecimal availablePoints) {}
    public record DispatchControl(Long version, Long revision, Boolean paused, String reason) {}
    public record SettlementReview(Long executionId, String note, Boolean confirmSettlement) {}

    @com.antshorttv.rbac.RequirePermission("PRODUCTION_TASK:CONTROL")
    @PostMapping("/{taskKey}/{action}") public ApiResponse<Map<String,Object>> control(@PathVariable long tenantId,@PathVariable String taskKey,
        @PathVariable String action,HttpServletRequest request) {
        if (!service.access(tenantId).permissions().contains("MENU:PRODUCTION_TASKS")
            && !taskKey.startsWith("FREE_CREATION:")) throw ProductionTaskService.denied();
        Map<String,Object> task=service.detail(tenantId,taskKey);
        if("resume-video-query".equals(action) && List.of("VIDEO","FREE_CREATION").contains(task.get("type"))) {
            Long executionId=ProductionTaskService.number(service.requireRow(service.access(tenantId),taskKey),"execution_id");
            queryRecovery.resume(tenantId,executionId,request);
            return ApiResponse.success(service.detail(tenantId,taskKey));
        }
        if("resume-storage".equals(action) && List.of("IMAGE","FREE_CREATION").contains(task.get("type"))) {
            Long executionId=ProductionTaskService.number(service.requireRow(service.access(tenantId),taskKey),"execution_id");
            storageRecovery.resume(tenantId,executionId);
            return ApiResponse.success(service.detail(tenantId,taskKey));
        }
        if("FREE_CREATION".equals(task.get("type")) && List.of("cancel","retry","regenerate").contains(action)) {
            var created=freeCreations.control(tenantId,Long.parseLong(taskKey.split(":")[1]),action.toUpperCase(java.util.Locale.ROOT),request.getHeader("Idempotency-Key"));
            return ApiResponse.success(service.detail(tenantId,"FREE_CREATION:"+created.get("id")));
        }
        if(!List.of("cancel","retry","regenerate").contains(action) || !((List<?>)task.get("allowedActions")).contains(action.toUpperCase(java.util.Locale.ROOT))) throw ProductionTaskService.denied();
        long id=Long.parseLong(taskKey.split(":")[1]); Long project=(Long)task.get("projectId");
        switch((String)task.get("type")) {
            case "IMAGE" -> {
                if(action.equals("regenerate")) {
                    String key=request.getHeader("Idempotency-Key");
                    if(key==null || key.isBlank() || key.length()>128) throw ProductionTaskService.invalid();
                    // Namespace domain idempotency by source; a key cannot return another user's task.
                    String scoped="ptc-"+UUID.nameUUIDFromBytes((tenantId+":"+taskKey+":"+key).getBytes(StandardCharsets.UTF_8));
                    HttpServletRequest wrapped=new HttpServletRequestWrapper(request) {
                        @Override public String getHeader(String name) {return "Idempotency-Key".equalsIgnoreCase(name)?scoped:super.getHeader(name);}
                    };
                    Object created=images.regenerate(tenantId,project,id,wrapped);
                    long newId=mapper.valueToTree(created).path("id").asLong();
                    return ApiResponse.success(service.detail(tenantId,"IMAGE:"+newId));
                }
                images.cancel(tenantId,project,id,request);
            }
            case "VIDEO" -> videos.cancel(tenantId,project,id,request);
            case "REVIEW" -> {if(action.equals("cancel")) reviews.cancelTask(tenantId,id);else reviews.retryTask(tenantId,id);}
            case "SCRIPT_OPERATION", "STORYBOARD_ITEM" -> {
                var access=service.access(tenantId);
                Long executionId=ProductionTaskService.number(service.requireRow(access,taskKey),"execution_id");
                executionAccess.requireControl(tenantId,executionId);
                if(action.equals("cancel")) executions.cancel(executionId);else executions.retry(executionId);
            }
            case "VIDEO_EPISODE" -> decomposition.retry(tenantId,id,null);
            case "VIRTUAL_AVATAR" -> avatars.retry(tenantId,project,id);
            case "SUBTITLE_ERASE" -> subtitleErasure.retry(tenantId,project,id,request.getHeader("Idempotency-Key"));
            case "VIDEO_ENHANCE" -> enhancement.retry(tenantId,project,id,request.getHeader("Idempotency-Key"));
            default -> throw ProductionTaskService.denied();
        }
        return ApiResponse.success(service.detail(tenantId,taskKey));
    }
}

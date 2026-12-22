package com.antshorttv.script;

import com.antshorttv.accounting.AiExecutionCostSummary;
import com.antshorttv.accounting.AiUsageAccountingService;
import com.antshorttv.accounting.AiUsageContext;
import com.antshorttv.accounting.AiUsageMetric;
import com.antshorttv.accounting.AiUsageExtractor;
import com.antshorttv.accounting.AiTextUsage;
import com.antshorttv.accounting.AiUsageCostStatus;
import com.antshorttv.ai.AiGatewayException;
import com.antshorttv.ai.AiInvocationResult;
import com.antshorttv.ai.AiTextResponse;
import com.antshorttv.execution.AiExecutionAttemptEntity;
import com.antshorttv.execution.AiExecutionAttemptMapper;
import com.antshorttv.execution.AiExecutionClaimLostException;
import com.antshorttv.execution.AiExecutionContext;
import com.antshorttv.execution.AiExecutionHandler;
import com.antshorttv.execution.AiExecutionHandlerResult;
import com.antshorttv.execution.AiExecutionRetryPolicy;
import com.antshorttv.execution.AiExecutionService;
import com.antshorttv.execution.AiExecutionTaskEntity;
import com.antshorttv.execution.AiExecutionTaskMapper;
import com.antshorttv.points.AiPointReservationEntity;
import com.antshorttv.points.AiPointReservationMapper;
import com.antshorttv.points.AiPointSettlementService;
import com.antshorttv.points.AiSettlementOutcome;
import com.antshorttv.workflowagent.run.WorkflowAgentModelCall;
import com.antshorttv.workflowagent.run.WorkflowAgentRunRepository;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class ScriptAiOperationExecutionHandler extends AiExecutionHandler {
    @org.springframework.beans.factory.annotation.Autowired private StoryboardPromptOptimizeService promptOptimization;
    @org.springframework.beans.factory.annotation.Autowired private CharacterPromptSimilarityService characterSimilarity;
    @org.springframework.beans.factory.annotation.Autowired private PropSimplificationService propSimplification;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.transaction.PlatformTransactionManager transactions;
    private final ScriptAiOperationMapper operationMapper;
    private final ScriptWorkflowService workflowService;
    private final AiExecutionAttemptMapper attemptMapper;
    private final AiPointReservationMapper reservationMapper;
    private final AiPointSettlementService settlementService;
    private final AiExecutionService executionService;
    private final AiUsageAccountingService usageAccountingService;
    private final AiExecutionTaskMapper executionTaskMapper;
    private final ObjectMapper objectMapper;
    private final WorkflowAgentRunRepository workflowAgentRuns;

    public ScriptAiOperationExecutionHandler(
        ScriptAiOperationMapper operationMapper,
        ScriptWorkflowService workflowService,
        AiExecutionAttemptMapper attemptMapper,
        AiPointReservationMapper reservationMapper,
        AiPointSettlementService settlementService,
        AiExecutionService executionService,
        AiUsageAccountingService usageAccountingService,
        AiExecutionTaskMapper executionTaskMapper,
        ObjectMapper objectMapper,
        WorkflowAgentRunRepository workflowAgentRuns
    ) {
        this.operationMapper = operationMapper;
        this.workflowService = workflowService;
        this.attemptMapper = attemptMapper;
        this.reservationMapper = reservationMapper;
        this.settlementService = settlementService;
        this.executionService = executionService;
        this.usageAccountingService = usageAccountingService;
        this.executionTaskMapper = executionTaskMapper;
        this.objectMapper = objectMapper;
        this.workflowAgentRuns = workflowAgentRuns;
    }

    private boolean tokenPricing(AiExecutionContext context) {
        AiPointReservationEntity reservation = reservationMapper.selectByExecutionId(context.task().id);
        return reservation == null || settlementService.usesTokenPricing(reservation.id);
    }

    @Override
    public String scene() {
        return "script_generate";
    }

    @Override
    public List<String> scenes() {
        return List.of(
            "script_generate",
            "script_rewrite",
            "script_episode_split",
            "script_episode_summary",
            "script_character_scene_recognition",
            "scoped_asset_reextraction",
            "storyboard_breakdown",
            "prompt_generate"
        );
    }

    @Override
    public AiExecutionRetryPolicy retryPolicy() {
        return new AiExecutionRetryPolicy(3, Duration.ofSeconds(5));
    }

    @Override
    public AiExecutionRetryPolicy retryPolicy(Throwable failure) {
        if (failure instanceof StoryboardPromptOptimizeService.InvalidResult) return AiExecutionRetryPolicy.none();
        if(failure instanceof com.antshorttv.common.BusinessException business
            && business.getErrorCode()==com.antshorttv.common.ErrorCode.ANALYSIS_EPISODE_SNAPSHOT_CHANGED)
            return AiExecutionRetryPolicy.none();
        return failure instanceof NonRetryableStoryboardException || failure instanceof NonRetryableAssetNormalizationException || failure instanceof NonRetryablePropSimplificationException
            || failure instanceof CharacterPromptSimilarityAnalysis.InvalidResult
            || failure instanceof CharacterSimilarityTimeoutException
            ? AiExecutionRetryPolicy.none()
            : retryPolicy();
    }

    @Override
    public void validate(AiExecutionTaskEntity task) {
        ScriptAiOperationEntity operation = operationMapper.selectById(task.businessId);
        if (operation == null || !task.id.equals(operation.executionId)) {
            throw new IllegalStateException("Script operation is not linked to execution " + task.id);
        }
    }

    @Override
    public AiExecutionHandlerResult execute(AiExecutionContext context) {
        ScriptAiOperationEntity operation = operationMapper.selectById(context.task().businessId);
        withCurrentAttempt(operation, context, () -> { markRunning(operation); return null; });
        ScriptAiOperationExecutionResult result;
        try {
            result = executeOperation(operation, context);
        } catch (com.antshorttv.execution.AiExecutionDeferredException exception) {
            throw exception;
        } catch (AiExecutionClaimLostException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            withCurrentAttempt(operation, context, () -> {
            Long callLogId = exception instanceof AiGatewayException gateway ? gateway.getAiCallLogId() : null;
            List<WorkflowAgentModelCall> attemptAgentCalls = workflowAgentRuns.modelCallsForExecutionAttempt(
                context.task().id, context.claim().attemptId(), context.task().tenantId);
            var optimizationFailure = exception instanceof StoryboardPromptOptimizeService.InvalidResult invalid ? invalid : null;
            if (optimizationFailure != null && optimizationFailure.invocation != null) markAttempt(context, optimizationFailure.invocation);
            List<WorkflowAgentModelCall> executionAgentCalls = allCalls(context,
                optimizationFailure != null ? optimizationFailure.calls : List.of(), attemptAgentCalls);
            WorkflowAgentModelCall lastAttemptAgentCall = attemptAgentCalls.isEmpty()
                ? null : attemptAgentCalls.get(attemptAgentCalls.size() - 1);
            WorkflowAgentModelCall settlementAgentCall = lastAttemptAgentCall != null
                ? lastAttemptAgentCall
                : executionAgentCalls.isEmpty() ? null : executionAgentCalls.get(executionAgentCalls.size() - 1);
            if (lastAttemptAgentCall != null) {
                markAttempt(context, new ScriptAiOperationExecutionResult(
                    null, null, List.of(), attemptAgentCalls));
                callLogId = lastAttemptAgentCall.callLogId();
            }
            recordUsageAndCost(context, executionAgentCalls);
            markFailed(operation, exception);
            int executionCallCount = executionAgentCalls.isEmpty()
                ? (callLogId == null ? 0 : 1)
                : executionAgentCalls.size();
            markExecutionDiagnostics(context, executionCallCount);
            var charged=optimizationFailure==null?executionAgentCalls:StoryboardPromptOptimizeService.billable(executionAgentCalls);
            if (optimizationFailure!=null && !charged.isEmpty()) settlementAgentCall=charged.get(0);
            settleTerminalFailure(context, settlementAgentCall, callLogId,
                executionCallCount, retryPolicy(exception).maxAttempts(), charged,
                exception instanceof CharacterSimilarityTimeoutException || (optimizationFailure != null && optimizationFailure.transportUnknown));
            return null;
            });
            throw exception;
        }
        return withCurrentAttempt(operation, context, () -> {
        markAttempt(context, result);
        markSucceeded(operation, result);
        List<WorkflowAgentModelCall> executionAgentCalls = allCalls(context, result.invocations(), result.agentModelCalls());
        recordUsageAndCost(context, executionAgentCalls);
        int executionCallCount = executionAgentCalls.isEmpty()
            ? result.invocations().size()
            : executionAgentCalls.size();
        markExecutionDiagnostics(context, executionCallCount);
        WorkflowAgentModelCall settlementAgentCall = result.lastAgentModelCall() != null
            ? result.lastAgentModelCall()
            : executionAgentCalls.isEmpty() ? null : executionAgentCalls.get(executionAgentCalls.size() - 1);
        // Account for provider costs above, but never charge the team for a corrective pass.
        boolean optimization=StoryboardPromptOptimizeService.OPERATION.equals(operation.operationType);
        settle(context, optimization ? result.invocations().get(0) : result.lastInvocation(), settlementAgentCall,
            AiSettlementOutcome.SUCCESS,executionCallCount,
            optimization ? StoryboardPromptOptimizeService.billable(executionAgentCalls) : executionAgentCalls);
        return new AiExecutionHandlerResult(result.resultType(), result.resultId());
        });
    }

    private <T> T withCurrentAttempt(ScriptAiOperationEntity operation, AiExecutionContext context,
                                    java.util.function.Supplier<T> work) {
        if(transactions==null || !Set.of("SCOPED_ASSET_REEXTRACTION","ASSET_NORMALIZATION","PROP_SIMPLIFICATION",StoryboardPromptOptimizeService.OPERATION).contains(operation.operationType)) return work.get();
        return new org.springframework.transaction.support.TransactionTemplate(transactions).execute(status -> {
            AiExecutionTaskEntity current=executionService.requireTaskForUpdate(context.task().id);
            if(!"RUNNING".equals(current.status)
                || !java.util.Objects.equals(current.executionVersion,context.claim().executionVersion())
                || !java.util.Objects.equals(current.claimToken,context.claim().claimToken())
                || current.claimExpiresAt==null || !current.claimExpiresAt.isAfter(LocalDateTime.now()))
                throw new AiExecutionClaimLostException(context.task().id);
            return work.get();
        });
    }

    private List<WorkflowAgentModelCall> allCalls(AiExecutionContext context,
        List<AiInvocationResult<AiTextResponse>> invocations, List<WorkflowAgentModelCall> fallback) {
        List<WorkflowAgentModelCall> calls = new java.util.ArrayList<>(
            workflowAgentRuns.modelCallsForExecution(context.task().id, context.task().tenantId));
        calls.addAll(fallback);
        for (var invocation : invocations) {
            AiTextResponse response = invocation.response();
            calls.add(new WorkflowAgentModelCall(invocation.aiCallLogId(), invocation.resolvedModelId(),
                invocation.providerId(), invocation.providerRequestId(), invocation.transportOutcome(),
                invocation.businessOutcome(), invocation.attemptId() == null ? context.claim().attemptId() : invocation.attemptId(),
                invocation.promptTokens(), invocation.completionTokens(),
                response == null ? null : response.cachedInputTokens(), response == null ? null : response.cacheWriteTokens()));
        }
        return AiTextUsage.distinctCalls(calls);
    }

    private void markExecutionDiagnostics(AiExecutionContext context, int businessCallCount) {
        AiExecutionAttemptEntity attempt = attemptMapper.selectById(context.claim().attemptId());
        int technicalRetryCount = attempt == null || attempt.retryCount == null ? 0 : attempt.retryCount;
        executionTaskMapper.update(null, new UpdateWrapper<AiExecutionTaskEntity>()
            .set("business_call_count", businessCallCount)
            .set("technical_retry_count", technicalRetryCount)
            .eq("id", context.task().id));
    }

    private ScriptAiOperationExecutionResult executeOperation(
        ScriptAiOperationEntity operation,
        AiExecutionContext context
    ) {
        try {
            if (StoryboardPromptOptimizeService.OPERATION.equals(operation.operationType)) {
                return promptOptimization.execute(operation, context);
            }
            if (operation.resultId != null) {
                return new ScriptAiOperationExecutionResult(operation.resultType, operation.resultId, List.of());
            }
            if (CharacterPromptSimilarityService.OPERATION.equals(operation.operationType)) {
                return characterSimilarity.analyze(operation, context);
            }
            if ("PROP_SIMPLIFICATION".equals(operation.operationType)) {
                return propSimplification.analyze(operation, context);
            }
            if ("ASSET_NORMALIZATION".equals(operation.operationType)) {
                return workflowService.executeAssetNormalizationOperation(operation, context);
            }
            if ("SCRIPT_GENERATE".equals(operation.operationType)) {
                GenerateScriptRequest request = objectMapper.readValue(
                    operation.redactedInputJson,
                    GenerateScriptRequest.class
                );
                return workflowService.executeGenerateOperation(operation, request, context);
            }
            if ("SCRIPT_REWRITE".equals(operation.operationType)) {
                RewriteScriptRequest request = objectMapper.readValue(
                    operation.redactedInputJson,
                    RewriteScriptRequest.class
                );
                return workflowService.executeRewriteOperation(operation, request, context);
            }
            if (Set.of("SCRIPT_EPISODE_SPLIT", "SCRIPT_EPISODE_SUMMARY", "SCRIPT_EPISODE_ASSETS")
                .contains(operation.operationType)) {
                return workflowService.executeEpisodeRegenerationOperation(operation, context);
            }
            if ("SCOPED_ASSET_REEXTRACTION".equals(operation.operationType)) {
                ScopedAssetReextractionRequest request = objectMapper.readValue(
                    operation.redactedInputJson, ScopedAssetReextractionRequest.class);
                return workflowService.executeScopedAssetReextractionOperation(operation, request, context);
            }
            if ("STORYBOARD_BREAKDOWN".equals(operation.operationType)) {
                StoryboardBreakdownRequest request = objectMapper.readValue(
                    operation.redactedInputJson,
                    StoryboardBreakdownRequest.class
                );
                return workflowService.executeStoryboardOperation(operation, request, context);
            }
            if ("PROMPT_GENERATE".equals(operation.operationType)) {
                GeneratePromptRequest request = objectMapper.readValue(
                    operation.redactedInputJson,
                    GeneratePromptRequest.class
                );
                return workflowService.executePromptOperation(operation, request, context);
            }
            throw new IllegalArgumentException("Unsupported script operation: " + operation.operationType);
        } catch (AiExecutionClaimLostException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("Script operation input cannot be restored.", exception);
        }
    }

    private void markAttempt(AiExecutionContext context, AiInvocationResult<AiTextResponse> invocation) {
        if (invocation == null) {
            return;
        }
        attemptMapper.update(null, new UpdateWrapper<AiExecutionAttemptEntity>()
            .set("provider_contacted", true)
            .set("provider_contacted_at", LocalDateTime.now())
            .set("provider_id", invocation.providerId())
            .set("model_id", invocation.resolvedModelId())
            .set("provider_request_id", invocation.providerRequestId())
            .set("ai_call_log_id", invocation.aiCallLogId())
            .set("transport_outcome", invocation.transportOutcome())
            .set("business_outcome", invocation.businessOutcome())
            .eq("id", context.claim().attemptId()));
    }

    private void markAttempt(AiExecutionContext context, ScriptAiOperationExecutionResult result) {
        if (result.lastInvocation() != null) {
            markAttempt(context, result.lastInvocation());
            return;
        }
        var call = result.lastAgentModelCall();
        if (call == null) return;
        attemptMapper.update(null, new UpdateWrapper<AiExecutionAttemptEntity>()
            .set("provider_contacted", true)
            .set("provider_contacted_at", LocalDateTime.now())
            .set("provider_id", call.providerId())
            .set("model_id", call.modelId())
            .set("provider_request_id", call.providerRequestId())
            .set("ai_call_log_id", call.callLogId())
            .set("transport_outcome", call.transportOutcome())
            .set("business_outcome", call.businessOutcome())
            .eq("id", context.claim().attemptId()));
    }

    private void recordUsageAndCost(AiExecutionContext context, List<WorkflowAgentModelCall> agentModelCalls) {
        if (agentModelCalls.isEmpty()) return;
        LocalDateTime observedAt = LocalDateTime.now();
        AiUsageExtractor extractor = new AiUsageExtractor();
        boolean tokens = tokenPricing(context);
        Set<AiUsageMetric> required = java.util.EnumSet.of(AiUsageMetric.CALL);
        for (var call : AiTextUsage.distinctCalls(agentModelCalls)) {
            AiUsageContext usageContext = new AiUsageContext(context.task().tenantId, context.task().id,
                call.attemptId() == null ? context.claim().attemptId() : call.attemptId(),
                call.callLogId(), call.modelId());
            usageAccountingService.recordIfAbsent(extractor.requestCall(usageContext, observedAt));
            if (tokens && AiTextUsage.complete(call)) {
                extractor.providerTokens(usageContext, call.promptTokens(), call.completionTokens(),
                    call.cachedInputTokens(), call.cacheWriteTokens(), observedAt).forEach(command -> {
                        usageAccountingService.recordIfAbsent(command);
                        required.add(command.metric());
                    });
            }
        }
        AiExecutionCostSummary cost = usageAccountingService.priceExecution(context.task().id, required);
        if (tokens && agentModelCalls.stream().anyMatch(call -> !AiTextUsage.complete(call))) {
            cost = new AiExecutionCostSummary(cost.executionId(), AiUsageCostStatus.INCOMPLETE, cost.totalsByCurrency());
        }
        try {
            executionTaskMapper.update(null, new UpdateWrapper<AiExecutionTaskEntity>()
                .set("usage_cost_status", cost.status().name())
                .set("provider_cost_summary_json", objectMapper.writeValueAsString(cost.totalsByCurrency()))
                .eq("id", context.task().id));
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to persist script operation cost summary.", exception);
        }
    }

    private void settle(
        AiExecutionContext context,
        AiInvocationResult<AiTextResponse> invocation,
        com.antshorttv.workflowagent.run.WorkflowAgentModelCall agentCall,
        AiSettlementOutcome outcome,
        int providerCallCount,
        List<WorkflowAgentModelCall> calls
    ) {
        AiPointReservationEntity reservation = reservationMapper.selectByExecutionId(context.task().id);
        if (reservation == null || !"RESERVED".equals(reservation.status)) {
            return;
        }
        AiPointReservationEntity settled = settlementService.finalizeCumulativeOutcome(
            reservation.id,
            outcome,
            calls.isEmpty() ? Map.of(AiUsageMetric.CALL, BigDecimal.valueOf(providerCallCount)) : AiTextUsage.totals(calls),
            context.claim().attemptId(),
            invocation != null ? invocation.aiCallLogId() : agentCall == null ? null : agentCall.callLogId(),
            "execution:%d:v%d:attempt:%d:%s".formatted(
                context.task().id,
                context.task().executionVersion,
                context.claim().attemptId(),
                outcome.name().toLowerCase()
            )
        );
        executionService.updateSettlementSummary(settled);
    }

    private void settleTerminalFailure(
        AiExecutionContext context,
        WorkflowAgentModelCall agentCall,
        Long callLogId,
        int providerCallCount,
        int maxAttempts,
        List<WorkflowAgentModelCall> calls,
        boolean transportUnknown
    ) {
        AiExecutionAttemptEntity attempt = attemptMapper.selectById(context.claim().attemptId());
        Long failures = attemptMapper.selectCount(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<AiExecutionAttemptEntity>()
            .eq("execution_id", context.task().id).eq("execution_version", context.task().executionVersion)
            .in("status", "FAILED", "TIMED_OUT"));
        if (attempt == null || failures + 1 < maxAttempts) {
            return;
        }
        settle(context, null, agentCall,
            transportUnknown ? AiSettlementOutcome.TRANSPORT_UNKNOWN
                : providerCallCount == 0 ? AiSettlementOutcome.PROVIDER_REJECTION
                : AiSettlementOutcome.PROVIDER_BILLED_FAILURE,
            providerCallCount, calls);
    }

    private void markRunning(ScriptAiOperationEntity operation) {
        operation.status = "RUNNING";
        operation.updatedAt = LocalDateTime.now();
        operationMapper.updateById(operation);
    }

    private void markSucceeded(ScriptAiOperationEntity operation, ScriptAiOperationExecutionResult result) {
        operation.status = "SUCCEEDED";
        operation.resultType = result.resultType();
        operation.resultId = result.resultId();
        operation.completedAt = LocalDateTime.now();
        operation.updatedAt = operation.completedAt;
        operationMapper.updateById(operation);
    }

    private void markFailed(ScriptAiOperationEntity operation, RuntimeException exception) {
        operation.status = "FAILED";
        operation.errorCode = "SCRIPT_OPERATION_FAILED";
        operation.errorMessage = exception.getMessage();
        operation.completedAt = LocalDateTime.now();
        operation.updatedAt = operation.completedAt;
        operationMapper.updateById(operation);
    }

    private void markCanceled(ScriptAiOperationEntity operation) {
        operation.status = "CANCELED";
        operation.completedAt = LocalDateTime.now();
        operation.updatedAt = operation.completedAt;
        operationMapper.updateById(operation);
    }
}

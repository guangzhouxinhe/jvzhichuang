package com.antshorttv.ai;

import com.antshorttv.common.ErrorCode;
import com.antshorttv.execution.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Advances a durable upstream task once; waiting releases the execution worker. */
@Service
public class AsyncImageCoordinator {
    private final AsyncImageTaskStore store;
    private final AiModelRouter router;
    private final AsyncImageHttpClient http;
    private final AiSecretCodec secrets;
    private final AiCallLogWriter logs;
    private final AiExecutionClaimService claims;
    private final ObjectMapper json;
    private final boolean enabled;
    private final String bucket, region, prefix;
    private final Long providerId;

    @org.springframework.beans.factory.annotation.Autowired
    public AsyncImageCoordinator(AsyncImageTaskStore store, AiModelRouter router, AiSecretCodec secrets,
        AiCallLogWriter logs, AiExecutionClaimService claims, ObjectMapper json,
        @Value("${ai.xiong-xiong.async-image.enabled:false}") boolean enabled,
        @Value("${ai.xiong-xiong.async-image.source-bucket:}") String bucket,
        @Value("${ai.xiong-xiong.async-image.source-region:}") String region,
        @Value("${ai.xiong-xiong.async-image.source-prefix:images/}") String prefix,
        @Value("${ai.xiong-xiong.async-image.provider-id:0}") Long providerId) {
        this(store, router, new AsyncImageHttpClient(json), secrets, logs, claims, json, enabled, bucket, region, prefix, providerId);
    }

    AsyncImageCoordinator(AsyncImageTaskStore store, AiModelRouter router, AsyncImageHttpClient http,
        AiSecretCodec secrets, AiCallLogWriter logs, AiExecutionClaimService claims, ObjectMapper json,
        boolean enabled, String bucket, String region, String prefix, Long providerId) {
        this.store=store; this.router=router; this.http=http; this.secrets=secrets; this.logs=logs;
        this.claims=claims; this.json=json; this.enabled=enabled; this.bucket=bucket;
        this.region=region; this.prefix=prefix; this.providerId=providerId;
    }

    public boolean handles(Long executionId, Long modelId) {
        if (store.find(executionId)!=null) return true;
        return enabled && providerId.equals(router.route(modelId,AiCapability.IMAGE).provider().getId());
    }

    public AsyncImageTaskStore.State state(Long executionId) { return store.find(executionId); }

    public AsyncImageTaskStore.State advance(AiExecutionContext context, AiInvocationRequest request) {
        claims.requireActive(context.claim());
        var state=store.find(context.task().id);
        if(state==null) {
            if(!enabled) throw failure("异步生图尚未启用。",null);
            var route=router.route(request.modelId(),AiCapability.IMAGE);
            if(!providerId.equals(route.provider().getId())) throw failure("此服务商未启用异步生图。",null);
            var source=new AsyncImageSource(bucket,region,prefix);
            new AsyncImageProtocol(json).body(route.model().getModelCode(),request.imageRequest());
            String key=secrets.requireDecrypted(route.providerConfig().getApiKeyCipher());
            var snapshot=new AsyncImageTaskStore.Snapshot(route.providerConfig().getBaseUrl(),
                route.providerConfig().getApiKeyCipher(),route.model().getId(),route.provider().getId(),
                route.provider().getCode(),route.model().getModelCode(),source.bucket(),source.region(),source.prefix());
            if(!store.begin(context.task().id,context.claim().attemptId(),snapshot))
                throw new AiExecutionDeferredException("异步任务已由另一执行器受理，请等待状态恢复。");
            // Log before contact so even an uncertain submission retains a billing review identity.
            Long logId=logs.record(new AiInvocationLogRequest(request.toAiContext().withModelId(route.model().getId()),
                route,AiCapability.IMAGE,request.effectiveRequestSummary(),null,"ACCEPTED",null,1L,
                null,null,null,null,null,"UNKNOWN","PENDING"));
            store.attachLog(context.task().id,logId);
            store.correlate(context.task().id);
            claims.requireActive(context.claim());
            try {
                var accepted=http.submit(snapshot.origin(),key,snapshot.modelCode(),request.imageRequest());
                // Save receipt even if the lease expired during HTTP; a new worker must not resubmit.
                store.accept(context.task().id,accepted.taskId(),Instant.ofEpochSecond(accepted.expiresAt()),Instant.now().plusSeconds(3));
                store.correlate(context.task().id);
            } catch(AiGatewayException error) {
                store.fail(context.task().id,error.getMessage());
                throw failure(error.getMessage(),logId);
            }
            throw new AiExecutionDeferredException("图片异步任务已受理，正在生成。");
        }
        if("COMPLETED".equals(state.status())) { store.correlate(state.executionId()); return state; }
        if("SUBMITTING".equals(state.status())) throw failure("上次异步提交结果不明，已暂停重提，请核对网关任务。",state.callLogId());
        if("FAILED".equals(state.status())) throw failure(state.error(),state.callLogId());
        if(state.expiresAt()==null || !Instant.now().isBefore(state.expiresAt())) {
            store.fail(state.executionId(),"异步任务已超过查询期限，请核对供应商结果与费用。");
            throw failure("异步任务已超过查询期限，请核对供应商结果与费用。",state.callLogId());
        }
        if(state.nextPollAt()!=null && Instant.now().isBefore(state.nextPollAt()))
            throw new AiExecutionDeferredException("等待下一次异步图片查询。");
        try {
            var poll=http.poll(state.snapshot().origin(),secrets.requireDecrypted(state.snapshot().keyCipher()),state.taskId());
            if(poll.result()==null || "processing".equals(poll.result().status())) {
                store.defer(state.executionId(),Instant.now().plusSeconds(poll.retryAfterSeconds()));
                throw new AiExecutionDeferredException("图片仍在生成，稍后继续查询同一任务。");
            }
            if("failed".equals(poll.result().status())) throw failure(
                com.antshorttv.storage.SensitiveValueRedactor.redact(poll.result().error()),state.callLogId());
            var canonicalUrls=new java.util.ArrayList<String>();
            for(int i=0;i<poll.result().urls().size();i++) {
                var source=state.snapshot().source();
                String key=source.key(poll.result().urls().get(i),state.taskId(),i);
                canonicalUrls.add("https://"+source.bucket()+".cos."+source.region()+".myqcloud.com/"+key);
            }
            // Persist object identity only; signed query strings expire and may contain credentials.
            store.complete(state.executionId(),json.writeValueAsString(canonicalUrls));
            store.correlate(state.executionId());
            return store.find(state.executionId());
        } catch(AiExecutionDeferredException deferred) { throw deferred; }
        catch(Exception error) {
            String message=error instanceof AiGatewayException ? error.getMessage() : "异步结果校验失败，请核对任务产物。";
            store.fail(state.executionId(),message);
            throw failure(message,state.callLogId());
        }
    }

    public List<String> urls(AsyncImageTaskStore.State state) {
        try { return json.readValue(state.resultJson(),new com.fasterxml.jackson.core.type.TypeReference<List<String>>(){}); }
        catch(Exception error) { throw failure("已保存的异步结果无法读取。",state.callLogId()); }
    }
    private AiGatewayException failure(String message,Long logId) {
        return new AiGatewayException(ErrorCode.AI_PROVIDER_ERROR,message,logId);
    }
}

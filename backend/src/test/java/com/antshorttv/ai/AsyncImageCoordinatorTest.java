package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.antshorttv.execution.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AsyncImageCoordinatorTest {
    @Test void pollsWithOriginalCredentialAndDefersRateLimitWithoutSubmitting() {
        var store=mock(AsyncImageTaskStore.class);var http=mock(AsyncImageHttpClient.class);
        var secrets=mock(AiSecretCodec.class);var router=mock(AiModelRouter.class);
        String id="imgtask_0123456789abcdef0123456789abcdef";
        when(store.find(10L)).thenReturn(new AsyncImageTaskStore.State(10L,20L,"PROCESSING",snapshot(),id,
            Instant.now().plusSeconds(300),Instant.now().minusSeconds(1),null,30L,null));
        when(secrets.requireDecrypted("encrypted")).thenReturn("original-key");
        when(store.remainingGenerationSeconds(10L)).thenReturn(90);
        when(http.poll("http://old-gateway","original-key",id,90)).thenReturn(new AsyncImageHttpClient.Poll(null,45,429));
        var coordinator=new AsyncImageCoordinator(store,router,http,secrets,mock(AiCallLogWriter.class),
            mock(AiExecutionClaimService.class),new ObjectMapper(),true,"changed-123","ap-guangzhou","other/",3L);
        Instant before=Instant.now();
        assertThatThrownBy(()->coordinator.advance(context(),request())).isInstanceOf(AiExecutionDeferredException.class);
        var next=org.mockito.ArgumentCaptor.forClass(Instant.class);
        verify(store).defer(org.mockito.ArgumentMatchers.eq(10L),next.capture());
        assertThat(next.getValue()).isAfterOrEqualTo(before.plusSeconds(45));
        verify(http,never()).submit(anyString(),anyString(),anyString(),any());
        verifyNoInteractions(router);
    }
    @Test void earlyPollDoesNotContactGatewayOrReadCurrentCredentials() {
        var store = mock(AsyncImageTaskStore.class);
        var http = mock(AsyncImageHttpClient.class);
        var router = mock(AiModelRouter.class);
        var snapshot = snapshot();
        when(store.find(10L)).thenReturn(new AsyncImageTaskStore.State(10L,20L,"PROCESSING",snapshot,
            "imgtask_0123456789abcdef0123456789abcdef",Instant.now().plusSeconds(300),Instant.now().plusSeconds(60),null,30L,null));
        var coordinator = new AsyncImageCoordinator(store,router,http,mock(AiSecretCodec.class),
            mock(AiCallLogWriter.class),mock(AiExecutionClaimService.class),new ObjectMapper(), false,"","","",0L);
        assertThatThrownBy(()->coordinator.advance(context(),request())).isInstanceOf(AiExecutionDeferredException.class);
        verifyNoInteractions(http,router);
    }

    @Test void unknownSubmissionCannotBeResubmittedAfterRestart() {
        var store = mock(AsyncImageTaskStore.class);
        var http = mock(AsyncImageHttpClient.class);
        when(store.find(10L)).thenReturn(new AsyncImageTaskStore.State(10L,20L,"SUBMITTING",snapshot(),null,null,null,null,30L,null));
        var coordinator = new AsyncImageCoordinator(store,mock(AiModelRouter.class),http,mock(AiSecretCodec.class),
            mock(AiCallLogWriter.class),mock(AiExecutionClaimService.class),new ObjectMapper(),true,"source-123","ap-guangzhou","images/",3L);
        assertThatThrownBy(()->coordinator.advance(context(),request())).isInstanceOf(AiGatewayException.class);
        verifyNoInteractions(http);
    }

    private AsyncImageTaskStore.Snapshot snapshot() {
        return new AsyncImageTaskStore.Snapshot("http://old-gateway","encrypted",2L,3L,"OpenAI","gpt-image-2","source-123","ap-guangzhou","images/");
    }
    private AiExecutionContext context() {
        var task = new AiExecutionTaskEntity(); task.id=10L;
        return new AiExecutionContext(task,new AiExecutionClaim(10L,21L,"claim",1,"SUBMIT"));
    }
    private AiInvocationRequest request() { return AiInvocationRequest.image().executionId(10L).modelId(2L).businessSceneCode("CHARACTER").build(); }
}

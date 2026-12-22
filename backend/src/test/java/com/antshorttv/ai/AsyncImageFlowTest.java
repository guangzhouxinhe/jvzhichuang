package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.antshorttv.execution.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class AsyncImageFlowTest {
    @Autowired AsyncImageTaskStore store;
    @Autowired AiExecutionService executions;
    @Autowired AiExecutionClaimService claims;
    @Autowired AiCallLogWriter logs;
    @Autowired AiSecretCodec secrets;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test void acceptedTaskCompletesAfterCoordinatorRestartWithOneLogAndOriginalAttempt() {
        String unique=UUID.randomUUID().toString();
        var task=executions.create(new AiExecutionCreateCommand(978001L,978001L,null,"ai_image_generate","IMAGE",
            "AI_IMAGE_TASK",null,978002L,"SUBMIT",unique,unique,true,null));
        var claim=claims.claim(task.id,unique,LocalDateTime.now(),Duration.ofMinutes(10));
        var context=new AiExecutionContext(task,claim);
        var model=new AiModelEntity();model.setId(978002L);model.setModelCode("gpt-image-2");model.setName("test image");
        var provider=new AiProviderEntity();provider.setId(978003L);provider.setCode("OpenAI");
        var config=new AiProviderConfigEntity();config.setBaseUrl("http://gateway");config.setApiKeyCipher(secrets.encrypt("original-key"));
        var router=mock(AiModelRouter.class);when(router.route(978002L,AiCapability.IMAGE)).thenReturn(new AiModelRoute(model,provider,config,null));
        var http=mock(AsyncImageHttpClient.class);
        String id="imgtask_0123456789abcdef0123456789abcdef";
        String url="https://source-123.cos.ap-guangzhou.myqcloud.com/images/"+id+"-0.png";
        when(http.submit(anyString(),anyString(),anyString(),any())).thenReturn(new AsyncImageProtocol.Accepted(id,Instant.now().plusSeconds(600).getEpochSecond()));
        when(http.poll(eq("http://gateway"),eq("original-key"),eq(id),anyInt())).thenReturn(new AsyncImageHttpClient.Poll(new AsyncImageProtocol.Result("completed",List.of(url),null),3,200));
        var request=AiInvocationRequest.image().tenantId(978001L).userId(978001L).modelId(978002L)
            .executionId(task.id).attemptId(claim.attemptId()).executionVersion(1).phase("SUBMIT")
            .businessSceneCode("CHARACTER").imageRequest(new AiImageRequest("sphere",null,null,"1:1",1,List.of())).build();
        var first=new AsyncImageCoordinator(store,router,http,secrets,logs,claims,json,true,"source-123","ap-guangzhou","images/",978003L);
        assertThatThrownBy(()->first.advance(context,request)).isInstanceOf(AiExecutionDeferredException.class);
        var accepted=store.find(task.id);assertThat(accepted.taskId()).isEqualTo(id);
        store.defer(task.id,Instant.now().minusSeconds(1));
        // Changed configuration and disabled new submissions must not redirect an in-flight task.
        var restarted=new AsyncImageCoordinator(store,mock(AiModelRouter.class),http,secrets,logs,claims,json,false,"changed-123","ap-guangzhou","other/",0L);
        var result=restarted.advance(context,request);
        assertThat(restarted.urls(result)).containsExactly(url);
        assertThat(result.attemptId()).isEqualTo(claim.attemptId());
        assertThat(restarted.advance(context,request).callLogId()).isEqualTo(accepted.callLogId());
        assertThat(jdbc.queryForObject("select count(*) from ai_call_log where execution_id=?",Long.class,task.id)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select status from ai_call_log where id=?",String.class,result.callLogId())).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("select external_task_id from ai_execution_attempt where id=?",String.class,claim.attemptId())).isEqualTo(id);
        verify(http,times(1)).submit(anyString(),anyString(),anyString(),any());
        verify(http,times(1)).poll(anyString(),anyString(),anyString(),anyInt());
    }
}

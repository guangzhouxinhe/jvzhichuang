package com.antshorttv.execution;

import static org.assertj.core.api.Assertions.*;
import com.antshorttv.ai.AsyncImageTaskStore;
import java.time.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class AsyncImageAdmissionTest {
    @Autowired AiExecutionService executions;
    @Autowired AiExecutionClaimService claims;
    @Autowired AiConcurrencyConfigService config;
    @Autowired AsyncImageTaskStore images;

    @Test void tenSunburstPredictionsBlockAnEleventhButCanStillPoll() {
        var previous=config.current();
        try {
            config.save(new AiConcurrencySettings(previous.teamTextLimit(),10,previous.teamVideoLimit(),10,
                previous.providerLimit(),previous.textWorkers(),previous.imageWorkers(),previous.videoSubmitWorkers(),previous.videoQueryWorkers()));
            AiExecutionTaskEntity last = null;
            for (int i=0;i<10;i++) {
                last=create(982101L,982102L);
                var claimed=claim(last);
                assertThat(claimed).isNotNull();
                images.begin(last.id,claimed.attemptId(),new AsyncImageTaskStore.Snapshot("https://gptproto.com","cipher",
                    982102L,982103L,"GPTPROTO_IMAGE","gpt-image-2.5-sunburst","source-123","ap-guangzhou",
                    "materials/gptproto-generated/"+last.id+"/"));
                images.accept(last.id,"prediction-"+i,Instant.now().plusSeconds(120),Instant.now());
                claims.defer(last.id,claimed.attemptId(),claimed.claimToken(),"PENDING","poll",LocalDateTime.now().minusSeconds(1),LocalDateTime.now());
            }
            assertThat(claim(create(982101L,982104L))).isNull();
            assertThat(claim(create(982105L,982102L))).isNull();
            assertThat(claim(last)).isNotNull();
        } finally { config.save(previous); }
    }

    @Test void pendingUpstreamImageKeepsQuotaButCanContinuePolling() {
        var previous=config.current();
        try {
            config.save(new AiConcurrencySettings(previous.teamTextLimit(),1,previous.teamVideoLimit(),1,
                previous.providerLimit(),previous.textWorkers(),previous.imageWorkers(),previous.videoSubmitWorkers(),previous.videoQueryWorkers()));
            var first=create(982001L,982002L);
            var claimed=claim(first);assertThat(claimed).isNotNull();
            images.begin(first.id,claimed.attemptId(),new AsyncImageTaskStore.Snapshot("http://gateway","cipher",982002L,
                982003L,"OpenAI","gpt-image-2","source-123","ap-guangzhou","images/"));
            images.accept(first.id,"imgtask_0123456789abcdef0123456789abcdef",Instant.now().plusSeconds(600),Instant.now());
            claims.defer(first.id,claimed.attemptId(),claimed.claimToken(),"PENDING","poll",LocalDateTime.now().minusSeconds(1),LocalDateTime.now());
            assertThat(claim(create(982001L,982004L))).isNull();
            assertThat(claim(create(982005L,982002L))).isNull();
            assertThat(claim(first)).isNotNull();
        } finally {config.save(previous);}
    }
    private AiExecutionTaskEntity create(long tenant,long model) {
        String key=UUID.randomUUID().toString();
        return executions.create(new AiExecutionCreateCommand(tenant,tenant,null,"ai_image_generate","IMAGE",
            "AI_IMAGE_TASK",null,model,"SUBMIT",key,key,true,null));
    }
    private AiExecutionClaim claim(AiExecutionTaskEntity task) {
        return claims.claim(task.id,UUID.randomUUID().toString(),LocalDateTime.now(),Duration.ofMinutes(10));
    }
}

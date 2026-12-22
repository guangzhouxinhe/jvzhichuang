package com.antshorttv.script;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class PromptHistoryTest {
    @Test void exposesOnlyCompletedDraftsInSameBoardAndKeepsInitialAcrossActions() throws Exception {
        var db=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V246__prompt_history.sql")).execute(db);
        var jdbc=new JdbcTemplate(db);
        jdbc.execute("create table app_user(id bigint primary key,nickname varchar(40))");
        jdbc.execute("insert into app_user values(4,'小王'),(5,'小李')");
        jdbc.execute("create table ai_execution_task(id bigint primary key,status varchar(32),claim_token varchar(20),execution_version int,claim_expires_at timestamp)");
        jdbc.execute("insert into ai_execution_task values(9,'RUNNING','current',1,dateadd('MINUTE',5,now()))");
        jdbc.execute("create table storyboard_prompt_optimization(execution_id bigint,tenant_id bigint,candidate longtext)");
        jdbc.execute("insert into storyboard_prompt_optimization values(9,1,null)");
        var json=new ObjectMapper();
        var history=new PromptHistory(jdbc,json);
        var initial=json.readTree("{\"version\":3,\"nodes\":[{\"type\":\"text\",\"text\":\"小王转头\"}]}");
        var result=new PromptRevision.Result(json.readTree("{\"version\":3,\"nodes\":[{\"type\":\"text\",\"text\":\"小王侧头\"}]}"),
            List.of(new PromptRevision.Range(0,4)),List.of(),List.of("克制"),List.of());
        var scope=new PromptHistory.Scope(1L,2L,3L);
        var claim=new com.antshorttv.execution.AiExecutionClaim(9L,1L,"current",1,"SUBMIT");
        history.draft(scope,4L,claim,null,"动作柔和",initial,result);
        assertThat(history.list(scope)).isEmpty();
        jdbc.update("update ai_execution_task set status='SUCCEEDED'");
        assertThatThrownBy(()->history.draft(scope,4L,claim,null,"迟到的请求",initial,result))
            .isInstanceOf(com.antshorttv.execution.AiExecutionClaimLostException.class);
        var first=history.byExecution(scope,9L);
        assertThat(first.author()).isEqualTo("小王");
        assertThat(first.document()).isEqualTo(result.document());
        var action=history.record(scope,5L,new PromptHistory.Action(first.id(),first.document(),"CONFIRM","确认"));
        assertThat(action.initial()).isEqualTo(initial);
        assertThat(action.requirements()).containsExactly("克制");
        assertThat(history.list(scope)).extracting(PromptHistory.Version::author).containsExactly("小李","小王");
        assertThat(history.list(new PromptHistory.Scope(1L,2L,4L))).isEmpty();
        assertThatThrownBy(()->history.require(new PromptHistory.Scope(2L,2L,3L),first.id()))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
    }
}

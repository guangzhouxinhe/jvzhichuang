package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

class VideoSnapshotsTest {
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private AiVideoTaskMapper mapper;
    private static final String ORIGINAL = "{\"prompt\":\"original\"}";

    @BeforeEach void setup() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:"+java.util.UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        jdbc.execute("""
            create table ai_video_task(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,
              provider_code varchar(64),request_snapshot_json longtext,status varchar(32),updated_at timestamp)
            """);
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V244_4__video_task_snapshot.sql")).execute(ds);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        var config = new MybatisConfiguration();
        config.addMapper(AiVideoTaskMapper.class);
        factory.setConfiguration(config);
        mapper = new SqlSessionTemplate(factory.getObject()).getMapper(AiVideoTaskMapper.class);
    }

    private AiVideoTaskEntity create(long tenant,long project) {
        var task = new AiVideoTaskEntity();
        task.tenantId=tenant; task.projectId=project; task.providerCode="GPTPROTO";
        task.requestSnapshotJson=ORIGINAL; task.status="PENDING";
        tx.executeWithoutResult(status -> VideoSnapshots.insert(jdbc,mapper,task));
        return task;
    }

    private String legacy(Long id) {
        return jdbc.queryForObject("select request_snapshot_json from ai_video_task where id=?",String.class,id);
    }

    @Test void splitAndLegacyShareReadsButNeverWriteBackOnPollOrFlagRollback() {
        var old = create(1,2);
        jdbc.update("insert into ai_video_snapshot_rollout values(1,2)");
        var split = create(1,2);
        assertThat(legacy(create(1,3).id)).isEqualTo(ORIGINAL);
        assertThat(legacy(create(2,2).id)).isEqualTo(ORIGINAL);
        assertThat(mapper.snapshots(2L,2L,List.of(split.id))).isEmpty();
        jdbc.update("delete from ai_video_snapshot_rollout");
        assertThat(legacy(create(1,2).id)).isEqualTo(ORIGINAL);
        assertThat(legacy(split.id)).isNull();
        split.requestSnapshotJson=null;
        VideoSnapshots.load(mapper,List.of(old,split));
        assertThat(split.requestSnapshotJson).isEqualTo(ORIGINAL);
        assertThat(old.requestSnapshotJson).isEqualTo(ORIGINAL);
        split.status="GENERATING";
        mapper.update(split,new UpdateWrapper<AiVideoTaskEntity>().eq("id",split.id));
        old.requestSnapshotJson="outgoing only";
        mapper.updateById(old);
        assertThat(legacy(split.id)).isNull();
        assertThat(legacy(old.id)).isEqualTo(ORIGINAL);
        String changed="{\"audioAdapted\":true}";
        for(var id : List.of(old.id,split.id)) {
            tx.executeWithoutResult(s -> VideoSnapshots.replaceLocked(jdbc,id,ORIGINAL,changed));
            assertThatThrownBy(() -> tx.executeWithoutResult(s -> VideoSnapshots.replaceLocked(jdbc,id,ORIGINAL,"stale")))
                .isInstanceOf(IllegalStateException.class);
            assertThat(jdbc.queryForObject("select "+VideoSnapshots.BODY+" from ai_video_task t where id=?",String.class,id))
                .isEqualTo(changed);
        }
        assertThat(legacy(split.id)).isNull();
    }

    @Test void globalRolloutCoversNewProjectsAndRollsBackToExactEntries() {
        jdbc.update("insert into ai_video_snapshot_rollout values(1,30),(0,0)");
        var canary=create(1,30);
        var added=create(2,99);
        assertThat(legacy(canary.id)).isNull();
        assertThat(legacy(added.id)).isNull();
        assertThat(mapper.snapshots(1L,30L,List.of(added.id))).isEmpty();
        jdbc.update("delete from ai_video_snapshot_rollout where tenant_id=0 and project_id=0");
        assertThat(legacy(create(1,30).id)).isNull();
        assertThat(legacy(create(2,99).id)).isEqualTo(ORIGINAL);
        assertThat(legacy(create(2,30).id)).isEqualTo(ORIGINAL);
        added.requestSnapshotJson=null;
        VideoSnapshots.load(mapper,List.of(added));
        assertThat(added.requestSnapshotJson).isEqualTo(ORIGINAL);
    }

    @Test void failedSnapshotInsertRollsBackTaskAndReadFailureDoesNotFallBack() {
        var old=create(1,2);
        jdbc.update("insert into ai_video_snapshot_rollout values(1,2)");
        jdbc.execute("drop table ai_video_task_snapshot");
        assertThatThrownBy(() -> create(1,2)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForObject("select count(*) from ai_video_task",Integer.class)).isOne();
        assertThatThrownBy(() -> VideoSnapshots.load(mapper,List.of(old))).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test void newBodyWinsAndMissingBodyIsNeverRecreated() {
        var old=create(1,2);
        jdbc.update("insert into ai_video_task_snapshot values(?,?)",old.id,"{\"new\":true}");
        VideoSnapshots.load(mapper,List.of(old));
        assertThat(old.requestSnapshotJson).isEqualTo("{\"new\":true}");
        var missing=create(1,2);
        jdbc.update("update ai_video_task set request_snapshot_json=null where id=?",missing.id);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> VideoSnapshots.replaceLocked(jdbc,missing.id,null,ORIGINAL)))
            .isInstanceOf(IllegalStateException.class);
        assertThat(legacy(missing.id)).isNull();
    }

    @Test void onlyCurrentAudioClaimCanMovePhaseAndReplaceSplitBody() {
        jdbc.update("insert into ai_video_snapshot_rollout values(1,2)");
        var video=create(1,2);
        jdbc.execute("alter table ai_video_task add execution_id bigint default 11");
        jdbc.execute("""
            create table ai_execution_task(id bigint,claim_token varchar,phase varchar,status varchar,
              next_run_at timestamp,claim_expires_at timestamp,claimed_at timestamp,heartbeat_at timestamp,
              error_code varchar,error_message varchar,updated_at timestamp)
            """);
        jdbc.execute("create table ai_execution_attempt(id bigint,status varchar,finished_at timestamp)");
        jdbc.update("insert into ai_execution_task(id,claim_token,phase,status) values(11,'current','AUDIO_PREPARE','RUNNING')");
        jdbc.update("insert into ai_execution_attempt values(22,'STARTED',null)");
        String original="""
            {"references":[{"reference":{"mediaType":"AUDIO"},"objectStoragePath":"a"}],
             "audioAdaptation":[{"index":0,"millis":2100,"pad":true}]}
            """;
        jdbc.update("update ai_video_task_snapshot set request_snapshot_json=?",original);
        var derivative=mock(ReferenceAudioDerivative.class);
        when(derivative.prepare(1L,"a",2100,true)).thenReturn("b.wav");
        var handler=new ReferenceAudioPreparation(derivative,jdbc,new com.fasterxml.jackson.databind.ObjectMapper(),
            mock(com.antshorttv.execution.AiExecutionClaimService.class),tx,null,null,null);
        var execution=new com.antshorttv.execution.AiExecutionTaskEntity();
        execution.id=11L; execution.tenantId=1L; execution.businessType="AI_VIDEO_TASK"; execution.businessId=video.id;
        java.util.function.Consumer<String> run=token -> handler.run(new com.antshorttv.execution.AiExecutionContext(execution,
            new com.antshorttv.execution.AiExecutionClaim(11L,22L,token,1,"AUDIO_PREPARE")));
        assertThatThrownBy(() -> run.accept("stale")).isInstanceOf(com.antshorttv.execution.AiExecutionClaimLostException.class);
        VideoSnapshots.load(mapper,List.of(video));
        assertThat(video.requestSnapshotJson).isEqualTo(original);
        run.accept("current");
        VideoSnapshots.load(mapper,List.of(video));
        assertThat(video.requestSnapshotJson).contains("b.wav","audioAdapted").doesNotContain("audioAdaptation");
        assertThat(legacy(video.id)).isNull();
        assertThat(jdbc.queryForObject("select phase from ai_execution_task",String.class)).isEqualTo("VIDEO_SUBMIT");
    }
}

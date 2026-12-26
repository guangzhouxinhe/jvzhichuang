package com.antshorttv.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.security.TenantContext;
import com.antshorttv.common.BusinessException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class RecreationFlowTest {
    @Test void scopeAndDraftConflicts() {
        var source=new DriverManagerDataSource("jdbc:h2:mem:scope;MODE=MySQL;DB_CLOSE_DELAY=-1");
        var db=new JdbcTemplate(source);
        db.execute("create table project(id bigint,tenant_id bigint,status varchar(32),deleted_at datetime)");
        db.execute("create table script_episode(tenant_id bigint,project_id bigint,episode_no int)");
        db.execute("""
            create table storyboard(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,episode_no int,
            shot_no int,storyboard_no int,visual_description text,dialogue text,duration_seconds int,video_prompt text,
            status varchar(32),created_by bigint,created_at datetime,updated_at datetime)
            """);
        db.execute("create table video_decomposition_batch(id bigint,tenant_id bigint,name varchar(100),model_id bigint,deleted_at datetime)");
        db.execute("""
            create table video_decomposition_episode(id bigint,batch_id bigint,tenant_id bigint,project_id bigint,
            status varchar(32),draft_version int,error_message varchar(100),retryable boolean,created_at datetime,
            duration_seconds int,storage_path varchar(200),updated_at datetime)
            """);
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V259__viral_recreation.sql")).execute(source);
        db.update("insert into project values(3,1,'ACTIVE',null),(5,1,'ACTIVE',null),(6,2,'ACTIVE',null)");
        db.update("insert into script_episode values(1,3,6)");
        db.update("insert into video_decomposition_batch values(1,1,'sample',2,null,true)");
        db.update("insert into video_decomposition_episode values(9,1,1,3,'SUCCEEDED',1,null,false,now(),2,'source',now(),true)");
        db.update("""
            insert into viral_recreation_task(id,tenant_id,project_id,created_by,request_id,text_model_id,image_model_id,video_model_id)
            values(9,1,3,7,'test',1,2,3)
            """);
        db.update("""
            insert into viral_recreation_shot(tenant_id,project_id,task_id,shot_no,start_ms,end_ms,observation,prompt,dialogue)
            values(1,3,9,1,0,2000,'original','a','')
            """);
        var guard=mock(ProjectPermissionGuard.class);
        when(guard.require(anyLong(),anyLong(),anyString())).thenAnswer(i->new TenantContext(7L,i.getArgument(0),8L,"MEMBER"));
        var api=new RecreationController(db,guard,null,null,null,null,null,null,null);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        var req=new MockHttpServletRequest();
        req.addHeader("X-Tenant-Id","2");
        assertThatThrownBy(()->api.detail(6,9,req)).isInstanceOf(BusinessException.class);
        req.removeHeader("X-Tenant-Id");
        req.addHeader("X-Tenant-Id","1");
        var edit=new RecreationController.Edit(1,"new","voice",null,null,null);
        assertThatThrownBy(()->tx.execute(s->api.edit(5,9,1,edit,req))).isInstanceOf(BusinessException.class);
        tx.execute(s->api.edit(3,9,1,edit,req));
        assertThatThrownBy(()->tx.execute(s->api.edit(3,9,1,edit,req))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->tx.execute(s->api.confirm(3,9,new RecreationController.Version(1),req))).isInstanceOf(BusinessException.class);
        assertThat(db.queryForObject("select count(*) from storyboard",Integer.class)).isZero();
        tx.execute(s->api.confirm(3,9,new RecreationController.Version(2),req));
        assertThatThrownBy(()->tx.execute(s->api.confirm(3,9,new RecreationController.Version(3),req))).isInstanceOf(BusinessException.class);
        assertThat(db.queryForObject("select episode_no from storyboard where video_prompt='new' and visual_description='original'",Integer.class)).isEqualTo(7);
    }
    @Test void migrationAndDraft() {
        var source=new DriverManagerDataSource("jdbc:h2:mem:recreation;MODE=MySQL;DB_CLOSE_DELAY=-1");
        var db=new JdbcTemplate(source);
        db.execute("create table video_decomposition_batch(id bigint primary key)");
        db.execute("create table video_decomposition_episode(id bigint primary key)");
        db.update("insert into video_decomposition_episode values(1)");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V259__viral_recreation.sql")).execute(source);
        assertThat(db.queryForObject("select recreation from video_decomposition_episode",Boolean.class)).isFalse();
        var ep=new VideoDecompositionEpisodeEntity();
        ep.setId(9L);ep.setProjectId(3L);ep.setTenantId(1L);ep.setDurationSeconds(new BigDecimal("2.00"));
        String raw="""
            [{"startMs":0,"endMs":1200,"observation":"商品","prompt":"{{product}}","dialogue":""},
             {"startMs":1200,"endMs":2000,"observation":"特写","prompt":"推进","dialogue":"台词"}]
            """;
        var result=RecreationAnalysis.normalize(raw,ep);
        RecreationAnalysis.persist(db,ep,result.normalizedJson());
        assertThat(ep.getDraftVersion()).isEqualTo(1);
        assertThat(db.queryForList("select shot_no from viral_recreation_shot where tenant_id=1 and project_id=3 order by shot_no",Integer.class))
            .containsExactly(1,2);
        for(String invalid:List.of(raw.replace("2000","2001"),raw.replace("product","other"),
            raw.replace("1200,\"endMs\"","900,\"endMs\""),raw.replace("特写","data:image/png;base64,AA"),"[]","null"))
            assertThatThrownBy(()->RecreationAnalysis.normalize(invalid,ep)).isInstanceOf(VideoAnalysisParseException.class);
        assertThatThrownBy(()->RecreationAnalysis.persist(db,ep,result.normalizedJson()))
            .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
    }
    @Test void mergeTwoDifferentShots(@TempDir Path dir) throws Exception {
        var json=new ObjectMapper();
        var processor=new VideoTailClipProcessor("ffmpeg","ffprobe",Duration.ofSeconds(30),json);
        processor.run(List.of("ffmpeg","-v","error","-f","lavfi","-i","color=red:s=160x240:d=1",
            "-f","lavfi","-i","sine=frequency=440:duration=1","-c:v","libx264","-c:a","aac",dir.resolve("0.mp4").toString()));
        processor.run(List.of("ffmpeg","-v","error","-f","lavfi","-i","color=blue:s=240x160:d=2",
            "-c:v","libx264",dir.resolve("1.mp4").toString()));
        var exporter=new RecreationExport(null,null,null,json,"ffmpeg","ffprobe");
        Path out=exporter.merge(dir,2);
        var info=processor.probe(out);
        assertThat(info.durationSeconds().doubleValue()).isCloseTo(3.0,within(.15));
        assertThat(info.hasAudio()).isTrue();
        for(int index=0;index<2;index++){
            var pixel=processor.run(List.of("ffmpeg","-v","error","-ss",index==0?"0.5":"2","-i",out.toString(),
                "-vf","crop=2:2","-frames:v","1","-pix_fmt","rgb24","-f","rawvideo","pipe:1"));
            assertThat(pixel[index*2]&255).isGreaterThan(220);
        }
    }
}

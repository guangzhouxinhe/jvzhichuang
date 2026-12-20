package com.antshorttv.avatar;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class VideoSnapshotProtectionTest {
    @Test void deletedUnknownAndMissingSnapshotsProtectAssetsUntilResolved() {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:protected;MODE=MySQL;DB_CLOSE_DELAY=-1");
        var jdbc=new JdbcTemplate(ds);
        var pool=new ArkAssetPool(jdbc,new DataSourceTransactionManager(ds),null,new ObjectMapper(),null,"test","",false);
        jdbc.execute("create table ai_video_task(id bigint primary key,status varchar(32),external_status varchar(32),deleted_at timestamp,request_snapshot_json longtext)");
        jdbc.execute("create table ai_video_task_snapshot(task_id bigint primary key,request_snapshot_json longtext not null)");
        jdbc.update("insert into ai_video_task values(1,'FAILED','QUERY_UNKNOWN',now(),null)");
        assertThat(pool.protectedByVideoSnapshot("other")).isTrue();
        jdbc.update("insert into ai_video_task_snapshot values(1,?)","{\"references\":[{\"providerAssetId\":\"asset://a\"}]}");
        assertThat(pool.protectedByVideoSnapshot("a")).isTrue();
        assertThat(pool.protectedByVideoSnapshot("other")).isFalse();
        jdbc.update("update ai_video_task set external_status='REJECTED'");
        assertThat(pool.protectedByVideoSnapshot("a")).isFalse();
        jdbc.update("insert into ai_video_task values(2,'PENDING',null,null,?)","{\"references\":[{\"providerAssetId\":\"b\"}]}");
        assertThat(pool.protectedByVideoSnapshot("b")).isTrue();
    }
}

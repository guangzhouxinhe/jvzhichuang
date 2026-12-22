package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;

class MemberAiSettingsTest {
    @Test void overridesAreSparseAndLocal() {
        var db = new DriverManagerDataSource("jdbc:h2:mem:member;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        new JdbcTemplate(db).execute("create table ai_voice_task(id bigint)");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V245__member_ai.sql")).execute(db);
        var settings = new MemberAiSettings(new JdbcTemplate(db));
        settings.put(1L,2L,3L,new MemberAiSettings.Choice(null,null,7L,null,"V2"));
        settings.put(1L,2L,4L,new MemberAiSettings.Choice(9L,null,null,null,null));
        assertThat(settings.get(1L,2L,3L).model("VIDEO")).isEqualTo(7L);
        assertThat(settings.get(1L,2L,4L).model("VIDEO")).isNull();
        assertThat(settings.get(1L,4L,3L).skill()).isNull();
        assertThat(settings.get(2L,2L,3L).skill()).isNull();
        settings.put(1L,2L,3L,MemberAiSettings.EMPTY);
        assertThat(settings.get(1L,2L,3L)).isEqualTo(MemberAiSettings.EMPTY);
    }
}

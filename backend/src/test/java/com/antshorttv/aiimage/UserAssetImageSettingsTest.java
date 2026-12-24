package com.antshorttv.aiimage;

import com.antshorttv.ai.AiModelRouter;
import com.antshorttv.authsession.AuthenticatedUser;
import com.antshorttv.security.CurrentPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserAssetImageSettingsTest {
    @Test void settingsBelongOnlyToAuthenticatedUser() {
        var db = new DriverManagerDataSource("jdbc:h2:mem:personalImages;MODE=MySQL;DB_CLOSE_DELAY=-1");
        var jdbc = new JdbcTemplate(db);
        jdbc.execute("create table ai_image_task(id bigint)");
        jdbc.execute("create table asset_image_batch(id bigint)");
        jdbc.execute("create table ai_model(id bigint,name varchar,service_type varchar,status varchar,sort int)");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V249__asset_gpt_image_options.sql")).execute(db);
        var principal = mock(CurrentPrincipal.class);
        var api = new UserAssetImageSettingsController(principal, jdbc, mock(AiModelRouter.class));
        var first = new AuthenticatedUser(1L,null,null,null);
        var second = new AuthenticatedUser(2L,null,null,null);
        when(principal.require()).thenReturn(first);
        var selected = new UserAssetImageSettingsController.Settings(null,"9:16","4K","high");
        api.save(selected);
        when(principal.require()).thenReturn(second);
        assertEquals("STANDARD", api.get().data().settings().resolution());
        api.save(new UserAssetImageSettingsController.Settings(null,"1:1","2K","low"));
        when(principal.require()).thenReturn(first);
        assertEquals(selected, api.get().data().settings());
        api.save(new UserAssetImageSettingsController.Settings(null,"ASSET","STANDARD","auto"));
        assertEquals(2, jdbc.queryForObject("select count(*) from user_asset_image_settings", Integer.class));
    }
}

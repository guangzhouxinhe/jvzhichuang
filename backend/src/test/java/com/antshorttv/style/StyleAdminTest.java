package com.antshorttv.style;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.antshorttv.common.BusinessException;
import com.antshorttv.platform.PlatformPermissionGuard;
import com.antshorttv.project.ProjectEntity;
import com.antshorttv.storage.ObjectStorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
@Transactional
class StyleAdminTest {
    @MockBean ObjectStorageService storage;
    @MockBean PlatformPermissionGuard guard;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AssetArtStyleService art;
    @Autowired StyleLibraryService library;
    @Autowired org.springframework.jdbc.core.JdbcTemplate db;
    static final String URL = "/api/platform/styles";

    @Test void deniesNonAdmins() throws Exception {
        doThrow(new BusinessException(com.antshorttv.common.ErrorCode.FORBIDDEN, "拒绝")).when(guard).requireAdministrator();
        mvc.perform(get(URL + "/864621266010645040")).andExpect(status().isForbidden());
        mvc.perform(delete(URL + "/864621266010645040")).andExpect(status().isForbidden());
        mvc.perform(multipart(URL).param("name", "test")).andExpect(status().isForbidden());
        verifyNoInteractions(storage);
    }

    @Test void newRevisionNeverChangesExistingSelection() throws Exception {
        var old = library.list(null, null).get(0);
        db.update("""
            insert into project (tenant_id,owner_id,name,code,status,created_by,created_at,updated_at,
                visual_style_version,visual_style_code,visual_style)
            values (7,1,'快照测试','STYLE_OLD','ACTIVE',1,now(),now(),'V2',?,?)
            """, old.externalId(), old.name());
        var id = db.queryForObject("select id from project where code='STYLE_OLD'", Long.class);
        var snapshot = art.snapshot(7L, id);
        assertThat(art.rules(snapshot,"CHARACTER")).contains("皮肤微孔").doesNotContain("金属粗糙度");
        assertThat(art.rules(snapshot,"STORYBOARD")).isEmpty();
        var project = new ProjectEntity();
        art.configure(project, "V2", old.externalId(), null);
        mvc.perform(get(URL + "/" + old.externalId())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.character").isNotEmpty());
        var response = mvc.perform(multipart(URL).param("previous", old.externalId())
            .param("name", "新写实").param("category", "测试分类")
            .param("common", "通用").param("character", "脸部").param("scene", "布景").param("prop", "器物"))
            .andExpect(status().isOk()).andReturn().getResponse();
        String code = json.readTree(response.getContentAsByteArray()).at("/data/externalId").asText();
        assertThat(code).isNotBlank().isNotEqualTo(old.externalId());
        assertThat(library.list("测试分类", null).get(0).imageUrl()).isEqualTo(old.imageUrl());
        assertThat(library.image(old.externalId())).isNotBlank();
        mvc.perform(get(URL + "/" + code)).andExpect(jsonPath("$.data.projectCount").value(1));
        mvc.perform(get("/api/style-library/v2")).andExpect(jsonPath("$.data[0].name").value("新写实"));
        art.configure(project, "V2", old.externalId(), null);
        assertThat(project.visualStyle).isEqualTo(old.name());
        assertThatThrownBy(() -> art.configure(new ProjectEntity(), "V2", old.externalId(), null))
            .isInstanceOf(BusinessException.class);
        mvc.perform(delete(URL + "/" + code)).andExpect(status().isOk());
        assertThat(art.snapshot(7L, id)).isEqualTo(snapshot);
        mvc.perform(delete(URL + "/" + code)).andExpect(status().isBadRequest());
        assertThat(library.categories()).doesNotContain("测试分类");
        assertThatThrownBy(() -> art.configure(new ProjectEntity(), "V2", code, null))
            .isInstanceOf(BusinessException.class);
    }

    @Test void failedEditsDoNotHideThePriorCard() throws Exception {
        var old = library.list(null, null).get(0);
        mvc.perform(multipart(URL).param("previous",old.externalId()).param("name","真人都市电影")
            .param("category","测试").param("common","通用").param("scene","场景")
            .param("prop","道具").param("character","角色")).andExpect(status().isBadRequest());
        assertThat(library.detail(old.id()).name()).isEqualTo(old.name());
    }

    @Test void uploadsValidatedPoster() throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(16, 9, BufferedImage.TYPE_INT_RGB), "png", out);
        mvc.perform(multipart(URL).file(new MockMultipartFile("poster", "test.png", "image/png", out.toByteArray()))
            .param("name", "新海报").param("category", "测试分类").param("common", "通用")
            .param("character", "角色").param("scene", "背景").param("prop", "物件"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.imageWidth").value(16));
        verify(storage).uploadOriginal(startsWith("style-library/public/"), any(byte[].class), eq("image/jpeg"));
    }
}

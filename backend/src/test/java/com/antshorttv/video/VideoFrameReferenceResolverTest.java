package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.antshorttv.common.BusinessException;
import com.antshorttv.script.StoryboardPromptCompiler;
import com.antshorttv.storage.ObjectStorageService;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class VideoFrameReferenceResolverTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired VideoTaskReferenceResolver resolver;
    @MockBean ObjectStorageService storage;

    @BeforeEach
    void seed() {
        when(storage.modelAccessUrl(anyString(), any(Duration.class)))
            .thenAnswer(call -> "https://media.example/" + call.getArgument(0));
        jdbc.update("""
            insert into storyboard (id,tenant_id,project_id,episode_no,shot_no,visual_description,status,created_by,created_at,updated_at)
            values (98701,98702,98703,7,9,'Frame source','DRAFT',1,now(),now())
            """);
        jdbc.update("""
            insert into ai_image_result (id,tenant_id,project_id,target_type,target_id,image_url,storage_path,
              mime_type,width,height,file_size,is_selected,status,created_at,updated_at)
            values (98704,98702,98703,'VIDEO_FRAME',98701,'/frame/display','frames/original.png',
              'image/png',720,1280,1000,false,'ACTIVE',now(),now())
            """);
        jdbc.update("""
            insert into video_frame_capture (image_result_id,tenant_id,project_id,source_video_result_id,
              storyboard_id,frame_time_seconds,session_token,created_by,created_at)
            values (98704,98702,98703,98705,98701,2.5,'reference-frame-test',1,now())
            """);
    }

    private List<VideoTaskReferenceResolver.ResolvedReference> resolve(long tenant, long project, String media) {
        return resolver.resolve(tenant, project, List.of(new StoryboardPromptCompiler.Reference(
            media, 1, "图片1", "reference_image", "VIDEO_FRAME", 98704L,
            null, null, null, "Saved frame", 0)));
    }

    @Test
    void keepsCapturedFrameIdentityAfterSourceVideoSelectionChanges() {
        jdbc.update("""
            insert into ai_video_task (id,tenant_id,project_id,storyboard_id,provider_code,model,prompt,
                duration_seconds,aspect_ratio,status,created_by,created_at,updated_at)
            values (98706,98702,98703,98701,'mock','mock','source',5,'16:9','SUCCEEDED',1,now(),now())
            """);
        for (long id : List.of(98705L, 98707L)) {
            jdbc.update("""
                insert into ai_video_result (id,tenant_id,project_id,task_id,storyboard_id,video_url,storage_path,
                    duration_seconds,is_selected,status,created_at,updated_at)
                values (?,98702,98703,98706,98701,'/video',?,5,?,'ACTIVE',now(),now())
                """, id, "videos/" + id + ".mp4", id == 98705L);
        }
        var before = resolve(98702, 98703, "IMAGE").get(0);
        jdbc.update("update ai_video_result set is_selected=(id=98707) where storyboard_id=98701");
        var after = resolve(98702, 98703, "IMAGE").get(0);
        assertThat(after.reference().sourceId()).isEqualTo(98704L);
        assertThat(after.objectStoragePath()).isEqualTo(before.objectStoragePath()).isEqualTo("frames/original.png");
        assertThat(after.providerUrl()).isEqualTo(before.providerUrl());
        assertThat(jdbc.queryForObject("select source_video_result_id from video_frame_capture where image_result_id=98704", Long.class))
            .isEqualTo(98705L);
    }

    @Test
    void resolvesSavedFrameOriginalWithoutRequiringCurrentVideoSelection() {
        var result = resolve(98702, 98703, "IMAGE").get(0);
        assertThat(result.objectStoragePath()).isEqualTo("frames/original.png");
        assertThat(result.providerUrl()).isEqualTo("https://media.example/frames/original.png");
        assertThat(result.browserDisplayUrl()).isEqualTo("/frame/display");
        assertThat(result.width()).isEqualTo(720);
        assertThat(result.reference().sourceId()).isEqualTo(98704L);
    }

    @Test
    void rejectsWrongTenantProjectTypeAndInactiveFrame() {
        assertThatThrownBy(() -> resolve(123, 98703, "IMAGE")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> resolve(98702, 123, "IMAGE")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> resolve(98702, 98703, "AUDIO")).isInstanceOf(BusinessException.class);
        jdbc.update("update ai_image_result set status='DELETED' where id=98704");
        assertThatThrownBy(() -> resolve(98702, 98703, "IMAGE")).isInstanceOf(BusinessException.class);
    }

    @Test
    void preservesActiveFrameFromRetiredSourceStoryboard() {
        jdbc.update("update storyboard set deleted_at=now() where id=98701");
        assertThat(resolve(98702, 98703, "IMAGE").get(0).reference().sourceId()).isEqualTo(98704L);
        jdbc.update("update ai_image_result set status='DELETED' where id=98704");
        assertThatThrownBy(() -> resolve(98702, 98703, "IMAGE")).isInstanceOf(BusinessException.class);
    }
}

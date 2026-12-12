package com.antshorttv.material;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class StoryboardVideoFrameControllerTest {
    @Test void fixesMediaScopeToFramesEvenWhenCallerRequestsOtherAssets() throws Exception {
        var service = mock(ProjectAssetLibraryService.class);
        var mvc = MockMvcBuilders.standaloneSetup(new StoryboardVideoFrameController(service)).build();
        mvc.perform(get("/api/projects/12/storyboard-video-frames").header("X-Tenant-Id", "7")
            .param("episodeNo", "3").param("shotNo", "2").param("sourceVideoResultId", "91")
            .param("mediaType", "AUDIO").param("category", "ALL").param("current", "2").param("pageSize", "20"))
            .andExpect(status().isOk());
        verify(service).list(7L, 12L, "IMAGE", "VIDEO_FRAME", 3, null, 2, 20, 2, 91L);
    }
}

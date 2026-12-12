package com.antshorttv.video;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class VideoContinuationRunControllerTest {
    @Test
    void routesScopedRunRequestsAndReturnsOnlyPublicProgress() throws Exception {
        var service = mock(VideoContinuationRunService.class);
        var status = new VideoContinuationRunService.Status(7L, 2, "PAUSED", BigDecimal.TEN,
            BigDecimal.ZERO, 99L, true, List.of(), true, true);
        when(service.status(1L, 2L, 7L)).thenReturn(status);
        when(service.latest(1L, 2L, 2)).thenReturn(status);
        when(service.resolveConflict(1L, 2L, 7L, 9L, 8L, false)).thenReturn(status);
        when(service.control(1L, 2L, 7L, VideoContinuationRunService.Action.PAUSE)).thenReturn(status);
        when(service.start(eq(1L), eq(2L), eq(2), eq(BigDecimal.TEN), anyList(), anyList())).thenReturn(7L);
        when(service.preview(eq(1L), eq(2L), eq(2), anyList(), anyList())).thenReturn(
            new VideoContinuationRunService.Preview(BigDecimal.TEN, BigDecimal.ZERO, false, List.of()));
        var mvc = MockMvcBuilders.standaloneSetup(new VideoContinuationRunController(service)).build();
        mvc.perform(get("/api/projects/2/video-continuation/runs/availability").header("X-Tenant-Id", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.available").value(false))
            .andExpect(jsonPath("$.data.canStart").value(false));
        mvc.perform(post("/api/projects/2/video-continuation/runs/preview").header("X-Tenant-Id", "1")
            .contentType("application/json").content("{\"episodeNo\":2,\"choices\":[],\"requests\":[]}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalPoints").value(10))
            .andExpect(jsonPath("$.data.sufficient").value(false));
        mvc.perform(get("/api/projects/2/video-continuation/runs/latest").param("episodeNo", "2").header("X-Tenant-Id", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(7));
        mvc.perform(post("/api/projects/2/video-continuation/runs/7/conflicts/9").header("X-Tenant-Id", "1")
            .contentType("application/json").content("{\"confirmedSelection\":8,\"acceptCandidate\":false}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAUSED"));
        mvc.perform(post("/api/projects/2/video-continuation/runs/7/conflicts/9").header("X-Tenant-Id", "1")
            .contentType("application/json").content("{\"confirmedSelection\":8}"))
            .andExpect(status().isBadRequest());
        mvc.perform(get("/api/projects/2/video-continuation/runs/7").header("X-Tenant-Id", "1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PAUSED"))
            .andExpect(jsonPath("$.data.snapshotJson").doesNotExist());
        mvc.perform(post("/api/projects/2/video-continuation/runs/7/control").header("X-Tenant-Id", "1")
            .contentType("application/json").content("{\"action\":\"PAUSE\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(7));
        mvc.perform(post("/api/projects/2/video-continuation/runs").header("X-Tenant-Id", "1")
            .contentType("application/json").content("{\"episodeNo\":2,\"budget\":10,\"choices\":[],\"requests\":[]}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(7));
        mvc.perform(post("/api/projects/2/video-continuation/runs/7/control").header("X-Tenant-Id", "1")
            .contentType("application/json").content("{\"action\":\"RETRY\"}"))
            .andExpect(status().isBadRequest());
        verify(service).control(1L, 2L, 7L, VideoContinuationRunService.Action.PAUSE);
    }
}

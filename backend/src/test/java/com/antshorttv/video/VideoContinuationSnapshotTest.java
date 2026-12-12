package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class VideoContinuationSnapshotTest {
    @Test
    void deduplicatesExistingTailInPlaceAndRejectsTotalDurationOverflow() throws Exception {
        var json = new ObjectMapper();
        var enhancement = mock(VideoContinuationReferences.class);
        var model = new com.antshorttv.ai.AiModelEntity();
        model.setId(99L);
        model.setConfigJson("""
            {"videoGeneration":{"duration":{"min":4,"max":15},"resolutions":["720p"],
            "image":{"maxCount":0},"audio":{"maxCount":0},
            "video":{"maxCount":2,"formats":["mp4"],"maxBytes":10000,
            "minDimension":256,"maxDimension":2048,"minAspectRatio":0.4,"maxAspectRatio":2.5,
            "minPixels":100000,"maxPixels":2000000,"minDurationSeconds":2,"maxDurationSeconds":10,
            "minFps":24,"maxFps":60,"maxTotalDurationSeconds":4}}}
            """);
        var originalTail = video(6, 1, "VISIBLE", "2");
        var ordinary = video(7, 2, "VISIBLE", "2");
        var requiredTail = video(6, 3, "CONTINUATION", "2");
        var configuration = new VideoContinuationSettingsService.Settings(true, 4L, false);
        var clip = new VideoTailClipRepository.Ready(5L, 6L, 4L, "materials/1/2/tail.mp4", false);
        var base = json.createObjectNode().put("modelId", 99).put("compiledPrompt", "Use 视频1 then 视频2")
            .put("duration", 5).put("resolution", "720p");
        base.set("references", json.valueToTree(List.of(originalTail, ordinary)));
        when(enhancement.append(eq(1L), eq(2L), eq(3L), anyList(), eq(configuration)))
            .thenReturn(new VideoContinuationReferences.Augmentation(List.of(originalTail, ordinary, requiredTail), clip));
        var composer = new VideoContinuationSnapshot(json, enhancement, new SeedanceVideoRequestValidator(json));
        var result = composer.bind(1L, 2L, 3L, model, base, configuration);
        assertThat(result.path("references").size()).isEqualTo(2);
        assertThat(result.path("references").get(0).path("reference").path("sourceId").asLong()).isEqualTo(6);
        assertThat(result.path("references").get(1).path("reference").path("sourceId").asLong()).isEqualTo(7);
        assertThat(result.path("compiledPrompt").asText()).contains("Use 视频1 as");
        when(enhancement.append(eq(1L), eq(2L), eq(3L), anyList(), eq(configuration)))
            .thenReturn(new VideoContinuationReferences.Augmentation(List.of(video(7, 1, "VISIBLE", "3"), requiredTail), clip));
        assertThatThrownBy(() -> composer.bind(1L, 2L, 3L, model, base, configuration))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
    }

    private VideoTaskReferenceResolver.ResolvedReference video(long id, int index, String role, String duration) {
        var ref = new com.antshorttv.script.StoryboardPromptCompiler.Reference("VIDEO", index, "Video" + index,
            "reference_video", "VIDEO_MATERIAL", id, null, null, null, "Video", index, role, false);
        return new VideoTaskReferenceResolver.ResolvedReference(ref, "Video", "materials/1/2/" + id,
            "https://example.test/" + id, "mp4", 100L, 720, 1280, new java.math.BigDecimal(duration),
            new java.math.BigDecimal("25"));
    }

    @Test
    void appendsFrozenDependencyWithoutMutatingBaseOrRecompilingPrompt() {
        var json = new ObjectMapper();
        var enhancement = mock(VideoContinuationReferences.class);
        var validator = mock(SeedanceVideoRequestValidator.class);
        var model = new com.antshorttv.ai.AiModelEntity();
        model.setId(99L);
        var base = json.createObjectNode().put("modelId", 99).put("compiledPrompt", "Frozen action")
            .put("duration", 5).put("billingDurationSeconds", 5).put("resolution", "720p")
            .put("ratio", "9:16").put("textOnly", true);
        base.putArray("references");
        var configuration = new VideoContinuationSettingsService.Settings(true, 4L, false);
        var clip = new VideoTailClipRepository.Ready(5L, 6L, 4L, "materials/1/2/tail.mp4", false);
        var ref = new com.antshorttv.script.StoryboardPromptCompiler.Reference("VIDEO", 1, "Video1",
            "reference_video", "VIDEO_MATERIAL", 6L, null, null, null, "Tail", 0, "CONTINUATION", false);
        var resolved = new VideoTaskReferenceResolver.ResolvedReference(ref, "Tail", clip.objectKey(),
            "https://example.test/tail", "mp4", 100L, 720, 1280, new java.math.BigDecimal("2"), null);
        when(enhancement.append(1L, 2L, 3L, List.of(), configuration))
            .thenReturn(new VideoContinuationReferences.Augmentation(List.of(resolved), clip));
        var result = new VideoContinuationSnapshot(json, enhancement, validator)
            .bind(1L, 2L, 3L, model, base, configuration);
        assertThat(result.path("compiledPrompt").asText()).startsWith("Frozen action").contains("视频1");
        assertThat(result.path("references").size()).isEqualTo(1);
        assertThat(result.path("continuation").path("sourceResultId").asLong()).isEqualTo(4);
        assertThat(result.path("textOnly").asBoolean()).isFalse();
        assertThat(result.path("ratio").asText()).isEqualTo("9:16");
        assertThat(base.path("references").isEmpty()).isTrue();
        assertThat(base.path("compiledPrompt").asText()).isEqualTo("Frozen action");
        verify(validator).validate(model, 5, "720p", List.of(resolved));
        assertThatThrownBy(() -> new VideoContinuationSnapshot(json, enhancement, validator)
            .bind(1L, 2L, 3L, model, result, configuration)).isInstanceOf(IllegalArgumentException.class);
        model.setId(100L);
        assertThatThrownBy(() -> new VideoContinuationSnapshot(json, enhancement, validator)
            .bind(1L, 2L, 3L, model, base, configuration)).isInstanceOf(IllegalArgumentException.class);
    }
}

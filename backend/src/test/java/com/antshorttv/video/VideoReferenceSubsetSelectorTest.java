package com.antshorttv.video;

import static org.assertj.core.api.Assertions.assertThat;

import com.antshorttv.script.StoryboardPromptCompiler;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class VideoReferenceSubsetSelectorTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void preservesAttachmentNumberingWhenRolePriorityDiffersFromDocumentOrder() throws Exception {
        var firstImage = resolved("IMAGE", 41L, "SUPPORTING", 0, true, null);
        var secondImage = resolved("IMAGE", 42L, "MAIN", 1, true, null);
        var selection = new VideoReferenceSubsetSelector().select(List.of(firstImage, secondImage),
            json.readTree("{\"image\":{\"maxCount\":2}}"));
        assertThat(selection.kept()).extracting(item -> item.reference().sourceId())
            .containsExactly(41L, 42L);
        assertThat(selection.kept()).extracting(item -> item.reference().compiledLabel())
            .containsExactly("IMAGE1", "IMAGE2");
    }

    @Test
    void rejectsDroppingInlineReferencesAtModelLimits() throws Exception {
        for (String media : List.of("IMAGE", "VIDEO", "AUDIO")) {
            var explicit = resolved(media, 45L, null, 2, false, new BigDecimal("3"));
            var constraints = json.readTree("{\"" + media.toLowerCase() + "\":{\"maxCount\":0}}");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> {
                var selection = new VideoReferenceSubsetSelector().select(List.of(explicit), constraints);
                ReferenceAudioPlan.prepare(selection.kept(), constraints.path("audio"));
            })
                .isInstanceOf(com.antshorttv.common.BusinessException.class)
                .hasMessageContaining("ref-45");
        }
    }

    @Test
    void rejectsDroppingInlineTimedMediaButAllowsDeduplication() throws Exception {
        var video = resolved("VIDEO", 45L, null, 2, false, new BigDecimal("3"));
        var constraints = json.readTree("""
            {"video":{"maxTotalDurationSeconds":2},
             "audio":{"maxCount":10,"minDurationSeconds":2,"maxDurationSeconds":30,"maxTotalDurationSeconds":3}}
            """);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            new VideoReferenceSubsetSelector().select(List.of(video), constraints))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        var audio = new VideoReferenceSubsetSelector().select(List.of(
            resolved("AUDIO", 45L, null, 2, false, new BigDecimal("3")),
            resolved("AUDIO", 46L, null, 3, false, new BigDecimal("3"))), constraints);
        assertThat(audio.kept()).hasSize(2);
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            ReferenceAudioPlan.prepare(audio.kept(), constraints.path("audio")))
            .isInstanceOf(com.antshorttv.common.BusinessException.class)
            .hasMessageContaining("累计音频时长");
        var image = resolved("IMAGE", 45L, null, 2, false, null);
        var selection = new VideoReferenceSubsetSelector().select(List.of(image, image),
            json.readTree("{\"image\":{\"maxCount\":1}}"));
        assertThat(selection.kept()).containsExactly(image);
        assertThat(selection.omitted()).singleElement().satisfies(item ->
            assertThat(item.reason()).isEqualTo("DUPLICATE_MEDIA"));
    }

    @Test
    void rejectsCombinedContinuationAndBoundVideoOverflow() throws Exception {
        var required = resolved("VIDEO", 42L, "CONTINUATION", 99, false, new BigDecimal("2"));
        var optional = resolved("VIDEO", 20L, "MAIN", 0, true, new BigDecimal("5"));
        var constraints = json.readTree("{\"video\":{\"maxCount\":1,\"maxTotalDurationSeconds\":5}}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            new VideoReferenceSubsetSelector().select(List.of(optional, required), constraints))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
    }

    @Test
    void rejectsLimitsThatWouldDiscardRequiredContinuation() throws Exception {
        var required = resolved("VIDEO", 42L, "CONTINUATION", 0, false, new BigDecimal("2"));
        for (String rules : List.of("{\"video\":{\"maxCount\":0}}",
            "{\"video\":{\"maxTotalDurationSeconds\":1}}")) {
            var constraints = json.readTree(rules);
            org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new VideoReferenceSubsetSelector().select(List.of(required), constraints))
                .isInstanceOf(com.antshorttv.common.BusinessException.class);
        }
    }

    @Test
    void rejectsFormalImageOverflowInsteadOfLeavingDanglingPromptLabels() throws Exception {
        var references = List.of(
            resolved("IMAGE", 4L, "TRANSITION", 3, true, null),
            resolved("VIDEO", 20L, null, 4, false, new BigDecimal("5")),
            resolved("IMAGE", 1L, "MAIN", 0, true, null),
            resolved("IMAGE", 2L, "VISIBLE", 0, true, null),
            resolved("IMAGE", 3L, "SUPPORTING", 1, true, null),
            resolved("IMAGE", 1L, "MAIN", 8, true, null),
            resolved("AUDIO", 30L, null, 5, false, new BigDecimal("4")));
        var constraints = json.readTree("""
            {"image":{"maxCount":2},"video":{"maxCount":1,"maxTotalDurationSeconds":10},
             "audio":{"maxCount":1,"maxTotalDurationSeconds":10}}
            """);

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            new VideoReferenceSubsetSelector().select(references, constraints))
            .isInstanceOf(com.antshorttv.common.BusinessException.class)
            .hasMessageContaining("ref-3");
    }

    private VideoTaskReferenceResolver.ResolvedReference resolved(
        String mediaType,
        Long sourceId,
        String role,
        int sortOrder,
        boolean formal,
        BigDecimal duration
    ) {
        var reference = new StoryboardPromptCompiler.Reference(
            mediaType, sortOrder + 1, mediaType + (sortOrder + 1),
            "reference_" + mediaType.toLowerCase(),
            mediaType + "_MATERIAL", sourceId, null,
            formal ? "CHARACTER" : null, formal ? sourceId : null,
            "ref-" + sourceId, sortOrder, role, formal);
        return new VideoTaskReferenceResolver.ResolvedReference(
            reference, "ref-" + sourceId, "/" + sourceId,
            "https://cdn/" + sourceId, mediaType.equals("AUDIO") ? "mp3" : "png",
            100L, 720, 1280, duration, null);
    }
}

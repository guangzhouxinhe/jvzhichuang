package com.antshorttv.video;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.List;
import org.junit.jupiter.api.Test;

class VideoContinuationReferencesTest {
    @Test
    void frozenConfigurationDoesNotReadOrOverwriteCurrentShotSettings() {
        var settings = mock(VideoContinuationSettingsService.class);
        var sources = mock(VideoContinuationSourceService.class);
        var clips = mock(VideoTailClipRepository.class);
        var resolver = mock(VideoTaskReferenceResolver.class);
        var frozen = new VideoContinuationSettingsService.Settings(true, 4L, true);
        var clip = new VideoTailClipRepository.Ready(5L, 6L, 4L, "materials/1/2/tail.mp4", true);
        when(clips.readyFor(1L, 2L, 3L, 4L, true)).thenReturn(clip);
        when(resolver.resolve(eq(1L), eq(2L), anyList())).thenReturn(List.of(reference(6L, 1, "CONTINUATION")));
        var enhancement = new VideoContinuationReferences(settings, sources, clips, resolver, true);
        var result = enhancement.append(1L, 2L, 3L, List.of(), frozen);
        assertThat(result.clip()).isEqualTo(clip);
        assertThat(result.references()).extracting(value -> value.reference().sourceId()).containsExactly(6L);
        verify(sources).require(1L, 2L, 3L, 4L);
        verifyNoInteractions(settings);
        assertThat(new VideoContinuationReferences(settings, sources, clips, resolver, false)
            .append(1L, 2L, 3L, List.of(), new VideoContinuationSettingsService.Settings(false, null, false))
            .clip()).isNull();
        assertThatThrownBy(() -> new VideoContinuationReferences(settings, sources, clips, resolver, false)
            .append(1L, 2L, 3L, List.of(), frozen)).isInstanceOf(com.antshorttv.common.BusinessException.class);
    }

    @Test
    void restoresOriginalVideoLabelsAfterPrioritySelectionAndRejectsDroppedVideos() {
        var ordinary = reference(9L, 1, "VISIBLE");
        var tail = reference(6L, 2, "CONTINUATION");
        var clip = new VideoTailClipRepository.Ready(5L, 6L, 4L, "materials/1/2/tail.mp4", false);
        var augmentation = new VideoContinuationReferences.Augmentation(List.of(ordinary, tail), clip);
        var selected = augmentation.selectedReferences(List.of(tail, ordinary));
        assertThat(selected).containsExactly(ordinary, tail);
        assertThat(augmentation.prompt("Use 视频1", selected)).contains("Use 视频1", "Use 视频2 as");
        assertThatThrownBy(() -> augmentation.selectedReferences(List.of(tail)))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
    }

    @Test
    void sameTailAlreadyReferencedKeepsItsOriginalVideoPositionAfterDeduplication() {
        var originalTail = reference(6L, 1, "VISIBLE");
        var ordinary = reference(9L, 2, "VISIBLE");
        var requiredTail = reference(6L, 3, "CONTINUATION");
        var clip = new VideoTailClipRepository.Ready(5L, 6L, 4L, "materials/1/2/tail.mp4", false);
        var augmentation = new VideoContinuationReferences.Augmentation(List.of(originalTail, ordinary, requiredTail), clip);
        assertThat(augmentation.selectedReferences(List.of(ordinary, requiredTail))).containsExactly(requiredTail, ordinary);
        assertThat(new VideoContinuationReferences.Augmentation(List.of(originalTail, ordinary), null)
            .selectedReferences(List.of(ordinary))).containsExactly(ordinary);
    }

    @Test
    void continuationInstructionUsesFinalAttachmentPosition() {
        var clip = new VideoTailClipRepository.Ready(5L, 6L, 4L, "materials/1/2/video-clips/tail.mp4", false);
        var ordinary = reference(9L, 1, "VISIBLE");
        var tail = reference(6L, 2, "CONTINUATION");
        var augmentation = new VideoContinuationReferences.Augmentation(List.of(ordinary, tail), clip);
        assertThat(augmentation.prompt("original", List.of(tail, ordinary))).contains("视频1");
        assertThat(augmentation.prompt("original", List.of(ordinary, tail))).contains("视频2");
        assertThatThrownBy(() -> augmentation.prompt("original", List.of(ordinary)))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
    }

    private VideoTaskReferenceResolver.ResolvedReference reference(Long id, int index, String role) {
        var ref = new com.antshorttv.script.StoryboardPromptCompiler.Reference("VIDEO", index, "视频" + index,
            "reference_video", "VIDEO_MATERIAL", id, null, null, null, "Video", index, role, false);
        return new VideoTaskReferenceResolver.ResolvedReference(ref, "Video", "materials/1/2/" + id,
            "https://example.test/" + id, "mp4", 123L, 720, 1280, new java.math.BigDecimal("2"), null);
    }

    @Test
    void legacyModelRejectsEnabledContinuationBeforeResolvingMedia() {
        var settings = mock(VideoContinuationSettingsService.class);
        var sources = mock(VideoContinuationSourceService.class);
        var clips = mock(VideoTailClipRepository.class);
        var resolver = mock(VideoTaskReferenceResolver.class);
        when(settings.get(1L, 2L, 3L)).thenReturn(new VideoContinuationSettingsService.Settings(true, 4L, false));
        assertThatThrownBy(() -> new VideoContinuationReferences(settings, sources, clips, resolver, true)
            .requireLegacyCompatible(1L, 2L, 3L)).isInstanceOf(com.antshorttv.common.BusinessException.class);
        verifyNoInteractions(sources, clips, resolver);
    }

    @Test
    void disabledSettingLeavesReferencesUntouched() {
        var settings = mock(VideoContinuationSettingsService.class);
        var sources = mock(VideoContinuationSourceService.class);
        var clips = mock(VideoTailClipRepository.class);
        var resolver = mock(VideoTaskReferenceResolver.class);
        when(settings.get(1L, 2L, 3L)).thenReturn(new VideoContinuationSettingsService.Settings(false, null, false));
        var result = new VideoContinuationReferences(settings, sources, clips, resolver, true)
            .append(1L, 2L, 3L, List.of());
        assertThat(result.references()).isEmpty();
        assertThat(result.prompt("original", result.references())).isEqualTo("original");
        assertThat(result.clip()).isNull();
        verifyNoInteractions(sources, clips, resolver);
    }

    @Test
    void enabledButUnpreparedCannotFallBackToIndependentGeneration() {
        var settings = mock(VideoContinuationSettingsService.class);
        var sources = mock(VideoContinuationSourceService.class);
        var clips = mock(VideoTailClipRepository.class);
        var resolver = mock(VideoTaskReferenceResolver.class);
        when(settings.get(1L, 2L, 3L)).thenReturn(new VideoContinuationSettingsService.Settings(true, 4L, false));
        assertThatThrownBy(() -> new VideoContinuationReferences(settings, sources, clips, resolver, true)
            .append(1L, 2L, 3L, List.of())).isInstanceOf(com.antshorttv.common.BusinessException.class);
        verify(clips).readyFor(1L, 2L, 3L, 4L, false);
        verifyNoInteractions(resolver);
    }

    @Test
    void readyClipIsResolvedAsRequiredVideoAndFrozen() {
        var settings = mock(VideoContinuationSettingsService.class);
        var sources = mock(VideoContinuationSourceService.class);
        var clips = mock(VideoTailClipRepository.class);
        var resolver = mock(VideoTaskReferenceResolver.class);
        when(settings.get(1L, 2L, 3L)).thenReturn(new VideoContinuationSettingsService.Settings(true, 4L, false));
        var clip = new VideoTailClipRepository.Ready(5L, 6L, 4L, "materials/1/2/video-clips/tail.mp4", false);
        when(clips.readyFor(1L, 2L, 3L, 4L, false)).thenReturn(clip);
        when(resolver.resolve(eq(1L), eq(2L), anyList())).thenAnswer(call -> {
            List<com.antshorttv.script.StoryboardPromptCompiler.Reference> refs = call.getArgument(2);
            var ref = refs.get(0);
            assertThat(ref.sourceType()).isEqualTo("VIDEO_MATERIAL");
            assertThat(ref.sourceId()).isEqualTo(6L);
            assertThat(ref.bindingRole()).isEqualTo("CONTINUATION");
            return List.of(new VideoTaskReferenceResolver.ResolvedReference(ref, "Tail", clip.objectKey(),
                "https://example.test/signed", "mp4", 123L, 640, 480, new java.math.BigDecimal("2"), null));
        });
        var result = new VideoContinuationReferences(settings, sources, clips, resolver, true)
            .append(1L, 2L, 3L, List.of());
        assertThat(result.references()).hasSize(1);
        assertThat(result.clip()).isEqualTo(clip);
        assertThat(result.prompt("original", result.references())).startsWith("original").contains("continue", "repeat");
    }
}

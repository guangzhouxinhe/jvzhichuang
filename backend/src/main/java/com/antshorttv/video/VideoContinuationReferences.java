package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.script.StoryboardPromptCompiler;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class VideoContinuationReferences {
    private final VideoContinuationSettingsService settings;
    private final VideoContinuationSourceService sources;
    private final VideoTailClipRepository clips;
    private final VideoTaskReferenceResolver resolver;
    private final boolean enabled;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private ContinuationTailAssets tailAssets;

    VideoContinuationReferences(VideoContinuationSettingsService settings, VideoContinuationSourceService sources,
        VideoTailClipRepository clips, VideoTaskReferenceResolver resolver,
        @Value("${ai.video-continuation.enabled:false}") boolean enabled) {
        this.settings = settings;
        this.sources = sources;
        this.clips = clips;
        this.resolver = resolver;
        this.enabled = enabled;
    }

    void requireLegacyCompatible(Long tenantId, Long projectId, Long storyboardId) {
        if (settings.get(tenantId, projectId, storyboardId).enabled())
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Selected model does not support continuation video references.");
    }

    Augmentation append(Long tenantId, Long projectId, Long storyboardId,
        List<VideoTaskReferenceResolver.ResolvedReference> existing) {
        return append(tenantId, projectId, storyboardId, existing, settings.get(tenantId, projectId, storyboardId));
    }

    Augmentation append(Long tenantId, Long projectId, Long storyboardId,
        List<VideoTaskReferenceResolver.ResolvedReference> existing,
        VideoContinuationSettingsService.Settings configuration) {
        if (!configuration.enabled()) return new Augmentation(existing, null);
        if (!enabled) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Video continuation is disabled.");
        sources.require(tenantId, projectId, storyboardId, configuration.sourceResultId());
        var clip = clips.readyFor(tenantId, projectId, storyboardId, configuration.sourceResultId(), configuration.keepAudio());
        if (clip == null) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Prepare the continuation clip before generating.");
        int index = existing.stream().filter(value -> "VIDEO".equals(value.reference().mediaType()))
            .mapToInt(value -> value.reference().mediaIndex()).max().orElse(0) + 1;
        var reference = new StoryboardPromptCompiler.Reference("VIDEO", index, "Video" + index,
            "reference_video", "VIDEO_MATERIAL", clip.materialId(), null, null, null,
            "Previous shot tail", existing.size(), "CONTINUATION", false);
        var references = new ArrayList<>(existing);
        for(var r:resolver.resolve(tenantId, projectId, List.of(reference))) {
            var tail=tailAssets==null?null:tailAssets.require(tenantId,projectId,clip);
            references.add(tail==null?r:new VideoTaskReferenceResolver.ResolvedReference(r.reference(),r.displayName(),r.objectStoragePath(),r.providerUrl(),r.format(),r.fileSize(),r.width(),r.height(),r.durationSeconds(),r.fps(),r.browserDisplayUrl(),tail.providerId(),tail.id(),tail.generation(),tail.providerProject(),tail.scope()));
        }
        return new Augmentation(List.copyOf(references), clip);
    }

    record Augmentation(List<VideoTaskReferenceResolver.ResolvedReference> references, VideoTailClipRepository.Ready clip) {
        List<VideoTaskReferenceResolver.ResolvedReference> selectedReferences(
            List<VideoTaskReferenceResolver.ResolvedReference> selected) {
            if (clip == null) return selected;
            var ordered = new ArrayList<VideoTaskReferenceResolver.ResolvedReference>();
            // Preserve compiled video labels even when the mandatory tail wins priority selection.
            for (var original : references.stream().filter(value -> "VIDEO".equals(value.reference().mediaType()))
                .sorted(java.util.Comparator.comparingInt(value -> value.reference().mediaIndex())).toList()) {
                var retained = selected.stream().filter(value -> sameVideo(original.reference(), value.reference()))
                    .findFirst().orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR,
                        "Continuation and existing video references exceed model limits. Remove a video reference before generating."));
                if (!ordered.contains(retained)) ordered.add(retained);
            }
            var videos = ordered.iterator();
            return selected.stream().map(value -> "VIDEO".equals(value.reference().mediaType()) ? videos.next() : value).toList();
        }

        private boolean sameVideo(StoryboardPromptCompiler.Reference left, StoryboardPromptCompiler.Reference right) {
            return "VIDEO".equals(right.mediaType()) && left.sourceType().equals(right.sourceType())
                && java.util.Objects.equals(left.sourceId(), right.sourceId())
                && java.util.Objects.equals(left.variantId(), right.variantId());
        }

        String prompt(String original, List<VideoTaskReferenceResolver.ResolvedReference> selected) {
            if (clip == null) return original;
            int index = 0;
            for (var item : selected) {
                var reference = item.reference();
                if (!"VIDEO".equals(reference.mediaType())) continue;
                index++;
                if ("VIDEO_MATERIAL".equals(reference.sourceType()) && reference.sourceId() != null
                    && clip.materialId() == reference.sourceId()) {
                    return original + "\nUse 视频" + index + " as the previous-shot tail reference to continue from its ending state. "
                        + "Follow the current shot action; do not repeat the reference action.";
                }
            }
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Required continuation video is missing.");
        }
    }
}

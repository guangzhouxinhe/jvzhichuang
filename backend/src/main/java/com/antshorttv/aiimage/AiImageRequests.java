package com.antshorttv.aiimage;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

record CreateAiImageTaskRequest(
    @NotBlank String taskType,
    @NotBlank String targetType,
    @NotNull Long targetId,
    Long modelId,
    @NotBlank @Size(max = 10000) String prompt,
    @Size(max = 3000) String negativePrompt,
    List<String> referenceImages,
    String aspectRatio,
    @NotNull @Min(1) @Max(4) Integer imageCount,
    String style,
    String quality,
    String seed,
    Boolean usePrimaryReference,
    List<Long> uploadedReferenceIds,
    GptImageOptions gptOptions
) {
    CreateAiImageTaskRequest(String taskType, String targetType, Long targetId, Long modelId, String prompt,
        String negativePrompt, List<String> referenceImages, String aspectRatio, Integer imageCount,
        String style, String quality, String seed) {
        this(taskType, targetType, targetId, modelId, prompt, negativePrompt, referenceImages, aspectRatio,
            imageCount, style, quality, seed, null, null, null);
    }
}

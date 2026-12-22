package com.antshorttv.script;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

record GenerateScriptRequest(
    @Size(max = 100) String title,
    @NotBlank @Size(max = 5000) String storyIdea,
    @NotBlank @Size(max = 50) String genre,
    @Min(1) @Max(200) Integer episodeCount,
    @Min(15) @Max(600) Integer duration,
    @Size(max = 1000) String mainCharacter,
    @Size(max = 500) String styleRequirement,
    @Size(max = 5000) String referenceContent
) {
}


record RewriteScriptRequest(
    @NotBlank @Size(max = 32) String rewriteType,
    @Size(max = 1000) String requirement,
    @Size(max = 32) String outputLength
) {
}

record SaveScriptRequest(
    @Size(max = 100) String title,
    @NotBlank @Size(max = 200000) String content,
    @Size(max = 32) String status
) {
}

record SaveEpisodeSummaryRequest(
    @NotBlank @Size(max = 20000) String summary,
    @NotNull @Size(min = 2, max = 5) java.util.List<@NotBlank @Size(max = 1000) String> highlights,
    @Size(max = 2000) String endingHook,
    @NotNull Boolean overwrite
) {
}

record RegenerateEpisodeSummaryRequest(@NotNull Boolean overwrite) {
}

record UpdateScriptElementRequest(
    @NotBlank @Size(max = 100) String name,
    @Size(max = 32) String roleType,
    @Size(max = 32) String gender,
    @Size(max = 32) String ageRange,
    @Size(max = 200) String identity,
    java.util.List<@Size(max = 50) String> personality,
    @Size(max = 500) String appearance,
    @Size(max = 32) String sceneType,
    @Size(max = 100) String atmosphere,
    @Size(max = 1000) String description,
    @Size(max = 300) String visualStyle,
    @Size(max = 32) String propType,
    @Size(max = 500) String plotFunction,
    @Size(max = 200) String relatedCharacter,
    @Size(max = 5000) String prompt,
    @Size(max = 32) String status
) {
}

record StoryboardBreakdownRequest(
    @NotNull Long episodeId,
    Boolean overwriteMaterials,
    Boolean overwritePrompts,
    StoryboardOptions options
) {
    StoryboardBreakdownRequest(Long episodeId, Boolean overwriteMaterials, Boolean overwritePrompts) {
        this(episodeId,overwriteMaterials,overwritePrompts,null);
    }
    StoryboardBreakdownRequest(Long episodeId, Boolean overwriteMaterials) {
        this(episodeId, overwriteMaterials, false);
    }
    StoryboardBreakdownRequest(Long episodeId) {
        this(episodeId, false);
    }
}

record ScopedAssetReextractionRequest(
    @NotBlank @Size(max = 16) String targetType,
    @NotBlank @Size(max = 24) String promptPolicy
) {
}

record StoryboardOptions(String skill, Long textModelId, Long videoModelId, Integer maxSeconds, Long scriptVersionId,
                         String revision) {}

record CreateStoryboardBatchRequest(
    @NotNull @Size(min = 1, max = 200) java.util.List<@NotNull Long> episodeIds,
    StoryboardOptions options
) {
    CreateStoryboardBatchRequest(java.util.List<Long> episodeIds) { this(episodeIds,null); }
}

record SaveStoryboardRequest(
    @Min(1) @Max(200) Integer episodeNo,
    @Min(1) @Max(9999) Integer shotNo,
    @Min(1) @Max(9999) Integer storyboardNo,
    @Size(max = 50) String sceneNo,
    @Size(max = 50) String shotType,
    @NotBlank @Size(max = 5000) String visualDescription,
    @Size(max = 500) String characters,
    @Size(max = 5000) String actions,
    @Size(max = 5000) String dialogue,
    @Size(max = 200) String scene,
    @Size(max = 500) String props,
    @Size(max = 200) String mood,
    @Min(1) @Max(600) Integer durationSeconds,
    @Size(max = 5000) String imagePrompt,
    @Size(max = 5000) String videoPrompt,
    com.fasterxml.jackson.databind.JsonNode promptDocument,
    @Size(max = 32) String status
) {
}

record InsertStoryboardRequest(
    @jakarta.validation.constraints.NotNull Long anchorStoryboardId,
    @NotBlank String insertPosition,
    @jakarta.validation.Valid @jakarta.validation.constraints.NotNull SaveStoryboardRequest values,
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    Boolean copyAssetBindings
) {
    InsertStoryboardRequest(Long anchorStoryboardId, String insertPosition, SaveStoryboardRequest values) {
        this(anchorStoryboardId, insertPosition, values, null);
    }
}

record MoveStoryboardRequest(
    @Min(1) @Max(9999) Integer shotNo
) {
}

record GeneratePromptRequest(
    @NotBlank @Size(max = 32) String targetType,
    Long targetId
) {
}

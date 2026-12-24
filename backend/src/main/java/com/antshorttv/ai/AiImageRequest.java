package com.antshorttv.ai;

import java.util.List;

public record AiImageRequest(
    String prompt,
    String negativePrompt,
    String size,
    String aspectRatio,
    Integer count,
    List<String> referenceImages,
    String quality,
    String outputFormat,
    @com.fasterxml.jackson.annotation.JsonIgnore int timeoutSeconds
) {
    public AiImageRequest(String prompt,String negativePrompt,String size,String aspectRatio,Integer count,List<String> referenceImages,String quality,String outputFormat) {
        this(prompt,negativePrompt,size,aspectRatio,count,referenceImages,quality,outputFormat,ImageGenerationTimeout.SECONDS);
    }
    public AiImageRequest(String prompt,String negativePrompt,String size,String aspectRatio,Integer count,List<String> referenceImages) {
        this(prompt,negativePrompt,size,aspectRatio,count,referenceImages,null,null);
    }
}

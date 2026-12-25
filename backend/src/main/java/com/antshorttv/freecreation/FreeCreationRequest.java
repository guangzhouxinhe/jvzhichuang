package com.antshorttv.freecreation;

import java.util.List;
import java.util.Map;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

public record FreeCreationRequest(
    @Size(max=100) String requestId,
    @NotNull @Pattern(regexp="IMAGE|VIDEO") String mediaType,
    @NotNull @Positive Long modelId,
    @NotBlank String prompt,
    Map<String,Object> parameters,
    @Valid @Size(max=50) List<@NotNull Reference> references,
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    @Valid Canvas canvas
) {
    public FreeCreationRequest(String requestId,String mediaType,Long modelId,String prompt,Map<String,Object> parameters,List<Reference> references) {
        this(requestId,mediaType,modelId,prompt,parameters,references,null);
    }
    public record Canvas(@NotNull @Positive Long id,@NotBlank @Size(max=128) String nodeId) {}
    public record Reference(@NotNull @Pattern(regexp="IMAGE|VIDEO|AUDIO") String kind,
        @Size(max=200) String uploadSessionToken, @Positive Long referenceId,
        @Valid ProjectImage projectImage,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
        @Positive Long canvasAssetId) {
        public Reference(String kind,String uploadSessionToken,Long referenceId,ProjectImage projectImage) {
            this(kind,uploadSessionToken,referenceId,projectImage,null);
        }
        public Reference(String kind, String uploadSessionToken, Long referenceId) {
            this(kind,uploadSessionToken,referenceId,null);
        }
    }
    public record ProjectImage(@NotNull @Positive Long projectId, @NotNull @Positive Long resultId) {}
}

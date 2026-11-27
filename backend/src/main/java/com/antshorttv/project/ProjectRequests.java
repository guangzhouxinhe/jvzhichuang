package com.antshorttv.project;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

record CreateProjectRequest(
    @NotBlank @Size(max = 200) String name,
    @NotBlank @Size(max = 50) String code,
    String description,
    String coverUrl,
    String coverSource,
    @NotNull Long ownerId,
    LocalDate startDate,
    LocalDate endDate,
    String aspectRatio,
    String videoResolution,
    Boolean videoGenerateAudio,
    Boolean videoWatermark,
    String fileFormat,
    String scriptType,
    String breakdownStrength,
    String visualStyle,
    String visualStyleVersion,
    String visualStyleCode,
    @Size(max = 200) String scriptName,
    String initialScriptContent,
    String storyboardSkillVersion,
    String assetExtractionSkillCode
) {
    CreateProjectRequest(String name,
    String code,
    String description,
    String coverUrl,
    String coverSource,
    Long ownerId,
    LocalDate startDate,
    LocalDate endDate,
    String aspectRatio,
    String videoResolution,
    Boolean videoGenerateAudio,
    Boolean videoWatermark,
    String fileFormat,
    String scriptType,
    String breakdownStrength,
    String visualStyle,
    String visualStyleVersion,
    String visualStyleCode,
    String scriptName,
    String initialScriptContent,
    String storyboardSkillVersion) {
        this(name, code, description, coverUrl, coverSource, ownerId, startDate, endDate, aspectRatio, videoResolution, videoGenerateAudio, videoWatermark, fileFormat, scriptType, breakdownStrength, visualStyle, visualStyleVersion, visualStyleCode, scriptName, initialScriptContent, storyboardSkillVersion, null);
    }
}

record UpdateProjectRequest(
    @NotBlank @Size(max = 200) String name,
    String description,
    String coverUrl,
    String coverSource,
    LocalDate startDate,
    LocalDate endDate,
    String aspectRatio,
    String videoResolution,
    Boolean videoGenerateAudio,
    Boolean videoWatermark,
    String fileFormat,
    String scriptType,
    String breakdownStrength,
    String visualStyle,
    String visualStyleVersion,
    String visualStyleCode,
    String initialScriptContent,
    Boolean clearCover,
    String storyboardSkillVersion,
    String assetExtractionSkillCode
) {
    UpdateProjectRequest(String name,
    String description,
    String coverUrl,
    String coverSource,
    LocalDate startDate,
    LocalDate endDate,
    String aspectRatio,
    String videoResolution,
    Boolean videoGenerateAudio,
    Boolean videoWatermark,
    String fileFormat,
    String scriptType,
    String breakdownStrength,
    String visualStyle,
    String visualStyleVersion,
    String visualStyleCode,
    String initialScriptContent,
    Boolean clearCover) {
        this(name, description, coverUrl, coverSource, startDate, endDate, aspectRatio, videoResolution, videoGenerateAudio, videoWatermark, fileFormat, scriptType, breakdownStrength, visualStyle, visualStyleVersion, visualStyleCode, initialScriptContent, clearCover, null, null);
    }
}

record UpdateProjectStatusRequest(
    @NotBlank String status
) {
}

record UpdateProjectOwnerRequest(
    @NotNull Long ownerId
) {
}

record AddProjectMemberRequest(
    @NotNull Long userId,
    Long roleId
) {
}

record UpdateProjectMemberRoleRequest(
    @NotNull Long roleId
) {
}

record CreateProjectRoleRequest(
    @NotBlank @Size(max = 50) String code,
    @NotBlank @Size(max = 100) String name,
    @Size(max = 500) String description,
    List<String> permissionCodes
) {
}

record UpdateProjectRoleRequest(
    @NotBlank @Size(max = 100) String name,
    @Size(max = 500) String description,
    String status,
    List<String> permissionCodes
) {
}

record UpdateProjectRolePermissionsRequest(
    List<String> permissionCodes
) {
}

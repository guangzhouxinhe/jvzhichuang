package com.antshorttv.script;

import com.antshorttv.storage.LocalImageUploadService;
import com.antshorttv.project.ProjectProductionAdmission;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AssetVisualUploadService {
    private final AssetVisualVariantService variants;
    private final AssetNormalizationGuard normalization;
    private final LocalImageUploadService uploads;
    private final JdbcTemplate jdbc;

    public AssetVisualUploadService(AssetVisualVariantService variants, AssetNormalizationGuard normalization,
        LocalImageUploadService uploads, JdbcTemplate jdbc) {
        this.variants = variants;
        this.normalization = normalization;
        this.uploads = uploads;
        this.jdbc = jdbc;
    }

    @Transactional
    public AssetVisualVariantService.VariantResponse bind(
        Long tenantId, Long projectId, Long variantId, Long userId, String sessionToken
    ) {
        ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
        normalization.requireReady(tenantId, projectId);
        variants.requireUploadTarget(tenantId, projectId, variantId);
        var image = uploads.storeUpload(tenantId, projectId, "VISUAL_VARIANT", variantId, userId, sessionToken);
        return variants.bindUploadedImage(tenantId, projectId, variantId, image.getId(), image.getImageUrl());
    }

    @Transactional
    public UploadedReference reference(Long tenantId, Long projectId, Long variantId, Long userId, String sessionToken) {
        ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
        normalization.requireReady(tenantId, projectId);
        variants.requireUploadTarget(tenantId, projectId, variantId);
        var image = uploads.storeUpload(tenantId, projectId, "VISUAL_VARIANT_REFERENCE", variantId, userId, sessionToken);
        return new UploadedReference(image.getId(), image.getThumbnailUrl());
    }

    public record UploadedReference(Long id, String thumbnailUrl) {}
}

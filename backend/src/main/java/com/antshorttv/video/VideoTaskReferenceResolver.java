package com.antshorttv.video;

import com.antshorttv.avatar.ArkAssetPool;
import com.antshorttv.avatar.ArkImageSourceIdentity;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.script.StoryboardPromptCompiler;
import com.antshorttv.video.ModelAccessibleVideoUrlResolver;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class VideoTaskReferenceResolver {
    private final JdbcTemplate jdbc;
    private final ModelAccessibleVideoUrlResolver accessibleUrlResolver;
    private final ArkImageSourceIdentity imageSources;
    private final ArkAssetPool assetPool;

    public VideoTaskReferenceResolver(JdbcTemplate jdbc, ModelAccessibleVideoUrlResolver accessibleUrlResolver, ArkImageSourceIdentity imageSources, ArkAssetPool assetPool) {
        this.jdbc = jdbc;
        this.accessibleUrlResolver = accessibleUrlResolver;
        this.imageSources = imageSources;
        this.assetPool = assetPool;
    }

    public List<ResolvedReference> resolve(Long tenantId, Long projectId, List<StoryboardPromptCompiler.Reference> references) {
        ArrayList<ResolvedReference> resolved = new ArrayList<ResolvedReference>();
        for (StoryboardPromptCompiler.Reference reference : references) {
            resolved.add(this.resolveOne(tenantId, projectId, reference));
        }
        return List.copyOf(resolved);
    }

    private ResolvedReference resolveOne(Long tenantId, Long projectId, StoryboardPromptCompiler.Reference reference) {
        Map<String, Object> row = switch (reference.sourceType()) {
            case "ASSET_VISUAL_VARIANT" -> this.imageVariant(tenantId, projectId, reference.sourceId());
            case "STORYBOARD_FIRST_FRAME" -> this.storyboardFirstFrame(tenantId, projectId, reference.sourceId());
            case "VIDEO_FRAME" -> this.videoFrame(tenantId, projectId, reference);
            case "PROJECT_AUDIO_ASSET" -> this.projectAudio(tenantId, projectId, reference);
            case "IMAGE_MATERIAL", "VIDEO_MATERIAL", "AUDIO_MATERIAL" -> this.material(tenantId, projectId, reference);
            default -> throw this.invalid(reference, "\u4e0d\u652f\u6301\u7684\u7d20\u6750\u6765\u6e90\u3002");
        };
        String storagePath = this.string(row.get("storage_path"));
        String rawUrl = this.string(row.get("media_url"));
        String providerAssetId = this.string(row.get("virtual_avatar_asset_id"));
        ArkImageSourceIdentity.Source source = this.sourceEvidence(tenantId, projectId, reference, storagePath);
        String providerUrl = this.notBlank(storagePath) || this.notBlank(rawUrl) ? this.accessibleUrlResolver.resolve(this.notBlank(storagePath) ? storagePath : rawUrl) : null;
        if (source != null && !source.equals(this.sourceEvidence(tenantId, projectId, reference, storagePath))) {
            throw this.invalid(reference, "\u56fe\u7247\u6765\u6e90\u5728\u51c6\u5907\u671f\u95f4\u5df2\u53d8\u5316\uff0c\u8bf7\u91cd\u65b0\u63d0\u4ea4\u3002");
        }
        ArkAssetPool.ResourceVersion mapping = null;
        if (source != null && !this.notBlank(providerAssetId)) {
            try {
                mapping = this.assetPool.activeImage(tenantId, projectId, source);
            }
            catch (ArkAssetPool.Waiting | ArkImageSourceIdentity.SourceChanged changed) {
                throw this.invalid(reference, changed.getMessage());
            }
        }
        if (mapping != null) {
            providerAssetId = mapping.providerId();
        }
        if (!this.notBlank(providerUrl) && !this.notBlank(providerAssetId)) {
            throw this.invalid(reference, "\u7d20\u6750\u6587\u4ef6\u5730\u5740\u4e0d\u53ef\u7528\u3002");
        }
        return new ResolvedReference(reference, this.string(row.get("display_name")), storagePath, providerUrl, this.format(row), this.longNumber(row.get("file_size")), this.intNumber(row.get("width")), this.intNumber(row.get("height")), this.decimal(row.get("duration_seconds")), this.decimal(row.get("fps")), rawUrl, providerAssetId, mapping == null ? this.longNumber(row.get("virtual_avatar_resource_id")) : Long.valueOf(mapping.id()), mapping == null ? this.longNumber(row.get("virtual_avatar_generation")) : Long.valueOf(mapping.generation()), mapping == null ? this.string(row.get("provider_project")) : mapping.providerProject(), mapping == null ? this.string(row.get("provider_scope")) : mapping.scope(), source, mapping != null);
    }

    private ArkImageSourceIdentity.Source sourceEvidence(Long tenant, Long project, StoryboardPromptCompiler.Reference reference, String path) {
        if (!"IMAGE".equals(reference.mediaType()) || !this.notBlank(path)) {
            return null;
        }
        try {
            if (URI.create(path).isAbsolute()) {
                return null;
            }
            String key = path.startsWith("/") ? path.substring(1) : path;
            return this.imageSources.resolve(tenant, project, "PROJECT:" + project, key, "IMAGE_REFERENCE").orElse(null);
        }
        catch (IllegalArgumentException | IllegalStateException changed) {
            throw this.invalid(reference, "\u56fe\u7247\u6765\u6e90\u5f52\u5c5e\u6216\u5b58\u50a8\u914d\u7f6e\u65e0\u6cd5\u786e\u8ba4\uff0c\u8bf7\u68c0\u67e5\u539f\u59cb\u7d20\u6750\u3002");
        }
    }

    private Map<String, Object> imageVariant(Long tenantId, Long projectId, Long variantId) {
        List rows = this.jdbc.queryForList("select v.name display_name, r.storage_path, coalesce(r.image_url, v.current_image_url) media_url,\n       v.virtual_avatar_asset_id, v.virtual_avatar_resource_id, v.virtual_avatar_generation,\n       a.provider_project, a.scope_key provider_scope,\n       r.mime_type, r.file_size, r.width, r.height, null duration_seconds, null fps,\n       null media_format\n  from asset_visual_variant v\n  join ai_image_result r\n    on r.id = v.current_image_result_id\n   and r.tenant_id = v.tenant_id\n   and r.project_id = v.project_id\n   and r.status = 'ACTIVE'\n  left join ark_managed_resource a on a.id = v.virtual_avatar_resource_id\n   and a.tenant_id = v.tenant_id and a.project_id = v.project_id\n   and a.provider_id = v.virtual_avatar_asset_id and a.generation = v.virtual_avatar_generation\n where v.id = ? and v.tenant_id = ? and v.project_id = ? and v.deleted_at is null\n", new Object[]{variantId, tenantId, projectId});
        return this.requireOne(rows, "\u56fe\u7247\u7d20\u6750\u4e0d\u5b58\u5728\u3001\u5df2\u5220\u9664\u6216\u672a\u751f\u6210\u6709\u6548\u56fe\u7247\u3002");
    }

    private Map<String, Object> storyboardFirstFrame(Long tenantId, Long projectId, Long storyboardId) {
        List rows = this.jdbc.queryForList("select concat('\u5206\u955c', coalesce(s.storyboard_no, s.shot_no), '\u9996\u5e27') display_name,\n       r.storage_path, coalesce(r.image_url, s.first_frame_url) media_url,\n       r.mime_type, r.file_size, r.width, r.height, null duration_seconds, null fps,\n       null media_format\n  from storyboard s\n  join ai_image_result r\n    on r.id = s.first_frame_result_id\n   and r.tenant_id = s.tenant_id\n   and r.project_id = s.project_id\n   and r.status = 'ACTIVE'\n where s.id = ? and s.tenant_id = ? and s.project_id = ? and s.deleted_at is null\n", new Object[]{storyboardId, tenantId, projectId});
        return this.requireOne(rows, "\u5206\u955c\u9996\u5e27\u4e0d\u5b58\u5728\u3001\u5df2\u5220\u9664\u6216\u672a\u751f\u6210\u6709\u6548\u56fe\u7247\u3002");
    }

    private Map<String, Object> videoFrame(Long tenantId, Long projectId, StoryboardPromptCompiler.Reference reference) {
        if (!"IMAGE".equals(reference.mediaType())) {
            throw this.invalid(reference, "\u89c6\u9891\u5e27\u5fc5\u987b\u4f5c\u4e3a\u56fe\u7247\u5f15\u7528\u3002");
        }
        return this.requireOne(this.jdbc.queryForList("select concat('EP', s.episode_no, ' \u00b7 \u5206\u955c ', s.shot_no,\n              ' \u00b7 \u89c6\u9891\u7248\u672c #', f.source_video_result_id, ' \u00b7 ', f.frame_time_seconds, 's') display_name,\n       r.storage_path, r.image_url media_url, r.mime_type, r.file_size,\n       r.width, r.height, null duration_seconds, null fps, null media_format\n  from ai_image_result r\n  join video_frame_capture f on f.image_result_id=r.id\n       and f.tenant_id=r.tenant_id and f.project_id=r.project_id\n  join storyboard s on s.id=f.storyboard_id\n       and s.tenant_id=r.tenant_id and s.project_id=r.project_id\n where r.id=? and r.tenant_id=? and r.project_id=?\n       and r.target_type='VIDEO_FRAME' and r.target_id=f.storyboard_id and r.status='ACTIVE'\n", new Object[]{reference.sourceId(), tenantId, projectId}), "\u89c6\u9891\u5e27\u4e0d\u5b58\u5728\u3001\u5df2\u5220\u9664\u6216\u4e0d\u53ef\u7528\u3002");
    }

    private Map<String, Object> material(Long tenantId, Long projectId, StoryboardPromptCompiler.Reference reference) {
        String expectedType = reference.mediaType();
        List rows = this.jdbc.queryForList("select name display_name, storage_path, url media_url, mime_type, file_size,\n       width, height, duration_seconds, fps, format media_format\n  from material\n where id = ? and tenant_id = ? and project_id = ? and material_type = ?\n   and deleted_at is null and status = 'ACTIVE'\n", new Object[]{reference.sourceId(), tenantId, projectId, expectedType});
        return this.requireOne(rows, reference.displayName() + "\u4e0d\u5b58\u5728\u3001\u5df2\u5220\u9664\u6216\u7c7b\u578b\u4e0d\u5339\u914d\u3002");
    }

    private Map<String, Object> projectAudio(Long tenantId, Long projectId, StoryboardPromptCompiler.Reference reference) {
        if (!"AUDIO".equals(reference.mediaType())) throw invalid(reference, "上传音频必须作为音频引用。");
        return requireOne(jdbc.queryForList("""
            select name display_name, storage_path, mime_type, file_size, duration_seconds
              from project_audio_asset where id=? and tenant_id=? and project_id=? and status='ACTIVE'
            """, reference.sourceId(), tenantId, projectId), "项目音频不存在、已删除或不可用。");
    }

    private Map<String, Object> requireOne(List<Map<String, Object>> rows, String message) {
        if (rows.size() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, message);
        }
        return rows.get(0);
    }

    private BusinessException invalid(StoryboardPromptCompiler.Reference reference, String reason) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, "%s\uff08%s\uff09%s".formatted(reference.displayName(), reference.compiledLabel(), reason));
    }

    private String format(Map<String, Object> row) {
        String direct = this.string(row.get("media_format"));
        if (this.notBlank(direct)) {
            return direct.toLowerCase();
        }
        String mime = this.string(row.get("mime_type"));
        if (this.notBlank(mime) && mime.contains("/")) {
            String subtype = mime.substring(mime.indexOf(47) + 1).toLowerCase();
            return "mpeg".equals(subtype) ? "mp3" : subtype;
        }
        String path = this.notBlank(this.string(row.get("storage_path"))) ? this.string(row.get("storage_path")) : this.string(row.get("media_url"));
        int dot = path == null ? -1 : path.lastIndexOf(46);
        return dot < 0 ? "" : path.substring(dot + 1).toLowerCase();
    }

    private String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private Long longNumber(Object value) {
        Long l;
        if (value instanceof Number) {
            Number number = (Number)value;
            l = number.longValue();
        } else {
            l = null;
        }
        return l;
    }

    private Integer intNumber(Object value) {
        Integer n;
        if (value instanceof Number) {
            Number number = (Number)value;
            n = number.intValue();
        } else {
            n = null;
        }
        return n;
    }

    private BigDecimal decimal(Object value) {
        if (value instanceof BigDecimal) {
            BigDecimal decimal = (BigDecimal)value;
            return decimal;
        }
        if (value instanceof Number) {
            Number number = (Number)value;
            return BigDecimal.valueOf(number.doubleValue());
        }
        return null;
    }

    public record ResolvedReference(StoryboardPromptCompiler.Reference reference, String displayName, String objectStoragePath, String providerUrl, String format, Long fileSize, Integer width, Integer height, BigDecimal durationSeconds, BigDecimal fps, String browserDisplayUrl, String providerAssetId, Long resourceId, Long resourceGeneration, String providerProject, String providerScope, ArkImageSourceIdentity.Source sourceDescriptor, boolean sourceMappingVerified) {
        public ResolvedReference(StoryboardPromptCompiler.Reference reference, String displayName, String objectStoragePath, String providerUrl, String format, Long fileSize, Integer width, Integer height, BigDecimal durationSeconds, BigDecimal fps, String browserDisplayUrl, String providerAssetId, Long resourceId, Long resourceGeneration, String providerProject, String providerScope, ArkImageSourceIdentity.Source sourceDescriptor) {
            this(reference, displayName, objectStoragePath, providerUrl, format, fileSize, width, height, durationSeconds, fps, browserDisplayUrl, providerAssetId, resourceId, resourceGeneration, providerProject, providerScope, sourceDescriptor, false);
        }

        public ResolvedReference(StoryboardPromptCompiler.Reference reference, String displayName, String objectStoragePath, String providerUrl, String format, Long fileSize, Integer width, Integer height, BigDecimal durationSeconds, BigDecimal fps, String browserDisplayUrl, String providerAssetId, Long resourceId, Long resourceGeneration, String providerProject, String providerScope) {
            this(reference, displayName, objectStoragePath, providerUrl, format, fileSize, width, height, durationSeconds, fps, browserDisplayUrl, providerAssetId, resourceId, resourceGeneration, providerProject, providerScope, null);
        }

        public ResolvedReference(StoryboardPromptCompiler.Reference reference, String displayName, String objectStoragePath, String providerUrl, String format, Long fileSize, Integer width, Integer height, BigDecimal durationSeconds, BigDecimal fps, String browserDisplayUrl, String providerAssetId) {
            this(reference, displayName, objectStoragePath, providerUrl, format, fileSize, width, height, durationSeconds, fps, browserDisplayUrl, providerAssetId, null, null, null, null);
        }

        public ResolvedReference(StoryboardPromptCompiler.Reference reference, String displayName, String objectStoragePath, String providerUrl, String format, Long fileSize, Integer width, Integer height, BigDecimal durationSeconds, BigDecimal fps) {
            this(reference, displayName, objectStoragePath, providerUrl, format, fileSize, width, height, durationSeconds, fps, null, null);
        }

        public ResolvedReference(StoryboardPromptCompiler.Reference reference, String displayName, String objectStoragePath, String providerUrl, String format, Long fileSize, Integer width, Integer height, BigDecimal durationSeconds, BigDecimal fps, String browserDisplayUrl) {
            this(reference, displayName, objectStoragePath, providerUrl, format, fileSize, width, height, durationSeconds, fps, browserDisplayUrl, null);
        }
    }
}

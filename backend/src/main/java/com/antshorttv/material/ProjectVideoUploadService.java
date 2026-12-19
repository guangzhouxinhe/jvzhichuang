package com.antshorttv.material;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.project.ProjectProductionAdmission;
import com.antshorttv.rbac.ProjectPermissionGuard;
import com.antshorttv.storage.MediaUploadSessionService;
import com.antshorttv.storage.ObjectStorageProperties;
import com.qcloud.cos.COS;
import com.qcloud.cos.model.ciModel.common.MediaInputObject;
import com.qcloud.cos.model.ciModel.mediaInfo.MediaInfoRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Statement;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectVideoUploadService {
    private final JdbcTemplate jdbc;
    private final ProjectPermissionGuard permissions;
    private final MediaUploadSessionService uploads;
    private final COS cos;
    private final ObjectStorageProperties properties;

    public ProjectVideoUploadService(JdbcTemplate jdbc, ProjectPermissionGuard permissions,
        MediaUploadSessionService uploads, COS cos, ObjectStorageProperties properties) {
        this.jdbc = jdbc;
        this.permissions = permissions;
        this.uploads = uploads;
        this.cos = cos;
        this.properties = properties;
    }

    @Transactional
    public Video upload(Long tenantId, Long projectId, String token, String name) {
        var user = permissions.require(tenantId, projectId, "STORYBOARD:EDIT");
        ProjectProductionAdmission.lockWritable(jdbc, tenantId, projectId);
        var upload = uploads.requireCompleted(user.userId(), tenantId, projectId, token);
        String format = switch (upload.contentType()) {
            case "video/mp4" -> "mp4";
            case "video/quicktime" -> "mov";
            case "video/webm" -> "webm";
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请选择 MP4、MOV 或 WebM 视频。");
        };
        if (upload.size() <= 0) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "视频文件为空。");
        // Lock this session only. A retried bind must see the first transaction's material.
        jdbc.queryForObject("select id from media_upload_session where session_token=? for update", Long.class, token);
        var saved = jdbc.query("""
            select id,name from material where tenant_id=? and project_id=? and material_type='VIDEO'
              and source_type='LOCAL_UPLOAD' and storage_path=? and status='ACTIVE' and deleted_at is null for update
            """, (row, index) -> new Video(row.getLong(1), row.getString(2)), tenantId, projectId, upload.objectKey());
        if (!saved.isEmpty()) return saved.get(0);
        var metadata = inspect(upload.objectKey());
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                insert into material(tenant_id,project_id,material_type,source_type,name,url,storage_path,
                    mime_type,file_size,width,height,duration_seconds,fps,format,status,created_by,created_at,updated_at)
                values (?,?,'VIDEO','LOCAL_UPLOAD',?,?,?,?,?,?,?,?,?,?,'ACTIVE',?,current_timestamp,current_timestamp)
                """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, tenantId);
            statement.setLong(2, projectId);
            statement.setString(3, name);
            statement.setString(4, "/" + upload.objectKey());
            statement.setString(5, upload.objectKey());
            statement.setString(6, upload.contentType());
            statement.setLong(7, upload.size());
            statement.setInt(8, metadata.width());
            statement.setInt(9, metadata.height());
            statement.setBigDecimal(10, metadata.duration());
            statement.setBigDecimal(11, metadata.fps());
            statement.setString(12, format);
            statement.setLong(13, user.userId());
            return statement;
        }, key);
        return new Video(key.getKey().longValue(), name);
    }

    private Metadata inspect(String path) {
        try {
            var request = new MediaInfoRequest();
            request.setBucketName(properties.getBucket());
            var input = new MediaInputObject();
            input.setObject(path);
            request.setInput(input);
            var video = cos.generateMediainfo(request).getMediaInfo().getStream().getMediaInfoVideoList().get(0);
            int width = Integer.parseInt(video.getWidth()), height = Integer.parseInt(video.getHeight());
            var duration = new BigDecimal(video.getDuration()).setScale(2, RoundingMode.HALF_UP);
            var rate = video.getFps().split("/");
            var fps = new BigDecimal(rate[0]).divide(rate.length == 2 ? new BigDecimal(rate[1]) : BigDecimal.ONE,
                3, RoundingMode.HALF_UP);
            if (width <= 0 || height <= 0 || duration.signum() <= 0 || duration.precision() > 8
                || fps.signum() <= 0 || fps.precision() > 8) throw new IllegalArgumentException();
            return new Metadata(width, height, duration, fps);
        } catch (java.io.UnsupportedEncodingException | RuntimeException error) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "无法读取视频，请检查文件格式或媒体分析配置。");
        }
    }

    private record Metadata(int width, int height, BigDecimal duration, BigDecimal fps) {}
    public record Video(long materialId, String name) {}
}

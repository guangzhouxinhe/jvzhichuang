package com.antshorttv.video;

import com.baomidou.mybatisplus.annotation.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("video_enhance_task")
public class VideoEnhanceTaskEntity {
    @TableId(type=IdType.AUTO) public Long id;
    public Long tenantId, projectId, storyboardId, sourceResultId, executionId, resultId, createdBy, definition;
    public Integer sourceWidth, sourceHeight;
    public BigDecimal sourceDuration;
    public Boolean hasAudio, providerFailed;
    public String clientKey, retryKey, inputKey, outputKey, sessionId, providerTaskId;
    public LocalDateTime deadlineAt, createdAt, updatedAt;

    boolean uncertain() { return sessionId != null && providerTaskId == null && !Boolean.TRUE.equals(providerFailed); }
}

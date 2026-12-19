package com.antshorttv.video;

import com.antshorttv.storage.ObjectStorageProperties;
import com.qcloud.cos.COS;
import com.qcloud.cos.model.ciModel.common.MediaInputObject;
import com.qcloud.cos.model.ciModel.mediaInfo.MediaInfoRequest;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.common.provider.DefaultCredentialsProvider;
import com.tencentcloudapi.mps.v20190612.MpsClient;
import com.tencentcloudapi.mps.v20190612.models.DescribeTaskDetailRequest;
import com.tencentcloudapi.mps.v20190612.models.DescribeTaskDetailResponse;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import org.springframework.stereotype.Component;

@Component
class MpsEnhanceClient {
    record Media(int width, int height, BigDecimal duration, boolean audio) {}
    enum State { RUNNING, SUCCEEDED, FAILED }
    private final COS cos;
    private final ObjectStorageProperties storage;
    private final DefaultCredentialsProvider credentials = new DefaultCredentialsProvider();

    MpsEnhanceClient(COS cos, ObjectStorageProperties storage) {
        this.cos = cos;
        this.storage = storage;
    }

    Media inspect(String key) {
        var input = new MediaInputObject();
        input.setObject(key);
        var request = new MediaInfoRequest();
        request.setBucketName(storage.getBucket());
        request.setInput(input);
        try {
            var streams = cos.generateMediainfo(request).getMediaInfo().getStream();
            var video = streams.getMediaInfoVideoList().get(0);
            var duration = new BigDecimal(video.getDuration()).setScale(3, RoundingMode.HALF_UP);
            var audio = streams.getMediaInfoAudioList();
            return new Media(Integer.parseInt(video.getWidth()), Integer.parseInt(video.getHeight()),
                duration, audio != null && !audio.isEmpty());
        } catch (RuntimeException | java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException("无法读取视频的实际尺寸和音轨，请稍后重试。");
        }
    }

    long size(String key) {
        return cos.getObjectMetadata(storage.getBucket(), key).getContentLength();
    }

    String submit(VideoEnhanceTaskEntity task) {
        var request = MpsEnhancement.request(storage.getBucket(), storage.getRegion(), task.inputKey,
            task.outputKey, task.definition, task.sessionId, task.hasAudio);
        try {
            var client = new MpsClient(credentials.getCredentials(), storage.getRegion());
            return client.ProcessMedia(request).getTaskId();
        } catch (TencentCloudSDKException e) {
            throw new IllegalStateException("画质增强提交状态待核对：" + e.getErrorCode());
        }
    }

    State poll(VideoEnhanceTaskEntity task) {
        var request = new DescribeTaskDetailRequest();
        request.setTaskId(task.providerTaskId);
        try {
            var client = new MpsClient(credentials.getCredentials(), storage.getRegion());
            return check(client.DescribeTaskDetail(request), task, storage.getBucket(), storage.getRegion());
        } catch (TencentCloudSDKException e) {
            throw new IllegalStateException("腾讯云画质增强查询失败：" + e.getErrorCode());
        }
    }

    static State check(DescribeTaskDetailResponse response, VideoEnhanceTaskEntity task, String bucket, String region) {
        if (!"FINISH".equals(response.getStatus())) return State.RUNNING;
        var workflow = response.getWorkflowTask();
        if (workflow == null) throw new IllegalStateException("缺少画质增强工作流结果。");
        if (workflow.getErrCode() != null && workflow.getErrCode() != 0) return State.FAILED;
        var items = workflow.getMediaProcessResultSet();
        if (items == null || items.length != 1 || items[0].getTranscodeTask() == null)
            throw new IllegalStateException("未找到画质增强子任务。");
        var job = items[0].getTranscodeTask();
        if ("FAIL".equals(job.getStatus()) || "FAILED".equals(job.getStatus())) return State.FAILED;
        var output = job.getOutput();
        var target = output == null ? null : output.getOutputStorage();
        var cos = target == null ? null : target.getCosOutputStorage();
        if (!"SUCCESS".equals(job.getStatus()) || !Long.valueOf(0).equals(job.getErrCode()) || cos == null
            || !"COS".equals(target.getType()) || !bucket.equals(cos.getBucket()) || !region.equals(cos.getRegion())
            || !Objects.equals(output.getDefinition(), task.definition) || !("/" + task.outputKey).equals(output.getPath()))
            throw new IllegalStateException("画质增强输出与请求不匹配。");
        return State.SUCCEEDED;
    }
}

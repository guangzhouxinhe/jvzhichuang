package com.antshorttv.video;

import com.tencentcloudapi.common.AbstractModel;
import com.tencentcloudapi.mps.v20190612.models.DescribeTaskDetailResponse;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class MpsEnhanceClientTest {
    @Test void overridesTemplateAudioRemovalOnlyForSourcesWithSound() {
        for (boolean hasAudio : new boolean[]{true, false}) {
            var request = MpsEnhancement.request("bucket", "region", "source.mp4", "out.mp4",
                1879556L, "session", hasAudio);
            var transcode = request.getMediaProcessTask().getTranscodeTaskSet()[0];
            assertThat(request.getInputInfo().getCosInputInfo().getObject()).isEqualTo("/source.mp4");
            assertThat(transcode.getOutputObjectPath()).isEqualTo("/out.mp4");
            var override = transcode.getOverrideParameter();
            assertThat(override.getRemoveAudio()).isEqualTo(hasAudio ? 0L : 1L);
            if (hasAudio) assertThat(override.getAudioTemplate().getCodec()).isEqualTo("copy");
            else assertThat(override.getAudioTemplate()).isNull();
        }
    }

    @Test void finishingTheWorkflowDoesNotGuaranteeTheRightVideo() {
        var task = new VideoEnhanceTaskEntity();
        task.definition = 1879556L;
        task.outputKey = "out.mp4";
        var response = AbstractModel.fromJsonString("""
            {"Status":"FINISH","WorkflowTask":{"ErrCode":0,"MediaProcessResultSet":[{"TranscodeTask":{
              "Status":"SUCCESS","ErrCode":0,"Output":{"Path":"/out.mp4","Definition":1879556,
              "OutputStorage":{"Type":"COS","CosOutputStorage":{"Bucket":"bucket","Region":"region"}}}
            }}]}}
            """, DescribeTaskDetailResponse.class);
        assertThat(MpsEnhanceClient.check(response,task,"bucket","region")).isEqualTo(MpsEnhanceClient.State.SUCCEEDED);
        task.outputKey = "other.mp4";
        assertThatIllegalStateException().isThrownBy(() -> MpsEnhanceClient.check(response,task,"bucket","region"));
        response.getWorkflowTask().getMediaProcessResultSet()[0].getTranscodeTask().setStatus("FAIL");
        assertThat(MpsEnhanceClient.check(response,task,"bucket","region")).isEqualTo(MpsEnhanceClient.State.FAILED);
    }

    @Test void rejectsLostAudioAndChangedOrientation() {
        var task = new VideoEnhanceTaskEntity();
        task.sourceWidth = 720;
        task.sourceHeight = 1280;
        task.sourceDuration = BigDecimal.TEN;
        task.hasAudio = true;
        assertThatIllegalStateException().isThrownBy(() -> VideoEnhanceExecutionHandler.validateOutput(
            task, new MpsEnhanceClient.Media(1080,1920,BigDecimal.TEN,false), 500));
        assertThatIllegalStateException().isThrownBy(() -> VideoEnhanceExecutionHandler.validateOutput(
            task, new MpsEnhanceClient.Media(1920,1080,BigDecimal.TEN,true), 500));
    }
}

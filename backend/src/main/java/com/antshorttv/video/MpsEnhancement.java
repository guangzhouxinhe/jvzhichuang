package com.antshorttv.video;

import com.tencentcloudapi.mps.v20190612.models.*;

final class MpsEnhancement {
    static ProcessMediaRequest request(String bucket, String region, String source, String output,
                                       long definition, String sessionId, boolean hasAudio) {
        var cos = new CosInputInfo();
        cos.setBucket(bucket);
        cos.setRegion(region);
        cos.setObject("/" + source);
        var input = new MediaInputInfo();
        input.setType("COS");
        input.setCosInputInfo(cos);
        var target = new CosOutputStorage();
        target.setBucket(bucket);
        target.setRegion(region);
        var storage = new TaskOutputStorage();
        storage.setType("COS");
        storage.setCosOutputStorage(target);
        var transcode = new TranscodeTaskInput();
        transcode.setDefinition(definition);
        transcode.setOutputObjectPath("/" + output);
        // Both console templates remove the audio track by default.
        var override = new OverrideTranscodeParameter();
        override.setRemoveAudio(hasAudio ? 0L : 1L);
        if (hasAudio) {
            var audio = new AudioTemplateInfoForUpdate();
            audio.setCodec("copy");
            override.setAudioTemplate(audio);
        }
        transcode.setOverrideParameter(override);
        var media = new MediaProcessTaskInput();
        media.setTranscodeTaskSet(new TranscodeTaskInput[]{transcode});
        var request = new ProcessMediaRequest();
        request.setInputInfo(input);
        request.setOutputStorage(storage);
        request.setOutputDir("/");
        request.setSessionId(sessionId);
        request.setMediaProcessTask(media);
        return request;
    }
}

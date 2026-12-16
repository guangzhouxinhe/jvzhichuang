package com.antshorttv.storage;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ImageDisplayRenditionService {
    private final MediaObjectRegistry registry;
    private final CloudInfiniteProcessingService processing;
    private MeterRegistry meters;

    @Autowired(required = false)
    void configureMeters(MeterRegistry meters) {
        this.meters = meters;
    }

    public ImageDisplayRenditionService(
        MediaObjectRegistry registry,
        CloudInfiniteProcessingService processing
    ) {
        this.registry = registry;
        this.processing = processing;
    }

    public RegisteredImageDisplay registerOriginalAndSubmit(
        MediaObjectIdentity identity,
        StoredObject original,
        int width,
        int height,
        String correlationData
    ) {
        return registerOriginalAndSubmit(identity, original, width, height, correlationData, Runnable::run);
    }

    public RegisteredImageDisplay registerOriginalAndSubmit(
        MediaObjectIdentity identity, StoredObject original, int width, int height, String correlationData,
        java.util.function.Consumer<Runnable> registration
    ) {
        measure("originalRegistration", () -> {
            registration.accept(() -> registry.registerOriginal(identity, original, null, width, height));
            return null;
        });
        SubmittedMediaProcessingJob job = measure("displaySubmission", () -> processing.submitImageDisplay(new SubmitImageDisplayJob(
            identity,
            original.key(),
            original.contentType(),
            original.storageClass(),
            correlationData
        )));
        return new RegisteredImageDisplay(original.key(), job.outputKey(), job.status());
    }

    private <T> T measure(String stage, Supplier<T> action) {
        if (meters == null) return action.get();
        Timer.Sample sample = Timer.start(meters);
        boolean returned = false;
        try {
            T result = action.get();
            returned = true;
            return result;
        } finally {
            sample.stop(meters.timer("antv.media.image.stage.duration", "stage", stage,
                "outcome", returned ? "returned" : "threw"));
        }
    }

    public RegisteredMediaObject display(MediaObjectIdentity identity) {
        return registry.find(identity, "DISPLAY_IMAGE_SLIM");
    }

    public RegisteredMediaObject thumbnail(MediaObjectIdentity identity) {
        return registry.find(identity, "LIST_THUMBNAIL");
    }

    public void submitThumbnail(MediaObjectIdentity identity) {
        RegisteredImageOriginal original = registry.original(identity);
        if (original == null || !"READY".equals(original.status()))
            throw new IllegalStateException("缩略图对应的原始媒体尚未就绪。");
        processing.submitImageThumbnail(new SubmitImageDisplayJob(identity, original.objectKey(),
            original.mimeType(), original.storageClass(), "thumbnail:" + identity.assetType() + ":" + identity.assetId()));
    }

    public RegisteredMediaDetails displayDetails(MediaObjectIdentity identity) {
        return registry.details(identity, "DISPLAY_IMAGE_SLIM");
    }

    public RegisteredMediaDetails originalDetails(MediaObjectIdentity identity) {
        return registry.details(identity, "ORIGINAL");
    }

    public RegisteredImageDisplay retryFailedDisplay(
        MediaObjectIdentity identity,
        String correlationData
    ) {
        RegisteredImageOriginal original = registry.original(identity);
        if (original == null || !"READY".equals(original.status())) {
            throw new IllegalStateException("AI 图片原图尚未就绪，无法重试展示版本。");
        }
        SubmittedMediaProcessingJob job = processing.submitImageDisplay(new SubmitImageDisplayJob(
            identity,
            original.objectKey(),
            original.mimeType(),
            original.storageClass(),
            correlationData
        ));
        return new RegisteredImageDisplay(original.objectKey(), job.outputKey(), job.status());
    }

    public void retire(MediaObjectIdentity identity) {
        processing.retireImage(identity);
    }
}

package com.antshorttv.storage;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.UUID;

/** Opt-in storage acceptance only: no Spring context, database or business schedulers. */
public class TailCosSmoke {
    public static void main(String[] args) throws Exception {
        try {
            verify(args);
        } catch (Exception exception) {
            System.err.println("COS smoke failed: " + exception.getClass().getSimpleName());
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof com.qcloud.cos.exception.CosServiceException service)
                    System.err.println("COS status=" + service.getStatusCode() + " code=" + service.getErrorCode());
            }
            System.exit(1);
        }
    }

    private static void verify(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Expected file, bucket, region");
        byte[] bytes = Files.readAllBytes(Path.of(args[0]));
        if (bytes.length == 0 || bytes.length > 1024 * 1024)
            throw new IllegalArgumentException("Expected a small synthetic clip");
        var properties = new ObjectStorageProperties();
        properties.setDeliveryMode("cos");
        properties.setBucket(args[1]);
        properties.setRegion(args[2]);
        properties.setStorageClass("STANDARD");
        var keys = new ObjectStorageKeyFactory();
        String nonce = "tail-smoke-" + UUID.randomUUID();
        String staging = keys.verifiedUploadOriginal(1L, 1L, nonce, LocalDate.now(), "mp4");
        String target = keys.projectOriginal(1L, 1L, "video-clips", 1L, nonce, LocalDate.now(), "mp4");
        var configuration = new TencentCosConfiguration();
        var credentials = new CvmCosCredentialsProvider();
        var registry = new SimpleMeterRegistry();
        try {
            var metrics = new CosStorageMetrics(registry);
            var rawCos = configuration.cosClient(properties, metrics, credentials);
            var cos = (com.qcloud.cos.COS) java.lang.reflect.Proxy.newProxyInstance(
                com.qcloud.cos.COS.class.getClassLoader(), new Class<?>[] {com.qcloud.cos.COS.class},
                (proxy, method, arguments) -> {
                    try {
                        return method.invoke(rawCos, arguments);
                    } catch (java.lang.reflect.InvocationTargetException failure) {
                        if (failure.getCause() instanceof com.qcloud.cos.exception.CosServiceException service)
                            System.err.println("COS " + method.getName() + " status=" + service.getStatusCode()
                                + " code=" + service.getErrorCode());
                        throw failure.getCause();
                    }
                });
            var transfers = configuration.cosTransferManager(cos);
            var storage = new ObjectStorageService(properties, cos, transfers, keys, metrics);
            storage.initialize();
            boolean ownStaging = false;
            boolean ownTarget = false;
            try {
                if (!storage.isObjectMissing(staging) || !storage.isObjectMissing(target))
                    throw new IllegalStateException("Test keys already exist");
                System.out.println("Test staging: " + staging);
                System.out.println("Test target: " + target);
                ownStaging = true;
                System.out.println("Stage: upload");
                var source = storage.uploadOriginal(staging, bytes, "video/mp4");
                ownTarget = true;
                System.out.println("Stage: conditional copy");
                var copied = storage.copyCompletedUploadOriginal(source, target);
                System.out.println("Stage: copy replay");
                for (String key : new String[] {staging, target}) {
                    var metadata = cos.getObjectMetadata(properties.getBucket(), key);
                    System.out.println("Metadata: bytes=" + metadata.getContentLength()
                        + " type=" + metadata.getContentType() + " class=" + metadata.getStorageClass()
                        + " etag=" + metadata.getETag() + " crc=" + metadata.getCrc64Ecma());
                }
                var replay = storage.copyCompletedUploadOriginal(source, target);
                if (!copied.eTag().equals(replay.eTag())
                    || !source.eTag().equals(storage.metadata(staging).eTag()))
                    throw new IllegalStateException("Copy replay or source identity changed");
                var grant = new CosDeliverySigner(properties, credentials, keys, Clock.systemUTC())
                    .sign(target, Instant.now().plusSeconds(120), null);
                var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
                var response = http.send(HttpRequest.newBuilder(URI.create(grant.url()))
                    .timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                if (response.statusCode() != 200 || !Arrays.equals(bytes, response.body()))
                    throw new IllegalStateException("Signed delivery bytes mismatch");
                System.out.println("PASS upload, conditional copy, replay, unchanged source, signed GET: " + bytes.length);
            } finally {
                try {
                    if (ownTarget) storage.delete(target);
                    if (ownStaging) storage.delete(staging);
                    if (ownTarget && !storage.isObjectMissing(target)
                        || ownStaging && !storage.isObjectMissing(staging))
                        throw new IllegalStateException("Test cleanup incomplete");
                    System.out.println("Test object cleanup verified");
                } finally {
                    transfers.shutdownNow(false);
                    ((com.qcloud.cos.COSClient) rawCos).shutdown();
                }
            }
        } finally {
            registry.close();
        }
    }
}

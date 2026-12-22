package com.antshorttv.storage;

import com.qcloud.cos.COS;
import com.qcloud.cos.exception.CosServiceException;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.model.GeneratePresignedUrlRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class VideoOrigin {
    // Keep the staging prefix in sync with the deployed COS rule in ops/gptproto-origin.xml.
    private static final String PREFIX = "uploads/gptproto-origin/";
    private final ConcurrentHashMap<String, URI> pending = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(5)).build();
    private final COS cos;
    private final ObjectStorageProperties properties;

    public VideoOrigin(COS cos, ObjectStorageProperties properties) {
        this.cos = cos;
        this.properties = properties;
    }

    @GetMapping("/api/public/" + PREFIX + "{ticket}.mp4")
    public ResponseEntity<Void> redirect(@PathVariable("ticket") String ticket) {
        URI source = pending.get(ticket);
        if (source == null) return ResponseEntity.notFound().build();
        return ResponseEntity.status(302).header("Cache-Control", "no-store").location(source).build();
    }

    // The browser never sees the staging key. Only the COS origin worker follows the redirect.
    StoredObject pull(String url, String target, ObjectStorageService storage, Duration pollTimeout) throws InterruptedException {
        String ticket = UUID.randomUUID().toString();
        String key = PREFIX + ticket + ".mp4";
        String bucket = properties.getBucket();
        boolean staged = false;
        try {
            URI source = URI.create(url);
            if (!"https".equalsIgnoreCase(source.getScheme()) || source.getHost() == null
                || source.getUserInfo() != null || source.getFragment() != null) return null;
            pending.put(ticket, source);
            var request = new GeneratePresignedUrlRequest(bucket, key, HttpMethodName.GET);
            request.setExpiration(Date.from(Instant.now().plusSeconds(120)));
            request.setSignPrefixMode(false);
            String host = bucket + ".cos." + properties.getRegion() + ".myqcloud.com";
            request.putCustomRequestHeader("Host", host);
            URI signed = cos.generatePresignedUrl(request, true).toURI();
            var trigger = HttpRequest.newBuilder(URI.create("https://" + host + signed.getRawPath() + "?" + signed.getRawQuery()))
                .timeout(Duration.ofSeconds(10)).GET().build();
            var response = http.send(trigger, HttpResponse.BodyHandlers.ofInputStream());
            try (var ignored = response.body()) {
                if (response.statusCode() != 302) throw new IllegalStateException("Origin unavailable");
            }
            long deadline = System.nanoTime() + pollTimeout.toNanos();
            while (System.nanoTime() < deadline) {
                Thread.sleep(2000);
                try {
                    cos.getObjectMetadata(bucket, key);
                } catch (CosServiceException missing) {
                    if (missing.getStatusCode() == 404) continue;
                    throw missing;
                }
                staged = true;
                StoredObject video = storage.metadata(key);
                if (video.size() < 12 || video.size() > 512L * 1024 * 1024) throw new IllegalStateException();
                var range = new com.qcloud.cos.model.GetObjectRequest(bucket, key);
                range.setRange(0, 11);
                try (var object = cos.getObject(range)) {
                    var header = object.getObjectContent().readNBytes(12);
                    if (header.length != 12 || header[4] != 'f' || header[5] != 't'
                        || header[6] != 'y' || header[7] != 'p') throw new IllegalStateException();
                }
                return storage.promoteOriginVideo(video, target);
            }
            throw new java.util.concurrent.TimeoutException();
        } catch (InterruptedException interrupted) {
            throw interrupted;
        } catch (Exception failure) {
            LoggerFactory.getLogger(getClass()).warn("Video COS pull fallback: {}", failure.getClass().getSimpleName());
            return null;
        } finally {
            pending.remove(ticket);
            if (staged) {
                try { storage.delete(key); }
                catch (RuntimeException ignored) { /* uploads/ lifecycle expires abandoned staging files. */ }
            }
        }
    }
}

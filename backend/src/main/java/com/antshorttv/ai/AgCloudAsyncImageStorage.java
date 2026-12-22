package com.antshorttv.ai;

import com.antshorttv.storage.ObjectStorageProperties;
import com.antshorttv.storage.ObjectStorageService;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.client.methods.HttpGet;
import org.apache.http.impl.client.HttpClients;
import org.springframework.stereotype.Service;

@Service
class AgCloudAsyncImageStorage {
    static final String BASE64 = "data:application/octet-stream;base64,";
    private static final int MAX_BYTES = 20 * 1024 * 1024;
    private static final java.util.concurrent.ScheduledExecutorService DEADLINES = Executors.newSingleThreadScheduledExecutor(job -> {
        Thread thread = new Thread(job, "agcloud-download-deadline");
        thread.setDaemon(true);
        return thread;
    });
    private final ObjectStorageService storage;
    private final ObjectStorageProperties properties;

    AgCloudAsyncImageStorage(ObjectStorageService storage, ObjectStorageProperties properties) {
        this.storage = storage;
        this.properties = properties;
    }

    AsyncImageSource source(Long executionId) {
        return source(executionId, AsyncImageSource.AGCLOUD_PREFIX);
    }

    AsyncImageSource source(Long executionId, String prefix) {
        return new AsyncImageSource(properties.getBucket(), properties.getRegion(), prefix + executionId + "/");
    }

    void validateReferences(java.util.List<String> references) {
        if (references == null) return;
        String cosHost = properties.getBucket() + ".cos." + properties.getRegion() + ".myqcloud.com";
        String cdnHost = properties.getCdnDomain() == null ? null : URI.create(properties.getCdnDomain()).getHost();
        for (String reference : references) {
            if (reference.matches("(?is)^data:image/(png|jpe?g|webp|gif);base64,.*")) continue;
            URI uri;
            try { uri = URI.create(reference); }
            catch (IllegalArgumentException badUrl) { uri = null; }
            if (uri == null || !"https".equals(uri.getScheme()) || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null || uri.getPort() != -1
                || !(cosHost.equalsIgnoreCase(uri.getHost()) || cdnHost != null && cdnHost.equalsIgnoreCase(uri.getHost()))) {
                throw new AiGatewayException(com.antshorttv.common.ErrorCode.VALIDATION_ERROR,
                    "参考图必须来自项目对象存储或为内嵌图片。");
            }
        }
    }

    String stage(AsyncImageSource source, String taskId, int index, String output) throws IOException {
        if (!source.bucket().equals(properties.getBucket()) || !source.region().equals(properties.getRegion())) throw invalid();
        Path file = Files.createTempFile("agcloud-image-", ".tmp");
        try {
            if (output.startsWith(BASE64)) {
                if (output.length() > BASE64.length() + 4 * ((MAX_BYTES + 2) / 3)) throw invalid();
                Files.write(file, Base64.getDecoder().decode(output.substring(BASE64.length())));
            } else download(output, file);
            if (Files.size(file) == 0 || Files.size(file) > MAX_BYTES) throw invalid();
            String format;
            try (var input = ImageIO.createImageInputStream(file.toFile())) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw invalid();
                var reader = readers.next();
                try {
                    reader.setInput(input);
                    int width = reader.getWidth(0), height = reader.getHeight(0);
                    if (width <= 0 || height <= 0 || (long) width * height > 24_000_000) throw invalid();
                    format = switch (reader.getFormatName().toLowerCase(Locale.ROOT)) {
                        case "jpg", "jpeg" -> "jpeg";
                        case "png" -> "png";
                        case "webp" -> "webp";
                        default -> throw invalid();
                    };
                } finally { reader.dispose(); }
            }
            String url = "https://" + source.bucket() + ".cos." + source.region() + ".myqcloud.com/"
                + source.prefix() + taskId + "-" + index + "/original." + format;
            storage.uploadOriginal(source.key(url, taskId, index), file, "image/" + format, Duration.ofSeconds(15));
            return url;
        } finally { Files.deleteIfExists(file); }
    }

    private void download(String output, Path file) throws IOException {
        URI uri = URI.create(output);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
            || uri.getRawFragment() != null || uri.getPort() != -1 && uri.getPort() != 443
            || !uri.getHost().matches("(?i)[a-z0-9-]+(?:[.][a-z0-9-]+)*[.][a-z][a-z0-9-]*")) throw invalid();
        HttpGet request = new HttpGet(uri);
        var timeout = DEADLINES.schedule(request::abort, 20, TimeUnit.SECONDS);
        try (var client = HttpClients.custom().setDnsResolver(AgCloudAsyncImageStorage::resolvePublic)
            .setDefaultRequestConfig(RequestConfig.custom().setConnectTimeout(4000).setSocketTimeout(4000).build())
            .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().disableContentCompression().build();
             var response = client.execute(request)) {
            var entity = response.getEntity();
            if (response.getStatusLine().getStatusCode() != 200 || entity == null || entity.getContentLength() > MAX_BYTES) throw invalid();
            try (var out = Files.newOutputStream(file)) {
                var input = entity.getContent();
                long size = 0;
                byte[] buffer = new byte[65536];
                for (int read; (read = input.read(buffer)) != -1; ) {
                    size += read;
                    if (size > MAX_BYTES) { request.abort(); throw invalid(); }
                    out.write(buffer, 0, read);
                }
            }
        } finally { timeout.cancel(false); }
    }

    private static InetAddress[] resolvePublic(String host) throws UnknownHostException {
        // Resolve inside the connection manager; only the checked IPv4 addresses can be contacted.
        for (InetAddress ip : InetAddress.getAllByName(host)) {
            byte[] v = ip.getAddress();
            if (v.length != 4) continue;
            int a = v[0] & 255, b = v[1] & 255, c = v[2] & 255;
            if (a > 0 && a < 224 && a != 10 && a != 127
                && !(a == 100 && b >= 64 && b <= 127) && !(a == 169 && b == 254)
                && !(a == 172 && b >= 16 && b <= 31) && !(a == 192 && (b == 0 || b == 168 || b == 88 && c == 99))
                && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100)) && !(a == 203 && b == 0 && c == 113)) {
                return new InetAddress[]{ip};
            }
        }
        throw new UnknownHostException("No supported public address for AGCloud output");
    }

    private static IOException invalid() { return new IOException("图片无效或超过下载限制。"); }
}

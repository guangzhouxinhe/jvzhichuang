package com.antshorttv.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.qcloud.cos.auth.BasicSessionCredentials;
import com.qcloud.cos.auth.COSCredentials;
import com.qcloud.cos.auth.COSCredentialsProvider;
import com.qcloud.cos.exception.CosClientException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/** Reads credentials and their authoritative expiry together; SDK Credential drops the latter. */
final class CvmCosCredentialsProvider implements COSCredentialsProvider {
    private static final String METADATA =
        "http://metadata.tencentyun.com/latest/meta-data/cam/security-credentials/";
    private final Supplier<Snapshot> source;
    private final Clock clock;
    private Snapshot cached;

    CvmCosCredentialsProvider() {
        this(metadataSource(), Clock.systemUTC());
    }

    CvmCosCredentialsProvider(Supplier<Snapshot> source, Clock clock) {
        this.source = source;
        this.clock = clock;
    }

    synchronized Snapshot snapshot() {
        // Refresh before expiry, but never pair a previous token with a newly fetched expiry.
        if (cached == null || !cached.expiresAt().isAfter(clock.instant().plusSeconds(300))) {
            cached = load();
        }
        return cached;
    }

    private Snapshot load() {
        Snapshot next = source.get();
        if (next == null || next.credentials() == null || next.expiresAt() == null
            || !next.expiresAt().isAfter(clock.instant().plusSeconds(30))) {
            throw new CosClientException("实例角色凭据剩余有效期不足。");
        }
        return next;
    }

    @Override
    public COSCredentials getCredentials() { return snapshot().credentials(); }

    @Override
    public synchronized void refresh() { cached = load(); }

    private static Supplier<Snapshot> metadataSource() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();
        ObjectMapper mapper = new ObjectMapper();
        return () -> {
            try {
                String role = read(client, URI.create(METADATA)).trim();
                // A role is one path segment, never an arbitrary URL supplied by metadata.
                if (!role.matches("[A-Za-z0-9_+=,.@-]{1,128}")) {
                    throw new IllegalArgumentException("Invalid instance role");
                }
                return parse(mapper.readTree(read(client, URI.create(METADATA + role))));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new CosClientException("实例角色凭据读取被中断。");
            } catch (Exception exception) {
                // Do not attach metadata bodies or parser errors that may contain credentials.
                throw new CosClientException("无法读取实例角色凭据及真实到期时间。");
            }
        };
    }

    private static String read(HttpClient client, URI uri) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(3)).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IllegalStateException("Metadata unavailable");
        return response.body();
    }

    static Snapshot parse(JsonNode json) {
        if (json == null || !"Success".equals(json.path("Code").asText())
            || !json.path("ExpiredTime").canConvertToLong()) {
            throw new CosClientException("实例角色凭据响应缺少有效的到期时间。");
        }
        String id = json.path("TmpSecretId").asText();
        String key = json.path("TmpSecretKey").asText();
        String token = json.path("Token").asText();
        if (id.isBlank() || key.isBlank() || token.isBlank()) {
            throw new CosClientException("实例角色凭据响应不完整。");
        }
        return new Snapshot(new BasicSessionCredentials(id, key, token),
            Instant.ofEpochSecond(json.path("ExpiredTime").longValue()));
    }

    record Snapshot(COSCredentials credentials, Instant expiresAt) {
        // Never let record diagnostics expose the temporary token or signing key.
        @Override public String toString() { return "COS credentials expiring at " + expiresAt; }
    }
}

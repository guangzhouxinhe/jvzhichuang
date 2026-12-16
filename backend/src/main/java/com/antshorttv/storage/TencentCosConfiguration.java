package com.antshorttv.storage;

import com.qcloud.cos.COS;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.auth.BasicSessionCredentials;
import com.qcloud.cos.auth.COSCredentials;
import com.qcloud.cos.auth.COSCredentialsProvider;
import com.qcloud.cos.exception.CosClientException;
import com.qcloud.cos.http.HttpProtocol;
import com.qcloud.cos.region.Region;
import com.qcloud.cos.transfer.TransferManager;
import com.qcloud.cos.transfer.TransferManagerConfiguration;
import com.qcloud.cos.internal.CosServiceRequest;
import com.qcloud.cos.model.PutObjectRequest;
import com.qcloud.cos.model.CompleteMultipartUploadRequest;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.provider.DefaultCredentialsProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

@Configuration
public class TencentCosConfiguration {

    @Bean(destroyMethod = "shutdown")
    @DependsOn("objectStorageLocationGuard")
    public COS cosClient(
        ObjectStorageProperties properties,
        CosStorageMetrics metrics,
        COSCredentialsProvider credentials
    ) {
        properties.validate();
        ClientConfig config = clientConfig(properties);
        metrics.internalEndpointConfigured(config.getEndPointSuffix().startsWith("cos-internal."));
        return new COSClient(credentials, config);
    }

    @Bean
    public COSCredentialsProvider cosCredentialsProvider(ObjectStorageProperties properties) {
        // COS delivery requires authoritative expiry; CDN deployments retain the existing credential chain.
        return properties.isCosDelivery() ? new CvmCosCredentialsProvider() : new TencentCloudCredentialsAdapter();
    }

    static ClientConfig clientConfig(ObjectStorageProperties properties) {
        return clientConfig(properties.getRegion());
    }

    static ClientConfig clientConfig(String region) {
        ClientConfig config = new ClientConfig(new Region(region));
        config.setHttpProtocol(HttpProtocol.https);
        config.setMaxErrorRetry(3);
        config.setConnectionRequestTimeout(30_000);
        // Per HTTP attempt, not a deadline for the entire multipart transfer or response stream.
        config.setRequestTimeout(300_000);
        config.setRequestTimeOutEnable(true);
        config.setCheckRequestPath(true);
        config.setEndPointSuffix(
            "cos-internal.%s.tencentcos.cn".formatted(region)
        );
        return config;
    }

    @Bean(destroyMethod = "shutdownNow")
    public TransferManager cosTransferManager(COS cos) {
        TransferManager manager = new TransferManager(immutableOriginalWrites(cos));
        TransferManagerConfiguration configuration = new TransferManagerConfiguration();
        configuration.setMultipartUploadThreshold(16L * 1024 * 1024);
        configuration.setMinimumUploadPartSize(16L * 1024 * 1024);
        manager.setConfiguration(configuration);
        return manager;
    }

    private COS immutableOriginalWrites(COS delegate) {
        // TransferManager drops PUT headers when constructing its multipart completion request.
        return (COS) Proxy.newProxyInstance(COS.class.getClassLoader(), new Class<?>[] { COS.class },
            (proxy, method, arguments) -> {
                if (arguments != null && arguments.length > 0) {
                    String key = arguments[0] instanceof PutObjectRequest put ? put.getKey()
                        : arguments[0] instanceof CompleteMultipartUploadRequest complete ? complete.getKey() : null;
                    if (ObjectStorageService.isImmutableOriginalKey(key)) {
                        ((CosServiceRequest) arguments[0]).putCustomRequestHeader("x-cos-forbid-overwrite", "true");
                    }
                }
                try {
                    return method.invoke(delegate, arguments);
                } catch (InvocationTargetException exception) {
                    throw exception.getCause();
                }
            });
    }

    static final class TencentCloudCredentialsAdapter implements COSCredentialsProvider {
        private final DefaultCredentialsProvider delegate = new DefaultCredentialsProvider();

        @Override
        public COSCredentials getCredentials() {
            try {
                Credential credential = delegate.getCredentials();
                if (credential.getToken() == null || credential.getToken().isBlank()) {
                    return new BasicCOSCredentials(credential.getSecretId(), credential.getSecretKey());
                }
                return new BasicSessionCredentials(
                    credential.getSecretId(), credential.getSecretKey(), credential.getToken()
                );
            } catch (Exception exception) {
                throw new CosClientException("无法获取腾讯云实例角色凭证。", exception);
            }
        }

        @Override
        public void refresh() {
            getCredentials();
        }
    }
}

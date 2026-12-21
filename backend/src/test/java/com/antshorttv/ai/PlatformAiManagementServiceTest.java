package com.antshorttv.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.antshorttv.authsession.AuthenticatedUser;
import com.antshorttv.operationlog.OperationLogService;
import com.antshorttv.security.CurrentPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PlatformAiManagementServiceTest {

    private final AiProviderMapper providerMapper = mock(AiProviderMapper.class);
    private final AiProviderConfigMapper configMapper = mock(AiProviderConfigMapper.class);
    private final AiModelMapper modelMapper = mock(AiModelMapper.class);
    private final AiModelCapabilityMapper capabilityMapper = mock(AiModelCapabilityMapper.class);
    private final AiSecretCodec secretCodec = new AiSecretCodec("test-ai-secret-key");
    private final OperationLogService operationLogService = mock(OperationLogService.class);
    private final AiModelRouter router = mock(AiModelRouter.class);
    private final CurrentPrincipal currentPrincipal = mock(CurrentPrincipal.class);
    private final PlatformAiManagementService service = new PlatformAiManagementService(
        providerMapper,
        configMapper,
        modelMapper,
        capabilityMapper,
        secretCodec,
        operationLogService,
        router,
        currentPrincipal
    );

    @Test
    void providerTestSendsCredentialEndpointAndModelRequest() throws Exception {
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = server(200, authorization, body);
        try {
            AiModelRoute route = route("http://127.0.0.1:%d/v1".formatted(server.getAddress().getPort()));
            prepare(route);

            AiServiceTestResponse response = service.testProvider(1L, null);

            assertThat(response.status()).isEqualTo("SUCCESS");
            assertThat(authorization.get()).isEqualTo("Bearer sk-real-platform-test");
            assertThat(body.get()).contains("\"model\":\"platform-connectivity-model\"");
            assertThat(new ObjectMapper().readTree(body.get()).path("max_tokens").asInt()).isEqualTo(8);
        } finally {
            server.stop(0);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"gpt-6.2-sol", "gpt-6.3-astra"})
    void gptProtoProbePrefersDefaultAndNamesTestedModel(String modelCode) throws Exception {
        var json = new ObjectMapper();
        var body = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            boolean valid = json.readTree(body.get()).path("max_output_tokens").asInt() >= 16;
            String result = "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}";
            byte[] response = (valid ? result : "{\"error\":\"minimum 16\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(valid ? 200 : 400, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            var route = prepareGptProto(server, modelCode);
            var other = new AiModelEntity();
            other.setId(11L);
            other.setServiceType("TEXT");
            other.setModelCode(modelCode.equals("gpt-6.3-astra") ? "gpt-6.2-sol" : "gpt-6.3-astra");
            other.setIsDefault(false);
            when(modelMapper.selectList(any())).thenReturn(List.of(other, route.model()));
            when(router.route(11L, "TEXT")).thenReturn(new AiModelRoute(other, route.provider(), route.providerConfig(), route.adapter()));

            var response = service.testProvider(1L, null);

            assertThat(response.status()).as(response.message()).isEqualTo("SUCCESS");
            assertThat(json.readTree(body.get()).path("model").asText()).isEqualTo(modelCode);
            assertThat(response.message()).contains(modelCode);
            assertThat(route.providerConfig().getLastTestMessage()).isEqualTo(response.message());
        } finally {
            server.stop(0);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"401,HTTP 401", "200,截断"})
    void gptProtoProbeDoesNotReportFailedOrIncompleteOutputAsSuccess(int status, String reason) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            byte[] data = (status == 200 ? "{\"status\":\"incomplete\",\"output\":[]}" : "{\"error\":\"denied\"}")
                .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, data.length);
            exchange.getResponseBody().write(data);
            exchange.close();
        });
        server.start();
        try {
            var route = prepareGptProto(server, "gpt-6.3-astra");
            var response = service.testProvider(1L, null);
            assertThat(response.status()).isEqualTo("FAILED");
            assertThat(response.message()).contains("gpt-6.3-astra", reason);
            assertThat(route.providerConfig().getLastTestStatus()).isEqualTo("FAILED");
        } finally {
            server.stop(0);
        }
    }

    private AiModelRoute prepareGptProto(HttpServer server, String modelCode) {
        var base = route("http://127.0.0.1:%d/v1".formatted(server.getAddress().getPort()));
        base.model().setModelCode(modelCode);
        base.model().setIsDefault(true);
        base.provider().setCode("GPTPROTO_TEXT");
        var route = new AiModelRoute(base.model(), base.provider(), base.providerConfig(),
            new GptProtoTextAdapter(secretCodec, new ObjectMapper()));
        prepare(route);
        when(providerMapper.selectById(1L)).thenReturn(route.provider());
        return route;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"VOLCENGINE_ARK", "VOLCENGINE_ARK_XINJI", "火山"})
    void videoProviderTestQueriesTasksWithoutGeneratingVideo(String providerCode) throws Exception {
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v3/contents/generations/tasks", exchange -> {
            method.set(exchange.getRequestMethod());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = "{\"items\":[],\"total\":0}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            preparePrincipalAndProvider();
            AiProviderEntity provider = arkProvider();
            provider.setCode(providerCode);
            AiModelEntity model = seedanceModel("ep-configured-mini");
            model.setStatus("ENABLED");
            AiProviderConfigEntity config = config("http://127.0.0.1:%d/api/v3".formatted(server.getAddress().getPort()));
            when(providerMapper.selectById(1L)).thenReturn(provider);
            when(configMapper.selectOne(any())).thenReturn(config);
            when(modelMapper.selectList(any())).thenReturn(List.of(model));
            AiModelCapabilityEntity capability = new AiModelCapabilityEntity();
            capability.setCapability("VIDEO_GENERATION");
            capability.setStatus("ENABLED");
            when(capabilityMapper.selectList(any())).thenReturn(List.of(capability));

            AiServiceTestResponse response = service.testProvider(1L, null);

            assertThat(response.status()).isEqualTo("SUCCESS");
            assertThat(response.message()).contains("未验证模型生成权限");
            assertThat(method.get()).isEqualTo("GET");
            assertThat(authorization.get()).isEqualTo("Bearer sk-real-platform-test");
            verify(configMapper).updateById(config);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void agCloudProviderTestChecksDisabledImageModelWithoutGenerating() throws Exception {
        var request = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            request.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            byte[] response = "{\"data\":[{\"id\":\"gemini-3.1-flash-image\"}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            preparePrincipalAndProvider();
            var provider = new AiProviderEntity();
            provider.setId(1L);
            provider.setCode("AGCloud");
            var model = new AiModelEntity();
            model.setModelCode("gemini-3.1-flash-image");
            model.setServiceType("IMAGE");
            model.setStatus("DISABLED");
            var config = config("http://127.0.0.1:%d".formatted(server.getAddress().getPort()));
            when(providerMapper.selectById(1L)).thenReturn(provider);
            when(configMapper.selectOne(any())).thenReturn(config);
            when(modelMapper.selectOne(any())).thenReturn(model);

            var response = service.testProvider(1L, null);

            assertThat(response.status()).isEqualTo("SUCCESS");
            assertThat(response.message()).contains("未发起生图");
            assertThat(request.get()).isEqualTo("GET /v1/models");
            assertThat(config.getLastTestStatus()).isEqualTo("SUCCESS");
            verify(configMapper).updateById(config);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void providerTestRecordsAuthenticationFailure() throws Exception {
        HttpServer server = server(401, new AtomicReference<>(), new AtomicReference<>());
        try {
            AiModelRoute route = route("http://127.0.0.1:%d/v1".formatted(server.getAddress().getPort()));
            prepare(route);

            AiServiceTestResponse response = service.testProvider(1L, null);

            assertThat(response.status()).isEqualTo("FAILED");
            assertThat(response.message()).contains("HTTP 401");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void providerTestFailsWhenProviderHasNoEnabledModelCapability() {
        preparePrincipalAndProvider();
        when(modelMapper.selectList(any())).thenReturn(List.of());

        AiServiceTestResponse response = service.testProvider(1L, null);

        assertThat(response.status()).isEqualTo("FAILED");
        assertThat(response.message()).contains("启用的模型能力");
    }

    @Test
    void rejectsModelParametersOutsideConfiguredRanges() {
        AiModelParameterProfileMapper parameterMapper = mock(AiModelParameterProfileMapper.class);
        PlatformAiManagementService parameterService = new PlatformAiManagementService(
            providerMapper, configMapper, modelMapper, capabilityMapper, parameterMapper,
            secretCodec, operationLogService, router, currentPrincipal
        );
        AiModelEntity model = new AiModelEntity();
        model.setId(1L);
        when(modelMapper.selectById(1L)).thenReturn(model);
        when(currentPrincipal.require()).thenReturn(new AuthenticatedUser(9L, "13800000009", "session", LocalDateTime.now().plusHours(1)));

        assertThatThrownBy(() -> parameterService.updateModelParameters(
            1L, new AiModelParameterRequest(2.1, 0.5, 8192, true, 60, 1), null
        )).isInstanceOf(com.antshorttv.common.BusinessException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {32768, 128000})
    void acceptsLargeOutputBudgetsWithoutClamping(int maxTokens) {
        var parameters = mock(AiModelParameterProfileMapper.class);
        var parameterService = new PlatformAiManagementService(providerMapper, configMapper, modelMapper,
            capabilityMapper, parameters, secretCodec, operationLogService, router, currentPrincipal);
        var model = new AiModelEntity(); model.setId(12L);
        when(modelMapper.selectById(12L)).thenReturn(model);
        when(currentPrincipal.require()).thenReturn(new AuthenticatedUser(9L, "13800000009", "session", LocalDateTime.now().plusHours(1)));
        var response = parameterService.updateModelParameters(12L,
            new AiModelParameterRequest(0.2, null, maxTokens, false, 60, 0), null);
        assertThat(response.maxTokens()).isEqualTo(maxTokens);
        var saved = ArgumentCaptor.forClass(AiModelParameterProfileEntity.class);
        verify(parameters).insert(saved.capture());
        assertThat(saved.getValue().getMaxTokens()).isEqualTo(maxTokens);
    }

    @Test
    void rejectsOutputBudgetsAboveOneHundredTwentyEightThousandBeforeSaving() {
        var parameters = mock(AiModelParameterProfileMapper.class);
        var parameterService = new PlatformAiManagementService(providerMapper, configMapper, modelMapper,
            capabilityMapper, parameters, secretCodec, operationLogService, router, currentPrincipal);
        var model = new AiModelEntity(); model.setId(12L);
        when(modelMapper.selectById(12L)).thenReturn(model);
        when(currentPrincipal.require()).thenReturn(new AuthenticatedUser(9L, "13800000009", "session", LocalDateTime.now().plusHours(1)));
        assertThatThrownBy(() -> parameterService.updateModelParameters(12L,
            new AiModelParameterRequest(0.2, null, 128001, false, 60, 0), null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class);
        org.mockito.Mockito.verifyNoInteractions(parameters);
    }

    @Test
    void savesConfiguredSeedanceEndpointThroughAuthorizedModelUpdate() {
        AiModelEntity model = seedanceModel("__SEEDANCE_2_0_MINI_ENDPOINT_ID__");
        when(currentPrincipal.require()).thenReturn(
            new AuthenticatedUser(9L, "13800000009", "session", LocalDateTime.now().plusHours(1)));
        when(modelMapper.selectById(10L)).thenReturn(model);
        when(providerMapper.selectById(1L)).thenReturn(arkProvider());
        when(capabilityMapper.selectList(any())).thenReturn(List.of());

        PlatformModelResponse response = service.updateModel(10L, new PlatformModelRequest(
            1L, "SEEDANCE_2_0_MINI", "Seedance 2.0 mini", "ep-configured-mini", "VIDEO",
            "configured", false, true, 330, "{\"videoGeneration\":{}}"
        ), null);

        ArgumentCaptor<AiModelEntity> saved = ArgumentCaptor.forClass(AiModelEntity.class);
        verify(modelMapper).updateById(saved.capture());
        assertThat(saved.getValue().getModelCode()).isEqualTo("ep-configured-mini");
        assertThat(response.modelCode()).isEqualTo("ep-configured-mini");
    }

    @Test
    void rejectsEnablingSeedanceModelWithPlaceholderEndpoint() {
        AiModelEntity model = seedanceModel("__SEEDANCE_2_0_MINI_ENDPOINT_ID__");
        when(currentPrincipal.require()).thenReturn(
            new AuthenticatedUser(9L, "13800000009", "session", LocalDateTime.now().plusHours(1)));
        when(modelMapper.selectById(10L)).thenReturn(model);

        assertThatThrownBy(() -> service.updateModelStatus(10L, true, null))
            .isInstanceOf(com.antshorttv.common.BusinessException.class)
            .hasMessageContaining("Endpoint ID");
    }

    @Test
    void enablingModelSynchronizesItsDefaultCapability() {
        AiModelEntity model = seedanceModel("ep-configured-mini");
        AiModelCapabilityEntity capability = new AiModelCapabilityEntity();
        capability.setId(20L);
        capability.setModelId(model.getId());
        capability.setCapability("VIDEO_GENERATION");
        capability.setStatus("DISABLED");
        when(currentPrincipal.require()).thenReturn(
            new AuthenticatedUser(9L, "13800000009", "session", LocalDateTime.now().plusHours(1)));
        when(modelMapper.selectById(10L)).thenReturn(model);
        when(capabilityMapper.selectOne(any())).thenReturn(capability);

        service.updateModelStatus(10L, true, null);

        ArgumentCaptor<AiModelCapabilityEntity> saved =
            ArgumentCaptor.forClass(AiModelCapabilityEntity.class);
        verify(capabilityMapper).updateById(saved.capture());
        assertThat(saved.getValue().getCapability()).isEqualTo("VIDEO_GENERATION");
        assertThat(saved.getValue().getStatus()).isEqualTo("ENABLED");
    }

    private void prepare(AiModelRoute route) {
        preparePrincipalAndProvider();
        when(configMapper.selectOne(any())).thenReturn(route.providerConfig());
        when(modelMapper.selectList(any())).thenReturn(List.of(route.model()));
        AiModelCapabilityEntity capability = new AiModelCapabilityEntity();
        capability.setModelId(route.model().getId());
        capability.setCapability("TEXT_GENERATION");
        capability.setStatus("ENABLED");
        when(capabilityMapper.selectList(any())).thenReturn(List.of(capability));
        when(router.route(route.model().getId(), route.model().getServiceType())).thenReturn(route);
    }

    private void preparePrincipalAndProvider() {
        when(currentPrincipal.require()).thenReturn(new AuthenticatedUser(9L, "13800000009", "session", LocalDateTime.now().plusHours(1)));
        when(providerMapper.selectById(1L)).thenReturn(provider());
        when(configMapper.selectOne(any())).thenReturn(config("http://127.0.0.1:1/v1"));
    }

    private AiModelRoute route(String baseUrl) {
        AiModelEntity model = new AiModelEntity();
        model.setId(10L);
        model.setProviderId(1L);
        model.setModelCode("platform-connectivity-model");
        model.setServiceType("TEXT");
        model.setStatus("ENABLED");
        AiProviderConfigEntity config = config(baseUrl);
        return new AiModelRoute(model, provider(), config, new OpenAiAdapter(secretCodec, new ObjectMapper()));
    }

    private AiProviderEntity provider() {
        AiProviderEntity provider = new AiProviderEntity();
        provider.setId(1L);
        provider.setCode("OpenAI");
        provider.setStatus("ENABLED");
        return provider;
    }

    private AiProviderEntity arkProvider() {
        AiProviderEntity provider = new AiProviderEntity();
        provider.setId(1L);
        provider.setName("火山方舟");
        provider.setCode("VOLCENGINE_ARK");
        provider.setStatus("ENABLED");
        return provider;
    }

    private AiModelEntity seedanceModel(String modelCode) {
        AiModelEntity model = new AiModelEntity();
        model.setId(10L);
        model.setProviderId(1L);
        model.setCode("SEEDANCE_2_0_MINI");
        model.setName("Seedance 2.0 mini");
        model.setModelCode(modelCode);
        model.setServiceType("VIDEO");
        model.setStatus("DISABLED");
        model.setIsDefault(true);
        model.setSort(330);
        model.setCreatedAt(LocalDateTime.now());
        model.setUpdatedAt(LocalDateTime.now());
        return model;
    }

    private AiProviderConfigEntity config(String baseUrl) {
        AiProviderConfigEntity config = new AiProviderConfigEntity();
        config.setId(2L);
        config.setProviderId(1L);
        config.setBaseUrl(baseUrl);
        config.setApiKeyCipher(secretCodec.encrypt("sk-real-platform-test"));
        config.setStatus("ENABLED");
        return config;
    }

    private HttpServer server(int status, AtomicReference<String> authorization, AtomicReference<String> body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = (status == 200
                ? "{\"id\":\"connectivity-test\",\"choices\":[{\"message\":{\"content\":\"ok\"}}]}"
                : "{\"error\":\"invalid credential\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        return server;
    }
}

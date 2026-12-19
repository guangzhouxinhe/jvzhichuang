package com.antshorttv.workflowagent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.antshorttv.ai.AiCapability;
import com.antshorttv.ai.AiChatMessage;
import com.antshorttv.ai.AiChatRole;
import com.antshorttv.ai.AiInvocationResult;
import com.antshorttv.ai.AiInvocationService;
import com.antshorttv.ai.AiTextResponse;
import com.antshorttv.ai.AiToolCall;
import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.workflowagent.WorkflowAgentProperties;
import com.antshorttv.workflowagent.agent.WorkflowAgentRecord;
import com.antshorttv.workflowagent.agent.WorkflowAgentCommand;
import com.antshorttv.workflowagent.agent.WorkflowAgentService;
import com.antshorttv.workflowagent.skill.WorkflowSkillService;
import com.antshorttv.workflowagent.skill.WorkflowSkillView;
import com.antshorttv.workflowagent.tool.ReviewToolScope;
import com.antshorttv.workflowagent.tool.ScreenplayToolDataService;
import com.antshorttv.workflowagent.tool.SplitToolFixture;
import com.antshorttv.workflowagent.tool.ToolFailurePolicy;
import com.antshorttv.workflowagent.tool.ToolRiskLevel;
import com.antshorttv.workflowagent.tool.WorkflowToolDefinition;
import com.antshorttv.workflowagent.tool.WorkflowToolExecutor;
import com.antshorttv.workflowagent.tool.WorkflowToolRegistry;
import com.antshorttv.workflowagent.tool.WorkflowToolSchemaValidator;
import com.antshorttv.workflowagent.tool.WorkflowToolValidationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WorkflowAgentRunnerTest {
    private final WorkflowAgentService agents = mock(WorkflowAgentService.class);
    private final WorkflowSkillService skills = mock(WorkflowSkillService.class);
    private final AiInvocationService invocation = mock(AiInvocationService.class);
    private final WorkflowAgentRunRepository runs = mock(WorkflowAgentRunRepository.class);
    private final WorkflowAgentScopeGuard scopeGuard = mock(WorkflowAgentScopeGuard.class);
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger toolExecutions = new AtomicInteger();
    private WorkflowAgentRunner runner;

    @BeforeEach
    void setUp() throws Exception {
        WorkflowToolDefinition tool = new WorkflowToolDefinition(
            "read_episode_script", "读取剧集", "读取当前剧集",
            json.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.READ_ONLY,
            ToolFailurePolicy.TERMINAL,
            new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    toolExecutions.incrementAndGet();
                    try {
                        return json.readTree("{\"content\":\"第一集\"}");
                    } catch (java.io.IOException exception) {
                        throw new IllegalStateException(exception);
                    }
                }
            }
        );
        WorkflowAgentProperties properties = new WorkflowAgentProperties();
        properties.setRunTimeoutSeconds(30);
        runner = new WorkflowAgentRunner(
            agents, skills, new WorkflowToolRegistry(List.of(tool)), new WorkflowToolSchemaValidator(),
            invocation, runs, scopeGuard, properties, json
        );
        when(runs.start(any())).thenReturn(101L);
        when(skills.detail("rewrite-guide")).thenReturn(new WorkflowSkillView(
            "rewrite-guide", "改写指南", "规范", "---\nname: rewrite-guide\ndescription: 规范\n---\n先保留情节。",
            "hash-1", List.of("screenplay-agent")
        ));
        when(agents.loadForRun("screenplay-agent")).thenReturn(agent(3, List.of("rewrite-guide"),
            List.of("read_episode_script")));
    }

    @Test
    void composesSkillsAndCompletesAValidatedMultiStepToolLoop() {
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("call-1", "read_episode_script", "{}")), 501L))
            .thenReturn(result("改写完成", List.of(), 502L));

        WorkflowAgentRunResult result = runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "改写当前剧集", 7L, 25L, 91L, null, 9L
        ));

        assertThat(result.runId()).isEqualTo(101L);
        assertThat(result.output()).isEqualTo("改写完成");
        assertThat(toolExecutions).hasValue(1);
        verify(runs).complete(101L, "改写完成");
        verify(runs).recordModelStep(101L, 1, 501L, List.of(new AiToolCall(
            "call-1", "read_episode_script", "{}")), null);
        verify(runs).recordToolStep(101L, 2, "read_episode_script", "{}", "{\"content\":\"第一集\"}");

        var firstRequest = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.atLeastOnce()).invokeText(firstRequest.capture());
        assertThat(firstRequest.getAllValues().get(0).textRequest().messages())
            .extracting(AiChatMessage::content)
            .contains("改写当前剧集");
        assertThat(firstRequest.getAllValues().get(0).textRequest().messages().get(0).content())
            .contains("screenplay-agent", "rewrite-guide", "先保留情节");
    }

    @Test
    void placesStableContextBeforeDynamicInstructionAndForwardsCacheIdentity() {
        when(invocation.invokeText(any())).thenReturn(result("完成", List.of(), 503L));

        runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "仅检查时间线", 7L, 25L, 91L, null, null, null, 9L,
            null, null, null, null, null,
            "公共规则\n结构索引\n冻结剧本", "review-cache-v1", Map.of("retention", "short")
        ));

        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation).invokeText(requests.capture());
        assertThat(requests.getValue().textRequest().messages())
            .extracting(AiChatMessage::content)
            .containsExactly(
                "公共规则\n结构索引\n冻结剧本",
                requests.getValue().textRequest().messages().get(1).content(),
                "仅检查时间线"
            );
        assertThat(requests.getValue().textRequest().messages().get(1).content())
            .contains("screenplay-agent", "rewrite-guide");
        assertThat(requests.getValue().textRequest().messages())
            .extracting(AiChatMessage::role)
            .containsExactly(AiChatRole.SYSTEM, AiChatRole.SYSTEM, AiChatRole.USER);
        assertThat(requests.getValue().textRequest().promptCacheKey()).isEqualTo("review-cache-v1");
        assertThat(requests.getValue().textRequest().promptCacheOptions())
            .containsEntry("retention", "short");
    }

    @Test
    void episodeSummaryHostPreloadsTrustedEpisodeBeforeTheFirstModelRequest() {
        List<String> executed = new ArrayList<>();
        WorkflowToolDefinition read = storyboardRead("read_current_episode", executed,
            json.createObjectNode().put("content", "CURRENT_EPISODE").put("fingerprint", "fp"));
        WorkflowToolDefinition save = tool("save_episode_summary");
        runner = runnerWith(List.of(read, save), 30);
        when(agents.loadForRun("short-drama-episode-summary")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-episode-summary", "概要", "", "概要阶段规则", 8L,
            new BigDecimal("0.2"), 4096, 4, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", "save_episode_summary")));
        when(invocation.invokeText(any())).thenAnswer(ignored -> {
            assertThat(executed).containsExactly("read_current_episode");
            return result(null, List.of(new AiToolCall("save", "save_episode_summary", "{}")), 504L);
        });

        runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-episode-summary", "直接保存", 7L, 25L, 91L, 77L,
            null, null, 9L, null, null, null, 8L, null,
            "公共剧集上下文\nCURRENT_EPISODE", "episode-cache", Map.of()));

        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation).invokeText(requests.capture());
        assertThat(requests.getValue().textRequest().tools())
            .extracting(com.antshorttv.ai.AiToolDefinition::code)
            .containsExactly("save_episode_summary");
        assertThat(requests.getValue().textRequest().messages())
            .extracting(AiChatMessage::content)
            .satisfiesExactly(
                content -> assertThat(content).isEqualTo("公共剧集上下文\nCURRENT_EPISODE"),
                content -> assertThat(content).contains("概要阶段规则"),
                content -> assertThat(content).isEqualTo("直接保存"),
                content -> assertThat(content).contains("已完成 read_current_episode", "不要再次读取")
                    .doesNotContain("CURRENT_EPISODE"));
        verify(runs).recordToolStep(101L, 1, "read_current_episode", "{}",
            "{\"content\":\"CURRENT_EPISODE\",\"fingerprint\":\"fp\"}");
    }

    @Test
    void episodeSummaryDoesNotExposeOrAllowCrossStageTools() {
        WorkflowToolDefinition read = storyboardRead("read_current_episode", new ArrayList<>(),
            json.createObjectNode().put("content", "CURRENT_EPISODE").put("fingerprint", "fp"));
        runner = runnerWith(List.of(read, tool("save_episode_summary"), tool("save_episode_assets")), 30);
        when(agents.loadForRun("short-drama-episode-summary")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-episode-summary", "概要", "", "概要阶段规则", 8L,
            new BigDecimal("0.2"), 4096, 4, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", "save_episode_summary")));
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("cross-stage", "save_episode_assets", "{}")), 505L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-episode-summary", "直接保存", 7L, 25L, 91L, 77L,
            null, null, 9L))).isInstanceOf(BusinessException.class).hasMessageContaining("未授权");

        var request = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation).invokeText(request.capture());
        assertThat(request.getValue().textRequest().tools())
            .extracting(com.antshorttv.ai.AiToolDefinition::code)
            .containsExactly("save_episode_summary");
    }

    @ParameterizedTest
    @CsvSource({
        "short-drama-episode-summary,save_episode_summary,true",
        "short-drama-episode-summary,save_episode_summary,false",
        "short-drama-asset-recognition,save_episode_assets,true",
        "short-drama-asset-recognition,save_episode_assets,false"
    })
    void preloadedStagesWithoutLookupAuthorizationExposeOnlyTheirSaveAndAnnounceReadCompletion(
        String agentCode, String saveCode, boolean stableContext
    ) {
        List<String> executed = new ArrayList<>();
        var read = storyboardRead("read_current_episode", executed,
            json.createObjectNode().put("content", "CURRENT_EPISODE").put("assetCatalog", "CURRENT_ASSETS"));
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            saveCode, "保存当前阶段", "保存当前阶段",
            json.createObjectNode().put("type", "object"), json.createObjectNode().put("type", "object"),
            ToolRiskLevel.WRITE, ToolFailurePolicy.TERMINAL, tool(saveCode).executor());
        runner = runnerWith(List.of(read, save), 30);
        when(agents.loadForRun(agentCode)).thenReturn(new WorkflowAgentRecord(
            6L, agentCode, "当前阶段", "", "先读取当前剧集，再保存", 8L,
            new BigDecimal("0.2"), 4096, 4, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", saveCode)));
        when(invocation.invokeText(any())).thenAnswer(call -> {
            assertThat(executed).containsExactly("read_current_episode");
            com.antshorttv.ai.AiInvocationRequest request = call.getArgument(0);
            assertThat(request.textRequest().tools()).extracting(com.antshorttv.ai.AiToolDefinition::code)
                .containsExactly(saveCode);
            var messages = request.textRequest().messages();
            assertThat(messages.get(messages.size() - 1).content())
                .contains("已完成 read_current_episode", "不要再次读取", saveCode);
            if (stableContext) {
                assertThat(messages.get(0).content()).isEqualTo("冻结上下文 CURRENT_EPISODE");
                assertThat(request.textRequest().promptCacheKey()).isEqualTo("stable-cache-key");
            }
            if (!stableContext || agentCode.equals("short-drama-asset-recognition")) {
                assertThat(messages.get(messages.size() - 1).content()).contains("CURRENT_EPISODE", "CURRENT_ASSETS");
            }
            String payload = saveCode.equals("save_episode_assets")
                ? "{\"schemaVersion\":1,\"characters\":[],\"characterLooks\":[],\"scenes\":[],\"props\":[],\"propVariants\":[]}"
                : "{}";
            return result(null, List.of(new AiToolCall("save", saveCode, payload)), 506L);
        });
        runner.runFormal(new WorkflowAgentRunInput(
            agentCode, "分析当前剧集", 7L, 25L, 91L, 77L, null, null, 9L,
            null, null, null, 8L, null,
            stableContext ? "冻结上下文 CURRENT_EPISODE" : null, "stable-cache-key", Map.of()));
        assertThat(executed).containsExactly("read_current_episode");
        verify(invocation).invokeText(any());
        verify(runs).complete(org.mockito.ArgumentMatchers.eq(101L), any());
    }

    @Test
    void assetRecognitionSearchesInspectsAndSavesWhenThePreloadedCatalogIsIncomplete() throws Exception {
        List<String> executed = new ArrayList<>();
        var read = lookupWorkflowTool("read_current_episode", executed, (context, args) -> {
            var output = json.createObjectNode().put("content", "测试角色进入房间。");
            output.putObject("assetCatalog").putObject("pages").putObject("characters").put("hasMore", true);
            return output;
        });
        var search = lookupWorkflowTool("search_script_assets", executed, (context, args) -> {
            assertThat(args.path("query").asText()).isEqualTo("测试角色");
            var output = json.createObjectNode();
            output.putArray("items").addObject().put("assetKey", "c_9").put("name", "测试角色");
            return output;
        });
        var details = lookupWorkflowTool("read_asset_details", executed, (context, args) -> {
            assertThat(args.path("assetKeys").get(0).asText()).isEqualTo("c_9");
            return json.createObjectNode().put("assetKey", "c_9").put("existingLook", "白色衬衫");
        });
        var save = lookupWorkflowTool("save_episode_assets", executed, (context, args) -> {
            assertThat(args.path("characters").get(0).path("assetKey").asText()).isEqualTo("c_9");
            return json.createObjectNode().put("saved", true);
        });
        configureLookupAgent("short-drama-asset-recognition", List.of(read, search, details, save, tool("read_project_context")),
            List.of("read_current_episode", "search_script_assets", "read_asset_details", "save_episode_assets", "read_project_context"));
        AtomicInteger round = new AtomicInteger();
        when(invocation.invokeText(any())).thenAnswer(call -> {
            com.antshorttv.ai.AiInvocationRequest request = call.getArgument(0);
            assertThat(request.textRequest().tools()).extracting(com.antshorttv.ai.AiToolDefinition::code)
                .containsExactly("search_script_assets", "read_asset_details", "save_episode_assets");
            assertThat(request.textRequest().maxTokens()).isEqualTo(32768);
            assertThat(request.textRequest().messages().get(0).content())
                .contains("资产识别工具执行协议", "search_script_assets", "read_asset_details", "剧情事实仍只能来自当前剧集");
            int current = round.incrementAndGet();
            if (current == 1) {
                String handoff = request.textRequest().messages().get(request.textRequest().messages().size() - 1).content();
                assertThat(handoff).contains("按需", "search_script_assets", "read_asset_details").doesNotContain("直接调用 save_episode_assets");
                return result(null, List.of(new AiToolCall("search", "search_script_assets", "{\"assetType\":\"CHARACTER\",\"query\":\"测试角色\"}")), 1301L);
            }
            if (current == 2) return result(null, List.of(new AiToolCall("details", "read_asset_details", "{\"assetKeys\":[\"c_9\"]}")), 1302L);
            return result(null, List.of(new AiToolCall("save", "save_episode_assets", lookupSavePayload())), 1303L);
        });
        var result = runner.runFormal(lookupInput("short-drama-asset-recognition"));
        assertThat(result.output()).contains("saved");
        assertThat(executed).containsExactly("read_current_episode", "search_script_assets", "read_asset_details", "save_episode_assets");
        verify(invocation, org.mockito.Mockito.times(3)).invokeText(any());
        var start = org.mockito.ArgumentCaptor.forClass(WorkflowAgentRunStart.class);
        verify(runs).start(start.capture());
        assertThat(start.getValue().promptSnapshot()).contains("资产识别工具执行协议");
        verify(runs).complete(org.mockito.ArgumentMatchers.eq(101L), any());
    }

    @Test
    void assetSaveCorrectionCanReadAuthorizedDetailsBeforeRetryingTheSave() throws Exception {
        List<String> executed = new ArrayList<>(); var attempts = new AtomicInteger();
        var read = lookupWorkflowTool("read_current_episode", executed, (c, a) -> json.createObjectNode().put("content", "测试角色"));
        var search = lookupWorkflowTool("search_script_assets", executed, (c, a) -> json.createObjectNode().put("assetKey", "c_9"));
        var details = lookupWorkflowTool("read_asset_details", executed, (c, a) -> json.createObjectNode().put("assetKey", "c_9"));
        var save = lookupWorkflowTool("save_episode_assets", executed, (c, a) -> {
            if (attempts.incrementAndGet() == 1) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请核对已有形态");
            return json.createObjectNode().put("saved", true);
        });
        configureLookupAgent("short-drama-asset-recognition", List.of(read, search, details, save),
            List.of("read_current_episode", "search_script_assets", "read_asset_details", "save_episode_assets"));
        AtomicInteger round = new AtomicInteger();
        when(invocation.invokeText(any())).thenAnswer(call -> {
            com.antshorttv.ai.AiInvocationRequest request = call.getArgument(0);
            int current = round.incrementAndGet();
            if (current == 1) return result(null, List.of(new AiToolCall("search", "search_script_assets", "{}")), 1311L);
            if (current == 3) {
                assertThat(request.textRequest().messages().get(request.textRequest().messages().size() - 1).content())
                    .contains("search_script_assets", "read_asset_details").doesNotContain("不得再次读取正文或其他上下文");
                return result(null, List.of(new AiToolCall("details", "read_asset_details", "{\"assetKeys\":[\"c_9\"]}")), 1313L);
            }
            return result(null, List.of(new AiToolCall("save" + current, "save_episode_assets", lookupSavePayload())), 1310L + current);
        });
        runner.runFormal(lookupInput("short-drama-asset-recognition"));
        assertThat(attempts).hasValue(2);
        assertThat(executed).containsExactly("read_current_episode", "search_script_assets", "save_episode_assets", "read_asset_details", "save_episode_assets");
        verify(invocation, org.mockito.Mockito.times(4)).invokeText(any());
        verify(runs).complete(org.mockito.ArgumentMatchers.eq(101L), any());
    }

    @Test
    void episodeSummaryDoesNotExposeAssetLookupsEvenWhenTheyAreConfigured() throws Exception {
        List<String> executed = new ArrayList<>();
        var definitions = List.of(lookupWorkflowTool("read_current_episode", executed, (c, a) -> json.createObjectNode().put("content", "当前剧集")),
            tool("search_script_assets"), tool("read_asset_details"), lookupWorkflowTool("save_episode_summary", executed, (c, a) -> json.createObjectNode().put("saved", true)));
        configureLookupAgent("short-drama-episode-summary", definitions,
            List.of("read_current_episode", "search_script_assets", "read_asset_details", "save_episode_summary"));
        when(invocation.invokeText(any())).thenAnswer(call -> {
            com.antshorttv.ai.AiInvocationRequest request = call.getArgument(0);
            assertThat(request.textRequest().tools()).extracting(com.antshorttv.ai.AiToolDefinition::code).containsExactly("save_episode_summary");
            return result(null, List.of(new AiToolCall("save", "save_episode_summary", "{}")), 1321L);
        });
        runner.runFormal(lookupInput("short-drama-episode-summary"));
        assertThat(executed).containsExactly("read_current_episode", "save_episode_summary");
    }

    @Test
    void missingLookupAuthorizationStillRejectsAHallucinatedSearch() throws Exception {
        List<String> executed = new ArrayList<>();
        var read = lookupWorkflowTool("read_current_episode", executed, (c, a) -> json.createObjectNode().put("content", "当前剧集"));
        var search = lookupWorkflowTool("search_script_assets", executed, (c, a) -> json.createObjectNode());
        configureLookupAgent("short-drama-asset-recognition", List.of(read, search, tool("save_episode_assets")),
            List.of("read_current_episode", "save_episode_assets"));
        when(invocation.invokeText(any())).thenReturn(result(null, List.of(new AiToolCall("search", "search_script_assets", "{}")), 1331L));
        assertThatThrownBy(() -> runner.runFormal(lookupInput("short-drama-asset-recognition")))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.WORKFLOW_AGENT_TOOL_UNAUTHORIZED));
        assertThat(executed).containsExactly("read_current_episode");
    }

    @Test
    void assetLookupCannotOverrideTheTrustedTenantOrProject() throws Exception {
        List<String> executed = new ArrayList<>();
        var read = lookupWorkflowTool("read_current_episode", executed, (c, a) -> json.createObjectNode().put("content", "当前剧集"));
        var search = lookupWorkflowTool("search_script_assets", executed, (c, a) -> json.createObjectNode());
        configureLookupAgent("short-drama-asset-recognition", List.of(read, search, tool("save_episode_assets")),
            List.of("read_current_episode", "search_script_assets", "save_episode_assets"));
        when(invocation.invokeText(any())).thenReturn(result(null, List.of(new AiToolCall("search", "search_script_assets", "{\"tenantId\":999,\"projectId\":888}")), 1341L));
        assertThatThrownBy(() -> runner.runFormal(lookupInput("short-drama-asset-recognition")))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.WORKFLOW_AGENT_TOOL_INVALID));
        assertThat(executed).containsExactly("read_current_episode");
    }

    @Test
    void assetLookupsDoNotReenableReadingTheEpisodeAfterHostPreload() throws Exception {
        List<String> executed = new ArrayList<>();
        var read = lookupWorkflowTool("read_current_episode", executed, (c, a) -> json.createObjectNode().put("content", "当前剧集"));
        configureLookupAgent("short-drama-asset-recognition", List.of(read, tool("save_episode_assets")),
            List.of("read_current_episode", "save_episode_assets"));
        when(invocation.invokeText(any())).thenReturn(result(null, List.of(new AiToolCall("read-again", "read_current_episode", "{}")), 1351L));
        assertThatThrownBy(() -> runner.runFormal(lookupInput("short-drama-asset-recognition")))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.REQUIRED_TOOL_NOT_CALLED));
        assertThat(executed).containsExactly("read_current_episode");
    }

    @Test
    void assetSaveFailurePairsFeedbackForSkippedParallelToolsBeforeTheNextModelRound() throws Exception {
        List<String> executed = new ArrayList<>(); AtomicInteger saves = new AtomicInteger();
        var read = lookupWorkflowTool("read_current_episode", executed, (c, a) -> json.createObjectNode().put("content", "当前剧集"));
        var details = lookupWorkflowTool("read_asset_details", executed, (c, a) -> json.createObjectNode());
        var save = lookupWorkflowTool("save_episode_assets", executed, (c, a) -> {
            if (saves.incrementAndGet() == 1) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "需要修正字段");
            return json.createObjectNode().put("saved", true);
        });
        configureLookupAgent("short-drama-asset-recognition", List.of(read, details, save),
            List.of("read_current_episode", "read_asset_details", "save_episode_assets"));
        AtomicInteger round = new AtomicInteger();
        when(invocation.invokeText(any())).thenAnswer(call -> {
            if (round.incrementAndGet() == 1) return result(null, List.of(
                new AiToolCall("bad-save", "save_episode_assets", lookupSavePayload()),
                new AiToolCall("skipped-details", "read_asset_details", "{}")), 1361L);
            com.antshorttv.ai.AiInvocationRequest request = call.getArgument(0);
            var feedback = request.textRequest().messages().stream().filter(m -> m.role() == AiChatRole.TOOL).toList();
            assertThat(feedback).extracting(AiChatMessage::toolCallId).containsExactly("bad-save", "skipped-details");
            assertThat(feedback.get(1).content()).contains("未执行");
            assertThat(executed).containsExactly("read_current_episode", "save_episode_assets");
            return result(null, List.of(new AiToolCall("good-save", "save_episode_assets", lookupSavePayload())), 1362L);
        });
        runner.runFormal(lookupInput("short-drama-asset-recognition"));
        assertThat(saves).hasValue(2);
        assertThat(executed).containsExactly("read_current_episode", "save_episode_assets", "save_episode_assets");
    }

    @ParameterizedTest
    @CsvSource({"false,0,5,2", "true,0,7,3", "true,2,11,5"})
    void eightAssetNamesCanBeBatchMatchedAndSavedWithinTwelveSteps(
        boolean inspectDetails, int correctiveSaves, int finalStep, int modelRequests
    ) throws Exception {
        List<String> executed = new ArrayList<>();
        var batch = json.createObjectNode();
        var queries = batch.putArray("queries");
        for (String name : List.of("周调解员", "林记录员", "百味楼会议室", "胡百德的手机", "对账单", "记事本", "协议", "文件夹")) {
            String type = queries.size() < 2 ? "CHARACTER" : queries.size() == 2 ? "SCENE" : "PROP";
            queries.addObject().put("assetType", type).put("query", name);
        }
        var read = lookupWorkflowTool("read_current_episode", executed, (c, a) -> json.createObjectNode().put("content", "当前集原文"));
        var search = lookupWorkflowTool("search_script_assets", executed, (c, a) -> {
            assertThat(a.path("queries").size()).isEqualTo(8);
            return json.createObjectNode().set("results", json.createArrayNode());
        });
        var details = lookupWorkflowTool("read_asset_details", executed, (c, a) -> json.createObjectNode().put("assetKey", "c_9"));
        AtomicInteger saves = new AtomicInteger();
        var save = lookupWorkflowTool("save_episode_assets", executed, (c, a) -> {
            if (saves.getAndIncrement() < correctiveSaves) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "仅修正证据");
            return json.createObjectNode().put("saved", true);
        });
        configureLookupAgent("short-drama-asset-recognition", List.of(read, search, details, save),
            List.of("read_current_episode", "search_script_assets", "read_asset_details", "save_episode_assets"));
        AtomicInteger rounds = new AtomicInteger();
        when(invocation.invokeText(any())).thenAnswer(call -> {
            com.antshorttv.ai.AiInvocationRequest request = call.getArgument(0);
            assertThat(request.textRequest().messages().get(0).content()).contains("queries", "批量查重", "预留步数");
            int round = rounds.incrementAndGet();
            if (round == 1) return result(null, List.of(new AiToolCall("batch", "search_script_assets", batch.toString())), 1360L + round);
            if (round == 2 && inspectDetails) return result(null,
                List.of(new AiToolCall("details", "read_asset_details", "{\"assetKeys\":[\"c_9\"]}")), 1360L + round);
            return result(null, List.of(new AiToolCall("save-" + round, "save_episode_assets", lookupSavePayload())), 1360L + round);
        });
        assertThat(runner.runFormal(lookupInput("short-drama-asset-recognition")).output()).contains("saved");
        assertThat(executed.stream().filter("search_script_assets"::equals).count()).isEqualTo(1);
        verify(invocation, org.mockito.Mockito.times(modelRequests)).invokeText(any());
        verify(runs).recordToolStep(org.mockito.ArgumentMatchers.eq(101L), org.mockito.ArgumentMatchers.eq(finalStep),
            org.mockito.ArgumentMatchers.eq("save_episode_assets"), any(), any());
        var start = org.mockito.ArgumentCaptor.forClass(WorkflowAgentRunStart.class);
        verify(runs).start(start.capture());
        assertThat(start.getValue().maxSteps()).isEqualTo(12);
    }

    @ParameterizedTest
    @CsvSource({"VALIDATION_ERROR,true", "FORBIDDEN,false", "WORKFLOW_AGENT_TOOL_INVALID,false"})
    void onlyBatchValidationErrorsCanReturnToTheModelForSmallerBatches(String errorCode, boolean recoverable) throws Exception {
        List<String> executed = new ArrayList<>();
        AtomicInteger searches = new AtomicInteger();
        var read = lookupWorkflowTool("read_current_episode", executed, (c, a) -> json.createObjectNode().put("content", "当前集原文"));
        var search = lookupWorkflowTool("search_script_assets", executed, (c, a) -> {
            if (searches.getAndIncrement() == 0) throw new BusinessException(ErrorCode.valueOf(errorCode), "批量响应超限，请减少 queries");
            return json.createObjectNode().set("results", json.createArrayNode());
        });
        var save = lookupWorkflowTool("save_episode_assets", executed, (c, a) -> json.createObjectNode().put("saved", true));
        configureLookupAgent("short-drama-asset-recognition", List.of(read, search, save),
            List.of("read_current_episode", "search_script_assets", "save_episode_assets"));
        AtomicInteger rounds = new AtomicInteger();
        when(invocation.invokeText(any())).thenAnswer(call -> {
            int round = rounds.incrementAndGet();
            if (round <= 2) {
                if (round == 2) {
                    com.antshorttv.ai.AiInvocationRequest request = call.getArgument(0);
                    assertThat(request.textRequest().messages()).anySatisfy(m ->
                        assertThat(m.content()).contains("批量响应超限"));
                }
                return result(null, List.of(new AiToolCall("batch-" + round, "search_script_assets",
                    "{\"queries\":[{\"assetType\":\"PROP\",\"query\":\"手机\"}]}")), 1370L + round);
            }
            return result(null, List.of(new AiToolCall("save", "save_episode_assets", lookupSavePayload())), 1373L);
        });
        if (recoverable) {
            assertThat(runner.runFormal(lookupInput("short-drama-asset-recognition")).output()).contains("saved");
            assertThat(executed).containsExactly("read_current_episode", "search_script_assets", "search_script_assets", "save_episode_assets");
        } else {
            assertThatThrownBy(() -> runner.runFormal(lookupInput("short-drama-asset-recognition")))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.valueOf(errorCode)));
            assertThat(executed).containsExactly("read_current_episode", "search_script_assets");
            verify(invocation, org.mockito.Mockito.times(1)).invokeText(any());
        }
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void assetDetailsDefaultToFullAndAutomaticSummaryDoesNotConsumeAnotherToolStep(boolean degraded) throws Exception {
        List<String> executed = new ArrayList<>();
        var read = lookupWorkflowTool("read_current_episode", executed, (c, a) -> json.createObjectNode().put("content", "本集原文"));
        var details = lookupWorkflowTool("read_asset_details", executed, (c, a) -> {
            var response = json.createObjectNode().put("detailLevel", degraded ? "SUMMARY" : "FULL").put("degraded", degraded);
            var variant = response.putArray("items").addObject().put("assetKey", "c_9")
                .putArray("variants").addObject().put("variantKey", "v_9").put("name", "白色衬衫")
                .put("hasPrompt", true).put("contentTruncated", degraded);
            variant.putObject("content").put("description", "白色衬衫");
            if (!degraded) ((com.fasterxml.jackson.databind.node.ObjectNode) variant.path("content")).put("prompt", "原有完整提示词");
            return response;
        });
        var save = lookupWorkflowTool("save_episode_assets", executed, (c, a) -> json.createObjectNode().put("saved", true));
        configureLookupAgent("short-drama-asset-recognition", List.of(read, details, save),
            List.of("read_current_episode", "read_asset_details", "save_episode_assets"));
        AtomicInteger rounds = new AtomicInteger();
        when(invocation.invokeText(any())).thenAnswer(call -> {
            com.antshorttv.ai.AiInvocationRequest request = call.getArgument(0);
            assertThat(request.textRequest().messages().get(0).content()).contains("默认返回FULL", "自动降级SUMMARY", "hasPrompt=true");
            if (rounds.incrementAndGet() == 1) return result(null,
                List.of(new AiToolCall("details", "read_asset_details", "{\"assetKeys\":[\"c_9\"]}")), 1381L);
            assertThat(request.textRequest().messages()).anySatisfy(message ->
                assertThat(message.content()).contains("\"detailLevel\":\"" + (degraded ? "SUMMARY" : "FULL") + "\""));
            return result(null, List.of(new AiToolCall("save", "save_episode_assets", lookupSavePayload())), 1382L);
        });
        assertThat(runner.runFormal(lookupInput("short-drama-asset-recognition")).output()).contains("saved");
        assertThat(executed).containsExactly("read_current_episode", "read_asset_details", "save_episode_assets");
        verify(invocation, org.mockito.Mockito.times(2)).invokeText(any());
        verify(runs).recordToolStep(org.mockito.ArgumentMatchers.eq(101L), org.mockito.ArgumentMatchers.eq(5),
            org.mockito.ArgumentMatchers.eq("save_episode_assets"), any(), any());
    }

    @Test
    void executesTenantAssetSnapshotForItsOwnTeam() throws Exception {
        String agentCode = "short-drama-asset-recognition";
        String skillCode = "short-drama-asset-recognition-framework";
        List<String> executed = new ArrayList<>();
        var read = lookupWorkflowTool("read_current_episode", executed,
            (c, a) -> json.createObjectNode().put("content", "Test character"));
        var save = lookupWorkflowTool("save_episode_assets", executed,
            (c, a) -> json.createObjectNode().put("saved", true));
        configureLookupAgent(agentCode, List.of(read, save), List.of("read_current_episode", "save_episode_assets"));
        String content = "---\nname: asset\ndescription: asset extraction\npurpose: asset-extraction\n---\nExtract assets.";
        when(skills.detail(skillCode)).thenReturn(new WorkflowSkillView(skillCode, "Assets", "", content, "s1", List.of(agentCode)));
        var plan = new WorkflowAgentExecutionPlan(agents.loadForRun(agentCode),
            List.of(new WorkflowAgentSkillSnapshot(skillCode, "Team assets", "t1", content, "TENANT", 7L)), 7L);
        when(invocation.invokeText(any())).thenReturn(
            result(null, List.of(new AiToolCall("save", "save_episode_assets", lookupSavePayload())), 1301L));

        assertThat(runner.runFormal(plan, lookupInput(agentCode)).output()).contains("saved");
        assertThat(executed).containsExactly("read_current_episode", "save_episode_assets");
    }

    private void configureLookupAgent(String code, List<WorkflowToolDefinition> definitions, List<String> authorized) {
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun(code)).thenReturn(new WorkflowAgentRecord(6L, code, "识别测试", "", "先读取，再匹配并保存", 8L,
            new BigDecimal("0.2"), 32768, 12, "ENABLED", 0L, 9L, 9L, LocalDateTime.now(), LocalDateTime.now(), List.of(), authorized));
    }

    private WorkflowAgentRunInput lookupInput(String code) {
        return new WorkflowAgentRunInput(code, "识别当前剧集", 7L, 25L, 91L, 77L, null, null, 9L)
            .withTrustedToolState(Map.of("assetScope", "ALL", "assetPromptPolicy", "FILL_EMPTY"));
    }

    private String lookupSavePayload() {
        return "{\"schemaVersion\":1,\"characters\":[{\"assetKey\":\"c_9\",\"name\":\"测试角色\"}],\"characterLooks\":[],\"scenes\":[],\"props\":[],\"propVariants\":[]}";
    }

    private WorkflowToolDefinition lookupWorkflowTool(String code, List<String> executed,
        java.util.function.BiFunction<com.antshorttv.workflowagent.tool.ToolExecutionContext, JsonNode, JsonNode> action) throws Exception {
        return new WorkflowToolDefinition(code, code, code, json.readTree("{\"type\":\"object\"}"),
            json.readTree("{\"type\":\"object\"}"), code.startsWith("save_") ? ToolRiskLevel.WRITE : ToolRiskLevel.READ_ONLY,
            ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                @Override public JsonNode execute(com.antshorttv.workflowagent.tool.ToolExecutionContext context, JsonNode args) {
                    assertThat(context.tenantId()).isEqualTo(7L);
                    assertThat(context.projectId()).isEqualTo(25L);
                    assertThat(context.episodeId()).isEqualTo(91L);
                    assertThat(context.scriptId()).isEqualTo(77L);
                    assertThat(context.runState().get("assetPromptPolicy", String.class)).isEqualTo("FILL_EMPTY");
                    executed.add(code); return action.apply(context, args);
                }
            });
    }

    @Test
    void assetRecognitionRejectsTruncatedOutputBeforeExecutingAnySave() throws Exception {
        AtomicInteger saves = new AtomicInteger();
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_episode_assets", "保存资产", "保存", json.readTree("{\"type\":\"object\"}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.WRITE,
            ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                @Override
                public JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    JsonNode arguments
                ) {
                    saves.incrementAndGet();
                    return json.createObjectNode().put("saved", true);
                }
            });
        runner = runnerWith(List.of(tool("read_current_episode"), save), 30);
        when(agents.loadForRun("short-drama-asset-recognition")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-asset-recognition", "资产识别", "", "执行", 8L,
            new BigDecimal("0.2"), 16384, 6, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(), List.of(
                "read_current_episode", "save_episode_assets")));
        when(invocation.invokeText(any())).thenReturn(truncatedWithCalls(507L, List.of(
            new AiToolCall("save", "save_episode_assets", "{}"))));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-recognition", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L)))
            .isInstanceOf(WorkflowAgentTruncatedOutputException.class);

        assertThat(saves).hasValue(0);
    }

    @Test
    void rejectsAnUnassociatedToolBeforeExecution() {
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("call-x", "save_episode_script", "{\"content\":\"x\"}")), 503L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "保存", 7L, 25L, 91L, null, 9L
        ))).isInstanceOf(BusinessException.class).hasMessageContaining("未授权");

        assertThat(toolExecutions).hasValue(0);
        verify(runs).fail(org.mockito.ArgumentMatchers.eq(101L), any(), any());
    }

    @Test
    void rejectsModelSuppliedScopeAndHonorsStepLimit() {
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("call-x", "read_episode_script", "{\"projectId\":999}")), 504L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "读取", 7L, 25L, 91L, null, 9L
        ))).isInstanceOf(BusinessException.class).hasMessageContaining("作用域");
        assertThat(toolExecutions).hasValue(0);

        toolExecutions.set(0);
        when(agents.loadForRun("screenplay-agent")).thenReturn(agent(1, List.of(),
            List.of("read_episode_script")));
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("call-y", "read_episode_script", "{}")), 505L));
        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "循环", 7L, 25L, 91L, null, 9L
        ))).isInstanceOf(BusinessException.class).hasMessageContaining("步数");
    }

    @Test
    void countsEveryToolCallAgainstTheSharedStepBudget() {
        when(agents.loadForRun("screenplay-agent")).thenReturn(agent(2, List.of(),
            List.of("read_episode_script")));
        when(invocation.invokeText(any())).thenReturn(result(null, List.of(
            new AiToolCall("call-1", "read_episode_script", "{}"),
            new AiToolCall("call-2", "read_episode_script", "{}")
        ), 506L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "读取两次", 7L, 25L, 91L, null, 9L
        ))).isInstanceOf(BusinessException.class).hasMessageContaining("步数");

        assertThat(toolExecutions).hasValue(1);
    }

    @Test
    void disabledAgentFailsBeforeStartingAnAuditOrProviderCall() {
        when(agents.loadForRun("screenplay-agent")).thenThrow(new BusinessException(
            com.antshorttv.common.ErrorCode.WORKFLOW_AGENT_DISABLED, "Agent 未启用。"));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "执行", 7L, 25L, 91L, null, 9L
        ))).isInstanceOf(BusinessException.class);
        verify(runs, never()).start(any());
        verify(invocation, never()).invokeText(any());
    }

    @Test
    void rejectsUnauthorizedScopeBeforeAuditOrProviderContact() {
        doThrow(new BusinessException(com.antshorttv.common.ErrorCode.FORBIDDEN, "无权访问"))
            .when(scopeGuard).requireAuthorized(any(), any());

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "读取", 7L, 25L, 91L, null, 9L
        ))).isInstanceOf(BusinessException.class);

        verify(runs, never()).start(any());
        verify(invocation, never()).invokeText(any());
    }

    @Test
    void returnsNonTerminalToolFailureToModelAndAcceptsFinalResponse() throws Exception {
        WorkflowToolDefinition recoverable = new WorkflowToolDefinition(
            "recoverable_read", "可恢复读取", "用于验证失败策略",
            json.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.READ_ONLY,
            ToolFailurePolicy.RETURN_TO_MODEL,
            new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    throw new IllegalStateException("暂时不可用");
                }
            }
        );
        runner = runnerWith(List.of(recoverable), 30);
        when(agents.loadForRun("screenplay-agent")).thenReturn(agent(3, List.of(), List.of("recoverable_read")));
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("recover-1", "recoverable_read", "{}")), 601L))
            .thenReturn(result("已采用替代方案", List.of(), 602L));

        WorkflowAgentRunResult result = runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "读取", 7L, 25L, 91L, null, 9L
        ));

        assertThat(result.output()).isEqualTo("已采用替代方案");
        verify(runs).recordFailedToolStep(org.mockito.ArgumentMatchers.eq(101L),
            org.mockito.ArgumentMatchers.eq(2), org.mockito.ArgumentMatchers.eq("recoverable_read"),
            org.mockito.ArgumentMatchers.eq("{}"), any(), any());
    }

    @Test
    void returnsRecoverableReviewReadOrderFailureToModelForCorrection() throws Exception {
        configureMarkdownReview("MARKDOWN_DEEP_CHILD");
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall(
                "premature-content", "read_review_content", "{}")), 611L))
            .thenReturn(result(null, List.of(
                new AiToolCall("context", "read_review_context", "{}"),
                new AiToolCall("content", "read_review_content", "{}")), 612L))
            .thenReturn(result("## 审核发现", List.of(), 613L));

        WorkflowAgentRunResult result = runner.runFormal(reviewInput("MARKDOWN_DEEP_CHILD"));

        assertThat(result.output()).isEqualTo("## 审核发现");
        verify(runs).recordFailedToolStep(101L, 2, "read_review_content", "{}",
            ErrorCode.REQUIRED_TOOL_NOT_CALLED.name(),
            "必须先读取审核上下文，再读取可信正文：read_review_context -> read_review_content");
        verify(invocation, org.mockito.Mockito.times(3)).invokeText(any());
    }

    @Test
    void markdownDeepChildUsesDeepBudgetAndReadOnlyToolsWithoutThinking() throws Exception {
        configureMarkdownReview("MARKDOWN_DEEP_CHILD");
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("context", "read_review_context", "{}")), 617L))
            .thenReturn(result(null, List.of(new AiToolCall("content", "read_review_content", "{}")), 618L))
            .thenReturn(result("## 当前维度报告", List.of(), 619L));

        WorkflowAgentRunResult result = runner.runFormal(reviewInput("MARKDOWN_DEEP_CHILD"));

        assertThat(result.output()).isEqualTo("## 当前维度报告");
        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.times(3)).invokeText(requests.capture());
        assertThat(requests.getAllValues()).allSatisfy(request -> {
            assertThat(request.textRequest().thinkingMode()).isEqualTo("disabled");
            assertThat(request.textRequest().tools()).extracting(com.antshorttv.ai.AiToolDefinition::code)
                .containsExactly("read_review_context", "read_review_content");
        });
        assertThat(requests.getAllValues().get(0).textRequest().timeoutSeconds()).isGreaterThan(300);
        var start = org.mockito.ArgumentCaptor.forClass(WorkflowAgentRunStart.class);
        verify(runs).start(start.capture());
        assertThat(start.getValue().maxSteps()).isEqualTo(96);
    }

    @ParameterizedTest
    @CsvSource({
        "MARKDOWN_QUICK,false", "MARKDOWN_QUICK,true",
        "MARKDOWN_DEEP_CHILD,false", "MARKDOWN_DEEP_CHILD,true",
        "MARKDOWN_DEEP_AGGREGATION,false", "MARKDOWN_DEEP_AGGREGATION,true"
    })
    void markdownReviewRejectsTruncatedOutputWithoutAnotherProviderRound(String phase, boolean empty)
        throws Exception {
        configureMarkdownReview(phase);
        when(invocation.invokeText(any())).thenReturn(empty ? truncatedEmpty(623L) : truncated(623L));

        assertThatThrownBy(() -> runner.runFormal(reviewInput(phase)))
            .isInstanceOf(WorkflowAgentTruncatedOutputException.class)
            .satisfies(error -> {
                WorkflowAgentTruncatedOutputException truncated = (WorkflowAgentTruncatedOutputException) error;
                assertThat(truncated.runId()).isEqualTo(101L);
                assertThat(truncated.partialContent()).isEqualTo(empty ? "" : "partial");
                assertThat(truncated.modelCalls()).extracting(WorkflowAgentModelCall::callLogId)
                    .containsExactly(623L);
            });

        verify(invocation, org.mockito.Mockito.times(1)).invokeText(any());
        verify(runs, never()).complete(org.mockito.ArgumentMatchers.eq(101L), any());
    }

    @Test
    void markdownReviewRejectsTruncationBeforeParsingPartialReadArguments() throws Exception {
        configureMarkdownReview("MARKDOWN_DEEP_CHILD");
        AiToolCall partial = new AiToolCall("partial", "read_review_content", "{\"offset\":");
        when(invocation.invokeText(any())).thenReturn(truncatedWithCalls(641L, List.of(partial)));

        assertThatThrownBy(() -> runner.runFormal(reviewInput("MARKDOWN_DEEP_CHILD")))
            .isInstanceOf(WorkflowAgentTruncatedOutputException.class);
        verify(runs, never()).recordFailedToolStep(
            org.mockito.ArgumentMatchers.eq(101L), org.mockito.ArgumentMatchers.anyInt(),
            any(), any(), any(), any());
        verify(invocation, org.mockito.Mockito.times(1)).invokeText(any());
    }

    @Test
    void markdownQuickCompletesAfterTrustedReadsWithoutTerminalSave() throws Exception {
        configureMarkdownReview("MARKDOWN_QUICK");
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(
                new AiToolCall("context", "read_review_context", "{}"),
                new AiToolCall("content", "read_review_content", "{}")), 651L))
            .thenReturn(result("# 审核报告\n\n原样保存。", List.of(), 652L));

        WorkflowAgentRunResult result = runner.runFormal(reviewInput("MARKDOWN_QUICK"));

        assertThat(result.output()).isEqualTo("# 审核报告\n\n原样保存。");
        assertThat(result.modelCalls()).extracting(WorkflowAgentModelCall::callLogId)
            .containsExactly(651L, 652L);
        verify(runs).complete(101L, result.output());
    }

    @Test
    void markdownAggregationCompletesWithoutTools() throws Exception {
        configureMarkdownReview("MARKDOWN_DEEP_AGGREGATION");
        when(invocation.invokeText(any())).thenReturn(result("# 合并报告", List.of(), 661L));

        WorkflowAgentRunResult result = runner.runFormal(reviewInput("MARKDOWN_DEEP_AGGREGATION"));

        assertThat(result.output()).isEqualTo("# 合并报告");
        var request = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation).invokeText(request.capture());
        assertThat(request.getValue().textRequest().tools()).isEmpty();
    }

    @Test
    void markdownReviewRejectsRetiredSaveToolFromModel() throws Exception {
        configureMarkdownReview("MARKDOWN_QUICK");
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("save", "save_review_result", "{}")), 671L));

        assertThatThrownBy(() -> runner.runFormal(reviewInput("MARKDOWN_QUICK")))
            .isInstanceOf(BusinessException.class).hasMessageContaining("未授权工具");
        verify(invocation, org.mockito.Mockito.times(1)).invokeText(any());
        verify(runs, never()).complete(org.mockito.ArgumentMatchers.eq(101L), any());
    }

    private void configureMarkdownReview(String phase) throws Exception {
        List<String> codes = "MARKDOWN_DEEP_AGGREGATION".equals(phase) ? List.of()
            : List.of("read_review_context", "read_review_content");
        List<WorkflowToolDefinition> definitions = codes.isEmpty() ? List.of() : List.of(
            reviewTool("read_review_context", executorReturning("{\"mode\":\"DEEP\"}")),
            reviewTool("read_review_content", executorReturning("{\"content\":\"可信正文\"}")));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("script-review")).thenReturn(new WorkflowAgentRecord(
            6L, "script-review", "剧本审核", "", "执行审核", 8L,
            new BigDecimal("0.2"), 16384, 8, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(), codes));
    }

    private WorkflowAgentRunInput reviewInput(String phase) {
        boolean quick = "MARKDOWN_QUICK".equals(phase);
        return new WorkflowAgentRunInput(
            "script-review", "审核当前冻结范围", 7L, 25L, null, null, 91L, null, 9L,
            700L, 701L, 1, 8L,
            new ReviewToolScope(25L, 77L, quick ? null : 88L,
                "MARKDOWN_DEEP_CHILD".equals(phase) ? 99L : null, 1, phase, List.of("台词合理性")));
    }

    @Test
    void enforcesTotalTimeoutBeforeProviderContact() {
        runner = runnerWith(List.of(tool("read_episode_script")), 0);

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "读取", 7L, 25L, 91L, null, 9L
        ))).isInstanceOf(BusinessException.class).hasMessageContaining("超时");
        verify(invocation, never()).invokeText(any());
    }

    @Test
    void validatesAndRunsTemporaryConfigurationWithoutLoadingSavedAgent() {
        when(invocation.invokeText(any())).thenReturn(result("测试完成", List.of(), 701L));
        WorkflowAgentCommand temporary = new WorkflowAgentCommand(
            "draft-agent", "草稿", "", "临时提示词", 8L, new BigDecimal("0.3"), 1024, 2,
            "ENABLED", List.of(), List.of("read_episode_script")
        );

        WorkflowAgentRunResult result = runner.runTest(temporary, new WorkflowAgentRunInput(
            "draft-agent", "测试", 7L, 25L, 91L, null, 9L
        ));

        assertThat(result.output()).isEqualTo("测试完成");
        verify(agents).validate(temporary, false);
        verify(agents, never()).loadForRun(any());
        var start = org.mockito.ArgumentCaptor.forClass(WorkflowAgentRunStart.class);
        verify(runs).start(start.capture());
        assertThat(start.getValue().runType()).isEqualTo("TEST");
        assertThat(start.getValue().agentId()).isNull();
    }

    @Test
    void globalUnderstandingRequiresOrderedReadAndTerminalSave() throws Exception {
        WorkflowToolDefinition read = new WorkflowToolDefinition(
            "read_current_script", "读取当前剧本", "读取当前剧本",
            json.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.READ_ONLY,
            ToolFailurePolicy.TERMINAL, executorReturning("{\"content\":\"正文\"}"));
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_global_understanding", "保存全局理解", "保存全局理解",
            json.readTree("{\"type\":\"object\"}"), json.readTree("{\"type\":\"object\"}"),
            ToolRiskLevel.WRITE, ToolFailurePolicy.TERMINAL,
            executorReturning("{\"saved\":true,\"globalUnderstandingId\":88}"));
        runner = runnerWith(List.of(read, save), 30);
        when(skills.detail("short-drama-analysis-foundation")).thenReturn(new WorkflowSkillView(
            "short-drama-analysis-foundation", "基础", "基础约束", "当前稿规则", "foundation-v1", List.of()));
        when(skills.detail("short-drama-global-understanding-framework")).thenReturn(new WorkflowSkillView(
            "short-drama-global-understanding-framework", "框架", "字段框架", "全局字段规则", "framework-v1", List.of()));
        when(agents.loadForRun("short-drama-global-understanding")).thenReturn(new WorkflowAgentRecord(
            4L, "short-drama-global-understanding", "剧情全局理解", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, 4, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(
                "short-drama-analysis-foundation",
                "short-drama-global-understanding-framework"),
            List.of("read_current_script", "save_global_understanding")));
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("read", "read_current_script", "{}")), 801L))
            .thenReturn(result(null, List.of(new AiToolCall(
                "save", "save_global_understanding", "{\"schemaVersion\":1,\"content\":{}}")), 802L));

        WorkflowAgentRunResult completed = runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-global-understanding", "执行", 7L, 25L, null, 77L, null, null, 9L,
            501L, 502L, 3, 18L));

        assertThat(completed.output()).contains("\"saved\":true");
        assertThat(completed.modelCalls()).hasSize(2);
        var start = org.mockito.ArgumentCaptor.forClass(WorkflowAgentRunStart.class);
        verify(runs).start(start.capture());
        assertThat(start.getValue().skillSnapshots())
            .extracting(WorkflowAgentSkillSnapshot::code)
            .containsExactly("short-drama-analysis-foundation", "short-drama-global-understanding-framework");
        assertThat(start.getValue().modelId()).isEqualTo(18L);
        verify(agents).requireToolCallingModel(18L);
        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.times(2)).invokeText(requests.capture());
        assertThat(requests.getAllValues()).allSatisfy(request -> {
            assertThat(request.executionId()).isEqualTo(501L);
            assertThat(request.attemptId()).isEqualTo(502L);
            assertThat(request.executionVersion()).isEqualTo(3);
            assertThat(request.modelId()).isEqualTo(18L);
        });
        verify(runs).complete(101L, "{\"saved\":true,\"globalUnderstandingId\":88}");
    }

    @Test
    void globalUnderstandingCannotFinishWithoutRequiredSave() {
        runner = runnerWith(List.of(
            tool("read_current_script"), tool("save_global_understanding")), 30);
        when(agents.loadForRun("short-drama-global-understanding")).thenReturn(new WorkflowAgentRecord(
            4L, "short-drama-global-understanding", "剧情全局理解", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, 4, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_script", "save_global_understanding")));
        when(invocation.invokeText(any())).thenReturn(result("已完成", List.of(), 803L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-global-understanding", "执行", 7L, 25L, null, 77L, null, null, 9L)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("必须调用");
    }

    @Test
    void globalUnderstandingRejectsSaveBeforeRead() {
        runner = runnerWith(List.of(
            tool("read_current_script"), tool("save_global_understanding")), 30);
        when(agents.loadForRun("short-drama-global-understanding")).thenReturn(globalAgent());
        when(invocation.invokeText(any())).thenReturn(result(null, List.of(new AiToolCall(
            "save", "save_global_understanding", "{\"schemaVersion\":1,\"content\":{}}")), 804L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-global-understanding", "执行", 7L, 25L, null, 77L, null, null, 9L)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("按顺序");
    }

    @Test
    void globalUnderstandingStopsAtTheFirstTerminalSave() throws Exception {
        AtomicInteger saves = new AtomicInteger();
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_global_understanding", "保存全局理解", "保存全局理解",
            json.readTree("{\"type\":\"object\"}"), json.readTree("{\"type\":\"object\"}"),
            ToolRiskLevel.WRITE, ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    saves.incrementAndGet();
                    try {
                        return json.readTree("{\"saved\":true}");
                    } catch (java.io.IOException exception) {
                        throw new IllegalStateException(exception);
                    }
                }
            });
        runner = runnerWith(List.of(tool("read_current_script"), tool("read_script_structure"),
            tool("analyze_script_chunks"), save), 30);
        when(agents.loadForRun("short-drama-global-understanding")).thenReturn(globalAgent());
        when(invocation.invokeText(any())).thenReturn(result(null, List.of(
            new AiToolCall("read", "read_current_script", "{}"),
            new AiToolCall("save-1", "save_global_understanding", "{\"schemaVersion\":1,\"content\":{}}"),
            new AiToolCall("save-2", "save_global_understanding", "{\"schemaVersion\":1,\"content\":{}}")
        ), 805L));

        runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-global-understanding", "执行", 7L, 25L, null, 77L, null, null, 9L));

        assertThat(saves).hasValue(1);
    }

    @Test
    void globalUnderstandingRejectsAnOversizedSavePayloadBeforeExecution() throws Exception {
        WorkflowAgentProperties properties = new WorkflowAgentProperties();
        properties.setRunTimeoutSeconds(30);
        properties.setMaxLogPayloadBytes(80);
        runner = new WorkflowAgentRunner(
            agents, skills, new WorkflowToolRegistry(List.of(
                tool("read_current_script"), tool("save_global_understanding"))),
            new WorkflowToolSchemaValidator(), invocation, runs, scopeGuard, properties, json);
        when(agents.loadForRun("short-drama-global-understanding")).thenReturn(globalAgent());
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("read", "read_current_script", "{}")), 806L))
            .thenReturn(result(null, List.of(new AiToolCall(
                "save", "save_global_understanding",
                "{\"schemaVersion\":1,\"content\":{\"synopsis\":\"" + "x".repeat(200) + "\"}}")), 807L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-global-understanding", "执行", 7L, 25L, null, 77L, null, null, 9L)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("负载");
    }

    @ParameterizedTest
    @CsvSource({"FULL, 4", "OUTPUT_TRUNCATED, 10", "CONTEXT_PREFLIGHT, 6"})
    void splittingOffersOnlyNumberedBoundariesWithinTenSteps(String mode, int saveStep) throws Exception {
        String source = "第1集：开场\n【黑场转场】\n第2集：重逢\n【黑场转场】";
        String payload = """
            {"schemaVersion":2,"episodes":[
              {"title":"开场","startSegmentId":"S0001","endSegmentId":"S0002"},
              {"title":"重逢","startSegmentId":"S0003","endSegmentId":"S0004"}]}
            """;
        var data = mock(ScreenplayToolDataService.class);
        var save = SplitToolFixture.save(data, json);
        JsonNode original = save.inputSchema().deepCopy();
        JsonNode episodes = json.readTree(payload).get("episodes");
        when(data.saveEpisodeSplitting(any(), org.mockito.ArgumentMatchers.eq(2),
            org.mockito.ArgumentMatchers.eq(episodes))).thenReturn(json.readTree("""
                {"saved":true,"scriptId":77,"contentHash":"test","episodeCount":2,
                 "episodes":[{},{}],"resultId":1,"stageStatus":"COMPLETED"}
                """));
        var properties = new WorkflowAgentProperties();
        boolean preflight = mode.equals("CONTEXT_PREFLIGHT");
        if (preflight) properties.setSplitSafeContextTokens(1);
        runner = new WorkflowAgentRunner(agents, skills, new WorkflowToolRegistry(List.of(
            tool("read_current_script"), tool("read_script_structure"), tool("analyze_script_chunks"), save)),
            new WorkflowToolSchemaValidator(), invocation, runs, scopeGuard, properties, json,
            new EpisodeSplittingRunPolicy(properties, input -> source));
        when(agents.loadForRun(EpisodeSplittingRunPolicy.AGENT_CODE)).thenReturn(splitAgent());
        var replies = new java.util.ArrayDeque<AiInvocationResult<AiTextResponse>>();
        if (!preflight) replies.add(result(null, List.of(new AiToolCall("r", "read_current_script", "{}")), 1L));
        if (mode.equals("OUTPUT_TRUNCATED")) replies.add(truncated(2L));
        if (!mode.equals("FULL")) {
            replies.add(result(null, List.of(new AiToolCall("s", "read_script_structure", "{}")), 3L));
            replies.add(result(null, List.of(new AiToolCall("a", "analyze_script_chunks", "{}")), 4L));
            if (!preflight) replies.add(result("候选分析完成", List.of(), 5L));
        }
        replies.add(result(null, List.of(new AiToolCall("save", save.code(), payload)), 6L));
        when(invocation.invokeText(any())).thenAnswer(call -> replies.remove());
        var completed = runner.runFormal(new WorkflowAgentRunInput(
            EpisodeSplittingRunPolicy.AGENT_CODE, "FULL_INPUT", 7L, 25L, null, 77L, null, null, 9L));
        verify(runs).recordToolStep(101L, saveStep, save.code(), payload, completed.output());
        verify(data).saveEpisodeSplitting(any(), org.mockito.ArgumentMatchers.eq(2),
            org.mockito.ArgumentMatchers.eq(episodes));
        assertThat(save.inputSchema()).isEqualTo(original);
        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.atLeastOnce()).invokeText(requests.capture());
        for (var request : requests.getAllValues()) {
            var text = request.textRequest();
            assertThat(text.tools()).extracting(com.antshorttv.ai.AiToolDefinition::code)
                .containsExactlyElementsOf(preflight || text.messages().get(1).content().contains("OUTPUT_TRUNCATED")
                    ? List.of("read_script_structure", "analyze_script_chunks", save.code())
                    : List.of("read_current_script", save.code()));
            JsonNode schema = json.valueToTree(text.tools().stream()
                .filter(t -> save.code().equals(t.code())).findFirst().orElseThrow().inputSchema());
            assertThat(schema.at("/properties/schemaVersion/enum")).isEqualTo(json.readTree("[2]"));
            assertThat(schema.path("additionalProperties").asBoolean(true)).isFalse();
            var item = schema.at("/properties/episodes/items");
            assertThat(item.path("additionalProperties").asBoolean(true)).isFalse();
            assertThat(item.path("properties").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("title", "startSegmentId", "endSegmentId");
            assertThat(item.path("required")).extracting(JsonNode::asText)
                .containsExactlyInAnyOrder("title", "startSegmentId", "endSegmentId");
        }
    }

    @Test
    void splittingClearsFullContextAndCompletesTheFallbackSequenceAfterTruncation() {
        WorkflowAgentProperties properties = new WorkflowAgentProperties();
        properties.setRunTimeoutSeconds(30);
        EpisodeSplittingRunPolicy policy = new EpisodeSplittingRunPolicy(properties, input -> "small");
        runner = new WorkflowAgentRunner(
            agents, skills, new WorkflowToolRegistry(List.of(
                tool("read_current_script"), tool("read_script_structure"),
                tool("analyze_script_chunks"), tool("save_episode_splitting"))),
            new WorkflowToolSchemaValidator(), invocation, runs, scopeGuard, properties, json, policy);
        when(agents.loadForRun("short-drama-episode-splitting")).thenReturn(splitAgent());
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("read", "read_current_script", "{}")), 901L))
            .thenReturn(truncated(902L))
            .thenReturn(result(null, List.of(new AiToolCall("structure", "read_script_structure", "{}")), 903L))
            .thenReturn(result(null, List.of(new AiToolCall("analyze", "analyze_script_chunks", "{}")), 904L))
            .thenReturn(result("候选分析完成", List.of(), 905L))
            .thenReturn(result(null, List.of(new AiToolCall("save", "save_episode_splitting", "{}")), 906L));

        runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-episode-splitting", "FULL_INPUT", 7L, 25L, null, 77L,
            null, null, 9L));

        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.times(6)).invokeText(requests.capture());
        assertThat(requests.getAllValues().get(2).textRequest().messages())
            .extracting(AiChatMessage::content).doesNotContain("FULL_INPUT");
        assertThat(requests.getAllValues().get(2).textRequest().messages().get(1).content())
            .contains("read_script_structure", "OUTPUT_TRUNCATED");
        assertThat(requests.getAllValues().get(0).textRequest().tools())
            .extracting(com.antshorttv.ai.AiToolDefinition::code)
            .containsExactly("read_current_script", "save_episode_splitting");
        assertThat(requests.getAllValues().get(2).textRequest().tools())
            .extracting(com.antshorttv.ai.AiToolDefinition::code)
            .containsExactly("read_script_structure", "analyze_script_chunks", "save_episode_splitting");
        assertThat(requests.getAllValues()).allSatisfy(request ->
            assertThat(request.textRequest().messages().get(0).content())
                .contains("startSegmentId", "schemaVersion=2"));
        assertThat(requests.getAllValues()).allSatisfy(request ->
            assertThat(request.textRequest().thinkingMode()).isEqualTo("disabled"));
    }

    @Test
    void splittingReturnsBoundaryValidationErrorsToTheModelForOneCorrectiveSave() throws Exception {
        AtomicInteger saves = new AtomicInteger();
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_episode_splitting", "保存分集", "保存分集",
            json.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.WRITE,
            ToolFailurePolicy.TERMINAL,
            new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    if (saves.incrementAndGet() == 1) {
                        throw new BusinessException(ErrorCode.VALIDATION_ERROR, "边界标记无法唯一定位");
                    }
                    return json.createObjectNode().put("saved", true);
                }
            });
        runner = runnerWith(List.of(tool("read_current_script"), tool("read_script_structure"),
            tool("analyze_script_chunks"), save), 30);
        when(agents.loadForRun("short-drama-episode-splitting")).thenReturn(splitAgent());
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("read", "read_current_script", "{}")), 911L))
            .thenReturn(result(null, List.of(new AiToolCall("bad", "save_episode_splitting", "{}")), 912L))
            .thenReturn(result(null, List.of(new AiToolCall("fixed", "save_episode_splitting", "{}")), 913L));

        WorkflowAgentRunResult result = runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-episode-splitting", "执行", 7L, 25L, null, 77L,
            null, null, 9L));

        assertThat(result.runId()).isEqualTo(101L);
        assertThat(saves).hasValue(2);
        verify(invocation, org.mockito.Mockito.times(3)).invokeText(any());
    }

    @ParameterizedTest
    @CsvSource({"8, 3, evidence invalid, VALIDATION_ERROR", "5, 3, evidence invalid, VALIDATION_ERROR", "7, 3, evidence invalid, ENTITY_MATCH_AMBIGUOUS"})
    void assetRecognitionBoundsCorrectiveSavesByAttemptsAndSteps(
        int maxSteps, int expectedSaves, String errorMessage, String errorCode
    ) throws Exception {
        AtomicInteger saves = new AtomicInteger();
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_episode_assets", "保存资产", "保存资产",
            json.readTree("{\"type\":\"object\"}"), json.readTree("{\"type\":\"object\"}"),
            ToolRiskLevel.WRITE, ToolFailurePolicy.RETURN_TO_MODEL,
            new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    saves.incrementAndGet();
                    throw new BusinessException(ErrorCode.valueOf(errorCode), "evidence invalid");
                }
            });
        runner = runnerWith(List.of(tool("read_current_episode"), save), 30);
        when(agents.loadForRun("short-drama-asset-recognition")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-asset-recognition", "资产识别", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, maxSteps, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", "save_episode_assets")));
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("bad-1", "save_episode_assets", "{}")), 932L))
            .thenReturn(result(null, List.of(new AiToolCall("bad-2", "save_episode_assets", "{}")), 933L))
            .thenReturn(result(null, List.of(new AiToolCall("bad-3", "save_episode_assets", "{}")), 934L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-recognition", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining(errorMessage);

        assertThat(saves).hasValue(expectedSaves);
        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.times(expectedSaves)).invokeText(requests.capture());
        assertThat(requests.getAllValues()).allSatisfy(request ->
            assertThat(request.textRequest().tools())
                .extracting(com.antshorttv.ai.AiToolDefinition::code)
                .containsExactly("save_episode_assets"));
        assertThat(requests.getAllValues()).allSatisfy(request -> {
            assertThat(request.textRequest().maxTokens()).isEqualTo(4096);
            assertThat(request.textRequest().retryCount()).isEqualTo(0);
        });
    }

    @Test
    void assetRecognitionRaisesSixStepAgentBudgetSoSecondCorrectionCanBeSaved() throws Exception {
        AtomicInteger saves = new AtomicInteger();
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_episode_assets", "保存资产", "保存资产",
            json.readTree("{\"type\":\"object\"}"), json.readTree("{\"type\":\"object\"}"),
            ToolRiskLevel.WRITE, ToolFailurePolicy.RETURN_TO_MODEL, new WorkflowToolExecutor() {
                @Override
                public JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    JsonNode arguments
                ) {
                    if (saves.incrementAndGet() < 3) {
                        throw new BusinessException(ErrorCode.VALIDATION_ERROR, "correctable");
                    }
                    return json.createObjectNode().put("saved", true);
                }
            });
        runner = runnerWith(List.of(tool("read_current_episode"), save), 30);
        when(agents.loadForRun("short-drama-asset-recognition")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-asset-recognition", "资产识别", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, 6, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", "save_episode_assets")));
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("save-1", "save_episode_assets", "{}")), 951L))
            .thenReturn(result(null, List.of(new AiToolCall("save-2", "save_episode_assets", "{}")), 952L))
            .thenReturn(result(null, List.of(new AiToolCall("save-3", "save_episode_assets", "{}")), 953L));

        assertThat(runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-recognition", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L)).runId()).isEqualTo(101L);
        assertThat(saves).hasValue(3);
        var start = org.mockito.ArgumentCaptor.forClass(WorkflowAgentRunStart.class);
        verify(runs).start(start.capture());
        assertThat(start.getValue().maxSteps()).isEqualTo(7);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void assetAmbiguityNearStepLimitGetsBoundedCorrectionWithoutUserMatching(boolean invalidSecondSave) throws Exception {
        AtomicInteger saves = new AtomicInteger();
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_episode_assets", "保存资产", "保存资产",
            json.readTree("{\"type\":\"object\"}"), json.readTree("{\"type\":\"object\"}"),
            ToolRiskLevel.WRITE, ToolFailurePolicy.RETURN_TO_MODEL, new WorkflowToolExecutor() {
                @Override public JsonNode execute(com.antshorttv.workflowagent.tool.ToolExecutionContext c, JsonNode a) {
                    int attempt=saves.incrementAndGet();
                    if (attempt == 1) throw new BusinessException(ErrorCode.ENTITY_MATCH_AMBIGUOUS, "候选 c_1 c_2");
                    if (attempt == 2 && invalidSecondSave) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "prompt required");
                    return json.createObjectNode().put("saved", true);
                }
            });
        runner = runnerWith(List.of(tool("read_current_episode"), tool("search_script_assets"), save), 30);
        when(agents.loadForRun("short-drama-asset-recognition")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-asset-recognition", "资产识别", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, 7, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", "search_script_assets", "save_episode_assets")));
        when(invocation.invokeText(any()))
            .thenReturn(result(null,List.of(new AiToolCall("s1","search_script_assets","{}")),960L))
            .thenReturn(result(null,List.of(new AiToolCall("s2","search_script_assets","{}")),961L))
            .thenReturn(result(null,List.of(new AiToolCall("bad","save_episode_assets","{}")),962L))
            .thenReturn(result(null,List.of(new AiToolCall("fixed","save_episode_assets","{}")),963L))
            .thenReturn(result(null,List.of(new AiToolCall("final","save_episode_assets","{}")),964L));
        assertThat(runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-recognition", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L)).runId()).isEqualTo(101L);
        assertThat(saves).hasValue(invalidSecondSave?3:2);
        var requests=org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation,org.mockito.Mockito.times(invalidSecondSave?5:4)).invokeText(requests.capture());
        assertThat(requests.getAllValues().get(3).textRequest().tools()).extracting(com.antshorttv.ai.AiToolDefinition::code).containsExactly("save_episode_assets");
        assertThat(requests.getAllValues().get(3).textRequest().messages()).extracting(AiChatMessage::content)
            .anySatisfy(content -> assertThat(content).contains("deferIdentity", "证据", "assetKey"));
    }

    @Test
    void storyboardAgentHostPreparesAllReadsBeforeOnePlanningModelCall() {
        String skillCode = "short-drama-storyboard-production";
        when(skills.detail(skillCode)).thenReturn(new WorkflowSkillView(skillCode, "系统规划", "", "SYSTEM_CREATIVE_RULE", "sys-rev", List.of()));
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes",
            "read_script_analysis", "read_project_context", "read_script_assets",
            "save_episode_storyboards");
        List<String> executed = new ArrayList<>();
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        codes.subList(0, 5).forEach(code -> definitions.add(storyboardRead(code, executed)));
        definitions.add(tool("save_episode_storyboards"));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(new WorkflowAgentRecord(
            7L, "short-drama-storyboard", "分镜规划", "", "执行", 8L,
            new BigDecimal("0.2"), 8192, 12, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(skillCode), codes));
        when(invocation.invokeText(any())).thenAnswer(ignored -> {
            assertThat(executed).containsExactlyElementsOf(codes.subList(0, 5));
            return result(null, List.of(
                new AiToolCall("save", "save_episode_storyboards", "{}")), 950L);
        });

        runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L));

        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.times(1)).invokeText(requests.capture());
        String layeredPrompt = requests.getValue().textRequest().messages().get(0).content();
        assertThat(layeredPrompt).contains("SYSTEM_CREATIVE_RULE").doesNotContain("TENANT_CREATIVE_RULE");
        assertThat(layeredPrompt).contains("storyboard-reference-protocol", "videoFrameIds", "durationSeconds",
            "DIALOGUE/NARRATION/INNER_OS", "EXPLICIT", "INHERIT");
        assertThat(requests.getValue().textRequest().tools())
            .extracting(com.antshorttv.ai.AiToolDefinition::code)
            .containsExactly("save_episode_storyboards");
        assertThat(requests.getValue().textRequest().messages())
            .extracting(AiChatMessage::content)
            .anySatisfy(content -> assertThat(content)
                .contains("read_current_episode", "read_adjacent_episodes", "read_script_analysis",
                    "read_project_context", "read_script_assets")
                .doesNotContain("old storyboard"));
        for (int index = 0; index < 5; index++) {
            verify(runs).recordToolStep(101L, index + 1, codes.get(index), "{}",
                "{\"tool\":\"" + codes.get(index) + "\"}");
        }
        verify(runs).recordModelStep(101L, 6, 950L,
            List.of(new AiToolCall("save", "save_episode_storyboards", "{}")), null);
        verify(runs).recordToolStep(101L, 7, "save_episode_storyboards", "{}", "{}");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"search_project_video_frames", "search_voice_references"})
    void storyboardAgentCanQueryReferencesAfterPreloadThenSave(String lookupTool) {
        String skillCode = "short-drama-storyboard-production";
        when(skills.detail(skillCode)).thenReturn(new WorkflowSkillView(skillCode, "系统规划", "", "RULE", "rev", List.of()));
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes", "read_script_analysis",
            "read_project_context", "read_script_assets", lookupTool, "save_episode_storyboards");
        List<String> executed = new ArrayList<>();
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        codes.subList(0, 5).forEach(code -> definitions.add(storyboardRead(code, executed)));
        definitions.add(tool(lookupTool));
        definitions.add(tool("save_episode_storyboards"));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(new WorkflowAgentRecord(
            7L, "short-drama-storyboard", "分镜规划", "", "执行", 8L,
            new BigDecimal("0.2"), 8192, 14, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(skillCode), codes));
        when(invocation.invokeText(any())).thenReturn(
            result(null, List.of(new AiToolCall("lookup", lookupTool, "{}")), 950L),
            result(null, List.of(new AiToolCall("save", "save_episode_storyboards", "{}")), 951L));
        runner.runFormal(new WorkflowAgentRunInput("short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L));
        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.times(2)).invokeText(requests.capture());
        assertThat(requests.getAllValues().get(0).textRequest().tools())
            .extracting(com.antshorttv.ai.AiToolDefinition::code)
            .containsExactly(lookupTool, "save_episode_storyboards");
        verify(runs).recordToolStep(101L, 7, lookupTool, "{}", "{}");
        verify(runs).recordToolStep(101L, 9, "save_episode_storyboards", "{}", "{}");
    }

    @Test
    void storyboardPlanningMessageExcludesFullProjectAnalysisContent() throws Exception {
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes",
            "read_script_analysis", "read_project_context", "read_script_assets",
            "save_episode_storyboards");
        List<String> executed = new ArrayList<>();
        var current = json.readTree("""
            {"episodeKey":"episode-1","episodeNo":1,"content":"CURRENT_EPISODE_TEXT",
             "contentFingerprint":"fingerprint","sourceSegments":[
               {"id":"S0001","type":"ACTION","text":"CURRENT_EPISODE_TEXT",
                "requiredCoverage":true}],"assetCatalog":{"characters":[],"scenes":[],"props":[]}}
            """);
        var analysis = json.createObjectNode();
        analysis.putNull("globalUnderstanding");
        analysis.putArray("stages").addObject()
            .put("stage_code", "EPISODE_SPLITTING")
            .put("normalized_json", "{\"episodes\":[{\"episodeNo\":1,"
                + "\"content\":\"FULL_PROJECT_SCRIPT\"}]}")
            .put("raw_response", "RAW_MODEL_RESPONSE");
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        definitions.add(storyboardRead("read_current_episode", executed, current));
        definitions.add(storyboardRead("read_adjacent_episodes", executed,
            json.readTree("{\"previous\":null,\"next\":null}")));
        definitions.add(storyboardRead("read_script_analysis", executed, analysis));
        definitions.add(storyboardRead("read_project_context", executed,
            json.readTree("{\"projectId\":26}")));
        definitions.add(storyboardRead("read_script_assets", executed,
            json.readTree("{\"characters\":[],\"scenes\":[],\"props\":[]}")));
        definitions.add(tool("save_episode_storyboards"));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(new WorkflowAgentRecord(
            7L, "short-drama-storyboard", "分镜规划", "", "执行", 8L,
            new BigDecimal("0.2"), 8192, 12, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(), codes));
        when(invocation.invokeText(any())).thenReturn(result(null, List.of(
            new AiToolCall("save", "save_episode_storyboards", "{}")), 951L));

        runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L));

        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation).invokeText(requests.capture());
        String planningMessage = requests.getValue().textRequest().messages().stream()
            .map(AiChatMessage::content)
            .filter(java.util.Objects::nonNull)
            .collect(java.util.stream.Collectors.joining("\n"));
        assertThat(planningMessage)
            .contains("CURRENT_EPISODE_TEXT")
            .doesNotContain("FULL_PROJECT_SCRIPT", "raw_response", "RAW_MODEL_RESPONSE");
        assertThat(executed).containsExactlyElementsOf(codes.subList(0, 5));
        verify(runs).recordToolStep(101L, 3, "read_script_analysis", "{}",
            json.writeValueAsString(analysis));
    }

    @Test
    void storyboardPreparationFailureStopsBeforeTheModel() throws Exception {
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes",
            "read_script_analysis", "read_project_context", "read_script_assets",
            "save_episode_storyboards");
        List<String> executed = new ArrayList<>();
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        definitions.add(storyboardRead(codes.get(0), executed));
        definitions.add(storyboardRead(codes.get(1), executed));
        definitions.add(new WorkflowToolDefinition(
            codes.get(2), codes.get(2), codes.get(2),
            json.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.READ_ONLY,
            ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "analysis unavailable");
                }
            }));
        definitions.add(storyboardRead(codes.get(3), executed));
        definitions.add(storyboardRead(codes.get(4), executed));
        definitions.add(tool(codes.get(5)));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(new WorkflowAgentRecord(
            7L, "short-drama-storyboard", "分镜规划", "", "执行", 8L,
            new BigDecimal("0.2"), 8192, 12, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(), codes));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L)))
            .isInstanceOf(BusinessException.class).hasMessageContaining("analysis unavailable");

        assertThat(executed).containsExactly(codes.get(0), codes.get(1));
        verify(invocation, never()).invokeText(any());
        verify(runs).recordFailedToolStep(101L, 3, codes.get(2), "{}",
            ErrorCode.VALIDATION_ERROR.name(), "analysis unavailable");
    }

    @Test
    void storyboardValidationGetsOneCorrectionBeforeSaving() throws Exception {
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes",
            "read_script_analysis", "read_project_context", "read_script_assets",
            "save_episode_storyboards");
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        codes.subList(0, 5).forEach(code -> definitions.add(storyboardRead(code, new ArrayList<>())));
        AtomicInteger saves = new AtomicInteger();
        definitions.add(storyboardSave(saves, false));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(new WorkflowAgentRecord(
            7L, "short-drama-storyboard", "分镜规划", "", "执行", 8L,
            new BigDecimal("0.2"), 8192, 8, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(), codes));
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(
                new AiToolCall("bad", "save_episode_storyboards", """
                    {"storyboards":[{"storyboardNo":1,"action":"valid"},
                                      {"storyboardNo":2,"action":"invalid"}]}
                    """),
                new AiToolCall("skipped", "save_episode_storyboards", "{}")), 960L))
            .thenReturn(result(null, List.of(new AiToolCall("corrected", "save_episode_storyboards", "{}")), 961L));

        runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L));

        assertThat(saves).hasValue(2);
        var start = org.mockito.ArgumentCaptor.forClass(WorkflowAgentRunStart.class);
        verify(runs).start(start.capture());
        assertThat(start.getValue().maxSteps()).isEqualTo(10);
        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.times(2)).invokeText(requests.capture());
        assertThat(requests.getAllValues().get(1).textRequest().messages().stream()
            .filter(message -> message.role() == com.antshorttv.ai.AiChatRole.TOOL)
            .map(AiChatMessage::toolCallId))
            .containsExactly("bad", "skipped");
        assertThat(requests.getAllValues().get(1).textRequest().messages())
            .extracting(AiChatMessage::content)
            .anySatisfy(content -> assertThat(content)
                .contains("SOURCE_SEGMENT_GAP", "S0002", "invalidStoryboards", "\"storyboardNo\":2")
                .doesNotContain("\"storyboardNo\":1,\"action\":\"valid\""));
    }

    @Test
    void repeatedRepairableStoryboardValidationFallsBackAndSucceeds() throws Exception {
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes",
            "read_script_analysis", "read_project_context", "read_script_assets",
            "save_episode_storyboards");
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        codes.subList(0, 5).forEach(code -> definitions.add(storyboardRead(code, new ArrayList<>())));
        AtomicInteger saves = new AtomicInteger();
        definitions.add(storyboardSave(saves, true));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(storyboardAgent(codes));
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("bad-1", "save_episode_storyboards", "{}")), 970L))
            .thenReturn(result(null, List.of(new AiToolCall("bad-2", "save_episode_storyboards", "{}")), 971L));

        WorkflowAgentRunResult result = runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L));

        assertThat(result.output()).contains("\"saved\":true", "\"fallbackItemCount\":1");
        assertThat(saves).hasValue(3);
        verify(invocation, org.mockito.Mockito.times(2)).invokeText(any());
    }

    @Test
    void storyboardSkillV2StopsAfterCorrectionInsteadOfInventingFallbackShots() throws Exception {
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes",
            "read_script_analysis", "read_project_context", "read_script_assets", "save_episode_storyboards");
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        codes.subList(0, 5).forEach(code -> definitions.add(storyboardRead(code, new ArrayList<>())));
        AtomicInteger saves = new AtomicInteger();
        definitions.add(storyboardSave(saves, true));
        runner = runnerWith(definitions, 30);
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("bad-1", "save_episode_storyboards", "{}")), 970L))
            .thenReturn(result(null, List.of(new AiToolCall("bad-2", "save_episode_storyboards", "{}")), 971L));
        var snapshot = new WorkflowAgentSkillSnapshot("short-drama-storyboard-production-v2",
            "分镜技能2.0", "v2", "保留必要镜头", "SYSTEM", null);
        var plan = new WorkflowAgentExecutionPlan(storyboardAgent(codes), List.of(snapshot), 7L);
        assertThatThrownBy(() -> runner.runFormal(plan, new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L))).isInstanceOf(BusinessException.class);
        assertThat(saves).hasValue(2);
        verify(invocation, org.mockito.Mockito.times(2)).invokeText(any());
    }

    @Test
    void storyboardCanCorrectV2BeforeCallingSaveExecutor() throws Exception {
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes",
            "read_script_analysis", "read_project_context", "read_script_assets",
            "save_episode_storyboards");
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        codes.subList(0, 5).forEach(code -> definitions.add(storyboardRead(code, new ArrayList<>())));
        AtomicInteger saves = new AtomicInteger();
        definitions.add(new WorkflowToolDefinition(
            "save_episode_storyboards", "save", "save",
            json.readTree("""
                {"type":"object","required":["schemaVersion"],
                 "properties":{"schemaVersion":{"type":"integer","minimum":3,"maximum":3}}}
                """),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.WRITE,
            ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    saves.incrementAndGet();
                    return json.createObjectNode();
                }
            }));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(storyboardAgent(codes));
        String payload = """
            {"schemaVersion":%d,"episodeFingerprint":"fp","storyboards":[{
              "storyboardNo":1,"sourceTo":"S0001",
              "usedAssetKeys":{"characters":[],"scenes":[],"props":[]},
              "shots":[
                {"shotNo":1,"durationSeconds":3,"positioning":"wide","action":"move"},
                {"shotNo":2,"durationSeconds":3,"positioning":"close","action":"react"}
              ]
            }]}
            """;
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall(
                "legacy", "save_episode_storyboards", payload.formatted(2))), 983L))
            .thenReturn(result(null, List.of(new AiToolCall(
                "v3", "save_episode_storyboards", payload.formatted(3))), 984L));

        runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L));

        assertThat(saves).hasValue(1);
        verify(invocation, org.mockito.Mockito.times(2)).invokeText(any());
    }

    @Test
    void storyboardDoesNotCorrectChangedEpisodeFailure() throws Exception {
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes",
            "read_script_analysis", "read_project_context", "read_script_assets",
            "save_episode_storyboards");
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        codes.subList(0, 5).forEach(code -> definitions.add(storyboardRead(code, new ArrayList<>())));
        definitions.add(new WorkflowToolDefinition(
            "save_episode_storyboards", "save", "save", json.readTree("{\"type\":\"object\"}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.WRITE,
            ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前剧集内容已变化");
                }
            }));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(storyboardAgent(codes));
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("save", "save_episode_storyboards", "{}")), 980L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L)))
            .isInstanceOf(BusinessException.class).hasMessageContaining("已变化");
        verify(invocation, org.mockito.Mockito.times(1)).invokeText(any());
    }

    @Test
    void storyboardDoesNotCorrectUnavailableTrustedSource() throws Exception {
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes",
            "read_script_analysis", "read_project_context", "read_script_assets",
            "save_episode_storyboards");
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        codes.subList(0, 5).forEach(code -> definitions.add(storyboardRead(code, new ArrayList<>())));
        definitions.add(new WorkflowToolDefinition(
            "save_episode_storyboards", "save", "save", json.readTree("{\"type\":\"object\"}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.WRITE,
            ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    throw new WorkflowToolValidationException("正文片段不可用", Map.of(
                        "validationCode", "SOURCE_SEGMENTS_UNAVAILABLE"));
                }
            }));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(storyboardAgent(codes));
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("save", "save_episode_storyboards", "{}")), 982L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L)))
            .isInstanceOf(WorkflowToolValidationException.class);
        verify(invocation, org.mockito.Mockito.times(1)).invokeText(any());
    }

    @Test
    void storyboardDoesNotRepeatSaveAfterOutputSchemaFailure() throws Exception {
        List<String> codes = List.of("read_current_episode", "read_adjacent_episodes",
            "read_script_analysis", "read_project_context", "read_script_assets",
            "save_episode_storyboards");
        List<WorkflowToolDefinition> definitions = new ArrayList<>();
        codes.subList(0, 5).forEach(code -> definitions.add(storyboardRead(code, new ArrayList<>())));
        AtomicInteger saves = new AtomicInteger();
        definitions.add(new WorkflowToolDefinition(
            "save_episode_storyboards", "save", "save", json.readTree("{\"type\":\"object\"}"),
            json.readTree("{\"type\":\"object\",\"required\":[\"saved\"],\"properties\":{\"saved\":{\"type\":\"boolean\"}}}"),
            ToolRiskLevel.WRITE, ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    saves.incrementAndGet();
                    return json.createObjectNode();
                }
            }));
        runner = runnerWith(definitions, 30);
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(storyboardAgent(codes));
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("save", "save_episode_storyboards", "{}")), 981L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L, 700L, 701L, 1, 8L)))
            .isInstanceOf(BusinessException.class);
        assertThat(saves).hasValue(1);
        verify(invocation, org.mockito.Mockito.times(1)).invokeText(any());
    }

    @Test
    void assetRecognitionCanCorrectSuccessiveEvidenceErrorsAndThenSucceed() throws Exception {
        AtomicInteger saves = new AtomicInteger();
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_episode_assets", "保存资产", "保存资产",
            json.readTree("{\"type\":\"object\"}"), json.readTree("{\"type\":\"object\"}"),
            ToolRiskLevel.WRITE, ToolFailurePolicy.RETURN_TO_MODEL,
            new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    if (saves.incrementAndGet() <= 2) {
                        throw WorkflowToolValidationException.aggregate(java.util.stream.IntStream.range(0, 100)
                            .mapToObj(i -> "$.scenes[" + i + "].evidence is required").toList());
                    }
                    return json.createObjectNode().put("saved", true);
                }
            });
        runner = runnerWith(List.of(tool("read_current_episode"), save), 30);
        when(agents.loadForRun("short-drama-asset-recognition")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-asset-recognition", "资产识别", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, 8, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", "save_episode_assets")));
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("bad", "save_episode_assets", "{}")), 942L))
            .thenReturn(result(null, List.of(new AiToolCall("fixed", "save_episode_assets", "{}")), 943L))
            .thenReturn(result(null, List.of(new AiToolCall("fixed-again", "save_episode_assets", "{}")), 944L));

        WorkflowAgentRunResult result = runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-recognition", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L));

        assertThat(result.runId()).isEqualTo(101L);
        assertThat(saves).hasValue(3);
        var requests = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.times(3)).invokeText(requests.capture());
        assertThat(requests.getAllValues().get(1).textRequest().messages())
            .extracting(AiChatMessage::content)
            .anySatisfy(message -> assertThat(message)
                .contains("$.scenes[1].evidence is required", "validationErrors", "$.scenes[99].evidence is required"));
        assertThat(requests.getAllValues().get(2).textRequest().messages())
            .extracting(AiChatMessage::content)
            .anySatisfy(message -> assertThat(message).contains("evidenceRef", "usageEvidenceRef", "sourceSegments", "不得再次读取", "不得删除"));
    }

    @Test
    void partialAssetSaveWarningsCompleteWithoutModelCorrection() throws Exception {
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_episode_assets", "保存资产", "保存资产",
            new com.antshorttv.workflowagent.tool.ScreenplayToolConfiguration().episodeAssetsInput(json),
            json.readTree("{\"type\":\"object\"}"),
            ToolRiskLevel.WRITE, ToolFailurePolicy.RETURN_TO_MODEL,
            new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    var prepared = com.antshorttv.workflowagent.tool.EpisodeAssetsPartialPreparation.prepare(
                        arguments, new com.antshorttv.workflowagent.tool.ScreenplayToolConfiguration().episodeAssetsInput(json), "仓库");
                    var output = json.createObjectNode().put("saved", true);
                    output.set("warnings", prepared.warnings());
                    return output;
                }
            });
        runner = runnerWith(List.of(tool("read_current_episode"), save), 30);
        when(agents.loadForRun("short-drama-asset-recognition")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-asset-recognition", "资产识别", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, 6, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", "save_episode_assets")));
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("save", "save_episode_assets", """
                {"schemaVersion":1,"props":"bad","scenes":[{"localKey":"s1","name":"仓库","evidence":"仓库"}]}
                """)), 950L));
        WorkflowAgentRunResult result = runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-recognition", "执行", 7L, 25L, 91L, 77L, null, null, 9L));
        assertThat(result.runId()).isEqualTo(101L);
        verify(invocation, org.mockito.Mockito.times(1)).invokeText(any());
        verify(runs).complete(org.mockito.ArgumentMatchers.eq(101L),
            org.mockito.ArgumentMatchers.contains("INVALID_CATEGORY"));
    }

    @ParameterizedTest
    @CsvSource({"WORKFLOW_AGENT_TIMEOUT", "WORKFLOW_AGENT_TOOL_UNAUTHORIZED"})
    void assetRecognitionDoesNotCorrectNonValidationFailures(String code) throws Exception {
        AtomicInteger saves = new AtomicInteger();
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_episode_assets", "保存", "保存", json.readTree("{\"type\":\"object\"}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.WRITE,
            ToolFailurePolicy.RETURN_TO_MODEL, new WorkflowToolExecutor() {
                @Override
                public JsonNode execute(com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    JsonNode arguments) {
                    saves.incrementAndGet();
                    throw new BusinessException(ErrorCode.valueOf(code), "noncorrectable failure");
                }
            });
        runner = runnerWith(List.of(tool("read_current_episode"), save), 30);
        when(agents.loadForRun("short-drama-asset-recognition")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-asset-recognition", "资产识别", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, 8, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", "save_episode_assets")));
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("save", "save_episode_assets", "{}")), 944L));
        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-recognition", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L))).isInstanceOf(BusinessException.class)
            .hasMessageContaining("noncorrectable failure");
        assertThat(saves).hasValue(1);
        verify(invocation).invokeText(any());
    }

    @ParameterizedTest
    @CsvSource({"database", "state"})
    void assetRecognitionDoesNotCorrectInfrastructureFailures(String kind) throws Exception {
        AtomicInteger saves = new AtomicInteger();
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_episode_assets", "保存", "保存", json.readTree("{\"type\":\"object\"}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.WRITE,
            ToolFailurePolicy.RETURN_TO_MODEL, new WorkflowToolExecutor() {
                @Override
                public JsonNode execute(com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    JsonNode arguments) {
                    saves.incrementAndGet();
                    if ("database".equals(kind)) {
                        throw new org.springframework.dao.DataAccessResourceFailureException("storage unavailable");
                    }
                    throw new IllegalStateException("storage unavailable");
                }
            });
        runner = runnerWith(List.of(tool("read_current_episode"), save), 30);
        when(agents.loadForRun("short-drama-asset-recognition")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-asset-recognition", "资产识别", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, 8, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", "save_episode_assets")));
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("save", "save_episode_assets", "{}")), 944L));
        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-recognition", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L))).isInstanceOf(BusinessException.class)
            .hasMessageContaining("storage unavailable");
        assertThat(saves).hasValue(1);
        verify(invocation).invokeText(any());
    }

    @Test
    void assetRecognitionDefaultsAllowTwoBoundedCorrections() {
        WorkflowAgentProperties defaults = new WorkflowAgentProperties();
        assertThat(defaults.getAssetRecognitionRunTimeoutSeconds()).isEqualTo(600);
        assertThat(defaults.getAssetRecognitionRequestTimeoutSeconds()).isEqualTo(300);
    }

    @Test
    void normalizationSavesPreloadedFullContextWithExactlyOneModelCall() {
        var codes = List.of("read_asset_normalization_inventory", "read_asset_normalization_episodes",
            "save_asset_normalization");
        runner = runnerWith(codes.stream().map(this::tool).toList(), 30);
        when(agents.loadForRun("short-drama-asset-normalization")).thenReturn(new WorkflowAgentRecord(
            16L, "short-drama-asset-normalization", "归一", "", "执行", 8L,
            new BigDecimal("0.1"), 32768, 20, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(), codes));
        when(invocation.invokeText(any())).thenReturn(
            result(null,List.of(new AiToolCall("save", "save_asset_normalization", "{}")),951L));

        var completed = runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-normalization", "归一", 7L, 25L, null, 77L,
            null, null, 9L).withTrustedToolState(Map.of("assetNormalizationContextComplete",true)));

        assertThat(completed.runId()).isEqualTo(101L);
        var request=org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation,org.mockito.Mockito.times(1)).invokeText(request.capture());
        assertThat(request.getValue().textRequest().tools()).extracting(com.antshorttv.ai.AiToolDefinition::code)
            .containsExactly("save_asset_normalization");
        assertThat(request.getValue().textRequest().timeoutSeconds()).isEqualTo(600);
        verify(runs).recordToolStep(101L, 2, "save_asset_normalization", "{}", "{}");
    }

    @Test void normalizationValidationFailureDoesNotStartAnotherModelCall() throws Exception {
        var save=new WorkflowToolDefinition("save_asset_normalization","保存","保存",
            json.readTree("{\"type\":\"object\"}"),json.readTree("{\"type\":\"object\"}"),
            ToolRiskLevel.WRITE,ToolFailurePolicy.RETURN_TO_MODEL,new WorkflowToolExecutor() {
                @Override public JsonNode execute(com.antshorttv.workflowagent.tool.ToolExecutionContext context,JsonNode arguments) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR,"证据不属于原文");
                }
            });
        runner=runnerWith(List.of(tool("read_asset_normalization_inventory"),save),30);
        when(agents.loadForRun("short-drama-asset-normalization")).thenReturn(new WorkflowAgentRecord(
            16L,"short-drama-asset-normalization","归一","","执行",8L,new BigDecimal("0.1"),32768,20,
            "ENABLED",0L,9L,9L,LocalDateTime.now(),LocalDateTime.now(),List.of(),
            List.of("read_asset_normalization_inventory","save_asset_normalization")));
        when(invocation.invokeText(any())).thenReturn(
            result(null,List.of(new AiToolCall("save","save_asset_normalization","{}")),951L));
        assertThatThrownBy(()->runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-normalization","归一",7L,25L,null,77L,null,null,9L)
            .withTrustedToolState(Map.of("assetNormalizationContextComplete",true))))
            .hasMessageContaining("证据不属于原文");
        verify(invocation,org.mockito.Mockito.times(1)).invokeText(any());
    }

    @Test
    void normalizationAllowsLongFullInventoryResponsesIndependentlyOfEpisodeExtraction() {
        var codes = List.of("read_asset_normalization_inventory", "save_asset_normalization");
        runner = runnerWith(codes.stream().map(this::tool).toList(), 30);
        when(agents.loadForRun("short-drama-asset-normalization")).thenReturn(new WorkflowAgentRecord(
            16L, "short-drama-asset-normalization", "归一", "", "执行", 8L,
            new BigDecimal("0.1"), 32768, 20, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(), codes));
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("read", codes.get(0), "{}")), 970L))
            .thenReturn(result(null, List.of(new AiToolCall("save", codes.get(1), "{}")), 971L));

        runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-normalization", "归一", 7L, 25L, null, 77L,
            null, null, 9L));

        var request = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation, org.mockito.Mockito.times(2)).invokeText(request.capture());
        assertThat(request.getAllValues()).allSatisfy(value ->
            assertThat(value.textRequest().timeoutSeconds()).isEqualTo(600));
    }

    @Test
    void episodeStagesUseIndependentRequestAndRunBudgets() throws Exception {
        WorkflowAgentProperties stageProperties = new WorkflowAgentProperties();
        stageProperties.setRunTimeoutSeconds(30);
        stageProperties.setAssetRecognitionRunTimeoutSeconds(40);
        stageProperties.setAssetRecognitionRequestTimeoutSeconds(7);
        WorkflowToolDefinition save = new WorkflowToolDefinition(
            "save_episode_assets", "保存", "保存", json.readTree("{\"type\":\"object\"}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.WRITE,
            ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                @Override
                public JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    JsonNode arguments
                ) {
                    return json.createObjectNode();
                }
            });
        runner = new WorkflowAgentRunner(
            agents, skills, new WorkflowToolRegistry(List.of(tool("read_current_episode"), save)),
            new WorkflowToolSchemaValidator(), invocation, runs, scopeGuard, stageProperties, json
        );
        when(agents.loadForRun("short-drama-asset-recognition")).thenReturn(new WorkflowAgentRecord(
            6L, "short-drama-asset-recognition", "资产识别", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, 6, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_episode", "save_episode_assets")));
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("save", "save_episode_assets", "{}")), 944L));

        runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-asset-recognition", "执行", 7L, 25L, 91L, 77L,
            null, null, 9L));

        var request = org.mockito.ArgumentCaptor.forClass(com.antshorttv.ai.AiInvocationRequest.class);
        verify(invocation).invokeText(request.capture());
        assertThat(request.getValue().textRequest().timeoutSeconds()).isEqualTo(7);
    }

    @Test
    void stopsBeforeAnotherProviderRoundWhenTheUnifiedExecutionIsCanceled() {
        doNothing().doNothing().doNothing()
            .doThrow(new BusinessException(ErrorCode.VALIDATION_ERROR, "执行已取消"))
            .when(scopeGuard).requireExecutionActive(any());
        when(invocation.invokeText(any())).thenReturn(result(null,
            List.of(new AiToolCall("read", "read_episode_script", "{}")), 934L));

        assertThatThrownBy(() -> runner.runFormal(new WorkflowAgentRunInput(
            "screenplay-agent", "读取", 7L, 25L, 91L, 77L, null, null, 9L,
            700L, 701L, 1, 8L)))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("取消");

        verify(invocation, org.mockito.Mockito.times(1)).invokeText(any());
    }

    @Test
    void splittingReturnsAnOutOfSequenceFallbackToolToTheModelForCorrection() {
        WorkflowAgentProperties properties = new WorkflowAgentProperties();
        properties.setRunTimeoutSeconds(30);
        properties.setSplitSafeContextTokens(1);
        EpisodeSplittingRunPolicy policy = new EpisodeSplittingRunPolicy(properties, input -> "long script");
        runner = new WorkflowAgentRunner(
            agents, skills, new WorkflowToolRegistry(List.of(
                tool("read_current_script"), tool("read_script_structure"),
                tool("analyze_script_chunks"), tool("save_episode_splitting"))),
            new WorkflowToolSchemaValidator(), invocation, runs, scopeGuard, properties, json, policy);
        when(agents.loadForRun("short-drama-episode-splitting")).thenReturn(splitAgent());
        when(invocation.invokeText(any()))
            .thenReturn(result(null, List.of(new AiToolCall("wrong", "read_current_script", "{}")), 921L))
            .thenReturn(result(null, List.of(new AiToolCall("structure", "read_script_structure", "{}")), 922L))
            .thenReturn(result(null, List.of(new AiToolCall("analyze", "analyze_script_chunks", "{}")), 923L))
            .thenReturn(result(null, List.of(new AiToolCall("save", "save_episode_splitting", "{}")), 924L));

        WorkflowAgentRunResult result = runner.runFormal(new WorkflowAgentRunInput(
            "short-drama-episode-splitting", "执行", 7L, 25L, null, 77L,
            null, null, 9L));

        assertThat(result.runId()).isEqualTo(101L);
        verify(invocation, org.mockito.Mockito.times(4)).invokeText(any());
        verify(runs).recordFailedToolStep(org.mockito.ArgumentMatchers.eq(101L),
            org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.eq("read_current_script"),
            org.mockito.ArgumentMatchers.eq("{}"),
            org.mockito.ArgumentMatchers.eq(ErrorCode.REQUIRED_TOOL_NOT_CALLED.name()),
            org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void freezesAssetTeamInstructionsWithoutLeakingAcrossTeamsOrChangingAnExistingPlan() {
        String agentCode = "short-drama-asset-recognition";
        String code = "short-drama-asset-recognition-framework";
        var configured = new WorkflowAgentRecord(7L, agentCode, "资产解析", "", "执行", 8L,
            new BigDecimal("0.2"), 8192, 14, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of("team:chosen"), List.of("save_script_assets"));
        when(agents.loadForRun(agentCode)).thenReturn(configured);
        when(skills.detail(code)).thenReturn(new WorkflowSkillView(code, "系统", "", "system", "s1", List.of()));
        when(skills.selected(agentCode, 7L, "team:chosen")).thenReturn(
            new WorkflowSkillView(code, "团队", "", "team-v1", "t1", List.of(), "TENANT", 7L, "甲", true));
        var frozen = runner.freezeFormal(agentCode, 7L);
        assertThat(frozen.skillSnapshots()).extracting(WorkflowAgentSkillSnapshot::content).containsExactly("team-v1");
        assertThat(frozen.skillSnapshots()).extracting(WorkflowAgentSkillSnapshot::scope).containsExactly("TENANT");
        when(skills.selected(agentCode, 7L, "team:chosen")).thenReturn(null);
        assertThat(frozen.skillSnapshots().get(0).content()).isEqualTo("team-v1");

        assertThatThrownBy(() -> runner.runFormal(frozen,
            new WorkflowAgentRunInput(agentCode, "执行", 8L, 25L, 91L, null, 9L)))
            .isInstanceOf(BusinessException.class).hasMessageContaining("不属于当前团队");
        verify(invocation, never()).invokeText(any());
    }

    @Test
    void freezesTenantStoryboardSkillsWithSourceAndRejectsCrossTenantPlan() {
        String code = "variant-storyboard-emotion";
        String templateCode = "short-drama-storyboard-production-v2";
        WorkflowAgentRecord storyboard = new WorkflowAgentRecord(7L, "short-drama-storyboard", "分镜规划", "", "执行", 8L,
            new BigDecimal("0.2"), 8192, 14, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of("team:chosen"), List.of("save_episode_storyboards"));
        when(agents.loadForRun("short-drama-storyboard")).thenReturn(storyboard);
        when(skills.detail(code)).thenReturn(new WorkflowSkillView(templateCode, "规划", "", "system", "system-rev", List.of()));
        when(skills.selected("short-drama-storyboard", 7L, "team:chosen")).thenReturn(
            new WorkflowSkillView(code, "团队规划", "", "tenant-content", "tenant-rev", List.of(), "TENANT", 7L, "团队甲", true, templateCode));
        WorkflowAgentExecutionPlan plan = runner.freezeFormal("short-drama-storyboard", 7L);
        assertThat(plan.tenantId()).isEqualTo(7L);
        assertThat(plan.skillSnapshots().get(0).content()).isEqualTo("tenant-content");
        assertThat(plan.skillSnapshots().get(0).code()).isEqualTo(code);
        assertThat(plan.skillSnapshots().get(0).templateCode()).isEqualTo(templateCode);
        assertThat(plan.skillSnapshots()).extracting(WorkflowAgentSkillSnapshot::scope).containsExactly("TENANT", "SYSTEM");
        assertThat(plan.skillSnapshots().get(1).code()).isEqualTo("storyboard-reference-protocol");
        assertThat(plan.skillSnapshots().get(1).revision()).isEqualTo("v2");
        assertThat(plan.skillSnapshots().get(0).tenantId()).isEqualTo(7L);
        assertThat(plan.agent().toolCodes()).containsExactly("save_episode_storyboards");

        when(skills.selected("short-drama-storyboard", 7L, "team:chosen")).thenReturn(null);
        assertThat(plan.skillSnapshots().get(0).content()).isEqualTo("tenant-content");
        assertThatThrownBy(() -> runner.runFormal(plan, new WorkflowAgentRunInput(
            "short-drama-storyboard", "执行", 8L, 25L, 91L, null, 9L)))
            .isInstanceOf(BusinessException.class).hasMessageContaining("不属于当前团队");
        verify(invocation, never()).invokeText(any());
    }

    private WorkflowAgentRecord agent(int maxSteps, List<String> skillCodes, List<String> toolCodes) {
        return new WorkflowAgentRecord(3L, "screenplay-agent", "编剧", "", "遵循工作流。", 8L,
            new BigDecimal("0.2"), 2048, maxSteps, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), skillCodes, toolCodes);
    }

    private AiInvocationResult<AiTextResponse> result(String content, List<AiToolCall> calls, Long logId) {
        AiTextResponse response = new AiTextResponse(content, "provider-1", 1, 1, 2, 10L,
            Map.of(), calls.isEmpty() ? "stop" : "tool_calls", false, calls);
        return new AiInvocationResult<>(AiCapability.TEXT, "workflow_agent", response, content, logId,
            "provider-1", 8L, 2L, "OpenAI", 1, 1, 2, 10L, "SUCCESS", null, null);
    }

    private WorkflowAgentRunner runnerWith(List<WorkflowToolDefinition> definitions, long timeoutSeconds) {
        WorkflowAgentProperties properties = new WorkflowAgentProperties();
        properties.setRunTimeoutSeconds(timeoutSeconds);
        return new WorkflowAgentRunner(
            agents, skills, new WorkflowToolRegistry(definitions), new WorkflowToolSchemaValidator(),
            invocation, runs, scopeGuard, properties, json
        );
    }

    private WorkflowToolDefinition tool(String code) {
        try {
            return new WorkflowToolDefinition(
                code, "读取剧集", "读取当前剧集",
                json.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
                json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.READ_ONLY,
                ToolFailurePolicy.TERMINAL,
                new WorkflowToolExecutor() {
                    @Override
                    public com.fasterxml.jackson.databind.JsonNode execute(
                        com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                        com.fasterxml.jackson.databind.JsonNode arguments
                    ) {
                        return json.createObjectNode();
                    }
                }
            );
        } catch (java.io.IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private WorkflowToolDefinition storyboardRead(String code, List<String> executed) {
        try {
            return new WorkflowToolDefinition(
                code, code, code,
                json.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
                json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.READ_ONLY,
                ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                    @Override
                    public com.fasterxml.jackson.databind.JsonNode execute(
                        com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                        com.fasterxml.jackson.databind.JsonNode arguments
                    ) {
                        executed.add(code);
                        return json.createObjectNode().put("tool", code);
                    }
                });
        } catch (java.io.IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private WorkflowToolDefinition storyboardRead(
        String code,
        List<String> executed,
        JsonNode output
    ) {
        try {
            return new WorkflowToolDefinition(
                code, code, code,
                json.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
                json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.READ_ONLY,
                ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                    @Override
                    public com.fasterxml.jackson.databind.JsonNode execute(
                        com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                        com.fasterxml.jackson.databind.JsonNode arguments
                    ) {
                        executed.add(code);
                        return output.deepCopy();
                    }
                });
        } catch (java.io.IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private WorkflowToolDefinition storyboardSave(AtomicInteger saves, boolean alwaysFail) throws Exception {
        return new WorkflowToolDefinition(
            "save_episode_storyboards", "save", "save", json.readTree("{\"type\":\"object\"}"),
            json.readTree("{\"type\":\"object\"}"), ToolRiskLevel.WRITE,
            ToolFailurePolicy.TERMINAL, new WorkflowToolExecutor() {
                @Override
                public com.fasterxml.jackson.databind.JsonNode execute(
                    com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                    com.fasterxml.jackson.databind.JsonNode arguments
                ) {
                    int attempt = saves.incrementAndGet();
                    if (arguments.path("_serverFallback").asBoolean()) {
                        return json.createObjectNode().put("saved", true).put("fallbackItemCount", 1);
                    }
                    if (attempt == 1 || alwaysFail) {
                        throw new WorkflowToolValidationException("segment gap", Map.of(
                            "validationCode", "SOURCE_SEGMENT_GAP",
                            "severity", "REPAIRABLE",
                            "storyboardNo", 2,
                            "expectedSegmentId", "S0002",
                            "actualSegmentId", "S0003"));
                    }
                    return json.createObjectNode().put("saved", true);
                }
            });
    }

    private WorkflowAgentRecord storyboardAgent(List<String> codes) {
        return new WorkflowAgentRecord(
            7L, "short-drama-storyboard", "分镜规划", "", "执行", 8L,
            new BigDecimal("0.2"), 8192, 12, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(), codes);
    }

    private WorkflowToolDefinition reviewTool(String code, WorkflowToolExecutor executor)
        throws Exception {
        return new WorkflowToolDefinition(
            code, code, code,
            json.readTree("{\"type\":\"object\"}"), json.readTree("{\"type\":\"object\"}"),
            ToolRiskLevel.READ_ONLY,
            ToolFailurePolicy.RETURN_TO_MODEL, executor);
    }

    private WorkflowAgentRecord globalAgent() {
        return new WorkflowAgentRecord(
            4L, "short-drama-global-understanding", "剧情全局理解", "", "执行", 8L,
            new BigDecimal("0.2"), 4096, 4, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(),
            List.of("read_current_script", "save_global_understanding"));
    }

    private WorkflowAgentRecord splitAgent() {
        return new WorkflowAgentRecord(
            5L, "short-drama-episode-splitting", "剧集智能拆分", "", "执行", 8L,
            new BigDecimal("0.2"), 16384, 10, "ENABLED", 0L, 9L, 9L,
            LocalDateTime.now(), LocalDateTime.now(), List.of(), List.of(
                "read_current_script", "read_script_structure", "analyze_script_chunks",
                "save_episode_splitting"));
    }

    private AiInvocationResult<AiTextResponse> truncated(Long logId) {
        AiTextResponse response = new AiTextResponse(
            "partial", "provider-1", 1, 1, 2, 10L, Map.of(), "length", true, List.of());
        return new AiInvocationResult<>(AiCapability.TEXT, "workflow_agent", response, "partial", logId,
            "provider-1", 8L, 2L, "DeepSeek", 1, 1, 2, 10L, "SUCCESS", null, null);
    }

    private AiInvocationResult<AiTextResponse> truncatedEmpty(Long logId) {
        AiTextResponse response = new AiTextResponse(
            "", "provider-1", 17131, 16384, 33515, 152789L,
            Map.of(), "length", true, List.of());
        return new AiInvocationResult<>(AiCapability.TEXT, "workflow_agent", response, "", logId,
            "provider-1", 8L, 2L, "DeepSeek", 17131, 16384, 33515, 152789L,
            "SUCCESS", null, null);
    }

    private AiInvocationResult<AiTextResponse> truncatedWithCalls(Long logId, List<AiToolCall> calls) {
        AiTextResponse response = new AiTextResponse(
            "partial", "provider-1", 1, 16384, 2, 10L,
            Map.of(), "length", true, calls);
        return new AiInvocationResult<>(AiCapability.TEXT, "workflow_agent", response, "partial", logId,
            "provider-1", 8L, 2L, "DeepSeek", 1, 16384, 2, 10L,
            "SUCCESS", null, null);
    }

    private WorkflowToolExecutor executorReturning(String value) {
        return new WorkflowToolExecutor() {
            @Override
            public com.fasterxml.jackson.databind.JsonNode execute(
                com.antshorttv.workflowagent.tool.ToolExecutionContext context,
                com.fasterxml.jackson.databind.JsonNode arguments
            ) {
                try {
                    return json.readTree(value);
                } catch (java.io.IOException exception) {
                    throw new IllegalStateException(exception);
                }
            }
        };
    }
}

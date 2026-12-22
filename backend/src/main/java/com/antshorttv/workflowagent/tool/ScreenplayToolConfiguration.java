package com.antshorttv.workflowagent.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ScreenplayToolConfiguration {
    @Bean
    WorkflowToolDefinition searchVoiceReferencesTool(VoiceReferenceCatalogService data, ObjectMapper json) {
        ObjectNode input = objectSchema(json);
        ObjectNode fields = (ObjectNode) input.path("properties");
        fields.putObject("current").put("type", "integer").put("minimum", 1).put("maximum", Integer.MAX_VALUE);
        fields.putObject("pageSize").put("type", "integer").put("minimum", 1).put("maximum", 50);
        fields.putObject("resourceId").put("type", "integer").put("minimum", 1);
        fields.putObject("resourceType").put("type", "string").putArray("enum")
            .add("PROJECT_AUDIO_ASSET").add("AI_VOICE_RESULT").add("SYSTEM_AUDIO_ASSET");
        return definition("search_voice_references", "检索音色候选",
            "分页检索当前项目参考音频、生成语音及系统音频，返回稳定资源身份。"
                + "候选元数据不代表已经试听，不可凭名称声称声音效果，不编造ID；本工具不生成语音或修改角色默认音色。",
            input, json.createObjectNode().put("type", "object"), ToolRiskLevel.READ_ONLY, executor(data::search));
    }

    @Bean
    WorkflowToolDefinition searchProjectVideoFramesTool(VideoFrameCatalogService data, ObjectMapper json) {
        ObjectNode input = objectSchema(json);
        ObjectNode fields = (ObjectNode) input.path("properties");
        for (String name : new String[]{"episodeNo", "shotNo", "sourceVideoResultId", "current", "pageSize"}) {
            fields.putObject(name).put("type", "integer").put("minimum", 1);
        }
        ((ObjectNode) fields.path("pageSize")).put("maximum", 50);
        ((ObjectNode) fields.path("current")).put("maximum", Integer.MAX_VALUE);
        return definition("search_project_video_frames", "检索项目视频帧",
            "分页检索当前授权项目所有集、分镜和历史视频版本的已入库截帧。返回稳定sourceId和来源信息。"
                + "不传筛选条件即跨全集查询；hasMore为true时增加current继续。"
                + "thumbnailPath是需授权的预览路径，不代表已经查看图像；不得仅凭ID或时间猜测画面，也不得编造ID。"
                + "本工具不截图、不上传、不生成视频。",
            input, json.createObjectNode().put("type", "object"), ToolRiskLevel.READ_ONLY, executor(data::search));
    }

    @Bean
    WorkflowToolDefinition searchScriptAssetsTool(AssetCatalogService data, ObjectMapper json) {
        ObjectNode input=objectSchema(json);
        ObjectNode fields=(ObjectNode)input.path("properties");
        fields.putObject("assetType").put("type","string").putArray("enum").add("CHARACTER").add("SCENE").add("PROP");
        fields.putObject("query").put("type","string").put("maxLength",200);
        fields.putObject("cursor").put("type","string").put("maxLength",100);
        fields.putObject("pageSize").put("type","integer").put("minimum",1).put("maximum",50);
        ObjectNode queries = fields.putObject("queries");
        queries.put("type", "array").put("minItems", 1).put("maxItems", 50);
        ObjectNode queryItem = objectSchema(json);
        queryItem.putArray("required").add("assetType").add("query");
        ObjectNode queryFields = (ObjectNode) queryItem.path("properties");
        queryFields.putObject("assetType").put("type", "string").putArray("enum")
            .add("CHARACTER").add("SCENE").add("PROP");
        queryFields.putObject("query").put("type", "string").put("minLength", 1).put("maxLength", 200);
        queries.set("items", queryItem);
        return definition("search_script_assets","检索剧本资产",
            "优先用 queries 数组一次批量查重本轮全部待匹配名称，最多50项，可混合人物、场景、道具；"
                + "返回按请求顺序对应的 results，每项含 total/items/hasMore/nextCursor。按规范名或明确别名精确匹配，不自动消歧。"
                + "批量 queries 与单项参数二选一；单项 assetType/query/cursor/pageSize 保留用于分页，空 query 按类型浏览。",
            input,json.createObjectNode().put("type","object"),ToolRiskLevel.READ_ONLY,
            executor(data::search));
    }

    @Bean
    WorkflowToolDefinition readAssetDetailsTool(AssetCatalogService data, ObjectMapper json) {
        ObjectNode input=objectSchema(json);
        input.putArray("required").add("assetKeys");
        ObjectNode fields=(ObjectNode)input.path("properties");
        fields.putObject("assetKeys").put("type","array").put("minItems",1).put("maxItems",10)
            .putObject("items").put("type","string").put("pattern","^[csp]_[1-9][0-9]*$");
        fields.putObject("cursor").put("type","string").put("maxLength",100);
        return definition("read_asset_details","读取资产形态",
            "按可信资产 key 分页读取形态详情，默认返回完整内容 detailLevel=FULL。"
                + "角色content.visualIdentity提供从主体提示词提取的面部、发型、体型、性别和年龄，用于继承外貌或设计不同角色。"
                + "仅完整响应超出32KiB预算时自动返回 detailLevel=SUMMARY、degraded=true 的摘要，省略长提示词和证据。"
                + "SUMMARY中的visualIdentity仅保留有界的脸型、性别、年龄，contentTruncated表示内容省略，不能推断未返回细节。"
                + "hasPrompt仍表示真实提示词状态，不得因正文被省略而重新生成。hasMore/nextCursor表示还有形态，续页指定单个key。",
            input,json.createObjectNode().put("type","object"),ToolRiskLevel.READ_ONLY,
            executor(data::details));
    }
    @Bean
    WorkflowToolDefinition readProjectContextTool(ScreenplayToolDataService data, ObjectMapper json) {
        return definition("read_project_context", "读取项目上下文", "读取当前授权项目的基础配置。",
            emptyInput(json), projectOutput(json), ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.readProjectContext(context)));
    }

    @Bean
    WorkflowToolDefinition listEpisodeScriptsTool(ScreenplayToolDataService data, ObjectMapper json) {
        return definition("list_episode_scripts", "列出剧集", "列出当前项目的有效剧集。",
            emptyInput(json), episodeListOutput(json), ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.listEpisodeScripts(context)));
    }

    @Bean
    WorkflowToolDefinition readEpisodeScriptTool(ScreenplayToolDataService data, ObjectMapper json) {
        return definition("read_episode_script", "读取当前剧集", "读取可信作用域内当前剧集的完整剧本。",
            emptyInput(json), episodeOutput(json), ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.readEpisodeScript(context)));
    }

    @Bean
    WorkflowToolDefinition readProjectFullScriptTool(ScreenplayToolDataService data, ObjectMapper json) {
        return definition("read_project_full_script", "读取整部剧本",
            "按剧集顺序读取当前项目全部有效剧集的完整剧本，并保留每集边界。",
            emptyInput(json), fullScriptOutput(json), ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.readProjectFullScript(context)));
    }

    @Bean
    WorkflowToolDefinition readAdjacentEpisodesTool(ScreenplayToolDataService data, ObjectMapper json) {
        return definition("read_adjacent_episodes", "读取相邻剧集", "读取当前剧集的上一集和下一集。",
            emptyInput(json), adjacentOutput(json), ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.readAdjacentEpisodes(context)));
    }

    @Bean
    WorkflowToolDefinition readScriptAnalysisTool(ScreenplayToolDataService data, ObjectMapper json) {
        return definition("read_script_analysis", "读取剧本分析", "读取当前项目最近一次剧本分析结果。",
            emptyInput(json), analysisOutput(json), ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.readScriptAnalysis(context)));
    }

    @Bean
    WorkflowToolDefinition readScriptAssetsTool(ScreenplayToolDataService data, ObjectMapper json) {
        return definition("read_script_assets", "读取剧本资产", "读取当前项目的人物、场景和道具资产。",
            emptyInput(json), assetsOutput(json), ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.readScriptAssets(context)));
    }

    @Bean
    WorkflowToolDefinition readCurrentScriptTool(ScreenplayToolDataService data, ObjectMapper json) {
        ObjectNode output = objectSchema(json);
        output.putArray("required").add("content").add("contentHash").add("updatedAt");
        ObjectNode fields = (ObjectNode) output.path("properties");
        fields.putObject("content").put("type", "string");
        fields.putObject("contentHash").put("type", "string");
        fields.putObject("contentFormat").put("type", "string").putArray("enum").add("SEGMENTED_V1");
        fields.putObject("segmentCount").put("type", "integer").put("minimum", 0);
        fields.set("updatedAt", nullableType(json, "string"));
        return definition("read_current_script", "读取当前剧本", "读取可信作用域中的当前剧本正文。",
            emptyInput(json), output, ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.readCurrentScript(context)));
    }

    @Bean
    WorkflowToolDefinition readScriptStructureTool(ScreenplayToolDataService data, ObjectMapper json) {
        ObjectNode output = objectSchema(json);
        output.putArray("required").add("contentHash").add("snapshotKey")
            .add("totalChunks").add("chunks").add("anchors");
        ObjectNode fields = (ObjectNode) output.path("properties");
        fields.putObject("contentHash").put("type", "string");
        fields.putObject("snapshotKey").put("type", "string");
        fields.putObject("segmentCatalog").put("type", "object");
        fields.putObject("totalChunks").put("type", "integer").put("minimum", 0);
        fields.putObject("chunks").put("type", "array")
            .putObject("items").put("type", "object");
        fields.putObject("anchors").put("type", "array")
            .putObject("items").put("type", "object");
        return definition("read_script_structure", "读取剧本结构",
            "按可信剧本作用域建立可恢复的结构化分块，不返回完整正文。",
            emptyInput(json), output, ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.readScriptStructure(context)));
    }

    @Bean
    WorkflowToolDefinition analyzeScriptChunksTool(ScreenplayToolDataService data, ObjectMapper json) {
        ObjectNode output = objectSchema(json);
        output.putArray("required").add("total").add("completed").add("failed")
            .add("candidates").add("anchors").add("aiCallLogIds");
        ObjectNode fields = (ObjectNode) output.path("properties");
        for (String name : new String[]{"total", "completed", "failed"}) {
            fields.putObject(name).put("type", "integer").put("minimum", 0);
        }
        for (String name : new String[]{"candidates", "anchors", "aiCallLogIds"}) {
            fields.putObject(name).put("type", "array");
        }
        fields.putObject("recommendedEpisodes").put("type", "array");
        fields.putObject("segmentCatalog").put("type", "object");
        return definition("analyze_script_chunks", "分析剧本分块",
            "分析已建立的可信剧本分块并返回紧凑边界候选。",
            emptyInput(json), output, ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.analyzeScriptChunks(context)));
    }

    @Bean
    WorkflowToolDefinition readCurrentEpisodeTool(ScreenplayToolDataService data, ObjectMapper json) {
        ObjectNode output = objectSchema(json);
        output.putArray("required").add("episodeKey").add("episodeNo").add("content").add("assetScope")
            .add("contentFingerprint").add("sourceSegments").add("assetCatalog");
        ObjectNode fields = (ObjectNode) output.path("properties");
        fields.putObject("episodeKey").put("type", "string").put("maxLength", 100);
        fields.putObject("episodeNo").put("type", "integer").put("minimum", 1);
        fields.set("title", nullableType(json, "string"));
        fields.putObject("content").put("type", "string").put("maxLength", 200000);
        fields.putObject("contentFingerprint").put("type", "string").put("maxLength", 128);
        fields.putObject("assetScope").put("type", "string").putArray("enum")
            .add("ALL").add("CHARACTER").add("SCENE").add("PROP");
        fields.putObject("propIdentityRules").put("type", "string");
        ObjectNode segments = fields.putObject("sourceSegments").put("type", "array")
            .put("maxItems", 10_000);
        ObjectNode segment = objectSchema(json);
        segment.putArray("required").add("id").add("type").add("text").add("requiredCoverage");
        ObjectNode segmentFields = (ObjectNode) segment.path("properties");
        segmentFields.putObject("id").put("type", "string").put("pattern", "^S\\d{4,}$");
        segmentFields.putObject("type").put("type", "string").putArray("enum")
            .add("METADATA").add("SCENE").add("ACTION").add("DIALOGUE")
            .add("NARRATION").add("INNER_OS");
        segmentFields.putObject("text").put("type", "string").put("maxLength", 200000);
        segmentFields.putObject("requiredCoverage").put("type", "boolean");
        segmentFields.putObject("classificationWarning").put("type", "string").put("maxLength", 100);
        segments.set("items", segment);
        ObjectNode warnings = fields.putObject("classificationWarnings").put("type", "array")
            .put("maxItems", 10_000);
        ObjectNode warning = objectSchema(json);
        warning.putArray("required").add("segmentId").add("code");
        ObjectNode warningFields = (ObjectNode) warning.path("properties");
        warningFields.putObject("segmentId").put("type", "string").put("pattern", "^S\\d{4,}$");
        warningFields.putObject("code").put("type", "string").put("maxLength", 100);
        warnings.set("items", warning);
        ObjectNode catalog = objectSchema(json);
        catalog.putArray("required").add("characters").add("scenes").add("props");
        ObjectNode catalogFields = (ObjectNode) catalog.path("properties");
        catalogFields.putObject("pages").put("type","object");
        catalogFields.putObject("sceneProductionContext").put("type","string");
        for (String name : new String[]{"characters", "scenes", "props"}) {
            ObjectNode array = catalogFields.putObject(name).put("type", "array").put("maxItems", 200);
            ObjectNode item = objectSchema(json);
            item.putArray("required").add("assetKey").add("name").add("normalizedName")
                .add("aliases").add("hasPrompt").add("variants");
            ObjectNode itemFields = (ObjectNode) item.path("properties");
            itemFields.putObject("assetKey").put("type", "string").put("maxLength", 64);
            itemFields.putObject("name").put("type", "string").put("maxLength", 100);
            itemFields.putObject("normalizedName").put("type", "string").put("maxLength", 100);
            itemFields.putObject("aliases").put("type", "array").put("maxItems", 50)
                .putObject("items").put("type", "string").put("maxLength", 100);
            itemFields.putObject("hasPrompt").put("type", "boolean");
            itemFields.putObject("episodeBound").put("type", "boolean");
            itemFields.putObject("production").put("type", "object");
            ObjectNode variants = itemFields.putObject("variants").put("type", "array").put("maxItems", 50);
            ObjectNode variant = objectSchema(json);
            variant.putArray("required").add("variantKey").add("name").add("primary")
                .add("episodeBound").add("hasPrompt");
            ObjectNode variantFields = (ObjectNode) variant.path("properties");
            variantFields.putObject("variantKey").put("type", "string").put("maxLength", 64);
            variantFields.putObject("name").put("type", "string").put("maxLength", 100);
            variantFields.putObject("primary").put("type", "boolean");
            variantFields.putObject("episodeBound").put("type", "boolean");
            variantFields.putObject("hasPrompt").put("type", "boolean");
            variantFields.putObject("episodePreferred").put("type", "boolean");
            variantFields.putObject("generationStatus").put("type", "string");
            variantFields.putObject("imageReady").put("type", "boolean");
            variantFields.putObject("content").put("type", "object");
            variants.set("items", variant);
            array.set("items", item);
        }
        fields.set("assetCatalog", catalog);
        ObjectNode catalogPaging = objectSchema(json);
        for (String name : new String[]{"characters", "scenes", "props"}) {
            ObjectNode page = objectSchema(json);
            page.putArray("required").add("pageSize").add("total").add("hasMore");
            ObjectNode pageFields = (ObjectNode) page.path("properties");
            pageFields.putObject("pageSize").put("type", "integer").put("minimum", 1).put("maximum", 50);
            pageFields.putObject("total").put("type", "integer").put("minimum", 0);
            pageFields.putObject("hasMore").put("type", "boolean");
            pageFields.putObject("nextCursor").put("type", "string").put("maxLength", 64);
            ((ObjectNode) catalogPaging.path("properties")).set(name, page);
        }
        catalogPaging.putArray("required").add("characters").add("scenes").add("props");
        fields.set("assetCatalogPaging", catalogPaging);
        return definition("read_current_episode", "读取当前正式剧集",
            "读取可信作用域中的当前有效剧集、内容指纹和紧凑资产目录。",
            emptyInput(json), output, ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.readCurrentEpisode(context)));
    }

    @Bean
    WorkflowToolDefinition validateScreenplayFormatTool(ScreenplayToolDataService data, ObjectMapper json) {
        return definition("validate_screenplay_format", "校验剧本格式", "校验格式化短剧剧本的场景头和对白格式。",
            contentInput(json), validationOutput(json), ToolRiskLevel.READ_ONLY,
            executor((context, arguments) -> data.validateScreenplayFormat(arguments.path("content").asText())));
    }

    @Bean
    WorkflowToolDefinition saveEpisodeScriptTool(ScreenplayToolDataService data, ObjectMapper json) {
        return definition("save_episode_script", "保存剧集剧本", "创建新的剧集剧本版本并将其设为当前版本。",
            contentInput(json), saveOutput(json), ToolRiskLevel.WRITE,
            executor((context, arguments) -> data.saveEpisodeScript(context,
                arguments.path("content").asText())));
    }

    @Bean
    WorkflowToolDefinition saveGlobalUnderstandingTool(ScreenplayToolDataService data, ObjectMapper json) {
        ObjectNode output = objectSchema(json);
        output.putArray("required").add("saved").add("globalUnderstandingId")
            .add("scriptId").add("contentHash").add("stageStatus");
        ObjectNode fields = (ObjectNode) output.path("properties");
        fields.putObject("saved").put("type", "boolean");
        fields.putObject("globalUnderstandingId").put("type", "integer");
        fields.putObject("scriptId").put("type", "integer");
        fields.putObject("contentHash").put("type", "string");
        fields.set("stageStatus", nullableType(json, "string"));
        return definition("save_global_understanding", "保存剧情全局理解",
            "保存当前剧本的正式剧情全局理解文档。", globalUnderstandingInput(json), output,
            ToolRiskLevel.WRITE, executor((context, arguments) -> data.saveGlobalUnderstanding(
                context, arguments.path("schemaVersion").asInt(), arguments.path("content"))));
    }

    @Bean
    WorkflowToolDefinition saveEpisodeSplittingTool(ScreenplayToolDataService data, ObjectMapper json) {
        ObjectNode output = objectSchema(json);
        output.putArray("required").add("saved").add("scriptId").add("contentHash")
            .add("episodeCount").add("episodes").add("resultId").add("stageStatus");
        ObjectNode fields = (ObjectNode) output.path("properties");
        fields.putObject("saved").put("type", "boolean");
        fields.putObject("scriptId").put("type", "integer");
        fields.putObject("contentHash").put("type", "string");
        fields.putObject("episodeCount").put("type", "integer").put("minimum", 1);
        fields.putObject("episodes").put("type", "array").putObject("items").put("type", "object");
        fields.set("resultId", nullableType(json, "integer"));
        fields.set("stageStatus", nullableType(json, "string"));
        return definition("save_episode_splitting", "保存剧集智能拆分",
            "验证当前剧本边界并原子覆盖正式剧集集合。", episodeSplittingInput(json), output,
            ToolRiskLevel.WRITE, executor((context, arguments) -> data.saveEpisodeSplitting(
                context, arguments.path("schemaVersion").asInt(), arguments.path("episodes"))));
    }

    private ObjectNode episodeSplittingInput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.put("description", "推荐 schemaVersion=2：每集提交 title、startSegmentId、endSegmentId，"
            + "首尾编号均包含，必须连续覆盖全文。schemaVersion=1 仅兼容旧文本边界。两种字段不得混用。");
        schema.putArray("required").add("schemaVersion").add("episodes");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.putObject("schemaVersion").put("type", "integer").put("minimum", 1).put("maximum", 2);
        ObjectNode episodes = fields.putObject("episodes").put("type", "array")
            .put("minItems", 1).put("maxItems", 500);
        ObjectNode item = objectSchema(json);
        item.putArray("required").add("title");
        ObjectNode itemFields = (ObjectNode) item.path("properties");
        itemFields.putObject("title").put("type", "string").put("minLength", 1).put("maxLength", 200);
        itemFields.putObject("startMarker").put("type", "string").put("minLength", 1)
            .put("maxLength", 2000);
        itemFields.putObject("endMarker").put("type", "string").put("minLength", 1)
            .put("maxLength", 2000);
        itemFields.putObject("startSegmentId").put("type", "string").put("pattern", "^S\\d{4,}$")
            .put("maxLength", 16);
        itemFields.putObject("endSegmentId").put("type", "string").put("pattern", "^S\\d{4,}$")
            .put("maxLength", 16);
        episodes.set("items", item);
        return schema;
    }

    @Bean
    WorkflowToolDefinition saveEpisodeSummaryTool(ScreenplayToolDataService data, ObjectMapper json) {
        ObjectNode output = objectSchema(json);
        output.putArray("required").add("saved").add("summaryId").add("episodeKey")
            .add("contentFingerprint");
        ObjectNode outputFields = (ObjectNode) output.path("properties");
        outputFields.putObject("saved").put("type", "boolean");
        outputFields.putObject("summaryId").put("type", "integer");
        outputFields.putObject("episodeKey").put("type", "string");
        outputFields.putObject("contentFingerprint").put("type", "string");
        return definition("save_episode_summary", "保存剧集概要", "覆盖保存当前剧集的正式可编辑概要。",
            episodeSummaryInput(json), output, ToolRiskLevel.WRITE,
            executor((context, arguments) -> data.saveEpisodeSummary(
                context, arguments.path("schemaVersion").asInt(), arguments.path("summary").asText(),
                arguments.path("highlights"), arguments.path("endingHook"))));
    }

    @Bean
    WorkflowToolDefinition saveEpisodeAssetsTool(ScreenplayToolDataService data, ObjectMapper json) {
        ObjectNode output = objectSchema(json);
        output.putArray("required").add("saved").add("analysisId").add("episodeKey")
            .add("contentFingerprint").add("counts");
        ObjectNode outputFields = (ObjectNode) output.path("properties");
        outputFields.putObject("saved").put("type", "boolean");
        outputFields.putObject("analysisId").put("type", "integer");
        outputFields.putObject("episodeKey").put("type", "string");
        outputFields.putObject("contentFingerprint").put("type", "string");
        outputFields.putObject("counts").put("type", "object");
        outputFields.putObject("warnings").put("type", "array");
        outputFields.putObject("savedCategories").put("type", "array");
        outputFields.putObject("skippedCategories").put("type", "array");
        return definition("save_episode_assets", "保存本集角色场景道具",
            "原子匹配或创建正式资产、视觉形态及当前剧集绑定。证据优先使用当前集 sourceSegments 的 evidenceRef；旧 evidence 必须逐字来自正文。",
            episodeAssetsInput(json), output, ToolRiskLevel.WRITE, ToolFailurePolicy.RETURN_TO_MODEL,
            executor((context, arguments) -> data.saveEpisodeAssets(context, arguments)));
    }

    @Bean
    WorkflowToolDefinition saveEpisodeStoryboardsTool(StoryboardSaveService data, ObjectMapper json) {
        ObjectNode output = objectSchema(json);
        output.putArray("required").add("saved").add("episodeId")
            .add("storyboardCount").add("storyboardIds");
        ObjectNode fields = (ObjectNode) output.path("properties");
        fields.putObject("saved").put("type", "boolean");
        fields.putObject("episodeId").put("type", "integer");
        fields.putObject("storyboardCount").put("type", "integer").put("minimum", 1);
        fields.putObject("preservedStoryboardCount").put("type", "integer").put("minimum", 0);
        fields.putObject("storyboardIds").put("type", "array").putObject("items").put("type", "integer");
        fields.putObject("normalizationCount").put("type", "integer").put("minimum", 0);
        fields.putObject("derivedSoundCount").put("type", "integer").put("minimum", 0);
        fields.putObject("normalizationFindings").put("type", "array")
            .putObject("items").put("type", "object");
        for (String count : new String[]{"correctedItemCount", "fallbackItemCount",
            "unresolvedAssetCount", "assetPendingCount", "businessCallCount", "technicalRetryCount"}) {
            fields.putObject(count).put("type", "integer").put("minimum", 0);
        }
        fields.putObject("actionWarnings").put("type", "array")
            .putObject("items").put("type", "object");
        fields.putObject("classificationWarnings").put("type", "array")
            .putObject("items").put("type", "object");
        fields.putObject("lockCarryWarnings").put("type", "array")
            .putObject("items").put("type", "object");
        return definition("save_episode_storyboards", "保存本集正式分镜",
            "完整校验并原子覆盖当前有效剧集的正式多镜头分镜。",
            episodeStoryboardsInput(json), output, ToolRiskLevel.WRITE,
            ToolFailurePolicy.TERMINAL,
            executor((context, arguments) -> data.saveEpisodeStoryboards(context, arguments)));
    }

    private ObjectNode episodeStoryboardsInput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.put("description", "根对象只包含 schemaVersion、episodeFingerprint 和 storyboards；来源范围属于每个分镜对象。");
        schema.putArray("required").add("schemaVersion").add("episodeFingerprint").add("storyboards");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.putObject("schemaVersion").put("type", "integer").put("minimum", 3).put("maximum", 3);
        fields.putObject("episodeFingerprint").put("type", "string").put("minLength", 1).put("maxLength", 128);
        ObjectNode boards = fields.putObject("storyboards").put("type", "array")
            .put("minItems", 1).put("maxItems", 200);
        ObjectNode board = objectSchema(json);
        board.putArray("required").add("storyboardNo").add("sourceTo").add("usedAssetKeys").add("shots");
        ObjectNode boardFields = (ObjectNode) board.path("properties");
        ObjectNode voiceReference = objectSchema(json);
        voiceReference.putArray("required").add("sourceSegmentId").add("resourceType").add("resourceId");
        ObjectNode voiceFields = (ObjectNode) voiceReference.path("properties");
        voiceFields.putObject("sourceSegmentId").put("type", "string").put("pattern", "^S\\d{4,}$");
        voiceFields.putObject("resourceType").put("type", "string").putArray("enum")
            .add("PROJECT_AUDIO_ASSET").add("AI_VOICE_RESULT").add("SYSTEM_AUDIO_ASSET");
        voiceFields.putObject("resourceId").put("type", "integer").put("minimum", 1);
        boardFields.putObject("voiceReferences").put("type", "array").put("maxItems", 100)
            .put("description", "按原文声音段ID指定查询所得音色；说话角色必须可唯一识别，不改写台词或角色默认音色。")
            .set("items", voiceReference);
        boardFields.putObject("videoFrameIds").put("type", "array").put("maxItems", 9).put("uniqueItems", true)
            .putObject("items").put("type", "integer").put("minimum", 1);
        boardFields.putObject("storyboardNo").put("type", "integer").put("minimum", 1);
        boardFields.putObject("sourceTo").put("type", "string").put("pattern", "^S\\d{4,}$").put("maxLength", 16)
            .put("description", "必须放在每个分镜对象内部，表示该分镜覆盖的末个来源片段 ID；根对象禁止出现此字段。");
        boardFields.set("time", nullableType(json, "string").put("maxLength", 100));
        boardFields.set("lighting", nullableType(json, "string").put("maxLength", 1000));
        boardFields.set("usedAssetKeys", materialGroups(json));
        boardFields.set("unmatchedMaterials", materialNameGroups(json));
        ObjectNode shots = boardFields.putObject("shots").put("type", "array")
            .put("minItems", 1).put("maxItems", 30)
            .put("description", "镜头数量与时长按本次分镜技能和上限校验；2.0 可用单镜头表达完整短片段，不为凑数增加镜头。");
        ObjectNode shot = objectSchema(json);
        shot.putArray("required").add("positioning").add("action");
        ObjectNode shotFields = (ObjectNode) shot.path("properties");
        shotFields.putObject("shotNo").put("type", "integer");
        shotFields.putObject("durationSeconds").put("type", "number");
        shotFields.putObject("positioning").put("type", "string").put("minLength", 1).put("maxLength", 1000);
        shotFields.putObject("action").put("type", "string").put("minLength", 1).put("maxLength", 1000);
        shotFields.set("performance", nullableType(json, "string").put("maxLength", 1000));
        shotFields.set("emotion", nullableType(json, "string").put("maxLength", 1000));
        shotFields.set("camera", nullableType(json, "string").put("maxLength", 1000));
        shotFields.putObject("sourceAnchor").put("type", "string").put("pattern", "^S\\d{4,}$")
            .put("maxLength", 16)
            .put("description", "Schema v3 可选来源锚点；必须按镜头顺序非递减。未提供时由后端按来源顺序和镜头时长推导。");
        shots.set("items", shot);
        boards.set("items", board);
        return schema;
    }

    private ObjectNode materialGroups(ObjectMapper json) {
        ObjectNode groups = objectSchema(json);
        groups.putArray("required").add("characters").add("scenes").add("props");
        ObjectNode fields = (ObjectNode) groups.path("properties");
        for (String field : new String[]{"characters", "scenes", "props"}) {
            ObjectNode item = objectSchema(json);
            item.putArray("required").add("assetKey").add("role");
            ObjectNode itemFields = (ObjectNode) item.path("properties");
            itemFields.putObject("assetKey").put("type", "string")
                .put("pattern", "^[csp]_\\d+$").put("maxLength", 40);
            itemFields.set("variantKey", nullableType(json, "string")
                .put("pattern", "^v_\\d+$").put("maxLength", 40));
            itemFields.putObject("role").put("type", "string").putArray("enum")
                .add("VISIBLE").add("MAIN").add("SUPPORTING").add("TRANSITION");
            itemFields.set("sourceName", nullableType(json, "string").put("maxLength", 200));
            fields.putObject(field).put("type", "array").put("maxItems", 100).set("items", item);
        }
        return groups;
    }

    private ObjectNode materialNameGroups(ObjectMapper json) {
        ObjectNode groups = objectSchema(json);
        ObjectNode fields = (ObjectNode) groups.path("properties");
        for (String field : new String[]{"characters", "scenes", "props"}) {
            fields.putObject(field).put("type", "array").put("maxItems", 100)
                .putObject("items").put("type", "string").put("minLength", 1).put("maxLength", 200);
        }
        return groups;
    }

    public ObjectNode episodeAssetsInput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("schemaVersion").add("characters")
            .add("characterLooks").add("scenes").add("props").add("propVariants");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.putObject("schemaVersion").put("type", "integer").put("minimum", 1).put("maximum", 1);
        ObjectNode characters = identityArray(json, 100);
        ((ObjectNode) characters.path("items").path("properties")).putObject("groupPortrait")
            .put("type", "boolean").put("description",
                "仅当角色资产本身代表需要共同绘制的群体（如路人群、围观群众）时填 true。"
                    + "群像 prompt 以「## 任务：生成多人参考图」开头，另起一行用「群体外观:」描述人数范围、共同外观与成员差异，不套单人三视图。单人省略或填 false。");
        fields.set("characters", characters);
        fields.set("scenes", sceneArray(json));
        fields.set("props", propArray(json));
        fields.set("characterLooks", variantArray(json, "characterLocalKey", 300));
        fields.set("propVariants", variantArray(json, "propLocalKey", 300));
        fields.set("sceneVariants", variantArray(json, "sceneLocalKey", 300));
        return schema;
    }

    private ObjectNode identityArray(ObjectMapper json, int maxItems) {
        ObjectNode array = json.createObjectNode().put("type", "array").put("maxItems", maxItems);
        ObjectNode item = objectSchema(json);
        item.putArray("required").add("localKey").add("name").add("aliases");
        ObjectNode fields = (ObjectNode) item.path("properties");
        fields.putObject("localKey").put("type", "string").put("minLength", 1).put("maxLength", 64);
        fields.set("assetKey", nullableType(json, "string").put("maxLength", 64));
        fields.putObject("deferIdentity").put("type", "boolean").put("description",
            "多个候选且身份依据不足时设为true，assetKey留空，保留独立资产交给全剧归一；必须提供新资产prompt。不得仅凭同名猜选候选。");
        fields.putObject("name").put("type", "string").put("minLength", 1).put("maxLength", 100);
        fields.set("aliases", aliasArray(json));
        fields.putObject("evidence").put("type", "string").put("minLength", 1).put("maxLength", 1000);
        fields.set("evidenceRef", evidenceReference(json));
        fields.set("prompt", nullableType(json, "string").put("maxLength", 10_000));
        fields.set("negativePrompt", nullableType(json, "string").put("maxLength", 3000));
        fields.set("aspectRatio", nullableType(json, "string").set("enum", json.createArrayNode().add("1:1").add("3:4").add("4:3").add("9:16").add("16:9").addNull()));
        fields.set("promptMode", nullableType(json, "string").set("enum", json.createArrayNode().add("FULL").add("DELTA").addNull()));
        fields.set("artSupplement", nullableType(json, "string").put("maxLength", 4000));
        ObjectNode visual = objectSchema(json);
        for (String key : new String[]{"face", "hair", "body", "gender", "age", "clothing", "fixedSides"})
            ((ObjectNode) visual.path("properties")).putObject(key).put("type", "string").put("maxLength", 2000);
        fields.set("visualIdentity", visual);
        array.set("items", item);
        return array;
    }

    private ObjectNode sceneArray(ObjectMapper json) {
        ObjectNode array = identityArray(json, 200);
        ObjectNode fields = (ObjectNode) array.path("items").path("properties");
        fields.set("description", nullableType(json, "string").put("maxLength", 4000));
        fields.set("timeAtmosphere", nullableType(json, "string").put("maxLength", 500));
        fields.set("usageEvidence", nullableType(json, "string").put("maxLength", 1000));
        fields.set("usageEvidenceRef", evidenceReference(json));
        return array;
    }

    private ObjectNode propArray(ObjectMapper json) {
        ObjectNode array = identityArray(json, 300);
        ObjectNode fields = (ObjectNode) array.path("items").path("properties");
        fields.set("ownerCharacterLocalKey", nullableType(json, "string").put("maxLength", 64));
        fields.set("description", nullableType(json, "string").put("maxLength", 4000));
        return array;
    }

    private ObjectNode aliasArray(ObjectMapper json) {
        ObjectNode array = json.createObjectNode().put("type", "array").put("maxItems", 30);
        ObjectNode item = objectSchema(json);
        item.putArray("required").add("name");
        ((ObjectNode) item.path("properties")).putObject("name")
            .put("type", "string").put("minLength", 1).put("maxLength", 100);
        ((ObjectNode) item.path("properties")).putObject("evidence")
            .put("type", "string").put("minLength", 1).put("maxLength", 1000);
        ((ObjectNode) item.path("properties")).set("evidenceRef", evidenceReference(json));
        array.set("items", item);
        return array;
    }

    private ObjectNode variantArray(ObjectMapper json, String ownerField, int maxItems) {
        ObjectNode array = json.createObjectNode().put("type", "array").put("maxItems", maxItems);
        ObjectNode item = objectSchema(json);
        item.putArray("required").add("localKey").add(ownerField).add("name")
            .add("preferred");
        ObjectNode fields = (ObjectNode) item.path("properties");
        fields.putObject("localKey").put("type", "string").put("minLength", 1).put("maxLength", 64);
        fields.putObject(ownerField).put("type", "string").put("minLength", 1).put("maxLength", 64);
        fields.set("variantKey", nullableType(json, "string").put("maxLength", 64));
        fields.putObject("name").put("type", "string").put("minLength", 1).put("maxLength", 100);
        fields.set("description", nullableType(json, "string").put("maxLength", 4000));
        fields.putObject("evidence").put("type", "string").put("minLength", 1).put("maxLength", 1000);
        fields.set("evidenceRef", evidenceReference(json));
        fields.putObject("preferred").put("type", "boolean");
        fields.set("prompt", nullableType(json, "string").put("maxLength", 10_000));
        fields.set("negativePrompt", nullableType(json, "string").put("maxLength", 3000));
        fields.set("aspectRatio", nullableType(json, "string").set("enum", json.createArrayNode().add("1:1").add("3:4").add("4:3").add("9:16").add("16:9").addNull()));
        fields.set("promptMode", nullableType(json, "string").set("enum", json.createArrayNode().add("FULL").add("DELTA").addNull()));
        fields.set("artSupplement", nullableType(json, "string").put("maxLength", 4000));
        ObjectNode visual = objectSchema(json);
        for (String key : new String[]{"face", "hair", "body", "gender", "age", "clothing", "fixedSides"})
            ((ObjectNode) visual.path("properties")).putObject(key).put("type", "string").put("maxLength", 2000);
        fields.set("visualIdentity", visual);
        array.set("items", item);
        return array;
    }

    private ObjectNode evidenceReference(ObjectMapper json) {
        ObjectNode ref = objectSchema(json);
        ref.put("description", "evidence 与 evidenceRef 至少提供一个；优先引用当前集 sourceSegments。"
            + "segmentId 必须来自当前集。可选 start/end 为片段 text 内从 0 开始的 UTF-16 偏移，左闭右开，必须成对；省略时取整段，最多1000字符。");
        ref.putArray("required").add("segmentId");
        ObjectNode fields = (ObjectNode) ref.path("properties");
        fields.putObject("segmentId").put("type", "string").put("maxLength", 16);
        fields.putObject("start").put("type", "integer").put("minimum", 0);
        fields.putObject("end").put("type", "integer").put("minimum", 1);
        return ref;
    }

    private ObjectNode episodeSummaryInput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("schemaVersion").add("summary").add("highlights").add("endingHook");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.putObject("schemaVersion").put("type", "integer").put("minimum", 1).put("maximum", 1);
        fields.putObject("summary").put("type", "string").put("minLength", 1).put("maxLength", 20000);
        fields.putObject("highlights").put("type", "array").put("minItems", 2).put("maxItems", 5)
            .putObject("items").put("type", "string").put("minLength", 1).put("maxLength", 1000);
        ObjectNode endingHook = nullableType(json, "string");
        endingHook.put("maxLength", 2000);
        fields.set("endingHook", endingHook);
        return schema;
    }

    private ObjectNode globalUnderstandingInput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("schemaVersion").add("content");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.putObject("schemaVersion").put("type", "integer").put("minimum", 1).put("maximum", 1);
        ObjectNode content = objectSchema(json);
        String[] required = {"logline", "synopsis", "genres", "themes", "worldSetting",
            "coreConflict", "relationships", "turningPoints", "ending", "endingHook",
            "narrativeStyle", "targetAudience"};
        for (String field : required) {
            content.withArray("required").add(field);
        }
        ObjectNode contentFields = (ObjectNode) content.path("properties");
        for (String field : new String[]{"logline", "synopsis", "worldSetting", "coreConflict",
            "ending", "endingHook", "narrativeStyle", "targetAudience"}) {
            contentFields.putObject(field).put("type", "string").put("maxLength", 20000);
        }
        ObjectNode stringArray = json.createObjectNode().put("type", "array").put("maxItems", 100);
        stringArray.putObject("items").put("type", "string").put("maxLength", 200);
        contentFields.set("genres", stringArray.deepCopy());
        contentFields.set("themes", stringArray.deepCopy());
        contentFields.set("relationships", objectArray(json,
            new String[]{"characterA", "characterB", "relationship", "description"}, 500));
        contentFields.set("turningPoints", turningPointArray(json));
        fields.set("content", content);
        return schema;
    }

    private ObjectNode objectArray(ObjectMapper json, String[] names, int maxItems) {
        ObjectNode array = json.createObjectNode().put("type", "array").put("maxItems", maxItems);
        ObjectNode item = objectSchema(json);
        ObjectNode fields = (ObjectNode) item.path("properties");
        for (String name : names) {
            item.withArray("required").add(name);
            fields.putObject(name).put("type", "string").put("maxLength", 2000);
        }
        array.set("items", item);
        return array;
    }

    private ObjectNode turningPointArray(ObjectMapper json) {
        ObjectNode array = objectArray(json,
            new String[]{"title", "description", "impact"}, 500);
        ObjectNode item = (ObjectNode) array.path("items");
        item.withArray("required").add("sequence");
        ((ObjectNode) item.path("properties")).putObject("sequence").put("type", "integer")
            .put("minimum", 1);
        return array;
    }

    private WorkflowToolDefinition definition(
        String code,
        String name,
        String description,
        JsonNode input,
        JsonNode output,
        ToolRiskLevel risk,
        WorkflowToolExecutor executor
    ) {
        return new WorkflowToolDefinition(code, name, description, input, output, risk,
            ToolFailurePolicy.TERMINAL, executor);
    }

    private WorkflowToolDefinition definition(
        String code,
        String name,
        String description,
        JsonNode input,
        JsonNode output,
        ToolRiskLevel risk,
        ToolFailurePolicy failurePolicy,
        WorkflowToolExecutor executor
    ) {
        return new WorkflowToolDefinition(code, name, description, input, output, risk,
            failurePolicy, executor);
    }

    private ObjectNode emptyInput(ObjectMapper json) {
        return json.createObjectNode().put("type", "object").put("additionalProperties", false)
            .set("properties", json.createObjectNode());
    }

    private ObjectNode contentInput(ObjectMapper json) {
        ObjectNode schema = json.createObjectNode().put("type", "object")
            .put("additionalProperties", false);
        schema.putArray("required").add("content");
        schema.putObject("properties").putObject("content").put("type", "string");
        return schema;
    }

    private ObjectNode objectSchema(ObjectMapper json) {
        return json.createObjectNode().put("type", "object")
            .put("additionalProperties", false).set("properties", json.createObjectNode());
    }

    private ObjectNode projectOutput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("projectId").add("name").add("code").add("status");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.putObject("projectId").put("type", "integer");
        for (String field : new String[]{"name", "code", "status"}) {
            fields.putObject(field).put("type", "string");
        }
        for (String field : new String[]{"description", "aspectRatio", "scriptType",
            "breakdownStrength", "visualStyle"}) {
            fields.set(field, nullableType(json, "string"));
        }
        return schema;
    }

    private ObjectNode episodeListOutput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("episodes");
        ObjectNode item = objectSchema(json);
        item.putArray("required").add("episodeId").add("episodeNo");
        ((ObjectNode) item.path("properties")).putObject("episodeId").put("type", "integer");
        ((ObjectNode) item.path("properties")).putObject("episodeNo").put("type", "integer");
        for (String field : new String[]{"title", "summary", "status"}) {
            ((ObjectNode) item.path("properties")).set(field, nullableType(json, "string"));
        }
        ((ObjectNode) schema.path("properties")).putObject("episodes").put("type", "array")
            .set("items", item);
        return schema;
    }

    private ObjectNode episodeOutput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("episodeId").add("episodeNo").add("content");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.putObject("episodeId").put("type", "integer");
        fields.putObject("episodeNo").put("type", "integer");
        fields.putObject("content").put("type", "string");
        for (String field : new String[]{"title", "summary", "status"}) {
            fields.set(field, nullableType(json, "string"));
        }
        return schema;
    }

    private ObjectNode fullScriptOutput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("episodes");
        ((ObjectNode) schema.path("properties")).putObject("episodes").put("type", "array")
            .set("items", episodeOutput(json));
        return schema;
    }

    private ObjectNode adjacentOutput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        ObjectNode fields = (ObjectNode) schema.path("properties");
        ObjectNode episode = objectSchema(json);
        episode.putArray("required")
            .add("episodeId")
            .add("episodeNo")
            .add("openingExcerpt")
            .add("endingExcerpt")
            .add("contentTruncated");
        ObjectNode episodeFields = (ObjectNode) episode.path("properties");
        episodeFields.putObject("episodeId").put("type", "integer");
        episodeFields.putObject("episodeNo").put("type", "integer");
        for (String field : new String[]{"title", "summary", "status", "endingSummary", "openingSummary"}) {
            episodeFields.set(field, nullableType(json, "string"));
        }
        episodeFields.putObject("openingExcerpt").put("type", "string");
        episodeFields.putObject("endingExcerpt").put("type", "string");
        episodeFields.putObject("contentTruncated").put("type", "boolean");
        episode.set("type", json.createArrayNode().add("object").add("null"));
        fields.set("previous", episode);
        fields.set("next", episode.deepCopy());
        return schema;
    }

    private ObjectNode analysisOutput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("stages");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.set("task", nullableType(json, "object"));
        fields.set("globalUnderstanding", nullableType(json, "object"));
        fields.putObject("stages").put("type", "array")
            .set("items", json.createObjectNode().put("type", "object"));
        return schema;
    }

    private ObjectNode assetsOutput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("characters").add("scenes").add("props");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.putObject("sceneProductionContext").put("type","string");
        for (String field : new String[]{"characters", "scenes", "props"}) {
            fields.putObject(field).put("type", "array")
                .set("items", json.createObjectNode().put("type", "object"));
        }
        return schema;
    }

    private ObjectNode validationOutput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("valid").add("errors");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.putObject("valid").put("type", "boolean");
        fields.putObject("errors").put("type", "array")
            .set("items", json.createObjectNode().put("type", "string"));
        return schema;
    }

    private ObjectNode saveOutput(ObjectMapper json) {
        ObjectNode schema = objectSchema(json);
        schema.putArray("required").add("episodeId").add("versionId").add("versionNo").add("current");
        ObjectNode fields = (ObjectNode) schema.path("properties");
        fields.putObject("episodeId").put("type", "integer");
        fields.putObject("versionId").put("type", "integer");
        fields.putObject("versionNo").put("type", "integer");
        fields.putObject("current").put("type", "boolean");
        return schema;
    }

    private ObjectNode nullableType(ObjectMapper json, String type) {
        ObjectNode schema = json.createObjectNode();
        schema.putArray("type").add(type).add("null");
        return schema;
    }

    private WorkflowToolExecutor executor(ToolCall call) {
        return new WorkflowToolExecutor() {
            @Override
            public JsonNode execute(ToolExecutionContext context, JsonNode arguments) {
                return call.execute(context, arguments);
            }
        };
    }

    @FunctionalInterface
    private interface ToolCall {
        JsonNode execute(ToolExecutionContext context, JsonNode arguments);
    }
}

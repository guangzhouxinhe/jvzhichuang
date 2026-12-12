package com.antshorttv.workflowagent.tool;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.antshorttv.workflowagent.tool.EpisodeSourceSegmenter.EpisodeSourceSegment;
import com.antshorttv.workflowagent.tool.EpisodeSourceSegmenter.SourceSegmentType;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class FirstEpisodeStoryboardSource {
    public static final String TRUSTED_RUN = "classifyFirstEpisodeStoryboardSource";
    public static final String CLASSIFIER = "firstEpisodeStoryboardSourceClassifier";
    private static final int MAX_CANDIDATE_SEGMENTS = 80;
    private static final int MAX_CANDIDATE_CHARS = 8_000;
    private static final Pattern COVER = Pattern.compile("^(?:(?:剧名|片名|剧本名称)[：:].+|《[^》]+》|[-]{3,})$");
    private static final Pattern SYNOPSIS = Pattern.compile("^(?:故事简介|故事梗概|剧情梗概|主要剧情)(?:\\s*[：:].*)?$");
    private static final Pattern BIOGRAPHIES = Pattern.compile(
        "^(?:人物小传|人物简介|人物资料|角色小传|角色简介|主要人物)(?:\\s*[：:].*)?$");
    private static final Pattern BIOGRAPHY_ENTRY = Pattern.compile(
        "^(?:[-*•]\\s*)?[^：:]{1,30}[：:]\\s*(?:[男女](?:[，,、。；;\\s]|$)|[0-9一二三四五六七八九十]{1,4}岁|(?:年龄|性别|身份|职业)[：:]).*$");
    private static final Pattern COMMA_BIOGRAPHY_ENTRY = Pattern.compile(
        "^[\\p{IsHan}·]{2,12}[，,]\\s*(?:[0-9一二三四五六七八九十]{1,4}岁|"
            + "[^，,。；;：:]{0,30}(?:董事长|总裁|总经理))(?:[，,。；;].*)?$");
    private static final Pattern EPISODE_HEADER = Pattern.compile("^第\\s*(?:0?1|一)\\s*集(?:\\s*[：:].*)?$");
    private static final Pattern STORY_HEADER = Pattern.compile(
        "^(?:(?:序幕|序章|冷开场|楔子)(?:\\s*[：:].*)?|"
            + "1\\s*[-－—]\\s*1\\s*[^0-9\\s].*|(?:场景|场次)[：:].+|(?:INT|EXT|INT/EXT|EXT/INT)[.． ].*)$",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern STAGED_ACTION = Pattern.compile("^(?:[△▲].*|(?:镜头|画面|动作)[：:].+)$");

    private FirstEpisodeStoryboardSource() {}

    public static List<EpisodeSourceSegment> select(
        List<EpisodeSourceSegment> segments, List<?> protectedRanges, Classifier classify
    ) {
        if (segments.isEmpty()) throw unresolved();
        int first = 0;
        while (first < segments.size() && COVER.matcher(heading(segments.get(first))).matches()) first++;
        if (first == segments.size()) throw unresolved();
        int opening = EPISODE_HEADER.matcher(heading(segments.get(first))).matches() ? first + 1 : first;
        int header = opening;
        while (header < segments.size() && !isStoryAnchor(segments.get(header))) header++;
        int start;
        if (opening < segments.size() && header == opening) {
            start = 0;
        } else if (header < segments.size() && opening < header
            && clearReferenceBlock(segments, opening, header)) {
            start = EPISODE_HEADER.matcher(heading(segments.get(header - 1))).matches() ? header - 1 : header;
        } else {
            int end = Math.min(segments.size(), Math.min(MAX_CANDIDATE_SEGMENTS, header + 5));
            while (end > 0 && segments.get(end - 1).endOffset() - segments.get(0).startOffset()
                > MAX_CANDIDATE_CHARS) end--;
            // Do not accept a guess from a window that ends before a known anchor or omits an unanchored tail.
            if (end == 0 || (header < segments.size() ? end <= header : end < segments.size())) throw unresolved();
            int lastPossible = Math.min(header, end - 1);
            var candidates = segments.subList(0, end);
            start = checkedIndex(classify.classify(candidates, lastPossible), candidates, lastPossible);
        }
        List<EpisodeSourceSegment> selected = segments.subList(start, segments.size());
        if (selected.stream().noneMatch(EpisodeSourceSegment::requiredCoverage)) throw unresolved();
        for (var range : protectedRanges) {
            if (!(range instanceof Map<?, ?> bounds)
                || selected.stream().noneMatch(segment -> segment.id().equals(bounds.get("sourceFrom")))
                || selected.stream().noneMatch(segment -> segment.id().equals(bounds.get("sourceTo")))) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "首集正文范围与已有受保护分镜冲突，未改动原分镜。请检查原分镜来源范围后再生成。");
            }
        }
        return selected;
    }

    private static boolean clearReferenceBlock(List<EpisodeSourceSegment> segments, int opening, int header) {
        String first = heading(segments.get(opening));
        boolean biographies = BIOGRAPHIES.matcher(first).matches();
        if (!biographies && !SYNOPSIS.matcher(first).matches()) return false;
        boolean needsSynopsisLine = !biographies && first.matches("^[^：:]+[：:]?\\s*$");
        for (int index = opening + 1; index < header; index++) {
            EpisodeSourceSegment segment = segments.get(index);
            String line = heading(segment);
            if (EPISODE_HEADER.matcher(line).matches()) return index == header - 1;
            if (BIOGRAPHIES.matcher(line).matches()) {
                biographies = true;
                needsSynopsisLine = false;
                continue;
            }
            if (COVER.matcher(line).matches()) continue;
            if (STAGED_ACTION.matcher(line).matches() || segment.type() == SourceSegmentType.NARRATION
                || segment.type() == SourceSegmentType.INNER_OS) return false;
            if (biographies && (BIOGRAPHY_ENTRY.matcher(line).matches()
                || COMMA_BIOGRAPHY_ENTRY.matcher(line).matches())) continue;
            if (needsSynopsisLine && segment.type() != SourceSegmentType.DIALOGUE) {
                needsSynopsisLine = false;
                continue;
            }
            return false;
        }
        return true;
    }

    public static BusinessException unresolved() {
        return new BusinessException(ErrorCode.WORKFLOW_AGENT_TOOL_INVALID,
            "无法可靠区分首集开头资料和剧情正文，未生成分镜。请检查段落分类 Agent 配置，或在原稿中明确标记序幕及首场。");
    }

    @FunctionalInterface
    public interface Classifier {
        JsonNode classify(List<EpisodeSourceSegment> candidates, int lastPossibleStart);
    }

    public static int checkedIndex(JsonNode result, List<EpisodeSourceSegment> candidates, int lastPossibleStart) {
        JsonNode id = result == null ? null : result.get("firstStorySegmentId");
        if (id == null || result.size() != 1 || !id.isTextual()) throw unresolved();
        for (int index = 0; index <= lastPossibleStart; index++) {
            if (!candidates.get(index).id().equals(id.asText())) continue;
            for (int cursor = index; cursor <= lastPossibleStart; cursor++) {
                var segment = candidates.get(cursor);
                if (isStoryAnchor(segment)) break;
                String line = heading(segment);
                if (BIOGRAPHIES.matcher(line).matches() || SYNOPSIS.matcher(line).matches()) throw unresolved();
            }
            return index;
        }
        throw unresolved();
    }

    private static boolean isStoryAnchor(EpisodeSourceSegment segment) {
        String line = heading(segment);
        return STORY_HEADER.matcher(line).matches() || STAGED_ACTION.matcher(line).matches();
    }

    private static String heading(EpisodeSourceSegment segment) {
        return segment.text().replaceFirst("^\\uFEFF", "").strip().replaceFirst("^#+\\s*", "");
    }
}

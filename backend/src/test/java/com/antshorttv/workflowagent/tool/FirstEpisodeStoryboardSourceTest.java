package com.antshorttv.workflowagent.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.antshorttv.common.BusinessException;
import com.antshorttv.workflowagent.tool.EpisodeSourceSegmenter.EpisodeSourceSegment;
import com.antshorttv.workflowagent.tool.EpisodeSourceSegmenter.SegmentationContext;
import com.antshorttv.workflowagent.tool.EpisodeSourceSegmenter.SourceSegmentType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FirstEpisodeStoryboardSourceTest {
    private final EpisodeSourceSegmenter segmenter = new EpisodeSourceSegmenter();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void clearReferencesAreRemovedWithoutModelAndThePrologueIsKept() {
        String text = "故事简介：\r\n姐弟投奔亲戚。\r\n人物小传：\r\n沈念：女，14岁。\r\n"
            + "序幕：雨夜\r\n旁白：我记得那场雨。\r\n第一集\r\n1-1客厅\r\n沈念：是我。";
        var segments = segmenter.segment(text, new SegmentationContext(Set.of("沈念"), Set.of()));
        var result = FirstEpisodeStoryboardSource.select(segments, List.of(), (candidates, limit) -> {
            throw new AssertionError("Clear opening must not call the classifier");
        });
        assertThat(result).extracting(EpisodeSourceSegment::id)
            .containsExactly("S0005", "S0006", "S0007", "S0008", "S0009");
        assertThat(result.get(1).type()).isEqualTo(SourceSegmentType.NARRATION);
        assertThat(text.substring(result.get(0).startOffset())).startsWith("序幕：雨夜");
    }

    @Test
    void mainPlotAndCommaSeparatedBiographiesKeepTheFirstScene() {
        var source = segmenter.segment("主要剧情：方素兰回家探亲。\n主要人物:\n"
            + "方素兰，65岁，天盛集团董事长。\n徐明，明心集团总裁，沉稳精明。\n"
            + "第一集\n1-1 夜 外 机场\n出场人物：方素兰\n▲方素兰往机场外走。\n方素兰：不用。");
        var result = FirstEpisodeStoryboardSource.select(source, List.of(), (candidates, limit) -> {
            throw new AssertionError("Recognized reference block must not call the classifier");
        });
        assertThat(result).extracting(EpisodeSourceSegment::id)
            .containsExactly("S0005", "S0006", "S0007", "S0008", "S0009");
    }

    @Test
    void commaSeparatedActionAfterBiographiesStillNeedsClassification() {
        var source = segmenter.segment("主要人物：\n方素兰，65岁，天盛集团董事长。\n"
            + "方素兰，拖着行李箱，走出机场。\n第一集\n1-1 夜 外 机场");
        var result = FirstEpisodeStoryboardSource.select(source, List.of(), (candidates, limit) ->
            json.createObjectNode().put("firstStorySegmentId", "S0003"));
        assertThat(result).extracting(EpisodeSourceSegment::id).containsExactly("S0003", "S0004", "S0005");
    }

    @Test
    void ambiguousOpeningUsesOriginalIdsAndKeepsAnUnlabeledColdOpen() {
        String text = "沈念：女，14岁。\n门外传来敲门声。\n旁白：我记得那场雨。\n第一集\n1-1客厅";
        var result = FirstEpisodeStoryboardSource.select(segmenter.segment(text), List.of(), (candidates, limit) -> {
            assertThat(candidates).extracting(EpisodeSourceSegment::id)
                .containsExactly("S0001", "S0002", "S0003", "S0004", "S0005");
            return json.createObjectNode().put("firstStorySegmentId", "S0002");
        });
        assertThat(result).extracting(EpisodeSourceSegment::id)
            .containsExactly("S0002", "S0003", "S0004", "S0005");
        assertThat(result).extracting(EpisodeSourceSegment::type).doesNotContain(SourceSegmentType.DIALOGUE);
    }

    @Test
    void episodeTitleDoesNotMakeFollowingBiographiesPartOfTheStory() {
        var source = segmenter.segment("第一集\n人物小传：\n沈念：女，14岁。\n1-1客厅\n沈念：是我。");
        var result = FirstEpisodeStoryboardSource.select(source, List.of(), (candidates, limit) -> {
            throw new AssertionError("A marked biography block with a clear scene needs no model");
        });
        assertThat(result).extracting(EpisodeSourceSegment::id).containsExactly("S0004", "S0005");
        assertThat(result.get(1).type()).isEqualTo(SourceSegmentType.DIALOGUE);
    }

    @Test
    void knownBiographyHeadingDoesNotJustifyDroppingUnlabeledDrama() {
        var source = segmenter.segment("人物小传：\n沈念：女，14岁。\n门外传来敲门声。\n第一集\n1-1客厅");
        var result = FirstEpisodeStoryboardSource.select(source, List.of(), (candidates, limit) ->
            json.createObjectNode().put("firstStorySegmentId", "S0003"));
        assertThat(result).extracting(EpisodeSourceSegment::id).containsExactly("S0003", "S0004", "S0005");
    }

    @Test
    void doesNotAcceptInventedIdsOrDiscardAProtectedSourceRange() {
        var source = segmenter.segment("沈念：女，14岁。\n第一集\n1-1客厅\n沈念：是我。");
        assertThatThrownBy(() -> FirstEpisodeStoryboardSource.select(source, List.of(),
            (candidates, limit) -> json.createObjectNode().put("firstStorySegmentId", "S9999")))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> FirstEpisodeStoryboardSource.select(source, List.of(),
            (candidates, limit) -> json.createObjectNode().put("firstStorySegmentId", "S0004")))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> FirstEpisodeStoryboardSource.select(source,
            List.of(Map.of("sourceFrom", "S0001", "sourceTo", "S0004")),
            (candidates, limit) -> json.createObjectNode().put("firstStorySegmentId", "S0002")))
            .isInstanceOf(BusinessException.class);
    }

    @Test
    void classifierCannotSkipAStagedColdOpenOrKeepExplicitReferenceHeadings() {
        var source = segmenter.segment("开篇资料\n人物小传：\n沈念：女，14岁。\n▲门外传来敲门声。\n第一集\n1-1客厅");
        assertThatThrownBy(() -> FirstEpisodeStoryboardSource.select(source, List.of(),
            (candidates, limit) -> json.createObjectNode().put("firstStorySegmentId", "S0006")))
            .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> FirstEpisodeStoryboardSource.select(source, List.of(),
            (candidates, limit) -> json.createObjectNode().put("firstStorySegmentId", "S0001")))
            .isInstanceOf(BusinessException.class);
    }
}

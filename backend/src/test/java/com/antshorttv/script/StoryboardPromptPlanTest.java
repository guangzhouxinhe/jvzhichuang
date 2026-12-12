package com.antshorttv.script;

import static org.assertj.core.api.Assertions.*;

import com.antshorttv.common.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class StoryboardPromptPlanTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void synchronizesToolsWithoutLosingActionsOrKeepingDeletedSounds() throws Exception {
        var plan = json.readTree("""
            {"sourceText":"original","shots":[
              {"shotId":"a","shotNo":1,"durationSeconds":3,"action":"walk","dialogue":"old","soundSegments":[{"text":"old"}]},
              {"shotId":"b","shotNo":2,"durationSeconds":4,"action":"wait","narration":"removed"}
            ]}
            """);
        var document = json.readTree("""
            {"version":3,"nodes":[
              {"type":"duration","shotId":"a","seconds":2.5},
              {"type":"dialogue","shotId":"a","kind":"DIALOGUE","text":"new","speakerId":7,"speakerName":"Name","sourceSegmentId":"S1"},
              {"type":"duration","shotId":"c","seconds":1.5}
            ]}
            """);
        var updated = StoryboardPromptDocuments.synchronizePlan(document, plan);
        assertThat(updated.path("sourceText").asText()).isEqualTo("original");
        assertThat(updated.path("durationSeconds").decimalValue()).isEqualByComparingTo("4.0");
        var first = updated.path("shots").get(0);
        assertThat(first.path("durationSeconds").decimalValue()).isEqualByComparingTo("2.5");
        assertThat(first.path("action").asText()).isEqualTo("walk");
        assertThat(first.path("dialogue").asText()).isEqualTo("new");
        assertThat(first.path("soundSegments").get(0).path("speakerId").asInt()).isEqualTo(7);
        var second = updated.path("shots").get(1);
        assertThat(second.path("action").asText()).isEqualTo("wait");
        assertThat(second.has("durationSeconds")).isFalse();
        assertThat(second.has("narration")).isFalse();
        assertThat(updated.path("shots").get(2).path("shotId").asText()).isEqualTo("c");
        assertThat(plan.path("shots").get(0).path("dialogue").asText()).isEqualTo("old");
    }

    @Test
    void leavesLegacyPlanUntouchedAndRejectsDuplicateDurations() throws Exception {
        var plan = json.readTree("{\"shots\":[{\"durationSeconds\":3}]}");
        assertThat(StoryboardPromptDocuments.synchronizePlan(
            json.readTree("{\"version\":2,\"nodes\":[{\"type\":\"text\",\"text\":\"old\"}]}"), plan)).isEqualTo(plan);
        var duplicate = json.readTree("""
            {"version":3,"nodes":[
              {"type":"duration","shotId":"a","seconds":2},
              {"type":"duration","shotId":"a","seconds":3}
            ]}
            """);
        assertThatThrownBy(() -> StoryboardPromptDocuments.validate(duplicate))
            .isInstanceOf(BusinessException.class).hasMessageContaining("重复");
    }

    @Test
    void doesNotGuessIdentityOfLegacyShotsWhenToolsAreFirstAdded() throws Exception {
        var plan = json.readTree("{\"shots\":[{\"shotNo\":1,\"durationSeconds\":3,\"dialogue\":\"original\"}]}");
        var document = json.readTree("""
            {"version":3,"nodes":[{"type":"duration","shotId":"new","seconds":2.5}]}
            """);
        var updated = StoryboardPromptDocuments.synchronizePlan(document, plan);
        assertThat(updated.path("shots").get(0)).isEqualTo(plan.path("shots").get(0));
        assertThat(updated.path("shots").get(1).path("shotId").asText()).isEqualTo("new");
    }

    @Test
    void synchronizesToolsWithLegacyShotKeysWithoutDuplicatingShots() throws Exception {
        var plan = json.readTree("""
            {"shots":[{"shotNo":1,"durationSeconds":3,"action":"walk","dialogue":"old","soundSegmentIds":["old"]},
                      {"shotNo":2,"durationSeconds":4,"dialogue":"old"}]}
            """);
        var document = json.readTree("""
            {"version":3,"nodes":[
              {"type":"duration","shotId":"legacy:0","seconds":9},
              {"type":"dialogue","shotId":"legacy:0","kind":"DIALOGUE","text":"first"},
              {"type":"duration","shotId":"legacy:1","seconds":5},
              {"type":"dialogue","shotId":"legacy:1","kind":"DIALOGUE","text":"second"}
            ]}
            """);
        var updated = StoryboardPromptDocuments.synchronizePlan(document, plan);
        assertThat(updated.path("shots")).hasSize(2);
        assertThat(updated.path("shots").get(0).path("durationSeconds").asInt()).isEqualTo(9);
        assertThat(updated.path("shots").get(0).path("dialogue").asText()).isEqualTo("first");
        assertThat(updated.path("shots").get(0).path("action").asText()).isEqualTo("walk");
        assertThat(updated.path("shots").get(0).path("soundSegmentIds")).isEmpty();
        assertThat(updated.path("shots").get(1).path("durationSeconds").asInt()).isEqualTo(5);
        assertThat(updated.path("shots").get(1).path("dialogue").asText()).isEqualTo("second");
        assertThat(StoryboardPromptDocuments.synchronizePlan(document, updated)).isEqualTo(updated);
    }
}

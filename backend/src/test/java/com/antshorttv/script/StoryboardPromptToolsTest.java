package com.antshorttv.script;

import static org.assertj.core.api.Assertions.*;
import com.antshorttv.common.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class StoryboardPromptToolsTest {
    private final ObjectMapper json = new ObjectMapper();
    private final StoryboardPromptCompiler compiler = new StoryboardPromptCompiler();

    @Test
    void standaloneVoiceHasNoSpokenTextAndSharesDialogueConflictChecks() throws Exception {
        var document = json.readTree("""
            {"version":3,"nodes":[{"type":"text","text":"Walk forward"},
              {"type":"voice","speakerId":7,"speakerName":"Serena","voiceMode":"EXPLICIT",
               "voice":{"sourceProjectId":2,"resourceType":"SYSTEM_AUDIO_ASSET","resourceId":50,"name":"Voice"}}]}
            """);
        var result = compiler.compile(document);
        assertThat(result.text()).isEqualTo("Walk forward");
        assertThat(result.references()).isEmpty();
        assertThat(StoryboardPromptDocuments.synchronizePlan(document, null).path("shots")).isEmpty();
        ((com.fasterxml.jackson.databind.node.ArrayNode) document.path("nodes")).addObject()
            .put("type", "dialogue").put("shotId", "a").put("kind", "DIALOGUE").put("text", "Hello")
            .put("speakerId", 7).put("speakerName", "Serena").put("voiceMode", "NONE");
        assertThatThrownBy(() -> compiler.compile(document)).isInstanceOf(BusinessException.class)
            .hasMessageContaining("冲突");
    }

    @Test
    void standaloneVoiceRequiresACharacterAndRejectsLegacyVersion() throws Exception {
        for (String node : new String[] {
            "{\"type\":\"voice\",\"voiceMode\":\"INHERIT\"}",
            "{\"type\":\"voice\",\"speakerId\":7,\"speakerName\":\"Serena\",\"voiceMode\":\"EXPLICIT\"}",
            "{\"type\":\"voice\",\"speakerId\":7,\"speakerName\":\"Serena\",\"voiceMode\":\"UNKNOWN\"}"
        }) {
            var document = json.readTree("{\"version\":3,\"nodes\":[" + node + "]}");
            assertThatThrownBy(() -> compiler.compile(document)).isInstanceOf(BusinessException.class);
        }
        var document = json.readTree("""
            {"version":2,"nodes":[{"type":"voice","speakerId":7,"speakerName":"Serena","voiceMode":"INHERIT"}]}
            """);
        assertThatThrownBy(() -> compiler.compile(document)).isInstanceOf(BusinessException.class);
    }

    @Test
    void rejectsConflictingVoiceSelectionsForOneSpeaker() {
        var document = json.createObjectNode().put("version", 3);
        var nodes = document.putArray("nodes");
        var first = nodes.addObject().put("type", "dialogue").put("shotId", "a")
            .put("kind", "DIALOGUE").put("text", "Hello").put("speakerId", 7)
            .put("speakerName", "Serena").put("voiceMode", "NONE");
        var second = first.deepCopy().put("shotId", "b").put("voiceMode", "EXPLICIT");
        second.putObject("voice").put("sourceProjectId", 2).put("resourceType", "PROJECT_AUDIO_ASSET").put("resourceId", 3);
        nodes.add(second);
        assertThatThrownBy(() -> compiler.compile(document)).isInstanceOf(BusinessException.class)
            .hasMessageContaining("冲突");
        first.put("voiceMode", "INHERIT");
        assertThatCode(() -> compiler.compile(document)).doesNotThrowAnyException();
        first.put("voiceMode", "EXPLICIT").set("voice", second.path("voice").deepCopy());
        assertThatCode(() -> compiler.compile(document)).doesNotThrowAnyException();
        ((com.fasterxml.jackson.databind.node.ObjectNode) first.path("voice")).put("resourceId", 4);
        assertThatThrownBy(() -> compiler.compile(document)).isInstanceOf(BusinessException.class);
    }

    @Test
    void compilesDurationAndSpokenDialogueWithoutCreatingMediaReferences() throws Exception {
        var result = compiler.compile(json.readTree("""
            {"version":3,"nodes":[
              {"type":"text","text":"镜头1 "},
              {"type":"duration","shotId":"shot-1","seconds":2.5},
              {"type":"text","text":"\\n"},
              {"type":"dialogue","shotId":"shot-1","kind":"DIALOGUE","speakerId":12,
               "speakerName":"沈念","text":"这几天麻烦您了。"}
            ]}
            """));
        assertThat(result.text()).contains("镜头1 2.5s", "[对白] 沈念：这几天麻烦您了。");
        assertThat(result.references()).isEmpty();
    }

    @Test
    void doesNotRepeatAnExistingSpeakerPrefixOrAlterTheSourceText() throws Exception {
        for (String line : new String[] {"Serena: No...", "Serena：No...", "  Serena : No..."}) {
            var document = json.createObjectNode().put("version", 3);
            var node = document.putArray("nodes").addObject().put("type", "dialogue").put("shotId", "a")
                .put("kind", "DIALOGUE").put("speakerId", 7).put("speakerName", "Serena").put("text", line);
            assertThat(compiler.compile(document).text()).isEqualTo("[对白] " + line);
            assertThat(node.path("text").asText()).isEqualTo(line);
        }
    }

    @Test
    void rejectsInvalidToolsAndToolsInLegacyDocuments() throws Exception {
        for (String node : new String[] {
            "{\"type\":\"duration\",\"shotId\":\"a\",\"seconds\":0}",
            "{\"type\":\"duration\",\"shotId\":\"a\",\"seconds\":\"2\"}",
            "{\"type\":\"duration\",\"seconds\":2}",
            "{\"type\":\"dialogue\",\"shotId\":\"a\",\"kind\":\"SUBTITLE\",\"text\":\"hello\"}",
            "{\"type\":\"dialogue\",\"shotId\":\"a\",\"kind\":\"DIALOGUE\",\"text\":\"\"}",
            "{\"type\":\"dialogue\",\"shotId\":\"a\",\"kind\":\"DIALOGUE\",\"text\":\"hello\",\"voiceMode\":\"EXPLICIT\"}",
            "{\"type\":\"dialogue\",\"shotId\":\"a\",\"kind\":\"DIALOGUE\",\"text\":\"hello\",\"voiceMode\":\"UNKNOWN\"}"
        }) {
            var document = json.readTree("{\"version\":3,\"nodes\":[" + node + "]}");
            assertThatThrownBy(() -> compiler.compile(document)).isInstanceOf(BusinessException.class);
        }
        var legacy = json.readTree("""
            {"version":2,"nodes":[{"type":"duration","shotId":"a","seconds":2}]}
            """);
        assertThatThrownBy(() -> compiler.compile(legacy)).isInstanceOf(BusinessException.class);
    }
}

package com.antshorttv.material;

import static org.assertj.core.api.Assertions.*;
import com.antshorttv.common.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
class StoryboardInlineVoiceTest {
    @Autowired StoryboardCharacterVoiceService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"dialogue", "voice"})
    void explicitVoiceUsesRealProjectCharacterAndRejectsForeignSpeaker(String type) throws Exception {
        long id = Math.abs(java.util.UUID.randomUUID().getMostSignificantBits() % 100000000) + 100000000;
        jdbc.update("insert into character_asset (id,tenant_id,project_id,name,role_type,status,created_by,created_at,updated_at) values (?,1,2,'真实姓名','LEAD','CONFIRMED',1,now(),now())", id);
        var document = json.readTree("""
            {"version":3,"nodes":[{"type":"%s","shotId":"a","kind":"DIALOGUE","text":"Hello",
            "speakerId":%d,"speakerName":"伪造姓名","voiceMode":"EXPLICIT",
            "voice":{"sourceProjectId":2,"resourceType":"PROJECT_AUDIO_ASSET","resourceId":50}}]}
            """.formatted(type, id));
        if ("voice".equals(type)) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) document.path("nodes").get(0))
                .remove(java.util.List.of("shotId", "kind", "text"));
            ((com.fasterxml.jackson.databind.node.ArrayNode) document.path("nodes")).addObject()
                .put("type", "dialogue").put("shotId", "a").put("kind", "DIALOGUE").put("text", "Hello")
                .put("speakerId", id).put("speakerName", "真实姓名");
        }
        var choices = service.choicesForVideo(1L, 2L, 20L, document);
        assertThat(choices).hasSize(1);
        assertThat(choices.get(0).characterName()).isEqualTo("真实姓名");
        assertThat(choices.get(0).resourceId()).isEqualTo(50);
        assertThat(choices.get(0).overridden()).isTrue();
        assertThatThrownBy(() -> service.choicesForVideo(1L, 3L, 20L, document))
            .isInstanceOf(BusinessException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "2,PROJECT_AUDIO_ASSET,50,true",
        "2,PROJECT_AUDIO_ASSET,51,false",
        "3,PROJECT_AUDIO_ASSET,50,false",
        "2,SYSTEM_AUDIO_ASSET,50,false"
    })
    void comparesStandaloneAndDialogueVoicesByResourceIdentityNotDisplayName(
        long sourceProject, String resourceType, long resourceId, boolean sameResource) throws Exception {
        long id = Math.abs(java.util.UUID.randomUUID().getMostSignificantBits() % 100000000) + 400000000;
        jdbc.update("insert into character_asset (id,tenant_id,project_id,name,role_type,status,created_by,created_at,updated_at) values (?,1,2,'Actor','LEAD','CONFIRMED',1,now(),now())", id);
        var document = json.readTree("""
            {"version":3,"nodes":[
              {"type":"voice","speakerId":%d,"speakerName":"Actor","voiceMode":"EXPLICIT",
               "voice":{"sourceProjectId":2,"resourceType":"PROJECT_AUDIO_ASSET","resourceId":50,"name":"Original"}},
              {"type":"dialogue","shotId":"a","kind":"DIALOGUE","text":"Hello",
               "speakerId":%d,"speakerName":"Actor","voiceMode":"EXPLICIT",
               "voice":{"sourceProjectId":%d,"resourceType":"%s","resourceId":%d,"name":"Renamed"}}
            ]}
            """.formatted(id, id, sourceProject, resourceType, resourceId));
        if (sameResource) {
            assertThat(service.choicesForVideo(1L, 2L, 20L, document)).singleElement().satisfies(choice -> {
                assertThat(choice.sourceProjectId()).isEqualTo(2L);
                assertThat(choice.resourceType()).isEqualTo("PROJECT_AUDIO_ASSET");
                assertThat(choice.resourceId()).isEqualTo(50L);
            });
        } else {
            assertThatThrownBy(() -> service.choicesForVideo(1L, 2L, 20L, document))
                .isInstanceOf(BusinessException.class).hasMessageContaining("冲突");
        }
    }

    @Test
    void dialogueOnlySpeakerInheritsDefaultButExplicitCancellationWinsInEitherOrder() throws Exception {
        long id = Math.abs(java.util.UUID.randomUUID().getMostSignificantBits() % 100000000) + 300000000;
        jdbc.update("insert into character_asset (id,tenant_id,project_id,name,role_type,status,created_by,created_at,updated_at) values (?,1,2,'画外角色','LEAD','CONFIRMED',1,now(),now())", id);
        jdbc.update("insert into character_voice_reference (tenant_id,project_id,character_id,source_project_id,resource_type,resource_id,updated_by,created_at,updated_at) values (1,2,?,2,'PROJECT_AUDIO_ASSET',51,1,now(),now())", id);
        var document = json.createObjectNode().put("version", 3);
        var nodes = document.putArray("nodes");
        var inherited = nodes.addObject().put("type", "dialogue").put("speakerId", id).put("text", "Hello");
        assertThat(service.choicesForVideo(1L, 2L, 20L, document)).singleElement().satisfies(choice -> {
            assertThat(choice.resourceId()).isEqualTo(51);
            assertThat(choice.overridden()).isFalse();
        });
        var cancelled = nodes.addObject().put("type", "dialogue").put("speakerId", id).put("text", "Bye").put("voiceMode", "NONE");
        assertThat(service.choicesForVideo(1L, 2L, 20L, document)).isEmpty();
        nodes.removeAll().add(cancelled).add(inherited);
        assertThat(service.choicesForVideo(1L, 2L, 20L, document)).isEmpty();
    }

    @Test
    void rejectsConflictingVoiceSelectionsForSameCharacter() throws Exception {
        long id = Math.abs(java.util.UUID.randomUUID().getMostSignificantBits() % 100000000) + 200000000;
        jdbc.update("insert into character_asset (id,tenant_id,project_id,name,role_type,status,created_by,created_at,updated_at) values (?,1,2,'角色','LEAD','CONFIRMED',1,now(),now())", id);
        var document = json.readTree("""
            {"version":3,"nodes":[
              {"type":"dialogue","speakerId":%d,"text":"Hello","voiceMode":"NONE"},
              {"type":"dialogue","speakerId":%d,"text":"Bye","voiceMode":"EXPLICIT",
               "voice":{"sourceProjectId":2,"resourceType":"PROJECT_AUDIO_ASSET","resourceId":50}}
            ]}
            """.formatted(id, id));
        assertThatThrownBy(() -> service.choicesForVideo(1L, 2L, 20L, document))
            .isInstanceOf(BusinessException.class).hasMessageContaining("冲突");
    }
}

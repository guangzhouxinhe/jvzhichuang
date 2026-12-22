package com.antshorttv.script;

import static org.assertj.core.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class PromptRevisionTest {
    final ObjectMapper json = new ObjectMapper();
    final PromptRevision.Asset rider = PromptRevision.Asset.from(new StoryboardAssetReferenceResponse(
        1L,"CHARACTER",20L,"外卖员乙",42L,"默认形态",null,"VISIBLE",0,"RESOLVED","AI",null,false));

    JsonNode doc(String text) {
        var doc = json.createObjectNode().put("version",3);
        doc.putArray("nodes").addObject().put("type","text").put("text",text);
        return doc;
    }

    PromptRevision edit(JsonNode current, JsonNode initial, String instruction, PromptRevision.Range range) {
        return new PromptRevision(new PromptRevision.Context(current, initial, null, range,
            List.of(rider), json.createObjectNode(), List.of()),instruction);
    }

    @Test void queuedTaskRoundTripsWithBoundAssetsAndTheDedicatedSkill() throws Exception {
        var text=doc("外卖员乙停下");
        var context=new PromptRevision.Context(text,text,null,null,List.of(rider),json.createObjectNode(),List.of());
        var code=StoryboardPromptOptimizeService.SKILL;
        var raw=java.nio.file.Files.readString(java.nio.file.Path.of("skills",code,"SKILL.md"));
        var skill=new com.antshorttv.workflowagent.skill.SkillDocumentParser().parse(code,raw);
        assertThat(skill.markdown()).contains("[[ASSET:n]]","[[REF:n]]");
        var input=new StoryboardPromptOptimizeInput(1L,2L,null,"动作连贯","原文",true,
            code,skill.name(),skill.revision(),raw,context);
        var snapshot=json.writeValueAsString(input);
        var restored=json.readValue(snapshot,StoryboardPromptOptimizeInput.class);
        assertThat(snapshot).doesNotContain("imageThumbnailUrl","imageUrl");
        assertThat(new PromptRevision(restored.revision(),restored.instruction()).prompt()).contains("外卖员乙","CHARACTER");
    }

    @Test void limitsChineseOrdinalToRequestedShotAndPreviewsOnlyChangedLine() throws Exception {
        var d=doc("镜头1\n[运镜] 远景\n镜头2\n[运镜] 中景\n[情绪] 克制");
        var change=edit(d,d,"只改第二个镜头的运镜，情绪不变",null);
        var result=change.apply(json.readTree("{\"edits\":[{\"index\":0,\"text\":\"推近\"}]}"));
        String updated="镜头1\n[运镜] 远景\n镜头2\n[运镜] 推近\n[情绪] 克制";
        assertThat(result.document().at("/nodes/0/text").asText()).isEqualTo(updated);
        var full=edit(d,d,"缓慢推近",null).apply(json.readTree("{\"edits\":[{\"index\":0,\"text\":"
            +json.writeValueAsString(updated)+"}]}"));
        assertThat(full.ranges()).containsExactly(new PromptRevision.Range(updated.lastIndexOf("[运镜]"),updated.lastIndexOf('\n')));
    }

    @Test void protectsBindingsEvenWithExplicitSelection() {
        var d=doc("素材绑定\n甲 乙\n镜头1\n甲转头");
        assertThatThrownBy(()->edit(d,d,"优化",new PromptRevision.Range(1,12))).hasMessageContaining("选中");
    }

    @Test void scopesCompactCameraAndRejectsNewPlainTextMentions() throws Exception {
        var d=doc("镜头1\n[动作] 中景｜固定机位。外卖员乙抬手。");
        var editor=edit(d,d,"只改镜头1的运镜",null);
        assertThat(editor.apply(json.readTree("{\"edits\":[{\"index\":0,\"text\":\"缓慢前推\"}]}"))
            .document().at("/nodes/0/text").asText()).isEqualTo("镜头1\n[动作] 中景｜缓慢前推。外卖员乙抬手。");
        assertThatThrownBy(()->edit(d,d,"优化",null).apply(json.readTree("""
            {"edits":[{"index":0,"text":"镜头1\\n[动作] 中景｜固定机位。@外卖员乙抬手。"}]}
            """))).hasMessageContaining("ASSET");
    }

    @Test void protectsOverallBudgetEvenWhenSwitchingScope() throws Exception {
        var initial=doc("镜头1\n"+"甲".repeat(36)+"\n镜头2\n"+"乙".repeat(35));
        var current=doc("镜头1\n"+"甲".repeat(76)+"\n镜头2\n"+"乙".repeat(35));
        assertThatThrownBy(()->edit(current,initial,"优化镜头2",null).apply(json.readTree("""
            {"edits":[{"index":0,"text":"镜头2\\n乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙乙"}]}
            """))).hasMessageContaining("150%");
    }

    @Test void reusesOnlyBoundAssetsAndMergesDuplicatedSpeechWithoutChangingVoice() throws Exception {
        var d=doc("镜头1（");
        var nodes=(com.fasterxml.jackson.databind.node.ArrayNode)d.get("nodes");
        nodes.addObject().put("type","duration").put("shotId","a").put("seconds",5);
        nodes.addObject().put("type","text").put("text","）\n乙转头，乙轻轻抬手。\n[声音] ");
        nodes.addObject().put("type","dialogue").put("kind","DIALOGUE").put("speakerId",20)
            .put("speakerName","外卖员乙").put("shotId","a").put("voiceMode","INHERIT").put("text","外卖员乙（震惊）：两千万？！");
        var revision=edit(d,d,"动作更自然",null);
        assertThat(revision.prompt()).contains("外卖员乙","两千万","[[ASSET:0]]");
        var answer=json.readTree("""
            {"edits":[{"index":0,"text":"镜头1（[[REF:0]]）\\n[[ASSET:0]]转头，[[ASSET:0]]抬手。\\n[声音] [[REF:1]]\\n外卖员乙（震惊转兴奋）：两千万？！"}]}
            """);
        var result=revision.apply(answer);
        assertThat(result.document().findValuesAsText("displayName")).containsExactly("外卖员乙 / 默认形态","外卖员乙 / 默认形态");
        assertThat(result.document().findValuesAsText("text")).contains("外卖员乙（震惊转兴奋）：两千万？！").doesNotContain("\n外卖员乙（震惊转兴奋）：两千万？！");
        assertThat(result.document().findValuesAsText("voiceMode")).containsExactly("INHERIT");
        var compiled=new StoryboardPromptCompiler().compile(result.document(),List.of(
            new StoryboardPromptCompiler.BindingReference("CHARACTER",20L,42L,"外卖员乙 / 默认形态","VISIBLE",0)));
        assertThat(compiled.references()).hasSize(1);
        assertThat(compiled.text()).containsOnlyOnce("两千万？！").contains("图片1转头，图片1抬手");
        var text=answer.at("/edits/0/text").asText();
        for(String bad:List.of(text.replace("ASSET:0","ASSET:4"),text.replace("[[REF:1]]",""),text+"[[REF:1]]")) {
            ((com.fasterxml.jackson.databind.node.ObjectNode)answer.at("/edits/0")).put("text",bad);
            assertThatThrownBy(()->revision.apply(answer)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void cannotMoveDialogueAcrossShotsOrAdjustDurationWithoutPermission() throws Exception {
        var doc=json.readTree("""
            {"version":3,"nodes":[{"type":"text","text":"镜头1 "},
              {"type":"duration","shotId":"a","seconds":5},{"type":"dialogue","kind":"DIALOGUE","shotId":"a","text":"你好"},
              {"type":"text","text":"\\n镜头2 "},{"type":"duration","shotId":"b","seconds":6}]}
            """);
        var editor=edit(doc,doc,"改表演",null);
        assertThatThrownBy(()->editor.apply(json.readTree("""
            {"edits":[{"index":0,"text":"镜头1 [[REF:0]]\\n镜头2 [[REF:1]][[REF:2]]"}]}
            """))).hasMessageContaining("镜头");
        var request=json.readTree("{\"edits\":[],\"tags\":[{\"ref\":0,\"seconds\":8}]}");
        assertThatThrownBy(()->editor.apply(request)).hasMessageContaining("时长");
        assertThat(edit(doc,doc,"把镜头1延长到8秒",null).apply(request).document().at("/nodes/1/seconds").asInt()).isEqualTo(8);
        ((com.fasterxml.jackson.databind.node.ObjectNode)request.at("/tags/0")).put("seconds",11);
        var over=edit(doc,doc,"把镜头1延长到11秒",null).apply(request);
        assertThat(over.questions()).hasSize(1);
        assertThat(over.document()).isEqualTo(doc);
    }

    @Test void shortConfirmationTargetsOnlySelectedOccurrenceAndKeepsOutsideDialogue() throws Exception {
        var doc=doc("他站着。他抬手。");
        var result=edit(doc,doc,"明确人物",new PromptRevision.Range(4,8)).apply(json.readTree("""
            {"edits":[],"questions":[{"index":0,"question":"谁抬手？","target":"他","assets":[0,999]}]}
            """));
        assertThat(result.questions().get(0).start()).isEqualTo(4);
        assertThat(result.questions().get(0).options()).hasSize(1);
        assertThat(result.questions().get(0).options().get(0).node().path("sourceId").asInt()).isEqualTo(42);
    }

    @Test void protectsHeaderWhileEditingFreeformBody() throws Exception {
        var doc=(com.fasterxml.jackson.databind.node.ObjectNode)doc("绑定区\n\n镜头 1（5s）\n缓慢推近。");
        doc.put("freeform",true);
        var result=edit(doc,doc,"稍微放慢",null).apply(json.readTree("""
            {"edits":[{"index":0,"text":"镜头 1（5s）\\n再慢一点推近。"}]}
            """));
        assertThat(result.document().at("/nodes/0/text").asText()).startsWith("绑定区\n\n");
    }

    @Test void restrictsShotColumnAndProtectsUnselectedText() throws Exception {
        var d=doc("镜头1\n[运镜] 固定机位不动\n镜头2\n[运镜] 固定机位不动\n[表演] 不改");
        var r=edit(d,d,"只改镜头 2 的运镜，缓慢推近",null);
        var result=r.apply(json.readTree("{\"edits\":[{\"index\":0,\"text\":\"缓慢推近\"}]}"));
        assertThat(result.document().path("nodes").get(0).path("text").asText())
            .isEqualTo("镜头1\n[运镜] 固定机位不动\n镜头2\n[运镜] 缓慢推近\n[表演] 不改");
        assertThatThrownBy(()->edit(d,d,"只改镜头 3 的动作",null)).hasMessageContaining("选中");
    }

    @Test void lengthIsMeasuredAgainstOriginalSelectionNotLastAnswer() {
        var r=edit(doc("前"+"乙".repeat(115)+"后"),doc("前"+"甲".repeat(80)+"后"),"精简",new PromptRevision.Range(1,116));
        var response=json.createObjectNode();
        var replacement=response.putArray("edits").addObject().put("index",0);
        replacement.put("text","丙".repeat(120));
        assertThat(r.apply(response).document().at("/nodes/0/text").asText()).isEqualTo("前"+"丙".repeat(120)+"后");
        replacement.put("text","丙".repeat(121));
        assertThatThrownBy(()->r.apply(response)).hasMessageContaining("150%");
    }
}

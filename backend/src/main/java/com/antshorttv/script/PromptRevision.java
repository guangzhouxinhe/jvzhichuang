package com.antshorttv.script;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import java.util.regex.Pattern;

/** Rebuild the editor document from edits, never accept model-authored resource IDs. */
final class PromptRevision {
    record Range(int start, int end) {}
    record Asset(String assetType, Long assetId, String assetName, Long variantId, String variantName) {
        static Asset from(StoryboardAssetReferenceResponse a) {
            return new Asset(a.assetType(),a.assetId(),a.assetName(),a.variantId(),a.variantName());
        }
    }
    record Context(JsonNode document, JsonNode initial, Long parentId, Range selection,
                   List<Asset> assets, JsonNode constraints, List<String> requirements) {}
    record Option(String label, JsonNode node) {}
    record Question(String question, Integer start, Integer end, List<Option> options) {}
    record Result(JsonNode document, List<Range> ranges, List<String> notes,
                  List<String> requirements, List<Question> questions) {}
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private static final Pattern MARKER = Pattern.compile("\\[\\[\\s*(REF|ASSET)\\s*:\\s*(\\d+)\\s*]]");
    private static final Pattern SPEECH = Pattern.compile("^([^:：\\n]{1,60}?)(?:（([^（）\\n]*)）|\\(([^()\\n]*)\\))?[:：]\\s*(.+)$",Pattern.DOTALL);
    private static final char CHIP = '\ufffc';
    private final Context context;
    private final String instruction;
    private final String flat;
    private final int overallBudget;
    private final List<Range> ranges;
    private final List<Integer> budgets = new ArrayList<>();
    private final List<JsonNode> refs = new ArrayList<>();
    private final List<JsonNode> assets = new ArrayList<>();
    private final Map<Integer,Integer> positions = new HashMap<>();

    PromptRevision(Context context, String instruction) {
        this.context=context;
        this.instruction=instruction;
        flat=flatten(context.document(),true);
        String initial=flatten(context.initial(),false);
        boolean free=context.document().path("freeform").asBoolean();
        overallBudget=bodyLength(initial,free)*3/2;
        ranges=PromptScope.locate(flat,context.selection(),instruction,free);
        Range selected=context.selection();
        if (selected!=null) {
            // The unselected suffix remains unchanged across successive edits of the same selection.
            int end=initial.length()-(flat.length()-selected.end());
            if (flat.equals(initial) || (end>=selected.start() && initial.startsWith(flat.substring(0,selected.start()))
                && initial.endsWith(flat.substring(selected.end())))) selected=new Range(selected.start(),end);
            else throw PromptScope.unclear();
        }
        var originals=PromptScope.locate(initial,selected,instruction,free);
        if (originals.size()!=ranges.size()) throw PromptScope.unclear();
        for (Range r:originals) budgets.add(length(initial.substring(r.start(),r.end()))*3/2);
        for (var a:context.assets()) {
            assets.add(JSON.objectNode().put("type","mention").put("mediaType","IMAGE")
                .put("sourceType","ASSET_VISUAL_VARIANT").put("sourceId",a.variantId())
                .put("assetType",a.assetType()).put("assetId",a.assetId()).put("variantId",a.variantId())
                .put("bindingSource","FORMAL").put("displayName",a.assetName()+" / "+Objects.toString(a.variantName(),"默认形态")));
        }
    }

    private String flatten(JsonNode doc, boolean remember) {
        StringBuilder text=new StringBuilder();
        for (var n:doc.path("nodes")) {
            if ("text".equals(n.path("type").asText())) {
                String value=n.path("text").asText();
                if (value.indexOf(CHIP)>=0 || MARKER.matcher(value).find()) throw invalid("请移除正文中的内部引用编号。");
                text.append(value);
            } else {
                if (remember) { positions.put(text.length(),refs.size()); refs.add(n); }
                text.append(CHIP);
            }
        }
        if (text.isEmpty() || text.length()>20000) throw invalid("提示词为空或超过 20000 字。");
        return text.toString();
    }

    private String encode(int start,int end) {
        var b=new StringBuilder();
        for(int i=start;i<end;i++) {
            if(flat.charAt(i)==CHIP) b.append("[[REF:").append(positions.get(i)).append("]]");
            else b.append(flat.charAt(i));
        }
        return b.toString();
    }

    String prompt() {
        var data=JSON.objectNode().put("当前稿",encode(0,flat.length())).put("用户要求",instruction)
            .put("全文正文最多字数",overallBudget);
        data.set("视频限制",context.constraints());
        var active=data.putArray("有效要求");
        context.requirements().forEach(active::add);
        var catalog=data.putObject("原标签");
        for (int i=0;i<refs.size();i++) {
            var item=catalog.putObject("[[REF:"+i+"]]");
            for(String key:List.of("type","kind","speakerName","shotId","text","displayName","seconds","voiceMode"))
                if (refs.get(i).hasNonNull(key)) item.set(key,refs.get(i).get(key));
        }
        var reusable=data.putObject("可重复素材");
        for(int i=0;i<assets.size();i++) reusable.put("[[ASSET:"+i+"]]",
            assets.get(i).path("assetType").asText()+"："+assets.get(i).path("displayName").asText());
        var fragments=data.putArray("可编辑片段");
        for(int i=0;i<ranges.size();i++) {
            Range r=ranges.get(i);
            fragments.addObject().put("index",i).put("text",encode(r.start(),r.end())).put("正文最多字数",budgets.get(i));
        }
        return data.toString();
    }

    Result apply(JsonNode answer) {
        if (answer==null || !answer.path("edits").isArray()) throw invalid("请按约定返回 edits 数组。");
        var revised=new HashMap<Integer,String>();
        for(var e:answer.path("edits")) {
            int i=e.path("index").asInt(-1);
            if(i<0 || i>=ranges.size() || !e.path("text").isTextual() || revised.put(i,e.path("text").asText())!=null)
                throw invalid("片段编号或文本错误。");
        }
        var labels=new ArrayList<>(refs);
        var notes=new ArrayList<>(strings(answer.path("notes")));
        for (var update:answer.path("tags")) {
            int id=update.path("ref").asInt(-1);
            if (id<0 || id>=refs.size() || !editable(id)) throw invalid("不能修改范围外的标签。");
            var original=refs.get(id);
            ObjectNode node=original.deepCopy();
            if ("dialogue".equals(node.path("type").asText())) {
                setDirection(node,update.path("direction").asText(""));
            } else if ("duration".equals(node.path("type").asText()) && PromptScope.durationRequest(instruction)
                && update.path("seconds").isNumber() && update.path("seconds").asDouble()>0) {
                node.set("seconds",update.get("seconds"));
            } else throw invalid("未获授权，不能修改此标签或时长。");
            labels.set(id,node);
        }
        var output=(ObjectNode)context.document().deepCopy();
        var nodes=output.putArray("nodes");
        var changed=new ArrayList<Range>();
        var resultRanges=new ArrayList<Range>();
        var encodedResult=new StringBuilder();
        int cursor=0,offset=0;
        for(int i=0;i<ranges.size();i++) {
            Range r=ranges.get(i);
            String untouched=encode(cursor,r.start());
            append(nodes,untouched,refs);
            encodedResult.append(untouched);
            offset+=r.start()-cursor;
            String old=encode(r.start(),r.end());
            String value=MARKER.matcher(revised.getOrDefault(i,old)).replaceAll("[[$1:$2]]");
            if(!ids(old).equals(ids(value))) throw invalid("片段 "+i+" 必须原序保留每个 REF 标签一次。");
            if(revised.containsKey(i) && !instruction.contains("复述") && !instruction.contains("重复说"))
                value=deduplicate(value,labels,notes);
            String body=MARKER.matcher(value).replaceAll("");
            if(body.chars().filter(c->c=='@'||c=='＠').count()>old.chars().filter(c->c=='@'||c=='＠').count())
                throw invalid("新增素材请使用 [[ASSET:n]]，不要写普通 @名称。");
            if(body.contains("[[") || body.indexOf(CHIP)>=0 || value.isBlank() && !old.isBlank())
                throw invalid("片段为空或出现非法标签。");
            if (length(body)>budgets.get(i)) throw invalid("片段 "+i+" 超过初始正文的 150%，最多 "+budgets.get(i)+" 字。");
            int size=append(nodes,value,labels);
            encodedResult.append(value);
            resultRanges.add(new Range(offset,offset+size));
            if(ids(value).stream().anyMatch(id->!refs.get(id).equals(labels.get(id))) || context.selection()!=null && !value.equals(old))
                changed.add(resultRanges.get(i));
            else if(!value.equals(old)) changed.add(preview(old,value,offset));
            offset+=size;
            cursor=r.end();
        }
        String tail=encode(cursor,flat.length());
        append(nodes,tail,refs);
        encodedResult.append(tail);
        String after=flatten(output,false);
        boolean free=output.path("freeform").asBoolean();
        if(bodyLength(after,free)>overallBudget && bodyLength(after,free)>bodyLength(flat,free))
            throw invalid("全文超过初始正文的 150%，最多 "+overallBudget+" 字。");
        if(!structure(encode(0,flat.length())).equals(structure(encodedResult)))
            throw invalid("不得增删、重排镜头或更改原标签的镜头归属。");
        var questions=new ArrayList<Question>();
        checkDuration(labels,questions);
        for (var q:answer.path("questions")) {
            String question=q.path("question").asText("").strip();
            if(question.isEmpty()) continue;
            int i=q.path("index").asInt(-1);
            String target=q.path("target").asText("");
            var options=new ArrayList<Option>();
            Integer start=null,end=null;
            if(i>=0 && i<ranges.size() && !target.isBlank() && target.indexOf(CHIP)<0) {
                int begin=resultRanges.get(i).start();
                int size=resultRanges.get(i).end()-begin;
                int pos=after.indexOf(target,begin);
                if(pos>=begin && pos+target.length()<=begin+size && after.lastIndexOf(target,begin+size-target.length())==pos) {
                    start=pos; end=pos+target.length();
                    for(var a:q.path("assets")) {
                        int key=a.asInt(-1);
                        if(key>=0 && key<assets.size()) options.add(new Option(assets.get(key).path("displayName").asText(),assets.get(key)));
                    }
                }
            }
            questions.add(new Question(question,start,end,options));
        }
        var requirements=new ArrayList<>(strings(answer.path("requirements")));
        if(requirements.isEmpty() && !answer.has("requirements")) requirements.addAll(context.requirements());
        for(var old:context.requirements()) if(old.startsWith("锁定：") && !instruction.contains("解锁") && !requirements.contains(old))
            requirements.add(old);
        StoryboardPromptDocuments.validate(output);
        return new Result(output,changed,notes,requirements,questions);
    }

    private static Range preview(String old,String value,int offset) {
        String[] before=old.split("\n",-1), after=value.split("\n",-1);
        int first=0, last=after.length-1, previous=before.length-1;
        while(first<=last && first<=previous && before[first].equals(after[first])) first++;
        while(last>=first && previous>=first && before[previous].equals(after[last])) { last--; previous--; }
        if(last<first) return new Range(offset,offset+displayLength(value));
        for(int i=0;i<first;i++) offset+=displayLength(after[i])+1;
        int end=offset;
        for(int i=first;i<=last;i++) end+=displayLength(after[i])+1;
        return new Range(offset,end-1);
    }

    private static int displayLength(String value) {
        return MARKER.matcher(value).replaceAll(String.valueOf(CHIP)).length();
    }

    private void checkDuration(List<JsonNode> labels,List<Question> questions) {
        double total=0;
        boolean changed=false;
        for(int i=0;i<labels.size();i++) if(labels.get(i).has("seconds")) {
            total+=labels.get(i).path("seconds").asDouble();
            changed|=!labels.get(i).equals(refs.get(i));
        }
        JsonNode duration=context.constraints().path("duration");
        double max=duration.path("max").asDouble(15);
        if (!changed || (total<=max && total>=duration.path("min").asDouble(0))) return;
        for (int i=0;i<labels.size();i++) if(labels.get(i).has("seconds") && labels.get(i)!=refs.get(i))
            ((ObjectNode)labels.get(i)).set("seconds",refs.get(i).get("seconds"));
        questions.add(new Question("调整后总时长为 "+total+" 秒，超出限制，已保留原时长。请确认如何重新分配其他镜头的时长。",null,null,List.of()));
    }

    private boolean editable(int id) {
        return positions.entrySet().stream().anyMatch(e->e.getValue()==id &&
            ranges.stream().anyMatch(r->r.start()<=e.getKey() && e.getKey()<r.end()));
    }

    private static List<String> strings(JsonNode list) {
        var values=new ArrayList<String>();
        for(var n:list) if(n.isTextual() && !n.asText().isBlank()) values.add(n.asText());
        return values;
    }

    private static final Pattern STRUCTURE=Pattern.compile(PromptScope.SHOT.pattern()+"|\\[\\[REF:(\\d+)]]");

    private static List<String> structure(CharSequence text) {
        return STRUCTURE.matcher(text).results().map(m->m.group(1)==null?"ref:"+m.group(2):"shot:"+m.group(1)).toList();
    }

    private static List<Integer> ids(String text) {
        return MARKER.matcher(text).results().filter(m->"REF".equals(m.group(1))).map(m->Integer.parseInt(m.group(2))).toList();
    }

    private static int length(String text) {
        String plain=text.replace(String.valueOf(CHIP),"");
        return plain.codePointCount(0,plain.length());
    }

    private static int bodyLength(String text,boolean free) {
        var header=PromptScope.bindings(text,free);
        return length(text.substring(0,header.start()))+length(text.substring(header.end()));
    }

    private static void setDirection(ObjectNode node,String direction) {
        if(direction.isBlank() || direction.length()>60 || direction.matches("(?s).*[\\n\\r:：()（）\\[\\]].*"))
            throw invalid("请只提供简短的表演提示。");
        var m=SPEECH.matcher(node.path("text").asText());
        String name=node.path("speakerName").asText("");
        String text=node.path("text").asText();
        if(m.matches() && (name.isBlank() || name.equals(StoryboardSpeakerPrefix.speakerName(m.group(1),node.path("kind").asText())))) {
            name=m.group(1); text=m.group(4);
        }
        node.put("text",name+"（"+direction+"）："+text);
    }

    private static String deduplicate(String value,List<JsonNode> labels,List<String> notes) {
        var m=Pattern.compile("(\\[\\[REF:(\\d+)]]\\s*\\n)([^\\n]+)").matcher(value);
        return m.replaceAll(match->{
            int id=Integer.parseInt(match.group(2));
            if(id>=labels.size() || !"dialogue".equals(labels.get(id).path("type").asText()))
                return java.util.regex.Matcher.quoteReplacement(match.group());
            var old=SPEECH.matcher(labels.get(id).path("text").asText());
            var echo=SPEECH.matcher(match.group(3).strip());
            if(!old.matches() || !echo.matches() || !old.group(1).equals(echo.group(1)) || !old.group(4).equals(echo.group(4)))
                return java.util.regex.Matcher.quoteReplacement(match.group());
            String direction=echo.group(2)!=null?echo.group(2):echo.group(3);
            if(direction!=null) {
                ObjectNode node=labels.get(id).deepCopy();
                setDirection(node,direction);
                labels.set(id,node);
            }
            notes.add("已合并重复对白："+old.group(1));
            return "[[REF:"+id+"]]";
        });
    }

    private int append(ArrayNode nodes,String value,List<JsonNode> labels) {
        var matcher=MARKER.matcher(value);
        int cursor=0,size=0;
        while(matcher.find()) {
            addText(nodes,value.substring(cursor,matcher.start()));
            int id=Integer.parseInt(matcher.group(2));
            List<JsonNode> allowed="ASSET".equals(matcher.group(1))?assets:labels;
            if(id>=allowed.size()) throw invalid("引用编号不在当前分镜中。");
            nodes.add(allowed.get(id));
            size+=matcher.start()-cursor+1;
            cursor=matcher.end();
        }
        addText(nodes,value.substring(cursor));
        return size+value.length()-cursor;
    }

    private static void addText(ArrayNode nodes,String text) {
        if(text.isEmpty()) return;
        if(!nodes.isEmpty() && "text".equals(nodes.get(nodes.size()-1).path("type").asText())) {
            ObjectNode last=(ObjectNode)nodes.get(nodes.size()-1);
            last.put("text",last.path("text").asText()+text);
        } else nodes.addObject().put("type","text").put("text",text);
    }

    private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException(message); }
}

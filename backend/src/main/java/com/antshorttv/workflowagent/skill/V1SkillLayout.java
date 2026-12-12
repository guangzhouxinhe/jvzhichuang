package com.antshorttv.workflowagent.skill;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import java.util.*;
import java.util.regex.Pattern;

/** Only the server supplies baseline text. The model assigns paragraph numbers, never writes Markdown. */
final class V1SkillLayout {
    static final String CODE = "short-drama-storyboard-production";
    static final List<String> TITLES = List.of("可信上下文与执行边界", "分镜与内部镜头", "按事件选择拆镜方法", "景别、运镜与空间连续性", "平台时长与声画关系", "正式素材与富文本引用", "保存前核对");
    private static final Pattern H2 = Pattern.compile("(?m)^##[ \\t]+(?:\\d+[.、．]\\s*)?([^\\n]+)$");
    private final String template, draft, header;
    private final List<String> blocks = new ArrayList<>(), missing = new ArrayList<>(), paragraphs = new ArrayList<>();
    private final List<Integer> starts = new ArrayList<>();
    private final List<SkillFormatIssue> issues = new ArrayList<>();
    private final boolean aligned;

    V1SkillLayout(SkillDocument system, SkillDocument team) {
        template = withoutMapping(system.markdown()).strip(); draft = withoutMapping(team.markdown()).strip();
        header = team.content().substring(0, team.content().indexOf("\n---\n", 4) + 5);
        if (!Objects.equals(system.purpose(), team.purpose()) || !Objects.equals(system.promptContract(), team.promptContract())) throw invalid("文档头中的模板用途或协议与系统模板不符");
        var headings = H2.matcher(template);
        while (headings.find()) {
            int i = starts.size();
            if (i >= TITLES.size() || !TITLES.get(i).equals(headings.group(1).strip())) throw invalid("系统模板结构已变化，请重新核对分镜模板");
            starts.add(headings.start());
        }
        if (starts.size() != TITLES.size()) throw invalid("系统模板缺少必需章节");
        var draftHeadings = H2.matcher(draft); var locations = new HashMap<String,List<Integer>>();
        var fences = Pattern.compile("(?ms)^ {0,3}(`{3,}|~{3,})[^\\n]*\\n.*?(?:^ {0,3}\\1[ \\t]*$|\\z)").matcher(draft);
        boolean fenced = fences.find();
        while (draftHeadings.find()) {
            while (fenced && fences.end() <= draftHeadings.start()) fenced = fences.find();
            if (!fenced || draftHeadings.start() < fences.start()) locations.computeIfAbsent(draftHeadings.group(1).strip(), k -> new ArrayList<>()).add(draftHeadings.start());
        }
        String checkedContent = withoutMapping(team.content());
        int offset = checkedContent.indexOf(draft, header.length());
        String remaining = draft; int last = -1;
        for (int i=0; i<TITLES.size(); i++) {
            String block = template.substring(starts.get(i), i==TITLES.size()-1 ? template.length() : starts.get(i+1)).strip(); blocks.add(block);
            var loc = locations.getOrDefault(TITLES.get(i), List.of());
            String title = TITLES.get(i);
            String kind = loc.isEmpty() ? "MISSING" : loc.size()>1 ? "DUPLICATE" : loc.get(0)<=last ? "ORDER" : !draft.startsWith(block,loc.get(0)) ? "CHANGED" : null;
            if (kind != null) {
                missing.add(title);
                int next = draft.length();
                for (String later : TITLES.subList(i+1,TITLES.size())) for(int pos:locations.getOrDefault(later,List.of())) if(loc.isEmpty() || pos>loc.get(0)) next=Math.min(next,pos);
                String message = switch(kind) { case "MISSING" -> "缺少章节"; case "DUPLICATE" -> "标题重复"; case "ORDER" -> "章节顺序不对"; default -> "系统原文不完整或已改动"; };
                Integer line = loc.isEmpty()?null:lineAt(checkedContent,offset+loc.get(loc.size()>1?1:0));
                issues.add(new SkillFormatIssue(kind,message+"："+title,line,line==null?null:1,title,
                    kind.equals("CHANGED")?block:null,kind.equals("CHANGED")?draft.substring(loc.get(0),next).strip():null,
                    loc.isEmpty()?block:null,loc.isEmpty() && next<draft.length()?lineAt(checkedContent,offset+next):null));
            }
            if (!loc.isEmpty()) last=Math.max(last,loc.get(0));
            remaining = remaining.replace(block, "");
        }
        aligned = missing.isEmpty();
        if (!aligned) {
            // Keep every non-baseline paragraph, including repeated team instructions and modified rules.
            var known = new HashSet<>(Arrays.asList(template.split("\\n\\s*\\n")));
            for (String part : remaining.split("\\n\\s*\\n")) if (!part.isBlank() && !known.contains(part.strip())) paragraphs.add(part.strip());
        }
    }
    boolean unchanged() { return aligned; }
    List<SkillFormatIssue> issues() { return List.copyOf(issues); }
    private static int lineAt(String text,int offset) { return 1+(int)text.substring(0,offset).chars().filter(c->c=='\n').count(); }
    List<String> paragraphs() { return List.copyOf(paragraphs); }
    List<String> addedSections() { return List.copyOf(missing); }
    void requireAligned() { if (!aligned) throw invalid("请按系统模板补齐或恢复：" + String.join("、", missing)); }
    String render(List<Integer> destinations) {
        if (aligned) return header + "\n" + draft + "\n";
        if (destinations.size()!=paragraphs.size()) throw invalid("整理结果未覆盖全部原文");
        var out = new StringBuilder(header).append('\n').append(template,0,starts.get(0));
        for (int i=0;i<TITLES.size();i++) {
            out.append(blocks.get(i)).append("\n\n");
            for(int j=0;j<paragraphs.size();j++) if(destinations.get(j)==i+1) {
                if(i<1 || i>4) throw invalid("团队规则只能补充到创作章节");
                // Quote imported headings so they cannot masquerade as a second system section.
                out.append("> ").append(paragraphs.get(j).replace("\n","\n> ")).append("\n\n");
            }
        }
        return out.toString().stripTrailing()+"\n";
    }
    private static String withoutMapping(String text) {
        return text.replaceFirst("(?ms)^## 7\\. 字段映射与正式保存\\s*\\n.*?(?=^## 8\\. 保存前核对|\\z)", "");
    }
    static BusinessException invalid(String message) { return new BusinessException(ErrorCode.VALIDATION_ERROR,message); }
}

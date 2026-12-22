package com.antshorttv.script;

import com.antshorttv.script.PromptRevision.Range;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Offsets use the editor's UTF-16 text plus a single character per chip. */
final class PromptScope {
    static final Pattern SHOT = Pattern.compile("(?m)^[\\t #【]*镜头\\h*([0-9]+)(?![0-9至到])");
    private static final String NUMBER = "(\\d+|[一二三四五六七八九]?十[一二三四五六七八九]?|[一二三四五六七八九])";
    private static final Pattern TARGET = Pattern.compile("第\\s*"+NUMBER+"\\s*个?镜头|镜头\\s*"+NUMBER+"(?![秒s])");
    private static final Pattern COLUMN = Pattern.compile("(?m)^[ \\t]*[\\[【](站位|动作|表演|情绪|运镜|声音|灯光|对白衔接)[】\\]][ \\t]*");
    private static final Pattern CONSTRAINT = Pattern.compile("(?m)^[ #\\t]*(?:贯穿)?约束词");
    private static final Pattern BINDINGS = Pattern.compile("(?m)^[ #\\t]*素材(?:引用|绑定)");
    private static final Pattern BODY = Pattern.compile("(?m)^[ #\\t]*(?:画面描写|分镜场景设定|镜头\\s*\\d+)");

    static Range bindings(String text, boolean free) {
        var header = BINDINGS.matcher(text);
        if (header.find()) {
            var body = BODY.matcher(text);
            if (body.find(header.end())) return new Range(header.start(), body.start());
        }
        int split = text.indexOf("\n\n");
        return free && split > 0 ? new Range(0,split + 2) : new Range(0,0);
    }

    static List<Range> locate(String text, Range selection, String request, boolean free) {
        var header = bindings(text,free);
        if (selection != null) {
            if (selection.start()<0 || selection.end()>text.length() || selection.start()>=selection.end()) throw unclear();
            if (selection.start()<header.end() && selection.end()>header.start()) throw unclear();
            return List.of(selection);
        }
        var target = TARGET.matcher(request);
        var numbers = new java.util.LinkedHashSet<String>();
        while (target.find()) numbers.add(number(target.group(1)==null ? target.group(2) : target.group(1)));
        boolean only = request.matches("(?s).*([只仅](改|优化|调整|修改)|其他不动|所有镜头).*");
        var constraint = CONSTRAINT.matcher(text);
        int end = constraint.find() ? constraint.start() : text.length();
        if (request.contains("约束词") && numbers.isEmpty()) {
            if (end == text.length()) throw unclear();
            return List.of(new Range(end,text.length()));
        }
        var shots = SHOT.matcher(text);
        var ranges = new ArrayList<Range>();
        int start = -1;
        while (shots.find() && shots.start() < end) {
            if (start >= 0) ranges.add(new Range(start,shots.start()));
            start = numbers.contains(number(shots.group(1))) ? shots.start() : -1;
        }
        if (start >= 0) ranges.add(new Range(start,end));
        if (ranges.size()!=numbers.size()) throw unclear();
        if (numbers.isEmpty()) ranges.add(new Range(0,text.length()));
        if ((only || !numbers.isEmpty()) && !durationRequest(request)) {
            var fields = new ArrayList<Range>();
            String scope=only ? request.split("[，,。；;]",2)[0] : request;
            var names = List.of("站位","动作","表演","情绪","运镜","声音","灯光","对白衔接").stream()
                .filter(scope::contains).toList();
            if (!names.isEmpty()) {
                for (Range r : ranges) {
                    var m = COLUMN.matcher(text).region(r.start(),r.end());
                    while (m.find()) {
                        int line = text.indexOf('\n',m.end());
                        int stop = line<0 ? r.end() : Math.min(line,r.end());
                        if (names.contains(m.group(1))) fields.add(new Range(m.end(),stop));
                        else if ("动作".equals(m.group(1)) && names.contains("运镜")) {
                            // The compact layout puts camera movement inside "[动作] 景别｜运镜。动作...".
                            var camera=Pattern.compile("[｜|]([^。\\n]+)").matcher(text).region(m.end(),stop);
                            if(camera.find()) fields.add(new Range(camera.start(1),camera.end(1)));
                        }
                    }
                }
                if (fields.isEmpty()) throw unclear();
                return fields;
            }
            if (only && numbers.isEmpty() && !request.contains("全文")) throw unclear();
        }
        if (numbers.isEmpty()) {
            if (header.end()>0) {
                ranges.clear();
                if (header.start()>0) ranges.add(new Range(0,header.start()));
                if (header.end()<text.length()) ranges.add(new Range(header.end(),text.length()));
            }
        }
        if (ranges.isEmpty()) throw unclear();
        return ranges;
    }

    private static String number(String value) {
        if (Character.isDigit(value.charAt(0))) return value.replaceFirst("^0+(?=\\d)","");
        String digits="零一二三四五六七八九";
        int ten=value.indexOf('十');
        if(ten<0) return String.valueOf(digits.indexOf(value));
        int tens=ten==0 ? 1 : digits.indexOf(value.charAt(0));
        return String.valueOf(tens*10+(ten+1==value.length()?0:digits.indexOf(value.charAt(ten+1))));
    }

    static boolean durationRequest(String request) {
        return !request.matches("(?s).*(不要|不改|保持|不调整|不变|禁止).{0,6}时长.*|(?s).*时长.{0,4}不变.*")
            && request.matches("(?s).*(?:调整|修改|改成|改为|改到|设为|增加|减少|延长|缩短|加长|压缩|分配).{0,12}(?:时长|秒|\\d\\s*s).*|(?s).*时长.{0,8}(?:调整|修改|改成|改为|改到|分配|延长|缩短|秒).*");
    }

    static IllegalArgumentException unclear() {
        return new IllegalArgumentException("无法准确定位修改范围，请在提示词中选中需要修改的内容。");
    }
}

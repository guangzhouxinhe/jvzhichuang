package com.antshorttv.video;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class ReferenceAudioPlan {
    public static final String PHASE = "AUDIO_PREPARE";
    public static final String SNAPSHOT_FIELD = "audioAdaptation";
    public static final int SAMPLE_RATE = 16_000;
    static final int DECODE_SECONDS = 120;
    static final long MAX_INPUT_BYTES = 64L * 1024 * 1024;
    private static final BigDecimal MIN_SOURCE = new BigDecimal("1.5");

    private ReferenceAudioPlan() {}

    public static void requireSource(BigDecimal seconds, String name) {
        if (seconds == null) throw invalid(name + "：缺少音频时长，请重新上传或更换音频。");
        if (seconds.compareTo(MIN_SOURCE) < 0) {
            throw invalid(name + "：" + seconds.stripTrailingZeros().toPlainString()
                + " 秒，不足 1.5 秒，请更换音频或重新选段。");
        }
    }

    public static Plan prepare(List<VideoTaskReferenceResolver.ResolvedReference> refs, JsonNode rule) {
        List<Integer> indexes = new ArrayList<>();
        for (int i = 0; i < refs.size(); i++) {
            if ("AUDIO".equals(refs.get(i).reference().mediaType())) indexes.add(i);
        }
        if (indexes.isEmpty()) return new Plan(refs, List.of());
        int maxCount = rule.path("maxCount").asInt();
        if (indexes.size() > maxCount) {
            throw invalid("当前模型最多支持 " + maxCount + " 条参考音频，已引用 " + indexes.size()
                + " 条：" + String.join("、", indexes.stream().map(i -> refs.get(i).displayName()).toList())
                + "。请减少引用或更换模型。");
        }
        BigDecimal min = rule.path("minDurationSeconds").decimalValue();
        int floor = ms(min.max(MIN_SOURCE), RoundingMode.CEILING);
        int ceil = ms(rule.path("maxDurationSeconds").decimalValue(), RoundingMode.FLOOR);
        long totalLimit = ms(rule.path("maxTotalDurationSeconds").decimalValue(), RoundingMode.FLOOR);
        if (ceil < floor || totalLimit < (long) floor * indexes.size()) {
            throw invalid("无法同时满足单条和累计音频时长限制，请减少音频或更换模型。");
        }
        List<Target> targets = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (int index : indexes) {
            var ref = refs.get(index);
            BigDecimal source = ref.durationSeconds();
            requireSource(source, ref.displayName());
            BigDecimal goal = source.compareTo(min) < 0
                ? BigDecimal.valueOf(Math.min(ceil, ms(min.add(new BigDecimal("0.1")), RoundingMode.CEILING)), 3)
                : source.min(rule.path("maxDurationSeconds").decimalValue());
            targets.add(new Target(index, goal));
            total = total.add(goal);
        }
        if (total.compareTo(rule.path("maxTotalDurationSeconds").decimalValue()) > 0) {
            long remaining = Math.max(totalLimit - 200, (long) floor * indexes.size());
            targets.sort(Comparator.comparing(Target::seconds).thenComparingInt(Target::index));
            for (int i = 0; i < targets.size(); i++) {
                Target target = targets.get(i);
                int allocated = (int) Math.min(ms(target.seconds(), RoundingMode.FLOOR),
                    remaining / (targets.size() - i));
                targets.set(i, new Target(target.index(), BigDecimal.valueOf(allocated, 3)));
                remaining -= allocated;
            }
        }
        boolean wav = false;
        for (JsonNode format : rule.path("formats")) wav |= "wav".equalsIgnoreCase(format.asText());
        List<VideoTaskReferenceResolver.ResolvedReference> projected = new ArrayList<>(refs);
        List<Change> changes = new ArrayList<>();
        for (Target target : targets) {
            var ref = refs.get(target.index());
            if (ref.durationSeconds().compareTo(target.seconds()) == 0) continue;
            if (!wav || ref.objectStoragePath() == null || !ref.objectStoragePath().startsWith("materials/")) {
                throw invalid(ref.displayName() + "：当前模型或素材不支持自动适配，请更换参考音频。");
            }
            int millis = ms(target.seconds(), target.seconds().compareTo(ref.durationSeconds()) > 0
                ? RoundingMode.CEILING : RoundingMode.FLOOR);
            if (millis > DECODE_SECONDS * 1000 || ref.fileSize() == null || ref.fileSize() <= 0
                || ref.fileSize() > MAX_INPUT_BYTES) {
                throw invalid(ref.displayName() + "：音频超出自动适配范围，请先裁剪或更换素材。");
            }
            BigDecimal duration = BigDecimal.valueOf(millis, 3);
            long size = wavSize(millis);
            projected.set(target.index(), new VideoTaskReferenceResolver.ResolvedReference(
                ref.reference(), ref.displayName(), ref.objectStoragePath(), ref.providerUrl(), "wav", size,
                ref.width(), ref.height(), duration, ref.fps(), ref.browserDisplayUrl(), null));
            changes.add(new Change(target.index(), millis, ref.durationSeconds().compareTo(duration) < 0));
        }
        return new Plan(List.copyOf(projected), List.copyOf(changes));
    }

    static int ms(BigDecimal value, RoundingMode mode) {
        return value.movePointRight(3).setScale(0, mode).intValueExact();
    }

    static long wavSize(int millis) { return 44L + 2L * SAMPLE_RATE * millis / 1000; }
    private static BusinessException invalid(String message) { return new BusinessException(ErrorCode.VALIDATION_ERROR, message); }
    private record Target(int index, BigDecimal seconds) {}
    public record Change(int index, int millis, boolean pad) {}
    public record Plan(List<VideoTaskReferenceResolver.ResolvedReference> projected, List<Change> changes) {}
}

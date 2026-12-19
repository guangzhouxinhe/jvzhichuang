package com.antshorttv.script;

import java.util.regex.Pattern;

public final class StoryboardSpeakerPrefix {
    private static final Pattern TRAILING_NOTES = Pattern.compile(
        "(?:[ \\t]*(?:（[^（）\\r\\n]*）|\\([^()\\r\\n]*\\)))+$");

    private StoryboardSpeakerPrefix() {}

    public static String withoutTrailingNotes(String prefix) {
        return TRAILING_NOTES.matcher(prefix.strip()).replaceFirst("").strip();
    }

    public static String speakerName(String prefix, String kind) {
        String name = withoutTrailingNotes(prefix);
        return switch (kind) {
            case "INNER_OS" -> name.replaceFirst("(?i)\\s*OS$", "");
            case "NARRATION" -> name.replaceFirst("(?i)\\s*VO$", "");
            default -> name;
        };
    }
}

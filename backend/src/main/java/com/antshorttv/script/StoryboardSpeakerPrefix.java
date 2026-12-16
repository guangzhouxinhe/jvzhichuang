package com.antshorttv.script;

import java.util.regex.Pattern;

public final class StoryboardSpeakerPrefix {
    private static final Pattern TRAILING_NOTES = Pattern.compile(
        "(?:[ \\t]*(?:（[^（）\\r\\n]*）|\\([^()\\r\\n]*\\)))+$");

    private StoryboardSpeakerPrefix() {}

    public static String withoutTrailingNotes(String prefix) {
        return TRAILING_NOTES.matcher(prefix.strip()).replaceFirst("").strip();
    }
}

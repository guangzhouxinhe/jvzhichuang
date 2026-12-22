package com.antshorttv.script;

record StoryboardPromptOptimizeInput(Long storyboardId, Long modelId, String prompt, String instruction,
    String sourceText, boolean includePrompt, String skillCode, String skillName, String skillRevision,
    String skillContent, PromptRevision.Context revision) {}

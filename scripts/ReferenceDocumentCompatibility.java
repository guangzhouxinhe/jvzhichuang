package com.antshorttv.script;

import com.fasterxml.jackson.databind.ObjectMapper;

/** Run separately against live and candidate classes; no Spring context or IO. */
public final class ReferenceDocumentCompatibility {
    public static void main(String[] args) throws Exception {
        var json = new ObjectMapper();
        var legacy = json.readTree("{\"version\":2,\"nodes\":[{\"type\":\"text\",\"text\":\"Legacy\"}]}");
        var current = json.readTree("""
            {"version":3,"nodes":[{"type":"duration","shotId":"a","seconds":2.5},
              {"type":"dialogue","shotId":"a","kind":"DIALOGUE","text":"Line"}]}
            """);
        StoryboardPromptDocuments.validate(legacy);
        boolean accepted = false;
        try {
            StoryboardPromptDocuments.validate(current);
            accepted = true;
        } catch (com.antshorttv.common.BusinessException expected) {
            if (!"live".equals(args[0])) throw expected;
        }
        if (accepted != "candidate".equals(args[0])) throw new AssertionError("Unexpected v3 compatibility");
        System.out.println("DOCUMENT_COMPATIBILITY mode=" + args[0] + " v2=true v3=" + accepted);
    }
}

package com.antshorttv.workflowagent.skill;

/** Line/column are one-based in the submitted draft; insertions at EOF need no invented line. */
record SkillFormatIssue(String code, String message, Integer line, Integer column, String section,
                       String expected, String actual, String insert, Integer beforeLine) {
    static SkillFormatIssue error(String code,String message,Integer line,Integer column) {
        return new SkillFormatIssue(code,message,line,column,null,null,null,null,null);
    }
}

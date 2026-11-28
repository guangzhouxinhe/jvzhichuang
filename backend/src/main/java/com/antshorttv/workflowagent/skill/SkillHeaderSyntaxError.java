package com.antshorttv.workflowagent.skill;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import org.yaml.snakeyaml.error.Mark;

/** Coordinates refer to the editor, including the opening --- omitted from the YAML input. */
final class SkillHeaderSyntaxError extends BusinessException {
    final int line;
    final int column;

    SkillHeaderSyntaxError(Mark mark) {
        super(ErrorCode.VALIDATION_ERROR, "文档头第 %d 行、第 %d 列附近不是合法 YAML，请检查冒号、缩进及引号。"
            .formatted(mark.getLine() + 2, mark.getColumn() + 1));
        line = mark.getLine() + 2;
        column = mark.getColumn() + 1;
    }
}

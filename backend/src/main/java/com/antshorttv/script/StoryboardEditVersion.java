package com.antshorttv.script;

import com.antshorttv.common.BusinessException;
import com.antshorttv.common.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HexFormat;

/** Fingerprint editable contents, including writes made outside the two editors. */
final class StoryboardEditVersion {
    static final String HEADER = "X-Storyboard-Edit-Version";

    private StoryboardEditVersion() {}

    static void check(String expected, String current) {
        if (expected != null && !expected.equals(current)) {
            throw new BusinessException(ErrorCode.SCRIPT_VERSION_CONFLICT, "分镜已在其他页面更新，当前修改未提交。请先保留修改，再刷新核对。");
        }
    }

    static String read(ResultSet row) throws SQLException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String field : new String[] {"episode_no", "shot_no", "visual_description", "characters", "scene",
                "props", "dialogue", "duration_seconds", "image_prompt", "video_prompt", "prompt_document_json"}) {
                String value = row.getString(field);
                if (value == null) {
                    digest.update((byte) 0);
                } else {
                    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                    digest.update((bytes.length + ":").getBytes(StandardCharsets.US_ASCII));
                    digest.update(bytes);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

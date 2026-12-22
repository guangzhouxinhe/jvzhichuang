package com.antshorttv.ai;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class MemberAiSettings {
    public record Choice(Long textModelId, Long imageModelId, Long videoModelId, Long audioModelId, String skill) {
        Long model(String type) {
            return switch (type) {
                case "TEXT" -> textModelId;
                case "IMAGE" -> imageModelId;
                case "VIDEO" -> videoModelId;
                case "VOICE", "AUDIO" -> audioModelId;
                default -> null;
            };
        }
    }

    static final Choice EMPTY = new Choice(null,null,null,null,null);
    private final JdbcTemplate db;

    MemberAiSettings(JdbcTemplate db) { this.db = db; }

    public Choice get(Long tenant, Long project, Long user) {
        return db.query("""
            select * from project_member_ai where tenant_id=? and project_id=? and user_id=?
            """, (rs,i) -> new Choice(rs.getObject("text_model_id",Long.class),rs.getObject("image_model_id",Long.class),
                rs.getObject("video_model_id",Long.class),rs.getObject("audio_model_id",Long.class),rs.getString("skill")),
            tenant,project,user).stream().findFirst().orElse(EMPTY);
    }

    void put(Long tenant, Long project, Long user, Choice c) {
        db.update("""
            insert into project_member_ai (tenant_id,project_id,user_id,text_model_id,image_model_id,video_model_id,audio_model_id,skill)
            values (?,?,?,?,?,?,?,?) on duplicate key update text_model_id=?,image_model_id=?,video_model_id=?,audio_model_id=?,skill=?
            """, tenant,project,user,c.textModelId,c.imageModelId,c.videoModelId,c.audioModelId,c.skill,
            c.textModelId,c.imageModelId,c.videoModelId,c.audioModelId,c.skill);
    }
}

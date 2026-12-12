package com.antshorttv.script;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Collapses identical defaults within one identity, leaving historical media intact. */
final class DefaultVariantDeduplicator {
    private DefaultVariantDeduplicator() {}

    static void deduplicate(JdbcTemplate jdbc, long tenant, long project, long script, String type, String table) {
        var rows=jdbc.queryForList("select v.*,a.name as asset_name from asset_visual_variant v join "+table
            +" a on a.id=v.asset_id and a.tenant_id=v.tenant_id and a.project_id=v.project_id"
            +" where v.tenant_id=? and v.project_id=? and (a.script_id=? or a.script_id is null)"
            +" and a.deleted_at is null and v.deleted_at is null and v.asset_type=?"
            +" and v.name in ('默认形态','默认场景')"
            +" order by case when v.current_image_result_id is not null or (v.current_image_url is not null and trim(v.current_image_url)<>'') then 0 else 1 end,"
            +" case when v.is_primary=true then 0 else 1 end,v.id for update",tenant,project,script,type);
        Map<Long,Map<String,Map<String,Object>>> retained=new HashMap<>();
        for(var row:rows) {
            String prompt=Objects.toString(row.get("prompt"),"").trim();
            if(prompt.isEmpty()) continue;
            long asset=number(row,"asset_id");
            var target=retained.computeIfAbsent(asset,k->new HashMap<>()).putIfAbsent(prompt,row);
            if(target==null) continue;
            long removed=number(row,"id"),kept=number(target,"id");
            for(var binding:jdbc.queryForList("select * from asset_visual_variant_episode where tenant_id=? and project_id=? and variant_id=? and retired_at is null order by id for update",tenant,project,removed)) {
                var matches=jdbc.queryForList("select id,is_preferred,binding_status from asset_visual_variant_episode where tenant_id=? and project_id=? and variant_id=? and episode_id=? and retired_at is null for update",tenant,project,kept,binding.get("episode_id"));
                if(matches.isEmpty()) {
                    jdbc.update("update asset_visual_variant_episode set variant_id=?,updated_at=now() where id=?",kept,binding.get("id"));
                } else {
                    var existing=matches.get(0);
                    jdbc.update("update asset_visual_variant_episode set retired_at=now(),binding_status='RETIRED',is_preferred=false,updated_at=now() where id=?",binding.get("id"));
                    boolean active="ACTIVE".equals(existing.get("binding_status")) || "ACTIVE".equals(binding.get("binding_status"));
                    boolean preferred=Boolean.TRUE.equals(existing.get("is_preferred")) || Boolean.TRUE.equals(binding.get("is_preferred"));
                    jdbc.update("update asset_visual_variant_episode set is_preferred=?,binding_status=?,updated_at=now() where id=?",preferred,active?"ACTIVE":existing.get("binding_status"),existing.get("id"));
                }
            }
            boolean usable="COMPLETED".equals(target.get("generation_status"))
                && (target.get("current_image_result_id")!=null || !Objects.toString(target.get("current_image_url"),"").isBlank());
            CharacterVariantReferenceFallback.replace(jdbc,tenant,project,type,asset,removed,kept,
                row.get("asset_name")+"·"+target.get("name"),usable);
            if("CHARACTER".equals(type)) for(var voice:jdbc.queryForList("select * from storyboard_character_voice where tenant_id=? and project_id=? and character_id=? and variant_id=? for update",tenant,project,asset,removed)) {
                var existing=jdbc.queryForList("select id from storyboard_character_voice where tenant_id=? and project_id=? and character_id=? and storyboard_id=? and variant_id=?",tenant,project,asset,voice.get("storyboard_id"),kept);
                if(existing.isEmpty()) jdbc.update("update storyboard_character_voice set variant_id=?,updated_at=now() where id=?",kept,voice.get("id"));
                else jdbc.update("delete from storyboard_character_voice where id=?",voice.get("id"));
            }
            jdbc.update("update asset_visual_variant set deleted_at=now(),is_primary=false,updated_at=now() where id=? and tenant_id=? and project_id=?",removed,tenant,project);
            if(Boolean.TRUE.equals(row.get("is_primary"))) {
                jdbc.update("update asset_visual_variant set is_primary=true,updated_at=now() where id=?",kept);
                target.put("is_primary",true);
            }
        }
    }

    private static long number(Map<String,Object> row,String key) { return ((Number)row.get(key)).longValue(); }
}

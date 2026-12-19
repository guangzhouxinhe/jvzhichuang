package com.antshorttv.script;

import org.springframework.jdbc.core.JdbcTemplate;

final class AssetNormalizationTestSchema {
    static void gates(JdbcTemplate jdbc) {
        for(String table:new String[]{"script_asset_extraction_owner","script_asset_normalization_snapshot","ai_execution_task"})
            jdbc.execute("drop table if exists "+table);
        jdbc.execute("create table script_asset_extraction_owner (tenant_id bigint,script_id bigint,execution_id bigint)");
        jdbc.execute("create table ai_execution_task (id bigint primary key,status varchar(32))");
        jdbc.execute("create table script_asset_normalization_snapshot (id bigint primary key,tenant_id bigint,script_id bigint,status varchar(32))");
    }

    static void dispatchScope(JdbcTemplate jdbc) {
        for (String table : new String[]{"script", "project", "script_episode", "script_storyboard_dispatch_control"})
            jdbc.execute("drop table if exists " + table);
        jdbc.execute("create table script (id bigint primary key, tenant_id bigint, project_id bigint, current_version_id bigint, deleted_at timestamp)");
        jdbc.execute("create table project (id bigint primary key, tenant_id bigint, status varchar(32), deleted_at timestamp)");
        jdbc.execute("create table script_episode (id bigint primary key, tenant_id bigint, project_id bigint, script_id bigint, script_version_id bigint, stable_key varchar(128), content_fingerprint varchar(128), status varchar(32), retired_at timestamp, episode_no int)");
        jdbc.execute("create table script_storyboard_dispatch_control (id bigint auto_increment primary key, tenant_id bigint, project_id bigint, script_version_id bigint, paused boolean, reason varchar(500), changed_by bigint, changed_at timestamp)");
        jdbc.update("insert into project values (8,7,'ACTIVE',null)");
        jdbc.update("insert into script values (9,7,8,90,null)");
        jdbc.update("insert into script_episode values (10,7,8,9,90,'episode-1','fp','ACTIVE',null,1)");
    }
}

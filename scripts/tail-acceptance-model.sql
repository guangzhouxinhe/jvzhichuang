-- Server-only copy of the explicitly selected model; never exports encrypted credentials.
USE antv_tail_acceptance_20261130;
START TRANSACTION;
UPDATE ai_provider target JOIN ant_short_tv.ai_provider source ON source.id=target.id
SET target.status=source.status WHERE target.id=5 AND target.code=source.code;
UPDATE ai_model target JOIN ant_short_tv.ai_model source ON source.id=target.id
SET target.model_code=source.model_code, target.config_json=source.config_json,
    target.status=source.status, target.updated_at=source.updated_at
WHERE target.id=4 AND target.provider_id=5 AND source.provider_id=5;
UPDATE ai_provider_config target JOIN ant_short_tv.ai_provider_config source
    ON target.provider_id=source.provider_id
SET target.api_key_cipher=source.api_key_cipher, target.base_url=source.base_url,
    target.extra_config=source.extra_config, target.status=source.status
WHERE target.provider_id=5;
INSERT INTO ai_provider_config
SELECT source.* FROM ant_short_tv.ai_provider_config source
WHERE source.provider_id=5 AND NOT EXISTS
    (SELECT 1 FROM ai_provider_config target WHERE target.provider_id=5);
UPDATE ai_model_capability target JOIN ant_short_tv.ai_model_capability source
    ON target.model_id=source.model_id AND target.capability=source.capability
SET target.status=source.status,target.config_json=source.config_json
WHERE target.model_id=4;
INSERT INTO ai_model_capability (model_id,capability,status,config_json,created_at,updated_at)
SELECT model_id,capability,status,config_json,created_at,updated_at
FROM ant_short_tv.ai_model_capability source
WHERE model_id=4 AND NOT EXISTS (SELECT 1 FROM ai_model_capability target
    WHERE target.model_id=4 AND target.capability=source.capability);
INSERT INTO ai_model_price_version
SELECT source.* FROM ant_short_tv.ai_model_price_version source
WHERE model_id=4 AND NOT EXISTS (SELECT 1 FROM ai_model_price_version target WHERE target.id=source.id);
INSERT INTO ai_model_price_component
SELECT source.* FROM ant_short_tv.ai_model_price_component source
JOIN ant_short_tv.ai_model_price_version version ON version.id=source.price_version_id
WHERE version.model_id=4 AND NOT EXISTS (SELECT 1 FROM ai_model_price_component target WHERE target.id=source.id);
INSERT INTO ai_model_point_price_version
SELECT source.* FROM ant_short_tv.ai_model_point_price_version source
WHERE model_id=4 AND NOT EXISTS (SELECT 1 FROM ai_model_point_price_version target WHERE target.id=source.id);
INSERT INTO ai_model_point_price_component
SELECT source.* FROM ant_short_tv.ai_model_point_price_component source
JOIN ant_short_tv.ai_model_point_price_version version ON version.id=source.price_version_id
WHERE version.model_id=4 AND NOT EXISTS (SELECT 1 FROM ai_model_point_price_component target WHERE target.id=source.id);
COMMIT;
SELECT id,name,status FROM ai_model WHERE id=4;
SELECT 'cost_versions',count(*) FROM ai_model_price_version WHERE model_id=4;
SELECT 'point_versions',count(*) FROM ai_model_point_price_version WHERE model_id=4;

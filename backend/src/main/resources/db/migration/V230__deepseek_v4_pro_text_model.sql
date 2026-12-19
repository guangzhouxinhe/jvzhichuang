-- Register the DeepSeek provider (OpenAI Compatible) and the deepseek-v4-pro TEXT model
-- with its official "正式版" pricing. The API key is not stored here; it is configured
-- at runtime through the platform AI provider UI (encrypted with ai.secret-key).

insert into ai_provider
  (name, code, supported_types, default_base_url, recommended_models, description, status, created_at, updated_at)
select 'DeepSeek', 'DeepSeek', 'TEXT', 'https://api.deepseek.com', null,
       '支持 DeepSeek 官方接口（OpenAI Compatible）', 'ENABLED', now(), now()
from dual
where not exists (select 1 from ai_provider where code = 'DeepSeek');

insert into ai_provider_config
  (provider_id, api_key_cipher, base_url, extra_config, status, last_test_status, last_test_message, last_test_at, created_at, updated_at)
select p.id, null, 'https://api.deepseek.com', null, 'ENABLED', 'UNTESTED', null, null, now(), now()
from ai_provider p
where p.code = 'DeepSeek'
  and not exists (select 1 from ai_provider_config c where c.provider_id = p.id);

insert into ai_model
  (provider_id, code, name, model_code, service_type, description, status, is_default, sort, config_json, created_at, updated_at)
select p.id, 'deepseek-v4-pro', 'deepseek-v4-pro', 'deepseek-v4-pro', 'TEXT',
       'DeepSeek V4 Pro 正式版文本模型', 'ENABLED', false, 0, null, now(), now()
from ai_provider p
where p.code = 'DeepSeek'
  and not exists (select 1 from ai_model m where m.code = 'deepseek-v4-pro');

insert into ai_model_capability
  (model_id, capability, status, config_json, created_at, updated_at)
select m.id, cap.code, 'ENABLED', null, now(), now()
from ai_model m
cross join (select 'TEXT_GENERATION' as code union all select 'TOOL_CALLING') cap
where m.code = 'deepseek-v4-pro'
  and not exists (select 1 from ai_model_capability c where c.model_id = m.id and c.capability = cap.code);

insert into ai_model_parameter_profile
  (model_id, version_no, temperature, top_p, max_tokens, json_mode, timeout_seconds, retry_count, status, published, created_at, updated_at)
select m.id, 1, 0.7, null, 2048, false, 60, 1, 'ENABLED', true, now(), now()
from ai_model m
where m.code = 'deepseek-v4-pro'
  and not exists (select 1 from ai_model_parameter_profile p where p.model_id = m.id);

insert into ai_model_price_version
  (model_id, version_no, status, effective_from, effective_to, published_at, created_by, created_at)
select m.id, 1, 'PUBLISHED', now(), null, now(), null, now()
from ai_model m
where m.code = 'deepseek-v4-pro'
  and not exists (select 1 from ai_model_price_version v where v.model_id = m.id);

insert into ai_model_price_component
  (price_version_id, metric, unit_size, unit_price, currency, dimensions_json, dimensions_key, created_at)
select v.id, comp.metric, comp.unit_size, comp.unit_price, 'CNY', '{}', '', now()
from ai_model m
join ai_model_price_version v on v.model_id = m.id and v.version_no = 1
cross join (
  select 'CALL' as metric, 1 as unit_size, 0 as unit_price
  union all select 'INPUT_TOKEN', 1000000, 9.00
  union all select 'CACHED_INPUT_TOKEN', 1000000, 0.30
  union all select 'CACHE_WRITE_TOKEN', 1000000, 9.00
  union all select 'OUTPUT_TOKEN', 1000000, 27.00
) comp
where m.code = 'deepseek-v4-pro'
  and not exists (select 1 from ai_model_price_component c where c.price_version_id = v.id and c.metric = comp.metric);

insert into ai_model_point_price_version
  (model_id, version_no, status, effective_from, effective_to, published_at, created_by, created_at)
select m.id, 1, 'PUBLISHED', now(), null, now(), null, now()
from ai_model m
where m.code = 'deepseek-v4-pro'
  and not exists (select 1 from ai_model_point_price_version v where v.model_id = m.id);

insert into ai_model_point_price_component
  (price_version_id, metric, unit_size, point_rate, dimensions_json, dimensions_key, created_at)
select v.id, comp.metric, comp.unit_size, comp.point_rate, '{}', '', now()
from ai_model m
join ai_model_point_price_version v on v.model_id = m.id and v.version_no = 1
cross join (
  select 'CALL' as metric, 1 as unit_size, 0 as point_rate
  union all select 'INPUT_TOKEN', 1000000, 1890
  union all select 'CACHED_INPUT_TOKEN', 1000000, 63
  union all select 'CACHE_WRITE_TOKEN', 1000000, 1890
  union all select 'OUTPUT_TOKEN', 1000000, 5670
) comp
where m.code = 'deepseek-v4-pro'
  and not exists (select 1 from ai_model_point_price_component c where c.price_version_id = v.id and c.metric = comp.metric);

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select m.id, 'COST', 1
from ai_model m
where m.code = 'deepseek-v4-pro'
  and not exists (select 1 from ai_model_price_version_sequence s where s.model_id = m.id and s.price_type = 'COST');

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select m.id, 'POINT', 1
from ai_model m
where m.code = 'deepseek-v4-pro'
  and not exists (select 1 from ai_model_price_version_sequence s where s.model_id = m.id and s.price_type = 'POINT');

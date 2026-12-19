-- Leave the model disabled until a Beijing workspace key is configured and the model is verified.
insert into ai_provider
  (name, code, supported_types, default_base_url, description, status, created_at, updated_at)
select '千问AI平台（HappyWan）', 'QIANWEN_HAPPYWAN', 'VIDEO', 'https://maas.qianwenaiapi.com/api/v1',
       '千问AI平台北京区 HappyWan 异步视频生成', 'ENABLED', now(), now()
from dual
where not exists (select 1 from ai_provider where code = 'QIANWEN_HAPPYWAN');

insert into ai_provider_config
  (provider_id, api_key_cipher, base_url, status, last_test_status, created_at, updated_at)
select p.id, null, p.default_base_url, 'ENABLED', 'UNTESTED', now(), now()
from ai_provider p
where p.code = 'QIANWEN_HAPPYWAN'
  and not exists (select 1 from ai_provider_config c where c.provider_id = p.id);

insert into ai_model
  (provider_id, code, name, model_code, service_type, description, status, is_default, sort, config_json, created_at, updated_at)
select p.id, 'HAPPYWAN', 'HappyWan', 'happywan', 'VIDEO',
       '文生视频、首尾帧、图像/视频/音频参考，最长 45 秒', 'DISABLED', false, 0,
       '{"videoGeneration":{"duration":{"min":2,"max":45,"intelligent":true},"resolutions":["480p","720p","1080p"],"image":{"formats":["jpeg","jpg","png","bmp","webp","heic","heif","tiff","gif"],"maxCount":50,"maxBytes":30000000,"minAspectRatio":0.125,"maxAspectRatio":8,"minDimension":240,"maxDimension":8000},"video":{"formats":["mp4","mov"],"maxCount":10,"maxTotalDurationSeconds":45,"minDurationSeconds":2,"maxDurationSeconds":45,"maxBytes":200000000,"minAspectRatio":0.125,"maxAspectRatio":8,"minDimension":240,"maxDimension":4096,"minPixels":57600,"maxPixels":16777216,"minFps":24,"maxFps":60},"audio":{"formats":["wav","mp3"],"maxCount":10,"maxTotalDurationSeconds":45,"minDurationSeconds":2,"maxDurationSeconds":45,"maxBytes":15000000}}}',
       now(), now()
from ai_provider p
where p.code = 'QIANWEN_HAPPYWAN'
  and not exists (select 1 from ai_model m where m.provider_id = p.id and m.code = 'HAPPYWAN');

insert into ai_model_capability (model_id, capability, status, created_at, updated_at)
select m.id, 'VIDEO_GENERATION', 'ENABLED', now(), now()
from ai_model m join ai_provider p on p.id = m.provider_id
where p.code = 'QIANWEN_HAPPYWAN' and m.code = 'HAPPYWAN'
  and not exists (select 1 from ai_model_capability c where c.model_id = m.id and c.capability = 'VIDEO_GENERATION');

insert into ai_model_price_version (model_id, version_no, status, effective_from, published_at, created_at)
select m.id, 1, 'PUBLISHED', now(), now(), now()
from ai_model m join ai_provider p on p.id = m.provider_id
where p.code = 'QIANWEN_HAPPYWAN' and m.code = 'HAPPYWAN'
  and not exists (select 1 from ai_model_price_version v where v.model_id = m.id);

insert into ai_model_price_component
  (price_version_id, metric, unit_size, unit_price, currency, dimensions_json, dimensions_key, created_at)
select v.id, rate.metric, 1, rate.price, 'CNY', rate.dimensions, rate.dimension_key, now()
from ai_model_price_version v
join ai_model m on m.id = v.model_id
join ai_provider p on p.id = m.provider_id
cross join (
  select 'CALL' as metric, 0.00 as price, '{}' as dimensions, '' as dimension_key
  union all select 'VIDEO_SECOND', 0.30, '{"resolution":"480p"}', 'resolution=480p'
  union all select 'VIDEO_SECOND', 0.60, '{"resolution":"720p"}', 'resolution=720p'
  union all select 'VIDEO_SECOND', 1.20, '{"resolution":"1080p"}', 'resolution=1080p'
) rate
where p.code = 'QIANWEN_HAPPYWAN' and m.code = 'HAPPYWAN' and v.version_no = 1
  and not exists (select 1 from ai_model_price_component c where c.price_version_id = v.id
                   and c.metric = rate.metric and c.dimensions_key = rate.dimension_key);

insert into ai_model_point_price_version (model_id, version_no, status, effective_from, published_at, created_at)
select m.id, 1, 'PUBLISHED', now(), now(), now()
from ai_model m join ai_provider p on p.id = m.provider_id
where p.code = 'QIANWEN_HAPPYWAN' and m.code = 'HAPPYWAN'
  and not exists (select 1 from ai_model_point_price_version v where v.model_id = m.id);

-- Use the same 210 points per CNY convention as the existing model catalog.
insert into ai_model_point_price_component
  (price_version_id, metric, unit_size, point_rate, dimensions_json, dimensions_key, created_at)
select v.id, rate.metric, 1, rate.points, rate.dimensions, rate.dimension_key, now()
from ai_model_point_price_version v
join ai_model m on m.id = v.model_id
join ai_provider p on p.id = m.provider_id
cross join (
  select 'CALL' as metric, 0 as points, '{}' as dimensions, '' as dimension_key
  union all select 'VIDEO_SECOND', 63, '{"resolution":"480p"}', 'resolution=480p'
  union all select 'VIDEO_SECOND', 126, '{"resolution":"720p"}', 'resolution=720p'
  union all select 'VIDEO_SECOND', 252, '{"resolution":"1080p"}', 'resolution=1080p'
) rate
where p.code = 'QIANWEN_HAPPYWAN' and m.code = 'HAPPYWAN' and v.version_no = 1
  and not exists (select 1 from ai_model_point_price_component c where c.price_version_id = v.id
                   and c.metric = rate.metric and c.dimensions_key = rate.dimension_key);

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select m.id, seed.price_type, 1
from ai_model m join ai_provider p on p.id = m.provider_id
cross join (select 'COST' as price_type union all select 'POINT') seed
where p.code = 'QIANWEN_HAPPYWAN' and m.code = 'HAPPYWAN'
  and not exists (select 1 from ai_model_price_version_sequence s where s.model_id = m.id and s.price_type = seed.price_type);

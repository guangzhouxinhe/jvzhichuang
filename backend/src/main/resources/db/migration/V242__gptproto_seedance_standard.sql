-- Share the existing provider and reference limits. Enable only after the new adapter is running.
insert into ai_model
  (provider_id, code, name, model_code, service_type, description, status, is_default, sort, config_json, created_at, updated_at)
select m.provider_id, 'GPTPROTO_SEEDANCE_STANDARD', 'Seedance 2.0 Standard（GPTProto）',
       'dreamina-seedance-2-0-260128', 'VIDEO', m.description, 'DISABLED', false, m.sort,
       json_set(m.config_json, '$.videoGeneration.resolutions', json_array('720p','480p','1080p','4k')), now(), now()
  from ai_model m join ai_provider p on p.id=m.provider_id
 where p.code='GPTPROTO' and m.code='GPTPROTO_SEEDANCE_FAST';

set @standard_id = (select id from ai_model where code='GPTPROTO_SEEDANCE_STANDARD');
set @fast_id = (select id from ai_model where code='GPTPROTO_SEEDANCE_FAST');

insert into ai_model_capability (model_id, capability, status, config_json, created_at, updated_at)
values (@standard_id, 'VIDEO_GENERATION', 'ENABLED', null, now(), now());
insert into ai_model_execution_quota (model_id, concurrency_limit, updated_at)
values (@standard_id, 10, now());

set @fast_points = (select id from ai_model_point_price_version
 where model_id=@fast_id and status='PUBLISHED' and effective_from<=now() order by effective_from desc, id desc limit 1);
set @fast_cost = (select id from ai_model_price_version
 where model_id=@fast_id and status='PUBLISHED' and effective_from<=now() order by effective_from desc, id desc limit 1);

insert into ai_model_point_price_version (model_id, version_no, status, effective_from, published_at, created_at)
select @standard_id, 1, 'PUBLISHED', now(), now(), now() where @fast_points is not null;
insert into ai_model_point_price_component
  (price_version_id, metric, unit_size, point_rate, dimensions_json, dimensions_key, created_at)
select v.id, c.metric, c.unit_size, c.point_rate, c.dimensions_json, c.dimensions_key, now()
  from ai_model_point_price_version v join ai_model_point_price_component c on c.price_version_id=@fast_points
 where v.model_id=@standard_id;

insert into ai_model_price_version (model_id, version_no, status, effective_from, published_at, created_at)
select @standard_id, 1, 'PUBLISHED', now(), now(), now() where @fast_cost is not null;
insert into ai_model_price_component
  (price_version_id, metric, unit_size, unit_price, currency, dimensions_json, dimensions_key, created_at)
select v.id, c.metric, c.unit_size, c.unit_price, c.currency, c.dimensions_json, c.dimensions_key, now()
  from ai_model_price_version v join ai_model_price_component c on c.price_version_id=@fast_cost
 where v.model_id=@standard_id;

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select @standard_id, 'POINT', 1 where @fast_points is not null
union all select @standard_id, 'COST', 1 where @fast_cost is not null;

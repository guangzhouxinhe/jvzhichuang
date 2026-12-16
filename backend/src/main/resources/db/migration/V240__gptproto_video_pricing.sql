-- GPTProto reports video duration, so reuse the existing per-second video tariff.
create temporary table gptproto_price_targets (model_id bigint primary key);

insert into gptproto_price_targets (model_id)
select m.id from ai_model m join ai_provider p on p.id = m.provider_id
 where p.code = 'GPTPROTO' and m.status = 'DISABLED'
   and m.code in ('GPTPROTO_SEEDANCE_FAST', 'GPTPROTO_SEEDANCE_MINI',
                  'GPTPROTO_HAPPYWAN_PRIME', 'GPTPROTO_SEEDANCE_2_5')
   and not exists (select 1 from ai_model_point_price_version v where v.model_id = m.id)
   and not exists (select 1 from ai_model_price_version v where v.model_id = m.id);

set @gptproto_point_template = (
  select v.id from ai_model_point_price_version v join ai_model m on m.id = v.model_id
   where m.code = 'MAGI_2' and v.status = 'PUBLISHED'
     and v.effective_from <= now() and (v.effective_to is null or v.effective_to > now())
   order by v.effective_from desc, v.version_no desc limit 1
);
set @gptproto_cost_template = (
  select v.id from ai_model_price_version v join ai_model m on m.id = v.model_id
   where m.code = 'MAGI_2' and v.status = 'PUBLISHED'
     and v.effective_from <= now() and (v.effective_to is null or v.effective_to > now())
   order by v.effective_from desc, v.version_no desc limit 1
);

-- Only enable the models when both templates can bill duration without route-specific dimensions.
delete from gptproto_price_targets
 where not exists (select 1 from ai_model_point_price_component c
                    where c.price_version_id = @gptproto_point_template
                      and c.metric = 'VIDEO_SECOND' and c.dimensions_key = '')
    or not exists (select 1 from ai_model_price_component c
                    where c.price_version_id = @gptproto_cost_template
                      and c.metric = 'VIDEO_SECOND' and c.dimensions_key = '');

insert into ai_model_point_price_version
  (model_id, version_no, status, effective_from, published_at, created_at)
select model_id, 1, 'PUBLISHED', now(), now(), now() from gptproto_price_targets;

insert into ai_model_point_price_component
  (price_version_id, metric, unit_size, point_rate, dimensions_json, dimensions_key, created_at)
select v.id, c.metric, c.unit_size, c.point_rate, c.dimensions_json, c.dimensions_key, now()
  from gptproto_price_targets t join ai_model_point_price_version v on v.model_id = t.model_id
  join ai_model_point_price_component c on c.price_version_id = @gptproto_point_template
 where c.metric in ('CALL', 'VIDEO_SECOND') and c.dimensions_key = '';

insert into ai_model_price_version
  (model_id, version_no, status, effective_from, published_at, created_at)
select model_id, 1, 'PUBLISHED', now(), now(), now() from gptproto_price_targets;

insert into ai_model_price_component
  (price_version_id, metric, unit_size, unit_price, currency, dimensions_json, dimensions_key, created_at)
select v.id, c.metric, c.unit_size, c.unit_price, c.currency, c.dimensions_json, c.dimensions_key, now()
  from gptproto_price_targets t join ai_model_price_version v on v.model_id = t.model_id
  join ai_model_price_component c on c.price_version_id = @gptproto_cost_template
 where c.metric in ('CALL', 'VIDEO_SECOND') and c.dimensions_key = '';

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select model_id, 'POINT', 1 from gptproto_price_targets;

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select model_id, 'COST', 1 from gptproto_price_targets;

update ai_model m join gptproto_price_targets t on t.model_id = m.id
   set m.status = 'ENABLED', m.updated_at = now();

drop temporary table gptproto_price_targets;

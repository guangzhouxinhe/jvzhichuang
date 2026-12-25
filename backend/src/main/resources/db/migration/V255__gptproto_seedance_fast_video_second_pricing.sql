set @gptproto_seedance_fast_effective = now();

update ai_model_price_version v
join ai_model m on m.id = v.model_id
set v.effective_to = @gptproto_seedance_fast_effective
where m.code = 'GPTPROTO_SEEDANCE_FAST'
  and v.status = 'PUBLISHED'
  and v.effective_to is null;

update ai_model_point_price_version v
join ai_model m on m.id = v.model_id
set v.effective_to = @gptproto_seedance_fast_effective
where m.code = 'GPTPROTO_SEEDANCE_FAST'
  and v.status = 'PUBLISHED'
  and v.effective_to is null;

insert into ai_model_price_version
  (model_id, version_no, status, effective_from, published_at, created_at)
select m.id, coalesce(max(old.version_no), 0) + 1, 'PUBLISHED',
       @gptproto_seedance_fast_effective, @gptproto_seedance_fast_effective, @gptproto_seedance_fast_effective
from ai_model m
left join ai_model_price_version old on old.model_id = m.id
where m.code = 'GPTPROTO_SEEDANCE_FAST'
group by m.id;

insert into ai_model_point_price_version
  (model_id, version_no, status, effective_from, published_at, created_at)
select m.id, coalesce(max(old.version_no), 0) + 1, 'PUBLISHED',
       @gptproto_seedance_fast_effective, @gptproto_seedance_fast_effective, @gptproto_seedance_fast_effective
from ai_model m
left join ai_model_point_price_version old on old.model_id = m.id
where m.code = 'GPTPROTO_SEEDANCE_FAST'
group by m.id;

insert into ai_model_price_component
  (price_version_id, metric, unit_size, unit_price, currency, dimensions_json, dimensions_key, created_at)
select v.id, 'CALL', 1, 0, 'CNY', '{}', '', @gptproto_seedance_fast_effective
from ai_model_price_version v
join ai_model m on m.id = v.model_id
where m.code = 'GPTPROTO_SEEDANCE_FAST'
  and v.status = 'PUBLISHED'
  and v.effective_from = @gptproto_seedance_fast_effective;

insert into ai_model_price_component
  (price_version_id, metric, unit_size, unit_price, currency, dimensions_json, dimensions_key, created_at)
select v.id, 'VIDEO_SECOND', 1, rate.unit_price, 'CNY',
       json_object('resolution', rate.resolution), concat('resolution=', rate.resolution),
       @gptproto_seedance_fast_effective
from ai_model_price_version v
join ai_model m on m.id = v.model_id
join (
  select '480p' as resolution, 0.19 as unit_price
  union all select '720p', 0.40
) rate
where m.code = 'GPTPROTO_SEEDANCE_FAST'
  and v.status = 'PUBLISHED'
  and v.effective_from = @gptproto_seedance_fast_effective;

insert into ai_model_point_price_component
  (price_version_id, metric, unit_size, point_rate, dimensions_json, dimensions_key, created_at)
select v.id, 'CALL', 1, 0, '{}', '', @gptproto_seedance_fast_effective
from ai_model_point_price_version v
join ai_model m on m.id = v.model_id
where m.code = 'GPTPROTO_SEEDANCE_FAST'
  and v.status = 'PUBLISHED'
  and v.effective_from = @gptproto_seedance_fast_effective;

insert into ai_model_point_price_component
  (price_version_id, metric, unit_size, point_rate, dimensions_json, dimensions_key, created_at)
select v.id, 'VIDEO_SECOND', 1, rate.point_rate,
       json_object('resolution', rate.resolution), concat('resolution=', rate.resolution),
       @gptproto_seedance_fast_effective
from ai_model_point_price_version v
join ai_model m on m.id = v.model_id
join (
  select '480p' as resolution, 39.90 as point_rate
  union all select '720p', 84.00
) rate
where m.code = 'GPTPROTO_SEEDANCE_FAST'
  and v.status = 'PUBLISHED'
  and v.effective_from = @gptproto_seedance_fast_effective;

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select v.model_id, 'COST', v.version_no
from ai_model_price_version v
join ai_model m on m.id = v.model_id
where m.code = 'GPTPROTO_SEEDANCE_FAST'
  and v.status = 'PUBLISHED'
  and v.effective_from = @gptproto_seedance_fast_effective
on duplicate key update last_version_no = greatest(last_version_no, values(last_version_no));

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select v.model_id, 'POINT', v.version_no
from ai_model_point_price_version v
join ai_model m on m.id = v.model_id
where m.code = 'GPTPROTO_SEEDANCE_FAST'
  and v.status = 'PUBLISHED'
  and v.effective_from = @gptproto_seedance_fast_effective
on duplicate key update last_version_no = greatest(last_version_no, values(last_version_no));

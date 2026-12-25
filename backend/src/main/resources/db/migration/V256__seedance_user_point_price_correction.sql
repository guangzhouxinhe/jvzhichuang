set @seedance_user_price_effective = now();

create temporary table tmp_seedance_user_point_pricing (
  model_code varchar(64) not null,
  resolution varchar(16) not null,
  point_rate decimal(24,8) not null,
  primary key (model_code, resolution)
);

insert into tmp_seedance_user_point_pricing (model_code, resolution, point_rate) values
  ('SEEDANCE_2_0_MINI', '480p', 48.30),
  ('SEEDANCE_2_0_MINI', '720p', 105.00),
  ('SEEDANCE_2_0_FAST', '480p', 77.70),
  ('SEEDANCE_2_0_FAST', '720p', 168.00),
  ('SEEDANCE_2_6_FLASH', '480p', 63.00),
  ('SEEDANCE_2_6_FLASH', '720p', 126.00),
  ('SEEDANCE_2_6_FLASH', '1080p', 256.20),
  ('GPTPROTO_SEEDANCE_FAST', '480p', 77.70),
  ('GPTPROTO_SEEDANCE_FAST', '720p', 168.00);

update ai_model_point_price_version v
join ai_model m on m.id = v.model_id
join (select distinct model_code from tmp_seedance_user_point_pricing) p on p.model_code = m.code
set v.effective_to = @seedance_user_price_effective
where v.status = 'PUBLISHED' and v.effective_to is null;

insert into ai_model_point_price_version
  (model_id, version_no, status, effective_from, published_at, created_at)
select m.id, coalesce(max(old.version_no), 0) + 1, 'PUBLISHED',
       @seedance_user_price_effective, @seedance_user_price_effective, @seedance_user_price_effective
from ai_model m
join (select distinct model_code from tmp_seedance_user_point_pricing) p on p.model_code = m.code
left join ai_model_point_price_version old on old.model_id = m.id
group by m.id;

insert into ai_model_point_price_component
  (price_version_id, metric, unit_size, point_rate, dimensions_json, dimensions_key, created_at)
select v.id, 'CALL', 1, 0, '{}', '', @seedance_user_price_effective
from ai_model_point_price_version v
join ai_model m on m.id = v.model_id
join (select distinct model_code from tmp_seedance_user_point_pricing) p on p.model_code = m.code
where v.status = 'PUBLISHED' and v.effective_from = @seedance_user_price_effective;

insert into ai_model_point_price_component
  (price_version_id, metric, unit_size, point_rate, dimensions_json, dimensions_key, created_at)
select v.id, 'VIDEO_SECOND', 1, p.point_rate,
       json_object('resolution', p.resolution), concat('resolution=', p.resolution),
       @seedance_user_price_effective
from ai_model_point_price_version v
join ai_model m on m.id = v.model_id
join tmp_seedance_user_point_pricing p on p.model_code = m.code
where v.status = 'PUBLISHED' and v.effective_from = @seedance_user_price_effective;

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select v.model_id, 'POINT', v.version_no
from ai_model_point_price_version v
join ai_model m on m.id = v.model_id
join (select distinct model_code from tmp_seedance_user_point_pricing) p on p.model_code = m.code
where v.status = 'PUBLISHED' and v.effective_from = @seedance_user_price_effective
on duplicate key update last_version_no = greatest(last_version_no, values(last_version_no));

drop temporary table tmp_seedance_user_point_pricing;

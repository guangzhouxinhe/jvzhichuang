set @seedance_price_effective = now();

create temporary table tmp_seedance_video_second_pricing (
  model_code varchar(64) not null,
  resolution varchar(16) not null,
  unit_price decimal(24,8) not null,
  point_rate decimal(24,8) not null,
  primary key (model_code, resolution)
);

insert into tmp_seedance_video_second_pricing (model_code, resolution, unit_price, point_rate) values
  ('SEEDANCE_2_0_MINI', '480p', 0.09, 18.90),
  ('SEEDANCE_2_0_MINI', '720p', 0.20, 42.00),
  ('SEEDANCE_2_0_FAST', '480p', 0.19, 39.90),
  ('SEEDANCE_2_0_FAST', '720p', 0.40, 84.00),
  ('SEEDANCE_2_0_STANDARD', '480p', 0.46, 96.60),
  ('SEEDANCE_2_0_STANDARD', '720p', 0.99, 207.90),
  ('SEEDANCE_2_0_STANDARD', '1080p', 2.48, 520.80),
  ('SEEDANCE_2_0_STANDARD', '4k', 5.05, 1060.50),
  ('SEEDANCE_2_5', '480p', 0.67, 140.70),
  ('SEEDANCE_2_5', '720p', 1.51, 317.10),
  ('SEEDANCE_2_5', '1080p', 3.74, 785.40),
  ('SEEDANCE_2_5', '4k', 6.03, 1266.30),
  ('SEEDANCE_2_0_FLASH', '480p', 0.44, 92.40),
  ('SEEDANCE_2_0_FLASH', '720p', 0.99, 207.90),
  ('SEEDANCE_2_6', '720p', 1.51, 317.10),
  ('SEEDANCE_2_6', '1080p', 3.74, 785.40),
  ('SEEDANCE_2_6', '4k', 6.03, 1266.30),
  ('SEEDANCE_2_6_FLASH', '480p', 0.24, 50.40),
  ('SEEDANCE_2_6_FLASH', '720p', 0.48, 100.80),
  ('SEEDANCE_2_6_FLASH', '1080p', 0.98, 205.80);

update ai_model_price_version v
join ai_model m on m.id = v.model_id
join (select distinct model_code from tmp_seedance_video_second_pricing) p on p.model_code = m.code
set v.effective_to = @seedance_price_effective
where v.status = 'PUBLISHED' and v.effective_to is null;

update ai_model_point_price_version v
join ai_model m on m.id = v.model_id
join (select distinct model_code from tmp_seedance_video_second_pricing) p on p.model_code = m.code
set v.effective_to = @seedance_price_effective
where v.status = 'PUBLISHED' and v.effective_to is null;

insert into ai_model_price_version
  (model_id, version_no, status, effective_from, published_at, created_at)
select m.id, coalesce(max(old.version_no), 0) + 1, 'PUBLISHED',
       @seedance_price_effective, @seedance_price_effective, @seedance_price_effective
from ai_model m
join (select distinct model_code from tmp_seedance_video_second_pricing) p on p.model_code = m.code
left join ai_model_price_version old on old.model_id = m.id
group by m.id;

insert into ai_model_point_price_version
  (model_id, version_no, status, effective_from, published_at, created_at)
select m.id, coalesce(max(old.version_no), 0) + 1, 'PUBLISHED',
       @seedance_price_effective, @seedance_price_effective, @seedance_price_effective
from ai_model m
join (select distinct model_code from tmp_seedance_video_second_pricing) p on p.model_code = m.code
left join ai_model_point_price_version old on old.model_id = m.id
group by m.id;

insert into ai_model_price_component
  (price_version_id, metric, unit_size, unit_price, currency, dimensions_json, dimensions_key, created_at)
select v.id, 'CALL', 1, 0, 'CNY', '{}', '', @seedance_price_effective
from ai_model_price_version v
join ai_model m on m.id = v.model_id
join (select distinct model_code from tmp_seedance_video_second_pricing) p on p.model_code = m.code
where v.status = 'PUBLISHED' and v.effective_from = @seedance_price_effective;

insert into ai_model_price_component
  (price_version_id, metric, unit_size, unit_price, currency, dimensions_json, dimensions_key, created_at)
select v.id, 'VIDEO_SECOND', 1, p.unit_price, 'CNY',
       json_object('resolution', p.resolution), concat('resolution=', p.resolution), @seedance_price_effective
from ai_model_price_version v
join ai_model m on m.id = v.model_id
join tmp_seedance_video_second_pricing p on p.model_code = m.code
where v.status = 'PUBLISHED' and v.effective_from = @seedance_price_effective;

insert into ai_model_point_price_component
  (price_version_id, metric, unit_size, point_rate, dimensions_json, dimensions_key, created_at)
select v.id, 'CALL', 1, 0, '{}', '', @seedance_price_effective
from ai_model_point_price_version v
join ai_model m on m.id = v.model_id
join (select distinct model_code from tmp_seedance_video_second_pricing) p on p.model_code = m.code
where v.status = 'PUBLISHED' and v.effective_from = @seedance_price_effective;

insert into ai_model_point_price_component
  (price_version_id, metric, unit_size, point_rate, dimensions_json, dimensions_key, created_at)
select v.id, 'VIDEO_SECOND', 1, p.point_rate,
       json_object('resolution', p.resolution), concat('resolution=', p.resolution), @seedance_price_effective
from ai_model_point_price_version v
join ai_model m on m.id = v.model_id
join tmp_seedance_video_second_pricing p on p.model_code = m.code
where v.status = 'PUBLISHED' and v.effective_from = @seedance_price_effective;

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select v.model_id, 'COST', v.version_no
from ai_model_price_version v
join ai_model m on m.id = v.model_id
join (select distinct model_code from tmp_seedance_video_second_pricing) p on p.model_code = m.code
where v.status = 'PUBLISHED' and v.effective_from = @seedance_price_effective
on duplicate key update last_version_no = greatest(last_version_no, values(last_version_no));

insert into ai_model_price_version_sequence (model_id, price_type, last_version_no)
select v.model_id, 'POINT', v.version_no
from ai_model_point_price_version v
join ai_model m on m.id = v.model_id
join (select distinct model_code from tmp_seedance_video_second_pricing) p on p.model_code = m.code
where v.status = 'PUBLISHED' and v.effective_from = @seedance_price_effective
on duplicate key update last_version_no = greatest(last_version_no, values(last_version_no));

drop temporary table tmp_seedance_video_second_pricing;

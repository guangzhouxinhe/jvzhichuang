-- Run inside a transaction after the adapter is deployed. Supply @sun_key as
-- an AiSecretCodec ciphertext from the verified GPTProto media credential.
-- Roll back by disabling only GPTPROTO_IMAGE and its model, preserving history.
insert into ai_provider
    (name,code,supported_types,default_base_url,recommended_models,description,status,created_at,updated_at)
values ('GPTProto（生图）','GPTPROTO_IMAGE','IMAGE','https://gptproto.com','gpt-image-2.5-sunburst',
        'GPTProto 原生异步生图','ENABLED',now(),now());
set @sun_provider=last_insert_id();
insert into ai_provider_config
    (provider_id,api_key_cipher,base_url,status,last_test_status,created_at,updated_at)
values (@sun_provider,@sun_key,'https://gptproto.com','ENABLED','UNTESTED',now(),now());
insert into ai_model
    (provider_id,code,name,model_code,service_type,description,status,is_default,sort,created_at,updated_at)
values (@sun_provider,'GPTPROTO_IMAGE_25_SUNBURST','GPT Image 2.5 Sunburst（GPTProto）',
        'gpt-image-2.5-sunburst','IMAGE','文生图、参考图生图；内部成本估值沿用 Flare','ENABLED',false,0,now(),now());
set @sun=last_insert_id();
insert into ai_model_capability (model_id,capability,status,created_at,updated_at)
values (@sun,'IMAGE_GENERATION','ENABLED',now(),now());
insert into ai_model_execution_quota (model_id,concurrency_limit,updated_at) values (@sun,10,now());

set @flare=(select id from ai_model where code='gpt-image-2.5-flare' and service_type='IMAGE');
insert into ai_model_point_price_version (model_id,version_no,status,effective_from,published_at,created_at)
values (@sun,1,'PUBLISHED',now(),now(),now());
set @points=last_insert_id();
insert into ai_model_point_price_component
    (price_version_id,metric,unit_size,point_rate,dimensions_json,dimensions_key,created_at)
select @points,c.metric,c.unit_size,c.point_rate,c.dimensions_json,c.dimensions_key,now()
from ai_model_point_price_component c join ai_model_point_price_version v on v.id=c.price_version_id
where v.model_id=@flare and v.status='PUBLISHED' and v.effective_from<=now() and v.effective_to is null;
insert into ai_model_price_version (model_id,version_no,status,effective_from,published_at,created_at)
values (@sun,1,'PUBLISHED',now(),now(),now());
set @cost=last_insert_id();
insert into ai_model_price_component
    (price_version_id,metric,unit_size,unit_price,currency,dimensions_json,dimensions_key,created_at)
select @cost,c.metric,c.unit_size,c.unit_price,c.currency,c.dimensions_json,c.dimensions_key,now()
from ai_model_price_component c join ai_model_price_version v on v.id=c.price_version_id
where v.model_id=@flare and v.status='PUBLISHED' and v.effective_from<=now() and v.effective_to is null;
insert into ai_model_price_version_sequence (model_id,price_type,last_version_no)
values (@sun,'COST',1),(@sun,'POINT',1);

-- A bad key or an unexpected price template must fail the transaction.
insert into ai_provider (code,name,supported_types,status,created_at,updated_at)
select 'GPTPROTO_IMAGE','invalid','IMAGE','DISABLED',now(),now()
where coalesce(length(@sun_key),0)<40
   or (select count(*) from ai_model_point_price_component where price_version_id=@points)<>3
   or (select count(*) from ai_model_point_price_component where price_version_id=@points and unit_size=1
       and ((metric='IMAGE' and point_rate=126) or (metric='INPUT_IMAGE' and point_rate=4.2)
            or (metric='CALL' and point_rate=0)))<>3
   or (select count(*) from ai_model_price_component where price_version_id=@cost)<>3;

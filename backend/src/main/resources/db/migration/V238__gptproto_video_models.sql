insert ignore into ai_provider
  (name, code, supported_types, default_base_url, recommended_models, description, status, created_at, updated_at)
values
  ('GPTProto', 'GPTPROTO', 'VIDEO', 'https://gptproto.com/api/v3',
   'Seedance 2.0 Fast,Seedance 2.0 Mini,HappyWan Prime',
   'GPTProto 文生视频；凭证由服务端环境变量配置', 'ENABLED', now(), now());

insert ignore into ai_provider_config
  (provider_id, api_key_cipher, base_url, extra_config, status, last_test_status, created_at, updated_at)
select id, null, default_base_url, null, 'ENABLED', 'UNTESTED', now(), now()
  from ai_provider where code = 'GPTPROTO';

insert ignore into ai_model
  (provider_id, code, name, model_code, service_type, description, status, is_default, sort, config_json, created_at, updated_at)
select p.id, m.code, m.name, m.model_code, 'VIDEO', 'GPTProto 纯文生视频', 'DISABLED', false, 1,
       json_object('videoGeneration', json_object(
         'duration', json_object('min', m.min_duration, 'max', m.max_duration, 'intelligent', false),
         'resolutions', case when m.code = 'GPTPROTO_HAPPYWAN_PRIME'
                              then json_array('1080p') else json_array('720p', '480p', '1080p') end,
         'image', json_object('maxCount', 0),
         'video', json_object('maxCount', 0),
         'audio', json_object('maxCount', 0))),
       now(), now()
  from ai_provider p
  cross join (
    select 'GPTPROTO_SEEDANCE_FAST' as code, 'Seedance 2.0 Fast（GPTProto）' as name,
           'dreamina-seedance-2-0-fast-260128' as model_code, 4 as min_duration, 15 as max_duration
    union all
    select 'GPTPROTO_SEEDANCE_MINI', 'Seedance 2.0 Mini（GPTProto）',
           'dreamina-seedance-2-0-mini-260615', 5, 5
    union all
    select 'GPTPROTO_HAPPYWAN_PRIME', 'HappyWan Prime（GPTProto）', 'happywan-prime', 5, 5
  ) m
 where p.code = 'GPTPROTO';

insert ignore into ai_model_capability
  (model_id, capability, status, config_json, created_at, updated_at)
select model.id, 'VIDEO_GENERATION', 'ENABLED', null, now(), now()
  from ai_model model join ai_provider p on p.id = model.provider_id
 where p.code = 'GPTPROTO'
   and model.code in ('GPTPROTO_SEEDANCE_FAST', 'GPTPROTO_SEEDANCE_MINI', 'GPTPROTO_HAPPYWAN_PRIME');

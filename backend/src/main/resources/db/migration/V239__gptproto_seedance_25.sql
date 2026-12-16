insert ignore into ai_model
  (provider_id, code, name, model_code, service_type, description, status, is_default, sort, config_json, created_at, updated_at)
select id, 'GPTPROTO_SEEDANCE_2_5', 'Seedance 2.5（GPTProto）', 'dreamina-seedance-2-5-260628',
       'VIDEO', 'GPTProto 纯文生视频', 'DISABLED', false, 1,
       json_object('videoGeneration', json_object(
         'duration', json_object('min', 4, 'max', 30, 'intelligent', false),
         'resolutions', json_array('720p', '480p', '1080p'),
         'image', json_object('maxCount', 0),
         'video', json_object('maxCount', 0),
         'audio', json_object('maxCount', 0))),
       now(), now()
  from ai_provider where code = 'GPTPROTO';

insert ignore into ai_model_capability
  (model_id, capability, status, config_json, created_at, updated_at)
select m.id, 'VIDEO_GENERATION', 'ENABLED', null, now(), now()
  from ai_model m join ai_provider p on p.id = m.provider_id
 where p.code = 'GPTPROTO' and m.code = 'GPTPROTO_SEEDANCE_2_5';

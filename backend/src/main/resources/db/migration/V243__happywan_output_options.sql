update ai_model m join ai_provider p on p.id=m.provider_id
   set m.config_json=json_set(m.config_json,
       '$.videoGeneration.duration.min',2,
       '$.videoGeneration.duration.max',45,
       '$.videoGeneration.duration.default',5,
       '$.videoGeneration.resolutions',json_array('1080p','720p','480p')),
       m.updated_at=now()
 where p.code='GPTPROTO' and m.code='GPTPROTO_HAPPYWAN_PRIME' and m.model_code='happywan-prime';

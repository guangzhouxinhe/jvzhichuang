-- V241 inherited the Seedance 2.0 Fast audio limits.
update ai_model m
  join ai_provider p on p.id = m.provider_id and p.code = 'GPTPROTO'
   set m.config_json = json_set(m.config_json,
       '$.videoGeneration.audio.maxCount', 10,
       '$.videoGeneration.audio.maxDurationSeconds', 30,
       '$.videoGeneration.audio.maxTotalDurationSeconds', 30),
       m.updated_at = now()
 where m.code = 'GPTPROTO_SEEDANCE_2_5';

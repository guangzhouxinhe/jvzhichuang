-- Replace only the visual reference limits inherited from Fast in V241.
update ai_model m
  join ai_provider p on p.id = m.provider_id and p.code = 'GPTPROTO'
   set m.config_json = json_set(m.config_json,
       '$.videoGeneration.image.maxCount', 30,
       '$.videoGeneration.video.maxCount', 10,
       '$.videoGeneration.video.maxDurationSeconds', 30,
       '$.videoGeneration.video.maxTotalDurationSeconds', 30),
       m.updated_at = now()
 where m.code = 'GPTPROTO_SEEDANCE_2_5';

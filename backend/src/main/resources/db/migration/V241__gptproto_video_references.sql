update ai_model m
  join ai_provider p on p.id=m.provider_id and p.code='GPTPROTO'
  join ai_model source_model on source_model.code='SEEDANCE_2_0_FAST'
   set m.config_json=json_set(m.config_json,
       '$.videoGeneration.image',json_extract(source_model.config_json,'$.videoGeneration.image'),
       '$.videoGeneration.video',json_extract(source_model.config_json,'$.videoGeneration.video'),
       '$.videoGeneration.audio',json_extract(source_model.config_json,'$.videoGeneration.audio'),
       '$.videoGeneration.image.minCount',0,
       '$.videoGeneration.video.maxCount',if(m.code='GPTPROTO_HAPPYWAN_PRIME',1,3)),
       m.description='GPTProto 文生、图生及多模态参考视频',m.updated_at=now()
 where m.code in ('GPTPROTO_SEEDANCE_FAST','GPTPROTO_SEEDANCE_MINI','GPTPROTO_SEEDANCE_2_5','GPTPROTO_HAPPYWAN_PRIME');

update ai_model set config_json=json_set(config_json,
    '$.videoGeneration.duration.min',4,'$.videoGeneration.duration.max',15)
 where code='GPTPROTO_SEEDANCE_MINI' and provider_id=(select id from ai_provider where code='GPTPROTO');

insert ignore into ai_model_execution_quota (model_id,concurrency_limit,updated_at)
select m.id,10,now() from ai_model m join ai_provider p on p.id=m.provider_id
 where p.code='GPTPROTO' and m.code in ('GPTPROTO_SEEDANCE_FAST','GPTPROTO_SEEDANCE_MINI',
                                        'GPTPROTO_SEEDANCE_2_5','GPTPROTO_HAPPYWAN_PRIME');

insert into ai_workflow_agent_tool(agent_id,tool_code,created_at)
select id,'search_voice_references',now() from ai_workflow_agent a
where code='short-drama-storyboard' and not exists
 (select 1 from ai_workflow_agent_tool t where t.agent_id=a.id and t.tool_code='search_voice_references');

update ai_workflow_agent
set revision=revision+1, max_steps=greatest(max_steps,14), updated_at=now(),
 system_prompt=concat(coalesce(system_prompt,''),
 ' [storyboard-voice-reference:v1] 可信上下文预加载后，可按需调用 search_voice_references 分页查询当前授权项目音频及系统音频。仅在明确指定音色时，将查询所得 resourceType/resourceId 与可信原文声音段 sourceSegmentId 写入对应分镜 voiceReferences 数组；不以镜头编号替代声音段ID，不编造ID或台词，不凭元数据声称已试听，不修改角色默认音色，无明确需求则省略并继承。最后必须成功调用 save_episode_storyboards。')
where code='short-drama-storyboard'
 and coalesce(system_prompt,'') not like '%[storyboard-voice-reference:v1]%';

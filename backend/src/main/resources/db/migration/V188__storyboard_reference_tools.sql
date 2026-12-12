insert into ai_workflow_agent_tool(agent_id,tool_code,created_at)
select id,'search_project_video_frames',now() from ai_workflow_agent a
where code='short-drama-storyboard' and not exists
 (select 1 from ai_workflow_agent_tool t where t.agent_id=a.id and t.tool_code='search_project_video_frames');

update ai_workflow_agent
set revision=revision+1, max_steps=greatest(max_steps,14), updated_at=now(),
 system_prompt=concat(coalesce(system_prompt,''),
 ' [storyboard-reference-tools:v1] 接口协议补充：原有只调用保存的限制改为可信上下文预加载后，可按需调用 search_project_video_frames。按 current/pageSize 分页，可筛选 episodeNo、shotNo、sourceVideoResultId；范围仅当前项目全部剧集的已有入库截图。将明确选定的 sourceId 写入对应分镜 videoFrameIds（最多9项、不可重复），无明确引用需求时省略。不编造ID，不凭元数据猜测截图内容，不自动截图或生成视频。最后必须成功调用 save_episode_storyboards。')
where code='short-drama-storyboard'
 and coalesce(system_prompt,'') not like '%[storyboard-reference-tools:v1]%';

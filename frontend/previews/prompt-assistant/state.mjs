export function makeCandidate(board, mode, target) {
  if (!Number.isInteger(target) || target < 4 || target > 15) throw new Error('目标时长须为 4 至 15 秒的整数');
  const duration = mode === '匹配时长' ? target : board.duration;
  const additions = {
    匹配时长: `节奏安排：整段 ${duration} 秒。开场建立人物关系占 30%，对白与动作占 40%，反应与收尾占 30%。保留原对白。`,
    调整运镜: '运镜调整：从肩后中近景缓慢推进，保持人物左右关系；对白结束后切对方反应近景，避免越轴。',
    增强氛围: '氛围调整：保留场景原有光源，压低环境杂音，加入轻微衣料摩擦声；质问后留出短暂停顿，不添加配乐。',
    精简纠错: '执行约束：各镜头只保留一个主要动作；人物位置、视线和道具持握关系连续，保留原始对白及素材引用。',
  };
  return { id: board.id, source: board.prompt, sourceDuration: board.duration, duration, prompt: `${board.prompt}\n\n${additions[mode]}`, mode };
}

export function applyCandidate(board, candidate, sync) {
  if (board.id !== candidate.id || board.prompt !== candidate.source || board.duration !== candidate.sourceDuration) throw new Error('分镜内容已变更，请重新生成候选');
  return { previous: { ...board }, board: { ...board, prompt: candidate.prompt, duration: sync ? candidate.duration : board.duration } };
}

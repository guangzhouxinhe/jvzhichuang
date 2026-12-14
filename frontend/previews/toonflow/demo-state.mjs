const sample = [
  { title: '人群中的她', script: '▲ 机场到达层\n林夏拉着行李走出到达口。陈舟站在立柱旁，看见她时收起手机。', prompt: '景别：中远景 → 中景。\n运镜：缓慢跟拍林夏进入画面，保留陈舟在右侧的视线。', duration: 8 },
  { title: '走廊重逢', script: '▲ 机场走廊\n陈舟：你回来了。\n林夏停下脚步，把行李立在身边。', prompt: '景别：双人中景。\n保持上一镜左右关系，先停顿一拍，再切到林夏的反应。', duration: 10 },
  { title: '最后一眼', script: '▲ 机场出口\n林夏：先回家吧。\n两人从出口并肩离开。', prompt: '景别：背面全景。\n固定镜头，窗边侧光，人物渐渐走远。', duration: 6 },
];

export const initialEpisodes = [
  { id: 1, title: '归来', summary: '林夏回到老家，两人在机场重逢。', shots: sample.map((shot, index) => ({ ...shot, id: index + 1 })) },
  { id: 2, title: '旧物', summary: '回到旧屋，一件遗落的物品让两人想起往事。', shots: [
    { id: 4, title: '推门', script: '▲ 老屋门口\n林夏轻轻推开门。', prompt: '缓慢推进，日光穿过门缝。', duration: 6 },
    { id: 5, title: '桌上的信', script: '▲ 老屋内\n桌面上压着一封未拆开的信。', prompt: '信封特写，环境光柔和。', duration: 7 },
  ] },
];

export function readLocal(key, fallback) {
  try { return JSON.parse(localStorage.getItem(`antv.toonflow.demo.v1.${key}`)) ?? fallback; }
  catch { return fallback; }
}

export function writeLocal(key, value) {
  localStorage.setItem(`antv.toonflow.demo.v1.${key}`, JSON.stringify(value));
}

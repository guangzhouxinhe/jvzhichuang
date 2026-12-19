export const media = (name: string) => `./media/${name}.webp`;
export const pad = (n: number) => String(n).padStart(2, '0');
export const time = (n: number) => `${pad(Math.floor(n / 60))}:${pad(n % 60)}`;
export const projects = ['夏日耳机广告', '品牌创意短片', '户外生活季', '春日饮品上新'];
export const modelOptions = [
  ['豆包 Seed', 'DeepSeek V3', 'Qwen Plus'],
  ['Seedream 4.5', 'GPT Image 2', 'Nano Banana'],
  ['Seedance 2.0', 'Seedance 2.0 Fast', 'Seedance 2.0 Mini'],
];
export const defaults = modelOptions.map(options => options[0]);
export const platforms = ['抖音','快手','哔哩哔哩 Bilibili','YouTube 油管','TikTok','西瓜视频','好看视频','微视','梨视频','A站 AcFun','知乎','绿洲','美拍','全民','虎牙','推特 X','Instagram (ins)','豆包','即梦 AI','视频号'];
export const views = ['正面', '侧面', '背面'];
export const colors = ['#fa7430', '#b994e7', '#9cdbad'];
const story = [
  ['海风入耳', '近景', '缓慢推进', '女孩侧脸迎着阳光，闭眼听歌，发丝随海风轻轻飘动。', '听见，夏天的风。'],
  ['轻触耳罩', '特写', '固定镜头', '指尖轻触耳机外侧，焦点落在耳罩细腻的磨砂质感上。', '轻轻一触，'],
  ['拥抱大海', '远景', '缓慢拉远', '女孩背向镜头，面朝大海张开双臂，浪花拍打礁石。', '世界安静下来。'],
  ['向风奔跑', '中景', '横向跟拍', '女孩沿着海岸线奔跑，转头微笑，阳光穿过飞扬的发丝。', '只剩我和音乐。'],
  ['海岸静物', '近景', '环绕', '耳机置于阳光下的礁石上，背景海浪虚化，海面细碎闪光。', ''],
  ['产品定格', '特写', '缓慢推进', '耳机悬浮于天蓝色背景前，柔光勾勒耳罩轮廓，最后定格。', '自在听，尽情享受。'],
];
const extras = [
  ['晨光花园 · 香氛大片', '香水瓶', '晨光穿过花枝，在香水瓶上留下流动的光影。'],
  ['去山野，找回呼吸', '冲锋衣', '徒步者站在山坡上，远处的云雾缓慢散开。'],
  ['一杯春天 · 抹茶拿铁', '抹茶拿铁', '牛奶缓缓注入茶汤，杯中漾起层叠的绿色纹理。'],
];

export type Sku = { name: string; images: string[]; color: string; description?: string };
export type Product = { id: number; name: string; description: string; skus: Sku[] };
export type Selection = { product: Product; variant: number };
export type Shot = {
  title: string; size: string; move: string; observation: string; prompt: string;
  line: string; sku: number; role: string; scene: string; end: number;
  source: string; result: '待生成' | '已完成' | '生成失败';
};
export type Task = {
  id: number; name: string; project: string; cover: string; date: string;
  stage: number; product: string; skus: Sku[]; shots: Shot[]; video?: string; cursor?: number;
  models?: string[]; platform?: string;
};

export function example(index = 0): Task {
  const extra = extras[index - 1];
  const stage = [1, 3, 2, 3][index];
  const cover = media(`s${extra ? index + 5 : 0}`);
  const shots: Shot[] = story.slice(0, extra ? 3 : 6).map(([title, size, move, text, line], i) => {
    const observation = extra ? extra[2] : text;
    return {
      title: extra ? ['环境开场', '细节呈现', '主体定格'][i] : title,
      size, move, observation, prompt: `${observation}${size}，${move}，自然光，电影质感。`,
      line: extra ? '' : line, sku: extra ? -1 : 1, role: '保留原角色', scene: '保留原场景',
      end: (i + 1) * (3 + index), source: extra ? cover : media(`s${i}`),
      result: stage !== 3 ? '待生成' : index === 3 && i === 1 ? '生成失败' : '已完成',
    };
  });
  return {
    id: index, name: extra?.[0] ?? '听见夏天 · 无线耳机', cover, stage,
    project: projects[index], product: extra?.[1] ?? '无线头戴式耳机',
    date: ['刚刚', '12 分钟前', '1 小时前', '昨天 18:25'][index], shots,
    skus: extra ? [] : ['日落橙', '雾霭紫', '薄荷绿'].map((name, i) => ({
      name, color: colors[i], images: views.map((_, v) => media(`v${6 + i * 3 + v}`)),
    })),
  };
}

export function catalog(): Product[] {
  const starter = example();
  return [
    { id: 1, name: starter.product, description: '轻量包耳设计，柔软耳垫贴合耳廓。适合通勤、海边慢跑和旅拍场景。', skus: starter.skus.map((s,i) =>
      ({ ...s, description: ['高饱和暖橙，哑光耳罩与同色头梁。','柔雾浅紫，适合浅色系穿搭。','清透薄荷绿，搭配白色运动服。'][i] })) },
    ...[
      ['晨光花园香水','蜜桃粉','透明玻璃瓶搭配金色喷头，清新花果香。','#f2a283'],
      ['山野卷口背包','向阳黄','卷口收纳设计，配黑色可调节肩带和前置拉链袋。','#fab721'],
      ['轻盈随行保温杯','开心果绿','柔和磨砂杯身，单侧握把，深绿滑盖。','#b5ce93'],
    ].map(([name,variant,description,color],i) => ({ id:i+2, name, description,
      skus:[{name:variant,color,images:views.map((_,j)=>media(`product${i*3+j}`))}] })),
  ];
}

export function status(task: Task) {
  if (task.stage < 3) return task.stage === 1 ? '待编辑' : '待替换';
  if (task.shots.some(s => s.result === '生成失败')) return '部分失败';
  return task.shots.every(s => s.result === '已完成') ? '已完成' : '待生成';
}

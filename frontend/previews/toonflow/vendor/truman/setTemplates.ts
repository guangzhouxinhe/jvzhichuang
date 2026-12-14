import { markMessages } from "@toonflow/i18n/vue";
import { builtinAssets } from "./assetLibrary";
import { catalogAssets } from "./assetCatalog";
import { getSceneLife } from "./lifeDocument";
import type { PerformanceTrack } from "./performanceDocument";
import { createOccupancy, measureAssetFootprint, rectFor, rectsOverlap, type Rect } from "./setDressing";
import { worldSizeLimits } from "./terrainModel";
import type { SceneAsset, SceneDocument } from "./sceneDocument";
type SceneView = SceneDocument["view"];

// ACT: 一键布景。新手在空场景直接点一套常见影视景，不接AI也能得到成套、朝向正确、有群演的景；
// 每一步复用AI的布景工具（layoutStreet/arrangeAssets/placeCrowd/createBrushPath），结果每件仍可单独编辑，
// 熟练用户可以接着改或让Agent在此基础上加工。

export type SetTemplateRun = (tool: string, args: Record<string, unknown>) => Promise<any>;
type Run = SetTemplateRun;
type Vec = { x: number; z: number };

/** floor：站台、舞台等平台面高度；给了就放在平台上，并用path模式沿线走（不依赖导航网格）。avoid=false：整块布景里走（布景占地覆盖整片，按占地避让就放不下人）。 */
type Walkers = { name: string; path: Vec[]; width: number; count: number; floor?: number; avoid?: boolean };

export type SetTemplate = {
  id: string;
  name: string;
  /** 题材分组，界面上按组排列。 */
  genre: "古装" | "民国" | "现代" | "奇幻";
  /** 以中心为原点的半宽、半深（米，含墙和群演），放置前检查是否出世界边界。 */
  half: [number, number];
  view: SceneView;
  build: (run: Run) => Promise<void>;
  /** 播放时沿这条线来回走动的路人：放胶囊人并给每人一条演绎路线，景一播就“活”起来。 */
  walkers?: Walkers | Walkers[];
  /** 播放时沿车道开过的车：build里用这个名字addAsset放好车，再按path直线开一趟（path含起点，path模式只走路线点之间的线）。 */
  drivers?: { name: string; path: Vec[]; speed?: number }[];
  /** 会挪步的背景群演（名字前缀）：只列聊天、闲逛的人；列阵士兵、卫兵、队伍、听众站定不动。 */
  milling?: string[];
};

const view = (position: [number, number, number], target: [number, number, number], fov = 50): SceneView => ({ position: { x: position[0], y: position[1], z: position[2] }, target: { x: target[0], y: target[1], z: target[2] }, fov });

export const setTemplates: SetTemplate[] = [];

// 模板坐标以原点为中心；平移到at时把各工具参数里的世界坐标一起挪过去（朝向、尺寸不变）。
const pointKeys = new Set(["center", "target", "position", "faceToward"]);
const pathKeys = new Set(["path", "points", "seatPoints"]);
function shift<T>(value: T, dx: number, dz: number): T {
  const move = (point: unknown) => point && typeof point === "object" && "x" in point && "z" in point ? { ...point, x: (point as Vec).x + dx, z: (point as Vec).z + dz } : point;
  return Object.fromEntries(Object.entries(value as Record<string, unknown>).map(([key, item]) => [key, pointKeys.has(key) ? move(item) : pathKeys.has(key) && Array.isArray(item) ? item.map(move) : item])) as T;
}

/** 用给定的工具执行器搭模板（Agent的布景工具和一键布景共用）；at为景的中心。返回路人路线所需的信息。 */
export async function runSetTemplate(template: SetTemplate, run: Run, at: Vec = { x: 0, z: 0 }, worldHalf = Infinity) {
  const [hx, hz] = template.half;
  if (Math.abs(at.x) + hx > worldHalf || Math.abs(at.z) + hz > worldHalf) throw new Error(`${template.name}占地约${hx * 2}×${hz * 2}米，放在(${at.x}, ${at.z})会超出世界边界（X/Z各±${worldHalf}米）；中心须在X ±${Math.max(0, worldHalf - hx)}、Z ±${Math.max(0, worldHalf - hz)}米以内`);
  const moved: Run = (tool, args) => run(tool, at.x || at.z ? shift(args, at.x, at.z) : args);
  await template.build(moved);
  return { view: { ...template.view, position: { ...template.view.position, x: template.view.position.x + at.x, z: template.view.position.z + at.z }, target: { ...template.view.target, x: template.view.target.x + at.x, z: template.view.target.z + at.z } } };
}

/**
 * 整套景的陈设（建筑、家具、墙、地面）打成一个集合：世界→资产里一点选中整套，好挪好删（一键布景和Agent共用）。
 * 人物和有动线的物体（开过的车）一律不进集合——同一集合里只有一条动线生效，群演以后要分别走位。
 */
export function groupSetObjects(template: SetTemplate, before: SceneDocument, after: SceneDocument, moving: ReadonlySet<string> = new Set()): SceneDocument {
  const existing = new Set(before.objects.map(object => object.id));
  const members = after.objects.filter(object => !existing.has(object.id) && !moving.has(object.id) && !/person/i.test(object.asset.shape ?? "")).map(object => object.id);
  if (!members.length) return after;
  const groups = after.objectGroups ?? [];
  let name = template.name;
  for (let index = 2; groups.some(group => group.name === name); index++) name = `${template.name} ${index}`;
  return { ...after, objectGroups: [...groups, { id: `set-${template.id}-${crypto.randomUUID().slice(0, 8)}`, name, objectIds: members }] };
}

/** 模板用到的素材都在内置目录里；调用方素材表没加载全时用它补齐。 */
export function getSetTemplateAssets(): SceneAsset[] { return [...builtinAssets, ...catalogAssets]; }

export function getWorldHalf(document: SceneDocument) { return (document.terrain?.size ?? worldSizeLimits.default) / 2; }

/** 在已有场景里给整套景找空地：从prefer附近按4米一圈往外找，整块占地不压任何可见物体、不出世界边界。 */
export function findSetTemplateSpot(template: SetTemplate, document: SceneDocument, prefer: Vec): Vec | undefined {
  const [hx, hz] = template.half, worldHalf = getWorldHalf(document);
  const limitX = worldHalf - hx, limitZ = worldHalf - hz;
  if (limitX < 0 || limitZ < 0) return;
  const rects: Rect[] = document.objects.filter(object => object.visible).map(object => {
    const footprint = measureAssetFootprint(object.asset);
    return footprint ? rectFor(footprint, object.position.x, object.position.z, object.rotation.y, object.scale.x, object.scale.z) : { x: object.position.x, z: object.position.z, hw: 0.5, hd: 0.5, angle: 0 };
  });
  const clamp = (value: number, limit: number) => Math.max(-limit, Math.min(limit, Math.round(value)));
  const start = { x: clamp(prefer.x, limitX), z: clamp(prefer.z, limitZ) };
  const free = (x: number, z: number) => Math.abs(x) <= limitX && Math.abs(z) <= limitZ && !rects.some(rect => rectsOverlap({ x, z, hw: hx + 0.5, hd: hz + 0.5, angle: 0 }, rect));
  const step = 4, rings = Math.ceil(worldHalf * 2 / step);
  for (let ring = 0; ring <= rings; ring++) {
    const candidates: Vec[] = [];
    for (let i = -ring; i <= ring; i++) for (let j = -ring; j <= ring; j++) if (Math.max(Math.abs(i), Math.abs(j)) === ring) candidates.push({ x: start.x + i * step, z: start.z + j * step });
    candidates.sort((a, b) => Math.hypot(a.x - prefer.x, a.z - prefer.z) - Math.hypot(b.x - prefer.x, b.z - prefer.z));
    const spot = candidates.find(point => free(point.x, point.z));
    if (spot) return spot;
  }
}

/** 搭一整套景：空场景时设好景的时间；已有场景时放在at处、保留原有物体和时间。保留地形、天气、机位等世界设置。 */
export async function buildSetTemplate(template: SetTemplate, base: SceneDocument, signal: AbortSignal, at: Vec = { x: 0, z: 0 }) {
  const assets = getSetTemplateAssets();
  const { createAiSceneDraft } = await import("./aiScene");
  const keepTime = base.objects.length > 0;
  const draft = createAiSceneDraft({ document: keepTime ? base : { ...base, objects: [], objectGroups: undefined }, assets, mode: "scene", readonlyCatalog: true });
  const tools = new Map(draft.tools.map(tool => [tool.name, tool]));
  const run: Run = async (name, args) => {
    signal.throwIfAborted();
    if (keepTime && name === "setTime") return {};
    const tool = tools.get(name);
    if (!tool) throw new Error(`布景工具不存在：${name}`);
    const result = await tool.execute(args, signal) as unknown;
    // 工具可能直接返回对象，也可能包在content文本里。
    const text = (result as { content?: { text?: string }[] })?.content?.[0]?.text;
    return text ? JSON.parse(text) : result;
  };
  // 默认日景，模板需要黄昏、夜戏时自己再设。
  await run("setTime", { hour: 10 });
  const { view } = await runSetTemplate(template, run, at, getWorldHalf(base));
  const tracks: PerformanceTrack[] = [];
  const groups = template.walkers ? Array.isArray(template.walkers) ? template.walkers : [template.walkers] : [];
  for (const group of groups) {
    const { name, width, count, floor, avoid } = group;
    const path = group.path.map(point => ({ x: point.x + at.x, z: point.z + at.z }));
    const before = new Set(draft.getResult().document.objects.map(object => object.id));
    await run("placeCrowd", { mode: "wander", path, width, count, groupSize: 1, name, ...(floor !== undefined ? { floor } : {}), ...(avoid === false ? { avoid } : {}) });
    const walkers = draft.getResult().document.objects.filter(object => !before.has(object.id));
    walkers.forEach((object, index) => tracks.push(walkerTrack(`${template.id}Walk${tracks.length + 1}`, object.id, object.position, path, index % 2 === 1, floor)));
  }
  // 背景群演挪步：站着的群演每三个挑一个，慢慢往旁边挪0.8到1.5米、停一会再挪回来，像实拍里背景演员换脚、侧身、让位；
  // 目标点压到桌椅墙体就换个方向，四个方向都不行就不动。最多20人，不抢主体的戏。
  {
    const built = draft.getResult().document;
    const moving = new Set(tracks.map(track => track.objectId));
    const occupancy = createOccupancy({ ...built, objects: built.objects.filter(object => !/person/i.test(object.asset.shape ?? "")) });
    const extras = built.objects.filter(object => object.asset.shape === "person" && !moving.has(object.id) && !base.objects.some(item => item.id === object.id) && (template.milling ?? []).some(prefix => object.name.startsWith(prefix)));
    let added = 0;
    for (const [index, person] of extras.entries()) {
      if (index % 3 !== 1 || added >= 20) continue;
      const distance = 0.8 + ((index * 0.6180339887) % 1) * 0.7;
      for (let turn = 0; turn < 4; turn++) {
        const angle = ((index * 97 + turn * 90) % 360) * Math.PI / 180;
        const x = person.position.x + Math.sin(angle) * distance, z = person.position.z + Math.cos(angle) * distance;
        if (occupancy.blocked({ x, z, hw: 0.3, hd: 0.3, angle: 0 })) continue;
        // 两个来回：慢慢挪过去、挪回原位、再换个方向挪一次（压到东西就还用原方向）、回原位；按0.5米/秒慢慢挪，两个来回约10秒。
        // 用path模式沿线直走：站在桌凳之间的群演往往不在导航网格上（网格在家具边会收缩一圈），ground模式连不上导航就一直不起步；path只走路线点之间，所以第一个点就是原位。
        const back = ((index * 97 + turn * 90 + 140) % 360) * Math.PI / 180;
        const bx = person.position.x + Math.sin(back) * distance * 0.7, bz = person.position.z + Math.cos(back) * distance * 0.7;
        const second = occupancy.blocked({ x: bx, z: bz, hw: 0.3, hd: 0.3, angle: 0 }) ? [x, z] : [bx, bz];
        const at = (px: number, pz: number) => [Math.round(px * 100) / 100, Math.round(person.position.y * 100) / 100, Math.round(pz * 100) / 100] as [number, number, number];
        const home = at(person.position.x, person.position.z);
        tracks.push({ id: `${template.id}Mill${++added}`, objectId: person.id, name: "群演挪步", points: [home, at(x, z), home, at(second[0]!, second[1]!), home], mode: "path", speed: 0.5 });
        break;
      }
    }
  }
  // 行车：模板里按名字放好的车，沿车道直线开一趟（path模式严格贴线走，不被导航网格卡住）。
  for (const [index, drive] of (template.drivers ?? []).entries()) {
    const car = draft.getResult().document.objects.find(object => object.name === drive.name);
    if (!car) continue;
    tracks.push({ id: `${template.id}Drive${index + 1}`, objectId: car.id, name: drive.name, points: drive.path.map(point => [Math.round((point.x + at.x) * 100) / 100, 0, Math.round((point.z + at.z) * 100) / 100] as [number, number, number]), mode: "path", speed: drive.speed ?? 7 });
  }
  signal.throwIfAborted();
  const built = draft.getResult().document;
  const document = groupSetObjects(template, base, built, new Set(tracks.map(track => track.objectId)));
  if (!tracks.length) return { ...document, view };
  const life = getSceneLife(base.life);
  // 时间轴整理：路人、挪步群演、行车各收进一个默认折叠的分组，时间轴上只露出几行，要改哪条再展开。
  const folders = [...(base.timeline?.folders ?? [])];
  for (const [kind, label] of [["Walk", "路人"], ["Mill", "群演挪步"], ["Drive", "行车"]] as const) {
    const items = tracks.filter(track => track.id.startsWith(`${template.id}${kind}`)).map(track => `track:${track.id}`);
    if (items.length) folders.push({ id: `${template.id}-${kind}-${crypto.randomUUID().slice(0, 6)}`, name: label, collapsed: true, items });
  }
  return { ...document, view, life: { ...life, enabled: true, tracks: [...(life.tracks ?? []), ...tracks] }, timeline: { ...base.timeline, folders: folders.slice(-32) } } as SceneDocument;
}

/** 路人沿街走一个来回（先去一头再走回另一头，约一两分钟，够一个镜头）：按他离中线的横向偏移平移整条线，单双号反向。 */
function walkerTrack(id: string, objectId: string, position: { x: number; z: number }, path: Vec[], reverse: boolean, floor?: number): PerformanceTrack {
  const [a, b] = [path[0]!, path[path.length - 1]!];
  const length = Math.hypot(b.x - a.x, b.z - a.z) || 1;
  const side = ((b.x - a.x) * (position.z - a.z) - (b.z - a.z) * (position.x - a.x)) / length;
  const normal = { x: -(b.z - a.z) / length, z: (b.x - a.x) / length };
  const points = (reverse ? [...path].reverse() : path).map(point => [Math.round((point.x + normal.x * side) * 100) / 100, floor ?? 0, Math.round((point.z + normal.z * side) * 100) / 100] as [number, number, number]);
  // 步速1.1到1.6米/秒，按id定下来（同一套景每次一样），人流快慢不一才像真的。
  const order = Number(id.match(/\d+$/)?.[0] ?? 0);
  const speed = Math.round((1.1 + ((order * 0.6180339887) % 1) * 0.5) * 100) / 100;
  return { id, objectId, name: "路人", points, mode: floor !== undefined ? "path" : "ground", speed };
}

// ACT: 按剧本挑景：先看场次标题（前三行里不带冒号的行，或“场景：…”），再看前十行动作说明，按地点关键词挑一套整套景；
// 街、巷这种古今都有的地点，按台词里的称呼（客官、公子、本官……）判断古装还是现代。夜里的古街用夜市。
const placeRules: [RegExp, string][] = [
  [/(酒店|宾馆|旅馆|客房)的?(走廊|过道|楼道)/, "hotelCorridor"], [/总裁|董事长|老板办公室|CEO/i, "ceoOffice"], [/酒店|宾馆|旅馆|套房/, "hotelRoom"], [/KTV|K歌|唱歌|唱K/i, "ktv"], [/包间|包厢|饭局|酒席|宴请|聚餐/, "privateDining"], [/卧室|睡房|床上|床边/, "bedroom"], [/厨房|灶台|做饭|炒菜/, "kitchen"], [/手术室|手术台|做手术|开刀/, "operatingRoom"], [/八十年代|七十年代|九十年代|筒子楼|年代剧/, "eightiesHome"],
  [/客房|上房|天字号|厢房/, "innRoom"], [/客栈|酒楼|酒肆|饭庄|驿站/, "inn"], [/喜堂|拜堂|拜天地|成亲|大婚/, "weddingHall"], [/灵堂|守灵|吊唁|丧事|出殡|灵柩|灵前/, "mourningHall"],
  [/书院|学堂|私塾|讲学|先生讲课/, "academy"], [/和室|榻榻米|日式|茶道/, "tatamiRoom"], [/御书房|御案|批奏折/, "imperialStudy"], [/书房|书斋|书案/, "study"], [/茶馆|说书|茶楼/, "teahouse"], [/药铺|医馆|药堂|郎中|抓药/, "apothecary"], [/理发|剃头|发廊|美发/, "barberShop"], [/后台|化妆间|戏班/, "backstage"], [/练功房|镖局|武馆|梅花桩|练武|比武/, "martialHall"], [/古墓|墓室|地宫|盗墓|陵墓|石棺/, "tomb"], [/督军|大帅|帅府|司令府/, "warlordParlor"], [/银行|钱庄|取钱|存钱|金库|营业厅/, "bankHall"], [/报馆|报社|编辑部|排字房|印刷厂/, "newspaperOffice"], [/舞厅|百乐门|舞池|歌女|夜总会/, "ballroom"], [/停车场|车库|地库/, "parkingGarage"], [/楼梯间|楼梯口|楼道|单元楼/, "stairwell"], [/演播室|直播间|播音|主播台|新闻台/, "newsStudio"], [/健身房|跑步机|健身|私教/, "gym"], [/指挥中心|指挥部|作战室|监控室|调度/, "commandCenter"], [/被翻|翻乱|现场勘查|案发现场|出租屋/, "ransackedRoom"], [/照相馆|拍照|合影|照相/, "photoStudio"], [/青楼|花楼|妓院|花厅|勾栏|花魁/, "brothelHall"], [/寝殿|寝宫|娘娘|贵妃|后妃|凤榻/, "consortChamber"], [/闺房|绣楼|梳妆/, "boudoir"], [/民国咖啡|旧上海咖啡|租界咖啡|咖啡厅.*民国|民国.*咖啡/, "minguoCafe"], [/民国|上海滩|公馆|洋房/, "shanghaiParlor"], [/夜市|灯会/, "nightMarket"], [/四合院|院子|府邸|宅院|庭院|府中|府上|后院/, "courtyard"],
  [/中军大帐|帅帐|大帐|帐中|议事|沙盘/, "warTent"], [/军营|营帐|营地|大营|校场/, "camp"], [/大殿|王座|宫殿|朝堂|金銮殿|皇宫|王宫/, "throneRoom"], [/会议室|开会|例会|董事会/, "meetingRoom"], [/办公室|公司|写字楼|工位/, "office"],
  [/报告厅|礼堂|会场|讲座|发布会|演讲/, "lectureHall"], [/公堂|衙门|升堂|县衙/, "yamen"], [/大牢|牢房|天牢|地牢|囚室|探监/, "prison"], [/审讯室|讯问室|询问室/, "interrogation"], [/警局|派出所|刑警队|警察局|专案组|公安局/, "policeOffice"], [/法庭|法院|庭审|开庭/, "courtroom"],
  [/客厅|家中|家里|公寓|住处|饭桌/, "livingRoom"], [/咖啡|奶茶店|甜品店|餐厅|饭店|西餐/, "cafe"], [/教室|课堂|班级|讲台/, "classroom"],
  [/教堂|婚礼|礼拜/, "church"], [/病房|病床|ICU/i, "ward"], [/医院|走廊|过道|诊室|急诊/, "hospitalCorridor"], [/便利店|超市|小卖部|商店|收银/, "convenienceStore"],
  [/酒吧|夜店|清吧|吧台/, "bar"], [/电梯/, "elevator"], [/地铁|站台|月台/, "subwayPlatform"], [/街道|马路|路口|街头|路边|人行道|十字路/, "modernStreet"],
];
const ancientCues = /客官|在下|大人|姑娘|公子|江湖|阁下|本官|陛下|娘娘|掌柜|小二|老爷|夫人|兄台|少侠/;
export function matchSetTemplate(script: string): SetTemplate | undefined {
  const lines = script.split(/\r?\n/).map(line => line.trim()).filter(Boolean);
  const heading = lines.slice(0, 3).filter(line => !/[：:]/.test(line) || /^(场景|场次)/.test(line)).join(" ");
  const actions = lines.slice(0, 10).filter(line => /^[（(【[]/.test(line) || !/[：:]/.test(line)).join(" ");
  const night = /夜|NIGHT/i.test(heading);
  for (const text of [heading, actions]) {
    if (!text) continue;
    const rule = placeRules.find(([pattern]) => pattern.test(text));
    if (rule) return setTemplates.find(template => template.id === rule[1]);
    if (/街|巷|集|市/.test(text)) return setTemplates.find(template => template.id === (ancientCues.test(script) ? night ? "nightMarket" : "ancientStreet" : "modernStreet"));
  }
  return undefined;
}

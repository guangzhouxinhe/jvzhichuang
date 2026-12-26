export const platforms: Record<string, string[]> = {
  抖音: ['douyin.com', 'iesdouyin.com'],
  快手: ['kuaishou.com', 'gifshow.com'],
  bilibili: ['bilibili.com', 'b23.tv'],
  YouTube: ['youtube.com', 'youtu.be'],
  TikTok: ['tiktok.com'],
  西瓜视频: ['ixigua.com'],
  好看视频: ['haokan.baidu.com'],
  微视: ['weishi.qq.com', 'weishi.com'],
  梨视频: ['pearvideo.com'],
  AcFun: ['acfun.cn'],
  知乎: ['zhihu.com'],
  绿洲: ['oasis.weibo.cn'],
  美拍: ['meipai.com'],
  全民小视频: ['quanmin.baidu.com'],
  虎牙: ['huya.com'],
  'X / 推特': ['twitter.com', 'x.com'],
  Instagram: ['instagram.com'],
  豆包: ['doubao.com'],
  即梦AI: ['jimeng.jianying.com'],
  视频号: ['channels.weixin.qq.com'],
};
export function identify(text: string) {
  const urls = text.match(/https?:\/\/[^\s，。！？<>]+/gi);
  if (urls?.length !== 1) return;
  try {
    const url = new URL(urls[0]);
    if (url.username || url.password || url.port || url.pathname === '/')
      return;
    return Object.keys(platforms).find((name) =>
      platforms[name].some(
        (host) => url.hostname === host || url.hostname.endsWith(`.${host}`),
      ),
    );
  } catch {
    return;
  }
}

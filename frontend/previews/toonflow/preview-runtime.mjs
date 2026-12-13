export { z } from 'zod';

export const isBrowserAsrSupported = () => false;
export const createBrowserAsr = () => { throw new Error('本地预览未启用语音输入'); };

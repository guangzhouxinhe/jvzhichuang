import { build } from 'esbuild';
import { createServer } from 'node:http';
import path from 'node:path';

const result = await build({ stdin: { contents: String.raw`
import React, { useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import MaterialPromptEditor from './src/pages/projects/production-workbench/MaterialPromptEditor';
import StoryboardPromptReferencePicker from './src/pages/projects/production-workbench/StoryboardPromptReferencePicker';
import './src/pages/projects/production-workbench/storyboard.css';
const initial = {version:3,nodes:[{type:'text',text:'镜头缓缓推进，林夏站在窗边。 '},{type:'duration',shotId:'s1',seconds:3},{type:'text',text:'\n'}, {type:'dialogue',shotId:'s1',kind:'DIALOGUE',speakerId:7,speakerName:'林夏',text:'这一次，我不会再错过。'},{type:'text',text:'\n窗外的光落在她的脸上。'}]};
function Preview() {
 const ref=useRef(null); const [doc,setDoc]=useState(initial);
 return <main><header><span>分镜创作</span><small>本地样式预览 · 模拟素材</small></header><section><h2>分镜 01</h2><div className="preview-toolbar"><span>视频提示词</span><button onClick={()=>ref.current.openReferences()}>引用</button></div><MaterialPromptEditor ref={ref} label="视频提示词" value="" document={doc} projectId={1} characters={[{id:7,name:'林夏'}]} referenceThumbnails={new Map()} onFocus={()=>{}} onBlur={()=>{}} onChange={(_,next)=>setDoc(next)} onCommit={(_,next)=>setDoc(next)} onContinue={()=>alert('预览不提交续写任务')} renderReferencePicker={(onSelect,onVoice)=><StoryboardPromptReferencePicker projectId={1} storyboardNo={1} characters={[{id:7,name:'林夏'}]} scenes={[]} props={[]} references={{IMAGE:[],VIDEO:[],AUDIO:[]}} onSelect={onSelect} onVoice={onVoice} onLoadVariants={async()=>{}} />} /></section></main>;
}
createRoot(document.getElementById('root')).render(<Preview />);
`, resolveDir: process.cwd(), loader: 'tsx' }, bundle: true, write: false, outdir: 'preview-output', jsx: 'automatic',
  define: { 'process.env.NODE_ENV': '"development"' }, alias: { '@': path.resolve('src') },
  plugins: [{ name: 'offline-api', setup(builder) {
    builder.onResolve({ filter: /^@umijs\/max$/ }, () => ({ path: 'api', namespace: 'preview' }));
    builder.onLoad({ filter: /.*/, namespace: 'preview' }, () => ({ contents: `
      export async function request(url) { return { success: true, data: url.includes('video-frames') ? {episodeNumbers:[1,2],items:{data:[],total:0,current:1,pageSize:20}} : url === '/api/system-audio' ? {data:[],total:0,current:1,pageSize:12} : null }; }
      export const history={push(){}};
      export const useModel=()=>({initialState:{currentUser:{access:'admin'}}});
    ` }));
  } }] });
const files = new Map(result.outputFiles.map(file => [`/${path.basename(file.path)}`, file.contents]));
const html = `<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="stylesheet" href="/stdin.css"><style>
*{box-sizing:border-box}body{margin:0;background:#f7f8fa;color:#242733;font:14px "Microsoft YaHei",sans-serif}main{max-width:1100px;margin:auto;padding:32px 20px}header{display:flex;justify-content:space-between;gap:16px;padding-bottom:24px;border-bottom:1px solid #e4e6ed;font-size:20px}small{font-size:12px;color:#737886}main>section{padding:24px 0}h2{font-size:16px;font-weight:600}.preview-toolbar{display:flex;align-items:center;justify-content:space-between;margin-bottom:8px}.preview-toolbar button{border:1px solid #e4e6ed;border-radius:4px;padding:5px 14px;background:white;cursor:pointer}.storyboard-prompt-editor{min-height:230px;padding:16px;background:#fff;border:1px solid #e4e6ed;border-radius:6px}
</style><body><div id="root"></div><script src="/stdin.js"></script></body></html>`;
createServer((req, res) => {
  const body = req.url === '/' ? html : files.get(req.url);
  res.setHeader('Content-Type', req.url.endsWith('.js') ? 'text/javascript' : req.url.endsWith('.css') ? 'text/css' : 'text/html');
  res.statusCode = body ? 200 : 404;
  res.end(body || 'Not found');
}).listen(Number(process.env.PORT || 5191), '127.0.0.1', () => console.log(`Reference UI preview: http://127.0.0.1:${process.env.PORT || 5191}`));

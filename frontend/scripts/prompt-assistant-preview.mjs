import { build } from 'esbuild';
import { createServer } from 'node:http';
import path from 'node:path';

const result = await build({ stdin: { contents: `
import React from 'react';
import { createRoot } from 'react-dom/client';
import { PromptAssistantProvider, usePromptAssistant } from './src/pages/projects/production-workbench/PromptAssistant';
function Workspace() {
 const open=usePromptAssistant();
 return <main style={{padding:24,maxWidth:1100}}><h2>分镜视频生成</h2><button onClick={()=>open({id:1,shotNo:1,source:'酒店化妆间，女主交出存折。',read:()=>({version:2,nodes:[{type:'text',text:'中景，女主将存折递给母亲，柔和日光。'}]}),apply:async()=>{}})}>AI 优化提示词</button><p>中景，女主将存折递给母亲，柔和日光。</p></main>;
}
createRoot(document.getElementById('root')).render(<PromptAssistantProvider projectId={1}><Workspace /></PromptAssistantProvider>);
`, resolveDir: process.cwd(), loader: 'tsx' }, bundle: true, write: false, outdir: 'preview-output', jsx: 'automatic',
  define: { 'process.env.NODE_ENV': '"development"' },
  alias: { '@': path.resolve('src') },
  plugins: [{ name: 'mock-api', setup(build) {
    build.onResolve({ filter: /^@umijs\/max$/ }, () => ({ path: 'api', namespace: 'preview' }));
    build.onLoad({ filter: /.*/, namespace: 'preview' }, () => ({ contents: `export async function request(url,options){return {data:options?.method==='POST'?{id:9}:url.endsWith('/9')?{status:'SUCCEEDED',candidate:'镜头缓慢推近，女主将存折递给母亲，柔和日光。'}:{models:[{id:1,name:'文本模型 A'},{id:2,name:'文本模型 B'}],defaultModelId:1,skills:[{code:'cinematic',name:'镜头语言优化',description:'优化镜头与动作衔接',revision:'1'}]}}}` }));
  } }] });
const files=new Map(result.outputFiles.map(file=>['/'+path.basename(file.path),file.contents]));
const html='<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="stylesheet" href="/stdin.css"><body style="margin:0;background:#f6f7fb;font-family:Arial,sans-serif"><div id="root"></div><script src="/stdin.js"></script></body></html>';
createServer((req,res)=>{ const body=req.url==='/'?html:files.get(req.url);res.setHeader('Content-Type',req.url.endsWith('.js')?'text/javascript':req.url.endsWith('.css')?'text/css':'text/html');res.end(body||'Not found'); }).listen(5187,'127.0.0.1',()=>console.log('Mock preview: http://127.0.0.1:5187'));

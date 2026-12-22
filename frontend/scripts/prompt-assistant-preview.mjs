import { build } from 'esbuild';
import { createServer } from 'node:http';
import path from 'node:path';

const result = await build({ stdin: { contents: `
import React from 'react';
import { createRoot } from 'react-dom/client';
import { PromptAssistantProvider, usePromptAssistant } from './src/pages/projects/production-workbench/PromptAssistant';
import MaterialPromptEditor from './src/pages/projects/production-workbench/MaterialPromptEditor';
import './src/pages/projects/production-workbench/storyboard.css';
function Workspace() {
 const open=usePromptAssistant();
 const editor=React.useRef(),selection=React.useRef(),current=React.useRef({version:3,nodes:[
   {type:'text',text:'镜头 1：中景，'}, {type:'mention',sourceType:'CHARACTER',mediaType:'IMAGE',sourceId:7,displayName:'女主'},
   {type:'text',text:'将存折递给母亲。\\n镜头 2：母亲低头。'}]});
 const [doc,setDoc]=React.useState(current.current);
 const change=next=>{current.current=next;setDoc(next)};
 return <main style={{padding:24,maxWidth:650}}><h2>分镜视频生成</h2>
 <button onMouseDown={()=>selection.current=editor.current.getSelection()}
 onClick={()=>open({id:1,shotNo:1,selection:selection.current,read:()=>current.current,apply:async next=>change(next)})}>AI 优化提示词</button>
 <MaterialPromptEditor ref={editor} label="分镜1视频提示词" document={doc} value="" referenceThumbnails={new Map()}
 renderReferencePicker={()=>null} onChange={(_,next)=>change(next)} onFocus={()=>{}} onBlur={()=>{}} onCommit={()=>{}} /></main>;
}
createRoot(document.getElementById('root')).render(<PromptAssistantProvider projectId={1}><Workspace /></PromptAssistantProvider>);
`, resolveDir: process.cwd(), loader: 'tsx' }, bundle: true, write: false, outdir: 'preview-output', jsx: 'automatic',
  define: { 'process.env.NODE_ENV': '"development"' },
  alias: { '@': path.resolve('src') },
  plugins: [{ name: 'mock-api', setup(build) {
    build.onResolve({ filter: /^@umijs\/max$/ }, () => ({ path: 'api', namespace: 'preview' }));
    build.onLoad({ filter: /.*/, namespace: 'preview' }, () => ({ resolveDir: process.cwd(), contents: `
      import { replacePromptRange, promptLength } from './src/pages/projects/production-workbench/prompt-assistant-document';
      export const useModel=()=>({});
      const history=[];
      export async function request(url,options){
        if(url.endsWith('/options'))return {data:{models:[{id:1,name:'文本模型 A'},{id:2,name:'文本模型 B'}],defaultModelId:1}};
        const data=options?.data, action=url.endsWith('/history');
        if(!data)return {data:action?history:{status:'SUCCEEDED',version:history[0]}};
        const parent=history.find(v=>v.id===data.parentId);
        const range=data.selection??(parent?{start:promptLength(data.document.nodes)-3,end:promptLength(data.document.nodes)-1}:{start:5,end:7});
        const text=parent?'垂眸':'推近';
        const version={...data,id:history.length+1,author:'测试成员',createdAt:'2026-12-22 10:00',
          kind:data.kind??'DRAFT',initial:parent?.initial??data.document,requirements:[...(parent?.requirements??[]),data.instruction],
          document:action?data.document:replacePromptRange(data.document,range,[{type:'text',text}]),
          ranges:action?[]:[{start:range.start,end:range.start+text.length}],notes:[],questions:[]};
        history.unshift(version);
        return {data:version};
      }` }));
  } }] });
const files=new Map(result.outputFiles.map(file=>['/'+path.basename(file.path),file.contents]));
const html='<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="stylesheet" href="/stdin.css"><body style="margin:0;background:#f6f7fb;font-family:Arial,sans-serif"><div id="root"></div><script src="/stdin.js"></script></body></html>';
createServer((req,res)=>{ const body=req.url==='/'?html:files.get(req.url);res.setHeader('Content-Type',req.url.endsWith('.js')?'text/javascript':req.url.endsWith('.css')?'text/css':'text/html');res.end(body||'Not found'); }).listen(5187,'127.0.0.1',()=>console.log('Mock preview: http://127.0.0.1:5187'));

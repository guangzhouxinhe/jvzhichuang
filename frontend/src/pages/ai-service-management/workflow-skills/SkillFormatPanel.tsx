import { request } from '@umijs/max';
import { useEffect, useState } from 'react';

type Issue = { code: string; message: string; line?: number; column?: number; insert?: string; beforeLine?: number; expected?: string; actual?: string };
type Check = { valid: boolean; canOrganize: boolean; issues: Issue[]; scope: string; templateRevision: string };
export async function checkSkill(tenant: number, code: string, expectedRevision: string, content: string, templateRevision?: string, signal?: AbortSignal) {
  const { data } = await request<{data: Check}>(`/api/tenants/${tenant}/workflow-skills/${encodeURIComponent(code)}/format-check`, {method: 'POST', data: {content, expectedRevision, templateRevision}, signal, skipErrorHandler: true});
  return data;
}
export default function SkillFormatPanel({tenant,code,revision,text,change,disabled}: {tenant:number;code:string;revision:string;text:string;change:(s:string)=>void;disabled:boolean}) {
  const [retry,setRetry]=useState(0);
  const [reply,setReply]=useState<{text:string;result?:Check}>();
  useEffect(()=>{
    const abort=new AbortController();
    const timer=setTimeout(async()=>{
      try {const result=await checkSkill(tenant,code,revision,text,undefined,abort.signal); if(!abort.signal.aborted)setReply({text,result});}
      catch {if(!abort.signal.aborted)setReply({text});}
    },400);
    return ()=>{clearTimeout(timer);abort.abort();};
  },[tenant,code,revision,text,retry]);
  if(!reply || reply.text!==text)return <p role="status">正在检查格式…</p>;
  const result=reply.result;
  if(!result)return <p role="status">未能检查格式。<button type="button" onClick={()=>{setReply(undefined);setRetry(retry+1);}}>重试</button></p>;
  return <section aria-label="格式检查"><p role="status">{result.valid?'符合模板格式':'需修复'} · {result.scope}</p>{result.issues.map(issue=><div key={`${issue.code}:${issue.message}`}>
    {issue.message} {issue.line && <button type="button" onClick={()=>{
      const editor=document.getElementById('content'); if(!(editor instanceof HTMLTextAreaElement))return;
      const end=text.startsWith('---\n')?text.indexOf('\n---\n',4):-1;
      const prefix=end<0?0:text.slice(0,end+5).split('\n').length-1+(text[end+5]==='\n'?1:0);
      const lines=editor.value.split('\n'); const pos=lines.slice(0,Math.max(0,issue.line!-1-prefix)).reduce((n,s)=>n+s.length+1,0)+(issue.column??1)-1;
      editor.focus();editor.setSelectionRange(pos,pos+1);
    }}>定位到第 {issue.line} 行</button>}
    {issue.insert && <button type="button" disabled={disabled} onClick={()=>{
      const lines=text.split('\n'); lines.splice(issue.beforeLine?issue.beforeLine-1:lines.length,0,'',issue.insert!,''); change(lines.join('\n'));
    }}>从系统模板补入此节</button>}
    {issue.expected && <details><summary>查看本节差异</summary><p>当前内容</p><pre>{issue.actual}</pre><p>系统原文</p><pre>{issue.expected}</pre></details>}
  </div>)}</section>;
}

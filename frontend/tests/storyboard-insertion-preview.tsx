import { useState } from 'react';
import { createRoot } from 'react-dom/client';
import { ConfigProvider } from 'antd';
import { appThemeToken } from '../config/theme';
import StoryboardInsertActions from '../src/pages/projects/production-workbench/StoryboardInsertActions';

function Preview() {
  const [result, setResult] = useState('');
  return <ConfigProvider theme={{ token: appThemeToken }}>
    <main style={{ padding: 16, background: '#f7f8fc', minHeight: '100vh' }}>
      <article style={{ border: '1px solid #e7e9f0', borderRadius: 6, background: 'white', overflow: 'hidden' }}>
        <header style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', padding: '12px 16px' }}>
          <span>分镜 9</span>
          <span style={{ display: 'flex', gap: 4 }}>
            <StoryboardInsertActions
              add={async (position) => { setResult(`ADD:${position}`); }}
              copy={async (position) => { setResult(`COPY:${position}`); }} />
          </span>
        </header>
        <div style={{ minHeight: 280, padding: 16, borderTop: '1px solid #edf0f5' }}>
          <output aria-label="操作结果">{result}</output>
        </div>
      </article>
    </main>
  </ConfigProvider>;
}
const root = document.getElementById('root');
if (root) createRoot(root).render(<Preview />);

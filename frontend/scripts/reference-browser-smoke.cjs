const express = require('express');
const path = require('node:path');
const http = require('node:http');
const fs = require('node:fs');
const { chromium } = require('playwright');

async function main() {
  const app = express();
  const root = path.resolve(__dirname, '../dist');
  const manual = process.env.REFERENCE_MANUAL === 'true';
  if (process.env.REFERENCE_BACKEND === 'true') app.use((req, res, next) => {
    if (!req.path.startsWith('/api/') && !req.path.startsWith('/materials/')) return next();
    const upstream = http.request({ hostname: '127.0.0.1', port: 8081, path: req.originalUrl,
      method: req.method, headers: { ...req.headers, host: '127.0.0.1:8081' } }, response => {
      for (const cookie of response.headers['set-cookie'] || []) {
        console.log('COOKIE_ATTRIBUTES', cookie.replace(/^[^;]+/, cookie.split('=')[0]));
      }
      res.writeHead(response.statusCode, response.headers);
      if (manual && req.method === 'PUT') console.log('MANUAL_SAVE_RESPONSE', req.path, response.statusCode);
      response.pipe(res);
    });
    upstream.on('error', () => res.status(502).end());
    req.pipe(upstream);
  });
  const servePage = (_req, res) => {
    if (!manual) return res.sendFile(path.join(root, 'index.html'));
    const probe = `<script>
      for (const type of ['compositionstart', 'compositionupdate', 'compositionend']) {
        document.addEventListener(type, event => {
          const editor = event.target.closest?.('[contenteditable="true"]');
          if (!editor) return;
          console.log('REFERENCE_NATIVE_IME_EVENT', JSON.stringify({
            type, data: event.data, trusted: event.isTrusted,
            tags: [...editor.querySelectorAll('[data-prompt-tool]')].map(tag => tag.dataset.promptTool)
          }));
        }, true);
      }
    </script>`;
    return res.type('html').send(fs.readFileSync(path.join(root, 'index.html'), 'utf8').replace('</head>', `${probe}</head>`));
  };
  if (manual) app.get(['/', '/index.html'], servePage);
  app.use(express.static(root));
  app.use((req, res) => {
    if (req.path.startsWith('/api/')) return res.status(401).json({ success: false });
    return servePage(req, res);
  });
  const server = app.listen(0, '127.0.0.1');
  await new Promise(resolve => server.once('listening', resolve));
  if (manual) {
    console.log('REFERENCE_MANUAL_READY', `http://127.0.0.1:${server.address().port}/user/login`);
    await new Promise(resolve => {
      const timer = setInterval(() => {
        if (!fs.existsSync(path.resolve(__dirname, '../../backend/target/stop-reference-preview'))) return;
        clearInterval(timer);
        resolve();
      }, 1000);
    });
    await new Promise(resolve => server.close(resolve));
    return;
  }
  let browser;
  try {
    browser = await chromium.launch({ channel: 'msedge', headless: process.env.REFERENCE_IME !== 'true', timeout: 20000 });
    const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
    page.setDefaultTimeout(15000);
    page.on('pageerror', error => console.log('PAGE_ERROR', error.message));
    page.on('console', message => {
      if (message.type() === 'error') console.log('BROWSER_ERROR', message.text().replace(/https?:\/\/[^\s"']+/g, '[URL]'));
    });
    page.on('response', async response => {
      const url = new URL(response.url());
      if (url.pathname.includes('/ai-image-results/') && response.status() >= 400)
        console.log('IMAGE_HTTP_ERROR', url.pathname, response.status());
      if (url.pathname.startsWith('/api/') && response.status() >= 400) {
        console.log('API_HTTP_ERROR', response.request().method(), url.pathname, response.status());
        const body = await response.json().catch(() => ({}));
        console.log('API_BUSINESS_ERROR', body.code, String(body.message || body.errorMessage || '').slice(0, 300));
      }
    });
    page.on('request', request => { if (request.method() === 'PUT') console.log('SAVE_REQUEST', request.url(), {
      csrfHeader: Boolean(request.headers()['x-xsrf-token']),
      csrfCookie: /XSRF-TOKEN=/.test(request.headers().cookie || ''),
    }); });
    page.on('requestfailed', request => {
      const url = new URL(request.url());
      console.log('REQUEST_FAILED', url.origin + url.pathname, request.failure()?.errorText);
    });
    const response = await page.goto(`http://127.0.0.1:${server.address().port}/user/login`, { waitUntil: 'domcontentloaded', timeout: 20000 });
    console.log('HTTP_STATUS', response.status());
    await page.locator('input').first().waitFor();
    console.log('BODY', await page.locator('body').innerText());
    await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-login-built.png') });
    if (process.env.REFERENCE_BACKEND === 'true') {
      await page.locator('input').nth(0).fill('13800000997');
      await page.locator('input[type="password"]').fill('PreviewOnly123');
      await page.getByRole('button', { name: /登\s*录/ }).click();
      await page.waitForURL(url => !url.pathname.includes('/user/login'));
      console.log('AFTER_LOGIN', page.url(), await page.locator('body').innerText());
      await page.goto(`http://127.0.0.1:${server.address().port}/projects/1/production-workbench/storyboard`);
      await page.locator('[contenteditable="true"]').first().waitFor();
      console.log('WORKBENCH', await page.locator('body').innerText());
      await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-workbench-built.png') });
      if (process.env.REFERENCE_VOICE_VARIANTS === 'true') {
        const editor = page.locator('[contenteditable="true"]').first();
        const tag = editor.locator('[data-prompt-tool]').filter({ hasText: 'Preview Speaker' });
        const configure = page.getByRole('button', { name: /分镜1Preview Speaker.*配置音色/ });
        const picker = page.getByLabel('分镜1角色1资产形态', { exact: true });
        await tag.filter({ hasText: '分镜音色：Preview Voice' }).waitFor();
        const identity = await tag.getAttribute('data-prompt-tool');
        const voiceErrors = [];
        let voiceReads = 0;
        page.on('request', request => {
          if (request.method() === 'GET' && request.url().includes('/voice-reference')) voiceReads++;
        });
        page.on('response', response => {
          if (response.url().includes('/voice-reference') && response.status() >= 400) voiceErrors.push(response.status());
        });
        const writes = [];
        const releases = [];
        await page.route('**/storyboards/1/asset-references', async route => {
          if (route.request().method() !== 'PUT') return route.continue();
          const index = writes.length;
          writes.push(route.request().postDataJSON());
          await new Promise(resolve => { releases[index] = resolve; });
          if (index === 2) await route.fulfill({ status: 503, contentType: 'application/json',
            body: JSON.stringify({ success: false, errorMessage: 'Controlled binding save failure' }) });
          else await route.continue();
        });
        const select = async name => {
          await picker.click();
          const popup = page.locator('.storyboard-asset-picker-popup').filter({ hasText: '选择角色及形态' });
          await popup.getByText(name, { exact: true }).click();
          await page.keyboard.press('Escape');
        };
        const nextWrite = () => page.waitForRequest(request => request.method() === 'PUT'
          && new URL(request.url()).pathname === '/api/projects/1/storyboards/1/asset-references');
        try {
          const started = nextWrite();
          await select('Second look');
          await started;
          await tag.filter({ hasText: '音色待绑定保存' }).waitFor();
          if (!await configure.isDisabled() || voiceReads) throw new Error('Pending variant queried or enabled voice');
          await select('First look');
          await tag.filter({ hasText: '音色待绑定保存' }).waitFor();
          if (writes.length !== 1 || voiceReads || !await configure.isDisabled())
            throw new Error('Queued variant bypassed binding save serialization');
          const secondStarted = nextWrite();
          releases[0]();
          await secondStarted;
          await tag.filter({ hasText: '音色待绑定保存' }).waitFor();
          if (voiceReads || !await configure.isDisabled()) throw new Error('Older save exposed a newer unconfirmed voice');
          releases[1]();
          await tag.filter({ hasText: '分镜音色：Preview Voice' }).waitFor();
          if (!await configure.isEnabled()) throw new Error('Saved voice configuration remained disabled');
          const beforeFailureReads = voiceReads;
          const failing = nextWrite();
          await select('Second look');
          await failing;
          await tag.filter({ hasText: '音色待绑定保存' }).waitFor();
          if (voiceReads !== beforeFailureReads || !await configure.isDisabled()) throw new Error('Failed-write candidate queried prematurely');
          releases[2]();
          await page.getByText('素材引用保存失败', { exact: true }).waitFor();
          await tag.filter({ hasText: '分镜音色：Preview Voice' }).waitFor();
          if (!await configure.isEnabled() || await tag.getAttribute('data-prompt-tool') !== identity || voiceErrors.length)
            throw new Error('Binding rollback lost effective voice or node identity');
          await page.reload();
          await tag.filter({ hasText: '分镜音色：Preview Voice' }).waitFor();
          if (await tag.getAttribute('data-prompt-tool') !== identity || voiceErrors.length)
            throw new Error('Reload changed inherited voice identity');
          for (const [name, label] of [['Second look', '音色未配置'], ['First look', '分镜音色：Preview Voice']]) {
            const index = writes.length;
            const started = nextWrite();
            await select(name);
            await started;
            await tag.filter({ hasText: '音色待绑定保存' }).waitFor();
            releases[index]();
            await tag.filter({ hasText: label }).waitFor();
            if (!await configure.isEnabled()) throw new Error('Completed variant save left voice disabled');
            await page.reload();
            await tag.filter({ hasText: label }).waitFor();
            if (await tag.getAttribute('data-prompt-tool') !== identity || voiceErrors.length)
              throw new Error('Successful variant change rewrote the inherited node or failed voice lookup');
          }
          console.log('VOICE_VARIANT_QUEUED_SAVE_FAILURE_ROLLBACK_RELOAD_PASSED', { writes: writes.length, voiceErrors });
          await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-voice-variant.png'), animations: 'disabled' });
        } finally {
          for (const release of releases) release();
        }
        return;
      }
      if (process.env.REFERENCE_IME === 'true') {
        const editor = page.locator('[contenteditable="true"]').first();
        await page.getByRole('button', { name: '添加提示词引用', exact: true }).click();
        await page.getByRole('tab', { name: '工具', exact: true }).click();
        await page.getByRole('button', { name: '添加镜头时长', exact: true }).click();
        await page.getByLabel('镜头时长（秒）', { exact: true }).fill('2.5');
        const initialSave = page.waitForResponse(response => response.request().method() === 'PUT'
          && new URL(response.url()).pathname === '/api/projects/1/storyboards/1');
        await page.getByRole('button', { name: '确定', exact: true }).click();
        if (!(await initialSave).ok()) throw new Error('IME setup save failed');
        const tag = editor.locator('[data-prompt-tool]');
        const identity = await tag.getAttribute('data-prompt-tool');
        await editor.evaluate(element => {
          window.referenceImeEvents = [];
          for (const type of ['compositionstart', 'compositionupdate', 'compositionend']) {
            element.addEventListener(type, event => window.referenceImeEvents.push({ type, data: event.data, trusted: event.isTrusted }));
          }
        });
        await editor.scrollIntoViewIfNeeded();
        console.log('REFERENCE_NATIVE_IME_READY', page.url());
        const [, saved] = await Promise.all([
          page.waitForFunction(() => window.referenceImeEvents.some(event => event.type === 'compositionend'
            && event.trusted && event.data.includes('你好')), undefined, { timeout: 240000 }),
          page.waitForResponse(response => response.request().method() === 'PUT'
            && new URL(response.url()).pathname === '/api/projects/1/storyboards/1'
            && response.request().postDataJSON().promptDocument?.nodes.some(node => node.type === 'text' && node.text.includes('你好')),
          { timeout: 240000 }),
        ]);
        if (!saved.ok()) throw new Error('Native IME text save failed');
        console.log('NATIVE_IME_EVENTS', await page.evaluate(() => window.referenceImeEvents));
        await page.reload();
        await editor.waitFor();
        if (!(await editor.innerText()).includes('你好') || await tag.getAttribute('data-prompt-tool') !== identity)
          throw new Error('Native IME save/reload lost text or duration identity');
        await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-native-ime.png'), animations: 'disabled' });
        console.log('NATIVE_WINDOWS_IME_COMPOSITION_SAVE_RELOAD_PASSED');
        return;
      }
      if (process.env.REFERENCE_LAYOUT === 'true') {
        await page.getByRole('button', { name: '生成分镜1视频', exact: true }).click({ trial: true });
        for (const width of [1440, 1280, 1024, 768, 390, 375]) {
          await page.setViewportSize({ width, height: 900 });
          const panel = page.locator('.storyboard-prompt-panel').first();
          await panel.scrollIntoViewIfNeeded();
          const failures = await panel.evaluate(panel => {
            const failures = [];
            for (const selector of ['.storyboard-composer-toolbar', '.storyboard-composer-footer', '.storyboard-composer-actions']) {
              const parent = panel.querySelector(selector);
              const bounds = parent.getBoundingClientRect();
              for (const child of parent.children) {
                if (!child.getClientRects().length) continue;
                const rect = child.getBoundingClientRect();
                if (rect.left < bounds.left - 1 || rect.right > bounds.right + 1
                  || rect.top < bounds.top - 1 || rect.bottom > bounds.bottom + 1)
                  failures.push(`${selector}: ${child.getAttribute('aria-label') || child.textContent}`);
              }
            }
            const title = panel.querySelector('.storyboard-composer-title');
            const range = document.createRange();
            range.selectNodeContents(title);
            if (range.getClientRects().length !== 1) failures.push('Prompt title wraps vertically');
            if (document.documentElement.scrollWidth > window.innerWidth) {
              failures.push(`Document width ${document.documentElement.scrollWidth} exceeds ${window.innerWidth}`);
              for (const element of document.body.querySelectorAll('*')) {
                const rect = element.getBoundingClientRect();
                if (rect.width && rect.right > window.innerWidth + 1)
                  failures.push(`${element.tagName}.${element.className}: right=${rect.right}`);
              }
            }
            return failures;
          });
          await page.screenshot({ path: path.resolve(__dirname, `../../.temp/reference-layout-${width}.png`), animations: 'disabled' });
          if (failures.length) throw new Error(`Composer layout at ${width}px: ${failures.join('; ')}`);
          await page.getByRole('button', { name: '分镜1视频参数', exact: true }).click();
          await page.getByRole('spinbutton', { name: '分镜1视频时长', exact: true }).waitFor();
          await page.getByRole('button', { name: '分镜1视频参数', exact: true }).click();
          await page.getByRole('spinbutton', { name: '分镜1视频时长', exact: true }).waitFor({ state: 'hidden' });
          await page.getByRole('button', { name: '生成分镜1视频', exact: true }).click({ trial: true });
        }
        console.log('COMPOSER_LAYOUT_TITLE_PARAMETERS_ACTIONS_ALL_VIEWPORTS_PASSED');
        return;
      }
      let breakdownRequests = 0;
      page.on('request', request => {
        if (request.method() === 'POST' && request.url().endsWith('/storyboards/ai-breakdown')) breakdownRequests++;
      });
      for (const width of [1440, 390]) {
        await page.setViewportSize({ width, height: 900 });
        await page.getByRole('button', { name: '重生本集分镜提示词', exact: true }).click();
        const confirmation = page.getByRole('dialog').filter({ hasText: '重新解析第1集分镜？' });
        await confirmation.waitFor();
        await confirmation.getByRole('button', { name: /取\s*消/ }).click({ trial: true });
        if (!(await confirmation.innerText()).includes('已保存的人工提示词修改会保留'))
          throw new Error('Reparse confirmation omits manual preservation scope');
        const bounds = await confirmation.boundingBox();
        if (!bounds || bounds.x < 0 || bounds.x + bounds.width > width)
          throw new Error('Reparse confirmation exceeds viewport');
        await page.screenshot({ path: path.resolve(__dirname, `../../.temp/reference-reparse-${width}.png`), animations: 'disabled' });
        await confirmation.getByRole('button', { name: /取\s*消/ }).click();
        await confirmation.waitFor({ state: 'hidden' });
      }
      if (breakdownRequests) throw new Error('Cancelled reparse submitted a generation request');
      await page.setViewportSize({ width: 1440, height: 1000 });
      console.log('REPARSE_CONFIRMATION_DESKTOP_MOBILE_CANCEL_PASSED');
      if (process.env.REFERENCE_CONFIRM_ONLY === 'true') return;
      if (process.env.REFERENCE_STANDALONE_VOICE === 'true') {
        let defaultWrites = 0;
        const voiceErrors = [];
        page.on('response', response => {
          if (response.url().includes('/voice-reference') && response.status() >= 400) voiceErrors.push(response.status());
        });
        page.on('request', request => {
          if (['PUT', 'DELETE'].includes(request.method()) && request.url().includes('/voice-reference')) defaultWrites++;
        });
        const editor = page.locator('[contenteditable="true"]').first();
        const tag = page.getByRole('button', { name: /编辑音色.*Preview Speaker/ });
        const saved = () => page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().endsWith('/storyboards/1'));
        const confirm = async () => {
          const saving = saved();
          await page.getByRole('button', { name: '确定', exact: true }).click();
          const response = await saving;
          if (!response.ok()) throw new Error('Standalone voice save failed');
          const nodes = response.request().postDataJSON().promptDocument.nodes;
          const voice = nodes.find(node => node.type === 'voice');
          if (voice?.speakerId !== 9301 || 'shotId' in voice || 'text' in voice || 'kind' in voice
            || nodes.some(node => node.type === 'dialogue')) throw new Error('Standalone voice created fictional speech or shot');
          return voice;
        };
        await page.getByRole('button', { name: '添加提示词引用', exact: true }).click();
        await page.getByRole('tab', { name: '素材', exact: true }).click();
        await page.getByRole('tab', { name: '角色音色', exact: true }).click();
        const role = page.getByRole('combobox', { name: '音色对应角色', exact: true });
        await role.fill('Preview');
        await page.getByTitle('Preview Speaker', { exact: true }).click();
        await page.getByText('音色未配置', { exact: true }).waitFor();
        await page.getByRole('button', { name: '引用角色音色', exact: true }).click();
        if (await page.getByLabel('台词内容', { exact: true }).count()) throw new Error('Standalone form includes dialogue');
        const inherited = await confirm();
        if (inherited.voiceMode !== 'INHERIT' || inherited.voice) throw new Error('Unconfigured voice fabricated a resource');
        await page.reload();
        await tag.filter({ hasText: '音色未配置' }).waitFor();
        await tag.click();
        await page.getByRole('button', { name: '选择音色', exact: true }).click();
        const dialog = page.getByRole('dialog');
        await dialog.getByRole('button', { name: '试听Preview Voice', exact: true }).click();
        await page.waitForFunction(() => {
          const audio = document.querySelector('audio');
          return audio && audio.readyState >= 2 && audio.currentTime > 0 && !audio.error;
        });
        await dialog.getByRole('radio', { name: /Preview Voice/ }).check();
        await dialog.locator('button[aria-label="选择音色"]').click();
        const explicit = await confirm();
        if (explicit.voiceMode !== 'EXPLICIT' || explicit.voice.resourceType !== 'SYSTEM_AUDIO_ASSET'
          || explicit.voice.resourceId !== 9302) throw new Error('Standalone voice lost its selected identity');
        await page.reload();
        await tag.filter({ hasText: 'Preview Voice' }).waitFor();
        const auditionCurrent = async () => {
          const before = await tag.getAttribute('data-prompt-tool');
          const writes = defaultWrites;
          await tag.click();
          const form = page.getByRole('dialog', { name: '编辑角色音色', exact: true });
          const player = form.getByLabel('试听Preview Voice', { exact: true });
          const playingElement = await player.elementHandle();
          await player.focus();
          await page.keyboard.press('Space');
          await page.waitForFunction(() => {
            const audio = document.querySelector('.storyboard-tool-form audio');
            return audio && audio.readyState >= 2 && audio.currentTime > 0 && !audio.error && !audio.paused;
          });
          await page.setViewportSize({ width: 375, height: 900 });
          await player.scrollIntoViewIfNeeded();
          const bounds = await player.boundingBox();
          if (!bounds || bounds.x < 0 || bounds.x + bounds.width > 375) throw new Error('Current voice player exceeds viewport');
          await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-current-voice-375.png'), animations: 'disabled' });
          await form.getByRole('button', { name: '取消', exact: true }).click();
          if (!playingElement || !await playingElement.evaluate(audio => audio.paused))
            throw new Error('Closed voice editor left audio playing');
          if (await page.locator('.storyboard-tool-form audio').count() || defaultWrites !== writes
            || await tag.getAttribute('data-prompt-tool') !== before) throw new Error('Audition changed reference or remained mounted');
          await page.setViewportSize({ width: 1440, height: 1000 });
        };
        await auditionCurrent();
        for (const width of [1440, 390, 375]) {
          await page.setViewportSize({ width, height: 900 });
          await tag.scrollIntoViewIfNeeded();
          const bounds = await tag.boundingBox();
          if (!bounds || bounds.x < 0 || bounds.x + bounds.width > width) throw new Error('Standalone voice exceeds viewport');
          await page.screenshot({ path: path.resolve(__dirname, `../../.temp/reference-standalone-voice-${width}.png`), animations: 'disabled' });
        }
        await page.setViewportSize({ width: 1440, height: 1000 });
        await page.getByRole('button', { name: '添加提示词引用', exact: true }).click();
        await page.getByRole('tab', { name: '素材', exact: true }).click();
        await page.getByRole('tab', { name: '角色音色', exact: true }).click();
        await role.fill('Preview');
        await page.getByTitle('Preview Speaker', { exact: true }).click();
        await page.getByText('本分镜指定音色：Preview Voice', { exact: true }).waitFor();
        await page.keyboard.press('Escape');
        await tag.click();
        await page.getByLabel('音色模式', { exact: true }).selectOption('NONE');
        const cancelled = await confirm();
        if (cancelled.voiceMode !== 'NONE' || cancelled.voice) throw new Error('Cancellation retained an audio resource');
        await page.reload();
        await tag.filter({ hasText: '无参考音色' }).waitFor();
        const original = await tag.getAttribute('data-prompt-tool');
        await editor.focus();
        await page.keyboard.press('Control+End');
        await page.keyboard.press('Backspace');
        if (await tag.count()) throw new Error('Standalone voice could not be deleted');
        await page.keyboard.press('Control+z');
        if (await tag.getAttribute('data-prompt-tool') !== original) throw new Error('Undo lost standalone voice identity');
        const restored = saved();
        await editor.blur();
        if (!(await restored).ok()) throw new Error('Standalone undo save failed');
        await page.reload();
        await tag.waitFor();
        if (await tag.getAttribute('data-prompt-tool') !== original || defaultWrites)
          throw new Error('Standalone reload changed identity or global voice defaults');
        console.log('STANDALONE_VOICE_PICKER_AUDITION_SAVE_RELOAD_NONE_DELETE_UNDO_PASSED');
        await tag.click();
        await page.getByLabel('音色模式', { exact: true }).selectOption('INHERIT');
        await confirm();
        await tag.filter({ hasText: '音色未配置' }).waitFor();
        const bound = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().includes('/storyboards/1/asset-references'));
        await page.getByRole('button', { name: '添加分镜1角色', exact: true }).click();
        if (!(await bound).ok()) throw new Error('Test role binding failed');
        const configure = page.getByRole('button', { name: /分镜1Preview Speaker.*配置音色/ });
        await configure.click();
        await page.getByRole('dialog').getByRole('radio', { name: /Preview Voice/ }).check();
        const voiceWrite = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().includes('/voice-reference'));
        await page.getByRole('dialog').getByRole('button', { name: '应用音色', exact: true }).click();
        if (!(await voiceWrite).ok()) throw new Error('Storyboard voice configuration failed');
        await tag.filter({ hasText: '分镜音色：Preview Voice' }).waitFor();
        if (JSON.parse(await tag.getAttribute('data-prompt-tool')).voiceMode !== 'INHERIT')
          throw new Error('Voice refresh overwrote inherited node');
        await auditionCurrent();
        await configure.click();
        const reset = page.waitForResponse(response => response.request().method() === 'DELETE'
          && response.url().includes('/voice-reference'));
        await page.getByRole('dialog').getByRole('button', { name: '恢复角色默认音色', exact: true }).click();
        if (!(await reset).ok()) throw new Error('Storyboard voice reset failed');
        await tag.filter({ hasText: '音色未配置' }).waitFor();
        await page.keyboard.press('Escape');
        if (defaultWrites !== 2) throw new Error('Voice configuration submitted unexpected writes');
        if (voiceErrors.length) throw new Error(`Voice configuration had HTTP errors: ${voiceErrors}`);
        console.log('STANDALONE_VOICE_LIVE_OVERRIDE_AND_RESET_REFRESH_PASSED');
        console.log('CURRENT_EXPLICIT_AND_INHERITED_VOICE_AUDITION_PASSED');
        const inheritedNode = await tag.getAttribute('data-prompt-tool');
        await page.goto(new URL('/projects/1/production-workbench/settings', page.url()).href);
        await page.getByRole('button', { name: '配置Preview Speaker音色', exact: true }).click();
        const settingsVoice = page.getByRole('dialog');
        await settingsVoice.getByRole('radio', { name: /Preview Voice/ }).check();
        const defaultSave = page.waitForResponse(response => response.request().method() === 'PUT'
          && new URL(response.url()).pathname === '/api/projects/1/characters/9301/voice-reference');
        await settingsVoice.getByRole('button', { name: '应用音色', exact: true }).click();
        if (!(await defaultSave).ok()) throw new Error('Global character voice save failed');
        await page.goto(new URL('/projects/1/production-workbench/storyboard', page.url()).href);
        await tag.filter({ hasText: '继承音色：Preview Voice' }).waitFor();
        if (await tag.getAttribute('data-prompt-tool') !== inheritedNode)
          throw new Error('Changing global default rewrote the inherited node');
        await auditionCurrent();
        if (defaultWrites !== 3 || voiceErrors.length) throw new Error('Global default flow had unexpected writes or voice errors');
        console.log('SETTINGS_DEFAULT_VOICE_RETURN_AND_AUDITION_PASSED');
        return;
      }
      if (process.env.REFERENCE_PRESERVATION === 'true') {
        // Use the fixture's completed execution; result reads still use the real API.
        await page.route('**/api/projects/1/storyboards/ai-breakdown', route => route.fulfill({
          status: 200, contentType: 'application/json',
          body: JSON.stringify({ success: true, data: { id: 9501, status: 'SUCCEEDED' } }),
        }));
        for (const width of [1440, 390]) {
          await page.setViewportSize({ width, height: 900 });
          await page.getByRole('button', { name: '重生本集分镜提示词', exact: true }).click();
          const confirmation = page.getByRole('dialog').filter({ hasText: '重新解析第1集分镜？' });
          const resultResponse = page.waitForResponse(response =>
            new URL(response.url()).pathname === '/api/projects/1/storyboard-generations/9501/result');
          await confirmation.getByRole('button', { name: '保留人工修改并解析', exact: true }).click();
          const estimate = page.getByRole('dialog').filter({ hasText: '积分消耗预估' });
          await estimate.getByRole('button', { name: '确认消耗并继续' }).click();
          const result = await resultResponse;
          const body = await result.json();
          if (!result.ok() || body.data?.preservedStoryboardCount !== 2)
            throw new Error('Preservation summary did not use the saved execution output');
          const feedback = page.getByText('第1集分镜已生成，保留 2 个人工修改分镜', { exact: true });
          await feedback.waitFor();
          const bounds = await feedback.boundingBox();
          if (!bounds || bounds.x < 0 || bounds.x + bounds.width > width)
            throw new Error('Preservation feedback exceeds viewport');
          await page.screenshot({ path: path.resolve(__dirname, `../../.temp/reference-preserved-${width}.png`), animations: 'disabled' });
          await feedback.waitFor({ state: 'hidden' });
        }
        console.log('PRESERVATION_FEEDBACK_REAL_API_DESKTOP_MOBILE_PASSED');
        return;
      }
      if (process.env.REFERENCE_VARIANTS === 'true') {
        const editor = page.locator('[contenteditable="true"]').first();
        const savedVariant = editor.locator('[data-source-id="9401"]:not([data-binding-source])');
        const formalVariant = editor.locator('[data-source-id="9402"][data-binding-source="FORMAL"]');
        await savedVariant.waitFor();
        await formalVariant.waitFor();
        if (!(await formalVariant.getAttribute('aria-label')).includes('正式资产绑定'))
          throw new Error('Formal origin is not accessible');
        if (!(await formalVariant.evaluate(element => getComputedStyle(element, '::after').content)).includes('正式绑定'))
          throw new Error('Formal origin is not visible');
        for (const width of [1440, 390]) {
          await page.setViewportSize({ width, height: 900 });
          await formalVariant.scrollIntoViewIfNeeded();
          const bounds = await formalVariant.boundingBox();
          if (!bounds || bounds.x < 0 || bounds.x + bounds.width > width)
            throw new Error('Formal reference exceeds viewport');
          await page.screenshot({ path: path.resolve(__dirname, `../../.temp/reference-origin-${width}.png`), animations: 'disabled' });
        }
        await page.setViewportSize({ width: 1440, height: 1000 });
        await page.waitForFunction(() => {
          const image = document.querySelector('[data-source-id="9401"] img');
          return image instanceof HTMLImageElement && image.complete && image.naturalWidth > 0;
        });
        await editor.focus();
        await page.keyboard.press('Control+End');
        await page.keyboard.type(' identity-check');
        const saved = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().endsWith('/storyboards/1') && response.request().postData()?.includes('identity-check'));
        await editor.blur();
        const response = await saved;
        if (!response.ok()) throw new Error('Variant document save failed');
        const nodes = response.request().postDataJSON().promptDocument.nodes;
        if (!nodes.some(node => node.sourceId === 9401 && !node.bindingSource)
          || !nodes.some(node => node.sourceId === 9402 && node.bindingSource === 'FORMAL'))
          throw new Error('Save changed explicit or formal variant identity');
        if (JSON.stringify(nodes).includes('正式绑定') || JSON.stringify(nodes).includes('正式资产绑定'))
          throw new Error('Formal origin indicator leaked into the saved document');
        await page.reload();
        await savedVariant.waitFor();
        await formalVariant.waitFor();
        if (!(await editor.innerText()).includes('identity-check')) throw new Error('Variant edit was not persisted');
        await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-variant-identity.png') });
        console.log('EXPLICIT_AND_FORMAL_VARIANT_IDENTITIES_SAVED_RELOADED');
        for (const [variantId, name] of [[9401, 'Saved variant'], [9402, 'Current variant']]) {
          await page.getByLabel('分镜1道具1资产形态', { exact: true }).click();
          const popup = page.locator('.storyboard-asset-picker-popup').filter({ hasText: '选择道具及形态' });
          await popup.waitFor();
          const changed = page.waitForResponse(response => response.request().method() === 'PUT'
            && response.url().endsWith('/storyboards/1/asset-references'));
          await popup.getByText(name, { exact: true }).click();
          const response = await changed;
          if (!response.ok()) throw new Error('Formal variant change failed');
          await page.keyboard.press('Escape');
          const updated = editor.locator(`[data-source-id="${variantId}"][data-binding-source="FORMAL"]`);
          await updated.waitFor();
          await savedVariant.waitFor();
          await page.reload();
          await updated.waitFor();
          await savedVariant.waitFor();
          if (await editor.locator('[data-binding-source="FORMAL"]').count() !== 1)
            throw new Error('Formal variant change duplicated its mention');
        }
        console.log('FORMAL_VARIANT_CHANGE_RELOAD_PRESERVES_EXPLICIT_REFERENCE');
        await page.getByRole('button', { name: '分镜1道具1引用操作', exact: true }).click();
        const removed = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().endsWith('/storyboards/1/asset-references'));
        await page.getByRole('button', { name: '移除分镜1道具1', exact: true }).click();
        if (!(await removed).ok()) throw new Error('Formal binding removal failed');
        await formalVariant.waitFor({ state: 'detached' });
        await savedVariant.waitFor();
        await page.reload();
        await savedVariant.waitFor();
        if (await editor.locator('[data-binding-source="FORMAL"]').count()
          || !(await editor.innerText()).includes('Current variant'))
          throw new Error('Removed formal reference did not remain plain text after reload');
        await page.getByRole('button', { name: '生成分镜1视频', exact: true }).click();
        const estimate = page.getByRole('dialog').filter({ hasText: '积分消耗预估' });
        await estimate.waitFor();
        const createdResponse = page.waitForResponse(response => response.request().method() === 'POST'
          && new URL(response.url()).pathname === '/api/projects/1/ai-video-tasks');
        await estimate.getByRole('button', { name: '确认消耗并继续' }).click();
        const created = await createdResponse;
        const body = await created.json();
        if (!created.ok() || !body.success || !body.data?.id)
          throw new Error('Removed formal reference blocked local video creation');
        await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-formal-removed.png') });
        console.log('FORMAL_REMOVAL_RELOAD_ESTIMATE_CREATE_PASSED', body.data.id, body.data.status);
        return;
      }
      if (process.env.REFERENCE_INSPECT === 'true') {
        const frame = page.locator('[data-source-type="VIDEO_FRAME"][data-source-id="9101"]');
        await frame.waitFor();
        console.log('INSPECT_FRAME', await frame.evaluate(element => element.outerHTML));
        const editor = page.locator('[contenteditable="true"]').first();
        await editor.focus();
        await page.keyboard.press('Control+a');
        await page.keyboard.press('Control+c');
        await page.keyboard.press('Control+v');
        await editor.focus();
        await page.keyboard.press('Control+End');
        console.log('CLIPBOARD_DOM', await editor.evaluate(element => ({
          html: element.innerHTML,
          active: document.activeElement?.outerHTML.slice(0, 300),
          anchor: getSelection()?.anchorNode?.parentElement?.outerHTML.slice(0, 500),
          offset: getSelection()?.anchorOffset,
        })));
        await page.keyboard.type(' clipboard-check');
        console.log('CLIPBOARD_INPUT', await editor.innerText());
        return;
      }
      if (process.env.REFERENCE_PAGINATION === 'true') {
        const catalogResponse = current => page.waitForResponse(response => {
          const url = new URL(response.url());
          return url.pathname.endsWith('/storyboard-video-frames')
            && url.searchParams.get('current') === String(current);
        });
        await page.getByRole('button', { name: '添加提示词引用', exact: true }).click();
        await page.getByRole('tab', { name: '素材', exact: true }).click();
        const firstResponse = catalogResponse(1);
        await page.getByRole('tab', { name: '视频帧', exact: true }).click();
        const first = (await (await firstResponse).json()).data.items;
        if (first.total !== 42 || first.data.length !== 20) throw new Error('First frame page is incomplete');
        const seen = new Set(first.data.map(frame => frame.id));
        for (const [current, size] of [[2, 20], [3, 2]]) {
          const nextResponse = catalogResponse(current);
          await page.locator('.ant-pagination-next').click();
          const next = (await (await nextResponse).json()).data.items;
          if (next.total !== 42 || next.data.length !== size) throw new Error('Frame page count is wrong');
          for (const frame of next.data) {
            if (seen.has(frame.id)) throw new Error('Frame pagination repeated an identity');
            seen.add(frame.id);
          }
          await page.waitForFunction(expected =>
            document.querySelectorAll('button[aria-label^="引用 EP"]').length === expected, size);
        }
        if (seen.size !== 42) throw new Error('Frame pagination omitted an identity');
        const resetResponse = catalogResponse(1);
        await page.getByRole('spinbutton', { name: '视频帧视频版本' }).fill('9201');
        const filtered = (await (await resetResponse).json()).data.items;
        if (filtered.total !== 1 || filtered.data[0]?.id !== 9101)
          throw new Error('Frame filtering did not reset the page or preserve version identity');
        const selectedFrame = page.getByRole('button', { name: /引用 EP2.*9201/ });
        await selectedFrame.waitFor();
        await page.getByRole('img', { name: /EP2.*9201/ }).click();
        const preview = page.locator('.ant-image-preview-img');
        await preview.waitFor();
        await preview.evaluate(image => image.decode());
        if (await preview.evaluate(image => image.naturalWidth) !== 720)
          throw new Error('Frame preview did not decode the expected display image');
        await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-frame-preview.png'), animations: 'disabled' });
        await page.keyboard.press('Escape');
        await preview.waitFor({ state: 'hidden' });
        await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-frame-preview-closed.png'), animations: 'disabled' });
        if (!(await selectedFrame.count())) throw new Error('Closing the preview dismissed the frame picker');
        const saved = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().endsWith('/storyboards/1') && response.request().postData()?.includes('"sourceId":9101'));
        void saved.catch(() => undefined);
        await selectedFrame.click();
        if (!(await saved).ok()) throw new Error('Paged frame save failed');
        await page.reload();
        await page.locator('[contenteditable="true"] [data-source-type="VIDEO_FRAME"][data-source-id="9101"]').waitFor();
        console.log('FRAME_42_ITEMS_PAGINATION_FILTER_PREVIEW_SAVE_RELOAD_PASSED');
        return;
      }
      await page.getByRole('button', { name: '添加提示词引用', exact: true }).click();
      await page.getByRole('tab', { name: '工具', exact: true }).click();
      await page.getByRole('button', { name: '添加镜头时长', exact: true }).click();
      await page.getByLabel('镜头时长（秒）', { exact: true }).fill('2.5');
      const savedDuration = page.waitForResponse(response => response.request().method() === 'PUT'
        && response.url().includes('/storyboards/'));
      await page.getByRole('button', { name: '确定', exact: true }).click();
      console.log('AFTER_DURATION', await page.locator('body').innerText());
      await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-duration-debug.png') });
      const durationResponse = await savedDuration;
      if (!durationResponse.ok()) throw new Error(`Duration save failed: ${durationResponse.status()} ${await durationResponse.text()}`);
      if (process.env.REFERENCE_VOICE_LABELS === 'true') {
        await page.getByRole('button', { name: /编辑时长.*2.5/ }).locator('svg').click();
        await page.getByLabel('镜头时长（秒）', { exact: true }).fill('3.5');
        const savedClock = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().endsWith('/storyboards/1'));
        await page.getByRole('button', { name: '确定', exact: true }).click();
        if (!(await savedClock).ok()) throw new Error('Clock icon edit save failed');
        await page.getByRole('button', { name: '添加提示词引用', exact: true }).click();
        await page.getByRole('tab', { name: '工具', exact: true }).click();
        await page.getByRole('button', { name: '添加台词', exact: true }).click();
        await page.getByLabel('说话角色', { exact: true }).selectOption('9301');
        await page.getByLabel('台词内容', { exact: true }).fill('雨停了，我们继续出发。');
        const savedDialogue = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().endsWith('/storyboards/1'));
        await page.getByRole('button', { name: '确定', exact: true }).click();
        const response = await savedDialogue;
        if (!response.ok()) throw new Error('Inherited dialogue save failed');
        const node = response.request().postDataJSON().promptDocument.nodes.find(node => node.type === 'dialogue');
        if (node.voice || node.voiceMode === 'EXPLICIT' || node.text !== '雨停了，我们继续出发。')
          throw new Error('Inherited voice display mutated the saved dialogue');
        await page.reload();
        const inherited = page.getByRole('button', { name: /编辑台词.*继承音色：Preview Voice/ });
        await inherited.waitFor();
        for (const width of [1440, 390]) {
          await page.setViewportSize({ width, height: 900 });
          await inherited.scrollIntoViewIfNeeded();
          const bounds = await inherited.boundingBox();
          if (!bounds || bounds.x < 0 || bounds.x + bounds.width > width)
            throw new Error('Inherited voice tag exceeds viewport');
          for (const name of [/编辑时长.*3.5/, /编辑台词.*继承音色/]) {
            const icon = page.getByRole('button', { name }).locator('svg');
            const bounds = await icon.boundingBox();
            if (bounds?.width !== 14 || bounds.height !== 14
              || await icon.getAttribute('aria-hidden') !== 'true') throw new Error('Tool icon is missing or incorrectly framed');
          }
          await page.screenshot({ path: path.resolve(__dirname, `../../.temp/reference-inherited-${width}.png`), animations: 'disabled' });
        }
        await page.setViewportSize({ width: 1440, height: 1000 });
        await inherited.click();
        await page.getByLabel('音色模式', { exact: true }).selectOption('NONE');
        const savedNone = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().endsWith('/storyboards/1'));
        await page.getByRole('button', { name: '确定', exact: true }).click();
        if (!(await savedNone).ok()) throw new Error('Disabled voice save failed');
        await page.reload();
        await page.getByRole('button', { name: /编辑台词.*无参考音色/ }).click();
        await page.getByLabel('音色模式', { exact: true }).selectOption('INHERIT');
        const restored = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().endsWith('/storyboards/1'));
        await page.getByRole('button', { name: '确定', exact: true }).click();
        if (!(await restored).ok()) throw new Error('Restored inheritance save failed');
        await page.reload();
        await inherited.waitFor();
        console.log('INHERITED_VOICE_NONE_RESTORE_ICONS_SAVE_RELOAD_DESKTOP_MOBILE_PASSED');
        return;
      }
      if (process.env.REFERENCE_TOOL_UNDO === 'true') {
        const editor = page.locator('[contenteditable="true"]').first();
        const duration = editor.locator('[data-prompt-tool]');
        const original = await duration.getAttribute('data-prompt-tool');
        await editor.focus();
        await page.keyboard.press('Control+z');
        if (await duration.count()) throw new Error('Undo did not remove newly inserted duration tool');
        await page.keyboard.press('Control+y');
        if (await duration.getAttribute('data-prompt-tool') !== original)
          throw new Error('Redo did not restore duration tool identity');
        console.log('DURATION_INSERT_UNDO_REDO_PASSED');
        await duration.click();
        await page.getByLabel('镜头时长（秒）', { exact: true }).fill('3.5');
        const savedEdit = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().endsWith('/storyboards/1'));
        await page.getByRole('button', { name: '确定', exact: true }).click();
        if (!(await savedEdit).ok()) throw new Error('Duration edit save failed');
        const changed = await duration.getAttribute('data-prompt-tool');
        if (JSON.parse(changed).seconds !== 3.5 || JSON.parse(changed).shotId !== JSON.parse(original).shotId)
          throw new Error('Duration edit changed identity or lost seconds');
        await editor.focus();
        await page.keyboard.press('Control+z');
        if (await duration.getAttribute('data-prompt-tool') !== original)
          throw new Error('Undo did not restore original duration value');
        await page.keyboard.press('Control+y');
        if (await duration.getAttribute('data-prompt-tool') !== changed)
          throw new Error('Redo did not restore edited duration value');
        await page.keyboard.press('Control+End');
        await page.keyboard.press('Backspace');
        if (await duration.count()) throw new Error('Backspace did not delete duration tool');
        await page.keyboard.press('Control+z');
        if (await duration.getAttribute('data-prompt-tool') !== changed)
          throw new Error('Undo deletion lost duration metadata');
        const savedUndo = page.waitForResponse(response => response.request().method() === 'PUT'
          && response.url().endsWith('/storyboards/1'));
        await editor.blur();
        if (!(await savedUndo).ok()) throw new Error('Restored tool save failed');
        await page.reload();
        await duration.waitFor();
        if (await duration.getAttribute('data-prompt-tool') !== changed)
          throw new Error('Restored duration did not survive reload');
        console.log('DURATION_EDIT_DELETE_UNDO_RELOAD_PASSED');
        return;
      }
      await page.getByRole('button', { name: '添加提示词引用', exact: true }).click();
      await page.getByRole('tab', { name: '工具', exact: true }).click();
      await page.getByRole('button', { name: '添加台词', exact: true }).click();
      await page.getByLabel('声音类型', { exact: true }).selectOption('NARRATION');
      await page.getByLabel('台词内容', { exact: true }).fill('雨停了，我们继续出发。');
      const savedDialogue = page.waitForResponse(response => response.request().method() === 'PUT'
        && response.url().includes('/storyboards/'));
      await page.getByRole('button', { name: '确定', exact: true }).click();
      if (!(await savedDialogue).ok()) throw new Error('Dialogue save failed');
      await page.reload();
      await page.getByRole('button', { name: /编辑时长.*2.5/ }).waitFor();
      await page.getByRole('button', { name: /编辑台词.*雨停了/ }).waitFor();
      console.log('TOOLS_SAVED_AND_RELOADED');
      let defaultVoiceWrites = 0;
      page.on('request', request => {
        if (request.method() === 'PUT' && request.url().includes('/voice-reference')) defaultVoiceWrites++;
      });
      const dialogueTag = page.getByRole('button', { name: /编辑台词.*雨停了/ });
      const originalDialogue = await dialogueTag.getAttribute('data-prompt-tool');
      await dialogueTag.click();
      await page.getByLabel('说话角色', { exact: true }).selectOption('9301');
      await page.getByRole('button', { name: '选择音色', exact: true }).click();
      const voiceDialog = page.getByRole('dialog');
      await voiceDialog.getByRole('button', { name: '试听Preview Voice', exact: true }).click();
      await page.waitForFunction(() => {
        const audio = document.querySelector('audio');
        return audio && audio.readyState >= 2 && audio.currentTime > 0 && !audio.error;
      });
      await voiceDialog.getByRole('radio', { name: /Preview Voice/ }).check();
      await voiceDialog.locator('button[aria-label="选择音色"]').click();
      const savedVoice = page.waitForResponse(response => response.request().method() === 'PUT'
        && response.url().endsWith('/storyboards/1'));
      await page.getByRole('button', { name: '确定', exact: true }).click();
      if (!(await savedVoice).ok()) throw new Error('Explicit voice save failed');
      const voicedDialogue = await dialogueTag.getAttribute('data-prompt-tool');
      const voiceEditor = page.locator('[contenteditable="true"]').first();
      await voiceEditor.focus();
      await page.keyboard.press('Control+z');
      if (await dialogueTag.getAttribute('data-prompt-tool') !== originalDialogue)
        throw new Error('Undo voice edit did not restore original dialogue');
      await page.keyboard.press('Control+y');
      if (await dialogueTag.getAttribute('data-prompt-tool') !== voicedDialogue)
        throw new Error('Redo voice edit lost speaker or audio identity');
      await page.keyboard.press('Control+End');
      await page.keyboard.press('Backspace');
      if (await dialogueTag.count()) throw new Error('Backspace did not delete dialogue');
      await page.keyboard.press('Control+z');
      if (await dialogueTag.getAttribute('data-prompt-tool') !== voicedDialogue)
        throw new Error('Undo dialogue deletion lost metadata');
      const restoredVoice = page.waitForResponse(response => response.request().method() === 'PUT'
        && response.url().endsWith('/storyboards/1'));
      await voiceEditor.blur();
      if (!(await restoredVoice).ok()) throw new Error('Restored voice save failed');
      console.log('VOICE_EDIT_DELETE_UNDO_REDO_PASSED');
      await page.reload();
      await page.getByRole('button', { name: /编辑台词.*Preview Voice/ }).waitFor();
      if (defaultVoiceWrites) throw new Error('Dialogue selection changed character default voice');
      console.log('VOICE_PLAYED_SAVED_AND_RELOADED');
      await page.setViewportSize({ width: 390, height: 844 });
      await page.getByRole('button', { name: /编辑台词.*Preview Voice/ }).click();
      await page.getByRole('button', { name: 'Preview Voice', exact: true }).click();
      const mobileConfirm = page.locator('button[aria-label="选择音色"]');
      await mobileConfirm.waitFor();
      await mobileConfirm.scrollIntoViewIfNeeded();
      const voiceBounds = await mobileConfirm.boundingBox();
      if (!voiceBounds || voiceBounds.x < 0 || voiceBounds.x + voiceBounds.width > 390)
        throw new Error('Mobile voice confirmation is outside viewport');
      await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-voice-mobile.png'), fullPage: true });
      await page.keyboard.press('Escape');
      await page.getByRole('button', { name: '取消', exact: true }).click();
      await page.setViewportSize({ width: 1440, height: 1000 });
      await page.getByRole('button', { name: '添加提示词引用', exact: true }).click();
      await page.getByRole('tab', { name: '素材', exact: true }).click();
      await page.getByRole('tab', { name: '视频帧', exact: true }).click();
      const shotFilter = page.getByRole('spinbutton', { name: '视频帧分镜号' });
      await shotFilter.fill('999');
      await page.getByText('暂无视频帧', { exact: true }).waitFor();
      await shotFilter.fill('3');
      const versionFilter = page.getByRole('spinbutton', { name: '视频帧视频版本' });
      await versionFilter.fill('9201');
      const selectedFrame = page.getByRole('button', { name: /引用 EP2.*分镜 3.*9201/ });
      await selectedFrame.waitFor();
      if (await page.getByRole('button', { name: /引用 EP/ }).count() !== 1)
        throw new Error('Historical video filter did not narrow the frame catalog');
      console.log('FRAME_FILTER_EMPTY_AND_HISTORICAL_VERSION_PASSED');
      const savedFrame = page.waitForResponse(response => response.request().method() === 'PUT'
        && response.url().endsWith('/storyboards/1')
        && response.request().postData()?.includes('"sourceId":9101'));
      await selectedFrame.click();
      const frameResponse = await savedFrame;
      if (!frameResponse.ok()) throw new Error(`Frame save failed: ${await frameResponse.text()}`);
      const insertedFrame = page.locator('[contenteditable="true"] [data-source-type="VIDEO_FRAME"][data-source-id="9101"]');
      await voiceEditor.focus();
      await page.keyboard.press('Control+z');
      if (await insertedFrame.count()) throw new Error('Undo did not remove frame reference');
      await page.keyboard.press('Control+y');
      await insertedFrame.waitFor();
      if (await insertedFrame.getAttribute('data-media-type') !== 'IMAGE') throw new Error('Frame redo lost media type');
      console.log('FRAME_INSERT_UNDO_REDO_PASSED');
      await page.reload();
      const frameTag = page.locator('[contenteditable="true"] [data-source-type="VIDEO_FRAME"][data-source-id="9101"]');
      await frameTag.waitFor();
      await page.waitForFunction(() => {
        const image = document.querySelector('[data-source-type="VIDEO_FRAME"][data-source-id="9101"] img');
        return image instanceof HTMLImageElement && image.complete && image.naturalWidth > 0;
      });
      console.log('FRAME_IMAGE_STATE', await frameTag.evaluate(element => ({
        images: element.querySelectorAll('img').length,
        mediaType: element.getAttribute('data-media-type'),
        imageStates: Array.from(element.querySelectorAll('img')).map(image => ({
          complete: image.complete, width: image.naturalWidth,
          path: image.getAttribute('src')?.split('?')[0],
        })),
      })));
      console.log('CROSS_EPISODE_FRAME_SAVED_AND_RELOADED');
      const editor = page.locator('[contenteditable="true"]').first();
      const beforeClipboard = await editor.evaluate(element => ({
        tools: Array.from(element.querySelectorAll('[data-prompt-tool]')).map(node => node.getAttribute('data-prompt-tool')),
        frames: Array.from(element.querySelectorAll('[data-source-type="VIDEO_FRAME"]')).map(node => node.getAttribute('data-source-id')),
      }));
      await editor.focus();
      await page.keyboard.press('Control+a');
      await page.keyboard.press('Control+c');
      await page.keyboard.press('Control+v');
      const afterClipboard = await editor.evaluate(element => ({
        tools: Array.from(element.querySelectorAll('[data-prompt-tool]')).map(node => node.getAttribute('data-prompt-tool')),
        frames: Array.from(element.querySelectorAll('[data-source-type="VIDEO_FRAME"]')).map(node => node.getAttribute('data-source-id')),
      }));
      if (JSON.stringify(beforeClipboard) !== JSON.stringify(afterClipboard))
        throw new Error('Native clipboard lost structured reference identities');
      console.log('NATIVE_CLIPBOARD_IDENTITIES_PRESERVED');
      await editor.focus();
      await page.keyboard.press('Control+End');
      await page.keyboard.type(' clipboard-check');
      console.log('UNDO_BEFORE', await editor.innerText());
      if (!(await editor.innerText()).includes('clipboard-check')) throw new Error('Text insertion before undo did not reach editor');
      await page.keyboard.press('Control+z');
      console.log('UNDO_AFTER', await editor.innerText());
      if ((await editor.innerText()).includes('clipboard-check')) throw new Error('Native undo did not remove typed text');
      await page.keyboard.press('Control+y');
      console.log('REDO_AFTER', await editor.innerText());
      if (!(await editor.innerText()).includes('clipboard-check')) throw new Error('Native redo did not restore typed text');
      const savedClipboard = page.waitForResponse(response => response.request().method() === 'PUT'
        && response.url().endsWith('/storyboards/1')
        && response.request().postData()?.includes('clipboard-check'));
      await editor.blur();
      if (!(await savedClipboard).ok()) throw new Error('Clipboard document save failed');
      await page.reload();
      await page.getByRole('button', { name: /编辑台词.*Preview Voice/ }).waitFor();
      await frameTag.waitFor();
      const persistedClipboard = await editor.evaluate(element => ({
        tools: Array.from(element.querySelectorAll('[data-prompt-tool]')).map(node => node.getAttribute('data-prompt-tool')),
        frames: Array.from(element.querySelectorAll('[data-source-type="VIDEO_FRAME"]')).map(node => node.getAttribute('data-source-id')),
      }));
      if (JSON.stringify(beforeClipboard) !== JSON.stringify(persistedClipboard)
        || !(await editor.innerText()).includes('clipboard-check'))
        throw new Error('Clipboard save/reload lost structured identities or text');
      console.log('NATIVE_UNDO_REDO_AND_CLIPBOARD_RELOAD_PASSED');
      await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-tools-desktop.png') });
      await page.setViewportSize({ width: 390, height: 844 });
      await frameTag.scrollIntoViewIfNeeded();
      const clippedActions = await page.locator('.storyboard-prompt-heading-actions button').evaluateAll(buttons =>
        buttons.filter(button => {
          const bounds = button.getBoundingClientRect();
          return bounds.left < 0 || bounds.right > innerWidth;
        }).length);
      if (clippedActions) throw new Error(`Mobile toolbar has ${clippedActions} clipped buttons`);
      await page.screenshot({ path: path.resolve(__dirname, '../../.temp/reference-tools-mobile.png'), fullPage: true });
      console.log('MOBILE_WIDTH', await page.evaluate(() => ({ viewport: innerWidth, document: document.documentElement.scrollWidth })));
      if (process.env.REFERENCE_GENERATE === 'true') {
        await page.setViewportSize({ width: 1440, height: 1000 });
        await page.getByRole('button', { name: '生成分镜1视频', exact: true }).click();
        const estimate = page.getByRole('dialog').filter({ hasText: '积分消耗预估' });
        await estimate.waitFor();
        if (await page.getByText('参考图片尚不可用', { exact: true }).count())
          throw new Error('Captured frame was falsely reported unavailable');
        const createdResponse = page.waitForResponse(response => response.request().method() === 'POST'
          && new URL(response.url()).pathname === '/api/projects/1/ai-video-tasks');
        await estimate.getByRole('button', { name: '确认消耗并继续' }).click();
        const created = await createdResponse;
        const body = await created.json();
        if (!created.ok() || !body.success || !body.data?.id)
          throw new Error(`Local video creation failed: ${JSON.stringify(body)}`);
        console.log('FRAME_GENERATION_ESTIMATE_AND_CREATE_PASSED', body.data.id, body.data.status);
      }
    }
  } finally {
    if (browser) await browser.close();
    await new Promise(resolve => server.close(resolve));
  }
}

const deadline = setTimeout(() => { console.error('SMOKE_TIMEOUT'); process.exit(1); }, process.env.REFERENCE_MANUAL === 'true' ? 900000 : process.env.REFERENCE_IME === 'true' ? 300000 : 60000);
main().catch(error => { console.error(error); process.exitCode = 1; }).finally(() => clearTimeout(deadline));

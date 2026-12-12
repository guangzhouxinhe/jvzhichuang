const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const path = require('node:path');

const afterPaint = (page) => page.evaluate(() => new Promise(resolve => {
  requestAnimationFrame(() => requestAnimationFrame(resolve));
}));

async function checkLongPrompt(page) {
  const editor = page.getByRole('textbox', { name: '视频提示词', exact: true });
  for (const [line, action] of [[8, '确定'], [32, '确定'], [63, '取消'], [32, 'Escape']]) {
    await page.goto('http://127.0.0.1:5191');
    const position = await editor.evaluate(async (el, line) => {
      el.style.cssText += ';height:230px;max-height:230px;flex:none;overflow-y:auto';
      const outer = el.closest('main');
      outer.style.cssText = 'height:650px;overflow:auto;padding-top:310px';
      el.focus();
      const lines = Array.from({length:70}, (_, i) => `Line ${i + 1}: start END`);
      const text = document.createTextNode(lines.join('\n'));
      el.replaceChildren(text);
      const offset = text.data.indexOf(`Line ${line}: start`) + `Line ${line}: start`.length;
      getSelection().collapse(text, offset);
      const rect = getSelection().getRangeAt(0).getBoundingClientRect();
      el.scrollTop = rect.top - el.getBoundingClientRect().top - 85;
      outer.scrollTop = 100;
      await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
      return [el.scrollTop, outer.scrollTop];
    }, line);
    await page.keyboard.type('@');
    assert.deepEqual(await editor.evaluate(el => [el.scrollTop, el.closest('main').scrollTop]), position, 'fixture caret must begin in view');
    await page.getByRole('tab', {name:'工具', exact:true}).click();
    await page.getByRole('button', {name:'添加镜头时长'}).click();
    await page.getByLabel('镜头时长（秒）').fill('2.5');
    if (action === 'Escape') await page.keyboard.press(action);
    else await page.getByRole('button', {name:action, exact:true}).click();
    await page.getByRole('dialog', {name:'编辑镜头时长'}).waitFor({state:'hidden'});
    await afterPaint(page);
    assert.deepEqual(await editor.evaluate(el => [el.scrollTop, el.closest('main').scrollTop]), position, `${action} at line ${line} must keep both viewports`);
    assert(await editor.evaluate(el => document.activeElement === el));
    if (action === '确定') {
      const tag = editor.getByRole('button', {name:'编辑时长 2.5s'});
      await tag.waitFor();
      await page.keyboard.press('Control+z');
      assert.equal(await tag.count(), 0);
      assert((await editor.textContent()).includes(`Line ${line}: start@ END`));
      await page.keyboard.press('Control+y');
      await tag.waitFor();
    }
    await page.keyboard.type('X');
    const actual = (await editor.textContent()).split('\n').find(text => text.startsWith(`Line ${line}: `));
    assert.equal(actual?.replaceAll('\u00a0', ' '), `Line ${line}: start${action === '确定' ? '2.5s' : '@'}X END`);
    if (line === 32 && action === '确定') {
      const tag = editor.getByRole('button', { name: '编辑时长 2.5s' });
      await tag.scrollIntoViewIfNeeded();
      await afterPaint(page);
      const editPosition = await editor.evaluate(el => [el.scrollTop, el.closest('main').scrollTop]);
      await tag.click();
      await page.getByLabel('镜头时长（秒）').fill('3.5');
      await page.getByLabel('镜头时长（秒）').press('Enter');
      await editor.getByRole('button', { name: '编辑时长 3.5s' }).waitFor();
      await afterPaint(page);
      assert.deepEqual(await editor.evaluate(el => [el.scrollTop, el.closest('main').scrollTop]), editPosition);
      await page.keyboard.type('Y');
      assert((await editor.textContent()).includes('Line 32: start3.5sYX END'));
      await page.keyboard.press('Home');
      await page.keyboard.press('ArrowRight');
      await page.getByRole('button', { name: '引用', exact: true }).click();
      await page.getByRole('tab', { name: '工具', exact: true }).focus();
      await page.keyboard.press('Escape');
      assert(await editor.evaluate(el => el === document.activeElement));
      await page.keyboard.type('Z');
      assert((await editor.textContent()).includes('LZine 32: start3.5sYX END'));
    }
    console.log('PASS long prompt', line, action);
  }
}

(async () => {
  const browser = await chromium.launch({ channel: 'msedge', headless: true });
  try {
    const page = await browser.newPage();
    await page.setViewportSize({ width: 1440, height: 900 });
    page.setDefaultTimeout(7000);
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    await checkLongPrompt(page);
    for (const width of [1440, 390, 375]) {
      await page.setViewportSize({ width, height: 900 });
      await page.goto('http://127.0.0.1:5191', { waitUntil: 'networkidle' });
      const editor = page.getByRole('textbox', { name: '视频提示词', exact: true });
      const before = await editor.boundingBox();
      await page.getByRole('button', { name: '引用', exact: true }).click();
      await page.getByRole('tab', { name: '工具', exact: true }).click();
      await page.waitForTimeout(250);
      const menu = await page.getByRole('dialog', { name: '视频提示词引用素材' }).boundingBox();
      assert(menu.x >= before.x - 20 && menu.y >= before.y - 20, JSON.stringify(menu));
      await page.screenshot({ path: path.resolve(`../.temp/reference-ui-tools-${width}.png`) });
      await page.getByRole('button', { name: '添加镜头时长', exact: true }).click();
      const duration = page.getByRole('dialog', { name: '编辑镜头时长' });
      await duration.waitFor();
      await page.getByLabel('镜头时长（秒）').fill('2.5');
      await page.screenshot({ path: path.resolve(`../.temp/reference-ui-duration-${width}.png`) });
      await page.getByRole('button', { name: '确定', exact: true }).click();
      await page.getByRole('button', { name: '编辑时长 2.5s', exact: true }).waitFor();
      await page.getByRole('button', { name: /编辑台词/ }).click();
      const dialogue = page.getByRole('dialog', { name: '编辑台词', exact: true });
      await dialogue.waitFor();
      await page.getByLabel('台词内容').fill('明天，我们重新开始。');
      await page.waitForTimeout(250);
      await page.screenshot({ path: path.resolve(`../.temp/reference-ui-dialogue-${width}.png`) });
      const box = await dialogue.boundingBox();
      assert(box.x >= 0 && box.x + box.width <= width && box.y >= 0 && box.y + box.height <= 900, JSON.stringify(box));
      assert.equal((await editor.boundingBox()).height, before.height);
      await page.getByRole('button', { name: '选择音色', exact: true }).click();
      await page.getByLabel('搜索系统音频').waitFor();
      await page.keyboard.press('Escape');
      await page.getByLabel('搜索系统音频').waitFor({ state: 'hidden' });
      assert(await dialogue.isVisible());
      assert.equal(await page.getByLabel('台词内容').inputValue(), '明天，我们重新开始。');
      await page.getByLabel('台词内容').focus();
      await page.keyboard.press('Escape');
      await dialogue.waitFor({ state: 'detached' });
      assert(await editor.evaluate(element => element === document.activeElement));
      assert((await editor.textContent()).includes('这一次，我不会再错过。'));
      await page.getByRole('button', { name: /编辑台词/ }).click();
      await page.getByLabel('台词内容').fill('明天，我们重新开始。');
      await page.getByRole('button', { name: '确定', exact: true }).click();
      assert((await editor.textContent()).includes('明天，我们重新开始。'));
      await editor.evaluate(element => {
        element.style.marginTop = '450px';
        element.scrollIntoView({ block: 'end' });
      });
      await page.getByRole('button', { name: /编辑台词/ }).click();
      await page.waitForTimeout(250);
      const edge = await dialogue.boundingBox();
      assert(edge.x >= 0 && edge.x + edge.width <= width && edge.y >= 0 && edge.y + edge.height <= 900, JSON.stringify(edge));
      await page.keyboard.press('Escape');
      assert(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth));
      console.log('PASS', width, 'menu/duration/dialogue/Escape/focus/layout');
    }
    assert.deepEqual(errors, []);
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });

// End-to-end walk of every signed-in flow, at a desktop and a phone width.
// For each main screen it opens every tab inside it, and on Ask AI it asks one question. It reports
// console errors, page crashes, API answers of 500 or more, error notices, sideways page overflow and,
// in the header, a nav that overlaps the brand or hides an item. Exit code 1 when anything is found.
// Needs the backend on :8081 (DEEPWATER_WORKSPACE_OWNER_EMAIL=owner@example.test, and an AI provider or a
// fake one for Ask AI) and Vite on :5173.
// Usage: node scripts/e2e-flows.cjs <out-dir> [widths, default 1460,390]
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');

const [OUT = 'e2e-out', widthArg] = process.argv.slice(2);
const WIDTHS = (widthArg || '1460,390').split(',').map(Number);
const BASE = process.env.BASE || 'http://127.0.0.1:5173';
const API = process.env.API || 'http://127.0.0.1:8081';
fs.mkdirSync(OUT, { recursive: true });

async function account() {
  const body = { name: 'Andranik Owner', email: 'owner@example.test', password: 'e2e-flows-2027-ok', phone: '' };
  const post = (p, b) => fetch(`${API}${p}`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(b) });
  const registered = await post('/api/v1/auth/register', body);
  if (registered.ok) return registered.json();
  const login = await post('/api/v1/auth/login', { email: body.email, password: body.password });
  if (!login.ok) throw new Error(`sign-in failed: ${login.status}`);
  return login.json();
}

const slug = text => String(text).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');

(async () => {
  const user = await account();
  const browser = await chromium.launch();
  const found = [];
  for (const width of WIDTHS) {
    const page = await browser.newPage({ viewport: { width, height: 900 } });
    let where = 'start';
    page.on('console', m => { if (m.type() === 'error') found.push(`${width} ${where}: console ${m.text().slice(0, 160)}`); });
    page.on('pageerror', e => found.push(`${width} ${where}: crash ${e.message.slice(0, 160)}`));
    page.on('response', r => { if (r.status() >= 500 && /\/(api|graphql)/.test(r.url())) found.push(`${width} ${where}: ${r.status()} ${new URL(r.url()).pathname}`); });
    await page.addInitScript(a => { sessionStorage.setItem('deepwater-token', a.token); sessionStorage.setItem('deepwater-user', JSON.stringify(a)); }, user);
    await page.goto(BASE);
    await page.waitForSelector('nav.product-switch');
    await page.waitForTimeout(800);

    const header = await page.evaluate(() => {
      const brand = document.querySelector('.brand-home .brand-text').getBoundingClientRect();
      const nav = document.querySelector('nav.product-switch');
      const box = nav.getBoundingClientRect();
      const hidden = [...nav.querySelectorAll('button')].filter(b => { const r = b.getBoundingClientRect(); return r.right > box.right + 1 || r.left < box.left - 1; }).map(b => b.getAttribute('aria-label'));
      const overlap = brand.right > box.left && brand.bottom > box.top && brand.top < box.bottom;
      return { overlap, hidden };
    });
    if (header.overlap) found.push(`${width} header: nav overlaps the brand`);
    if (header.hidden.length) found.push(`${width} header: nav items cut off: ${header.hidden.join(', ')}`);

    const screens = await page.$$eval('nav.product-switch button', bs => bs.map(b => b.getAttribute('aria-label')));
    for (const screen of [...screens, 'Ask AI']) {
      where = screen;
      const button = screen === 'Ask AI' ? page.locator('.ask-header') : page.locator(`nav.product-switch button[aria-label="${screen}"]`);
      await button.click();
      await page.waitForTimeout(900);
      const tabs = await page.$$eval('main [role="tablist"] [role="tab"], main .learn-tabs > button', bs => bs.map(b => (b.getAttribute('aria-label') || b.innerText).trim()).filter(Boolean));
      const shots = [['', null], ...[...new Set(tabs)].map(tab => [tab, tab])];
      for (const [label, tab] of shots) {
        where = tab ? `${screen} > ${tab}` : screen;
        if (tab) {
          const target = page.locator('main [role="tablist"] [role="tab"], main .learn-tabs > button').filter({ hasText: tab }).first();
          if (!(await target.count())) continue;
          await target.click().catch(e => found.push(`${width} ${where}: could not open (${e.message.split('\n')[0].slice(0, 100)})`));
          await page.waitForTimeout(700);
        }
        const state = await page.evaluate(() => ({
          errors: [...document.querySelectorAll('main [role="alert"], main .ui-error')].map(e => e.innerText.trim().slice(0, 140)),
          overflow: document.documentElement.scrollWidth > window.innerWidth + 1,
        }));
        state.errors.forEach(text => found.push(`${width} ${where}: error shown: ${text}`));
        if (state.overflow) found.push(`${width} ${where}: page scrolls sideways`);
        await page.screenshot({ path: path.join(OUT, `${width}-${slug(screen)}${label ? '-' + slug(label) : ''}.png`) });
      }
      if (screen === 'Ask AI') {
        const consent = page.locator('.ask-consent input[type=checkbox]');
        if (await consent.count()) { await consent.check(); await page.getByRole('button', { name: 'Allow and continue' }).click(); }
        await page.fill('#ask-input', 'Which cards should I review today?');
        await page.getByRole('button', { name: 'Ask', exact: true }).click();
        await page.waitForSelector('.ask-msg.assistant, .ask-chat [role="alert"]', { timeout: 60000 }).catch(() => {});
        await page.waitForTimeout(500);
        const answer = await page.$$eval('.ask-msg.assistant', els => els.map(e => e.innerText));
        if (!answer.length) found.push(`${width} Ask AI: no answer`);
        await page.screenshot({ path: path.join(OUT, `${width}-ask-ai-answer.png`) });
      }
    }
    await page.close();
  }
  await browser.close();
  console.log(found.length ? found.join('\n') : 'No problems found.');
  process.exit(found.length ? 1 : 0);
})();

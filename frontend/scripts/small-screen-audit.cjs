// Small-screen audit: every main screen at phone widths, full-page screenshots plus a report of
// horizontal overflow and tap targets smaller than 40 px.
// Needs the backend on :8081 (DEEPWATER_WORKSPACE_OWNER_EMAIL=owner@example.test) and Vite on :5173.
// Usage: node scripts/small-screen-audit.cjs <out-dir> [widths, default 320,360,390]
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');

const [OUT, widthArg] = process.argv.slice(2);
const WIDTHS = (widthArg || '320,360,390').split(',').map(Number);
const BASE = 'http://127.0.0.1:5173';
const API = 'http://127.0.0.1:8081';
const stamp = Date.now();
fs.mkdirSync(OUT, { recursive: true });

async function call(method, p, body, token) {
  const res = await fetch(`${API}${p}`, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const text = await res.text();
  if (!res.ok) throw new Error(`${method} ${p} ${res.status} ${text.slice(0, 300)}`);
  return text ? JSON.parse(text) : null;
}
const gql = (token, query, variables = {}) => call('POST', '/graphql', { query, variables }, token).then(r => { if (r.errors) throw new Error(JSON.stringify(r.errors)); return r.data; });
async function account(name, email) {
  try { return await call('POST', '/api/v1/auth/register', { name, email, password: 'small-screens-2026-ok' }); }
  catch { return call('POST', '/api/v1/auth/login', { email, password: 'small-screens-2026-ok' }); }
}

async function setup() {
  const owner = await account('Andranik Owner', 'owner@example.test');
  const sofia = await account('Sofia Berg', `sofia-${stamp}@example.test`);
  const mia = await account('Mia Jensen', `mia-${stamp}@example.test`);
  for (const t of [owner.token, sofia.token]) {
    await gql(t, 'mutation { startEcho(goal:"Talk with my colleagues at lunch", languageCode:"da", selfReportedLevel:"some") { onboarded } }').catch(() => {});
    await gql(t, 'mutation($c:[EchoCardInput!]!){ saveEchoCards(cards:$c){ id } }', { c: [
      { front: 'Hvad koster det?', back: 'How much is it?' }, { front: 'Vi ses i morgen', back: 'See you tomorrow' }, { front: 'en kop kaffe', back: 'a cup of coffee' }] }).catch(() => {});
  }
  const UPDATE = 'mutation($input:PersonProfileInput!){updateMyProfile(input:$input){publicName}}';
  await gql(mia.token, UPDATE, { input: { name: 'Mia Jensen', publicName: 'Mia', birthDate: '1996-08-02', city: 'Copenhagen', country: 'Denmark',
    bio: 'Designer. Weekend hikes, Thursday jazz, too many film photos. Learning German for a job in Berlin.',
    languages: [{ language: 'Danish', level: 'NATIVE' }, { language: 'English', level: 'FLUENT' }] } }).catch(e => console.warn('mia profile', e.message));
  await gql(sofia.token, UPDATE, { input: { name: 'Sofia Berg', publicName: 'Sofia', birthDate: '1994-05-11', city: 'Copenhagen', country: 'Denmark',
    bio: 'New in Copenhagen, moved for work. Coffee, long walks by the harbour.',
    languages: [{ language: 'Polish', level: 'NATIVE' }, { language: 'English', level: 'FLUENT' }, { language: 'Danish', level: 'BASIC' }] } }).catch(e => console.warn('sofia profile', e.message));
  for (const [t, name] of [[mia.token, 'Mia'], [sofia.token, 'Sofia']]) {
    await call('PUT', '/api/v1/amber/profile', { displayName: name, age: 30, confirmAdult: true, area: 'Copenhagen', intents: ['DATING', 'FRIENDS'],
      interests: ['Hiking', 'Jazz', 'Coffee'], about: 'Weekend hikes, Thursday jazz.', visible: true }, t).catch(e => console.warn('amber', e.message));
  }
  return { owner, sofia };
}

// Each screen: who, which product, and the clicks that open it.
const SCREENS = [
  { id: '01-signin', loggedOut: true },
  { id: '00-home', product: 'home' },
  { id: '00-home-owner', product: 'home', owner: true },
  { id: '02-echo-today', product: 'echo' },
  { id: '03-echo-practice', product: 'echo', tab: /Practice/ },
  { id: '04-echo-writing', product: 'echo', tab: /Writing/ },
  { id: '05-echo-cards', product: 'echo', tab: /Cards/ },
  { id: '06-echo-progress', product: 'echo', tab: /Progress/ },
  { id: '07-exam-polish', product: 'echo', language: 'polish-b1' },
  { id: '08-exam-danish', product: 'echo', language: 'danish-pd3' },
  { id: '09-harbor', product: 'harbor' },
  { id: '10-amber-discover', product: 'amber' },
  { id: '11-amber-conversations', product: 'amber', tab: /Conversations/ },
  { id: '12-amber-my-profile', product: 'amber', tab: /My profile/ },
  { id: '13-profile', product: 'echo', profile: true },
  { id: '14-account-menu', product: 'echo', menu: true },
  { id: '15-ask-ai', product: 'ask' },
  { id: '18-knowledge', product: 'news' },
  
  { id: '17-ai-workspace', product: 'workspace', owner: true },
];

async function openMenu(page) {
  const summary = page.locator('.account-menu summary, .account-chip').first();
  if (await summary.count()) { await summary.click(); await page.waitForTimeout(400); }
}

(async () => {
  const people = await setup();
  const browser = await chromium.launch();
  const report = [];
  const only = process.env.ONLY ? new RegExp(process.env.ONLY) : null;
  for (const width of WIDTHS) {
    for (const s of SCREENS) {
      if (only && !only.test(s.id)) continue;
      const who = s.owner ? people.owner : people.sofia;
      const ctx = await browser.newContext({ viewport: { width, height: 740 }, deviceScaleFactor: 2, hasTouch: true, isMobile: true, locale: 'en-DK', timezoneId: 'Europe/Copenhagen' });
      await ctx.addInitScript(({ s, who }) => {
        if (s.product) localStorage.setItem('deepwater-product', s.product);
        localStorage.setItem('deepwater-echo-language', s.language || 'course');
        if (!s.loggedOut) {
          sessionStorage.setItem('deepwater-token', who.token);
          sessionStorage.setItem('deepwater-user', JSON.stringify({ ...who, emailVerified: 'true' }));
        }
      }, { s, who });
      const page = await ctx.newPage();
      const errors = [];
      page.on('pageerror', e => errors.push(e.message));
      try {
        await page.goto(BASE, { waitUntil: 'networkidle' });
        await page.waitForTimeout(1200);
        if (s.tab) { await page.getByRole('button', { name: s.tab }).first().click(); await page.waitForTimeout(800); }
        if (s.profile) { await openMenu(page); await page.getByRole('button', { name: /Your profile/ }).first().click(); await page.waitForTimeout(900); }
        if (s.menu) await openMenu(page);
        if (s.menuItem) { await openMenu(page); await page.getByRole('button', { name: s.menuItem }).first().click(); await page.waitForTimeout(1200); }
        if (s.ask) { await openMenu(page); await page.getByRole('button', { name: /Ask AI/ }).first().click(); await page.waitForTimeout(800); }
      } catch (e) { errors.push(`step: ${e.message.split('\n')[0]}`); }
      const metrics = await page.evaluate(() => {
        const vw = document.documentElement.clientWidth;
        const describe = el => `${el.tagName.toLowerCase()}${el.className && typeof el.className === 'string' ? '.' + el.className.trim().split(/\s+/).join('.') : ''}`;
        const visible = el => { const st = getComputedStyle(el); return st.visibility !== 'hidden' && st.display !== 'none'; };
        // Overflow: elements poking past the viewport edge, ignoring those clipped by a scroll container.
        const clippedByScroller = el => { for (let p = el.parentElement; p && p !== document.body; p = p.parentElement) { const o = getComputedStyle(p).overflowX; if (o === 'auto' || o === 'scroll' || o === 'hidden' || o === 'clip') return true; } return false; };
        const wide = [...document.querySelectorAll('body *')].filter(el => { const r = el.getBoundingClientRect(); return r.width > 0 && visible(el) && (r.right > vw + 1 || r.left < -1) && !clippedByScroller(el); });
        const leaves = wide.filter(el => !wide.some(other => other !== el && el.contains(other))).slice(0, 8).map(el => `${describe(el)} (${Math.round(el.getBoundingClientRect().right)}px)`);
        const small = [...document.querySelectorAll('button, a, input, select, summary, [role=button]')].filter(el => {
          const r = el.getBoundingClientRect(); if (!r.width || !visible(el)) return false;
          if (el.matches('input[type=checkbox],input[type=radio]')) return false;
          return r.height < 40 || r.width < 40;
        }).slice(0, 10).map(el => `${describe(el)} "${(el.innerText || el.getAttribute('aria-label') || '').trim().slice(0, 24)}" ${Math.round(el.getBoundingClientRect().width)}x${Math.round(el.getBoundingClientRect().height)}`);
        const tinyText = [...document.querySelectorAll('body *')].filter(el => el.childElementCount === 0 && el.innerText?.trim() && visible(el) && parseFloat(getComputedStyle(el).fontSize) < 12).length;
        return { scrollWidth: document.documentElement.scrollWidth, vw, overflow: leaves, small, tinyText, height: document.documentElement.scrollHeight };
      });
      const file = `${s.id}-${width}.png`;
      await page.screenshot({ path: path.join(OUT, file), fullPage: true });
      report.push({ screen: s.id, width, file, ...metrics, errors });
      console.log(`${s.id} @${width}: scroll ${metrics.scrollWidth}/${metrics.vw} overflow ${metrics.overflow.length} small ${metrics.small.length} tiny ${metrics.tinyText}${errors.length ? ' ERR ' + errors.join(' | ') : ''}`);
      await ctx.close();
    }
  }
  fs.writeFileSync(path.join(OUT, 'report.json'), JSON.stringify(report, null, 2));
  await browser.close();
})().catch(e => { console.error(e); process.exit(1); });

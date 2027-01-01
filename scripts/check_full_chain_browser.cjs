// 全链条真浏览器验收：登录 Cookie 会话后遍历教师端核心路由，核对真实数据渲染与控制台错误。
// 用法：node scripts/check_full_chain_browser.cjs <base_url>
const { chromium } = require('C:/Users/QBZ95/.workbuddy/binaries/node/workspace/node_modules/playwright-core');
const BASE = (process.argv[2] || 'http://127.0.0.1:18992').replace(/\/$/, '');

const ROUTES = [
  { path: '/teacher/dashboard', name: '工作台', probe: () => document.body.innerText.length > 200 },
  { path: '/teacher/classes', name: '班级管理', probe: () => document.querySelectorAll('.el-table__row').length >= 2 },
  { path: '/teacher/athletes', name: '运动员名单', probe: () => document.querySelectorAll('.el-table__row').length >= 10 },
  { path: '/teacher/events', name: '项目管理', probe: () => document.querySelectorAll('.el-table__row').length >= 2 },
  { path: '/teacher/venues', name: '场地管理', probe: () => document.querySelectorAll('.el-table__row').length >= 2 },
  { path: '/teacher/registrations', name: '报名管理', probe: () => document.querySelectorAll('.el-table__row').length >= 8 },
  { path: '/teacher/arrange', name: '直接编排', probe: () => document.body.innerText.length > 200 },
  { path: '/teacher/schedule', name: '赛程编排', probe: () => document.querySelectorAll('.mode-switch .el-radio-button').length === 3 },
  { path: '/teacher/scores', name: '成绩录入', probe: () => document.body.innerText.length > 200 },
  { path: '/teacher/ranking', name: '排名统计', probe: () => document.body.innerText.length > 200 },
  { path: '/teacher/meets', name: '届次管理', probe: () => document.body.innerText.includes('第3届') },
  { path: '/teacher/settings', name: '系统设置', probe: () => document.querySelectorAll('.el-tabs__item').length >= 15 },
  { path: '/teacher/help', name: '使用说明书', probe: () => document.querySelectorAll('.cherry-markdown h2').length >= 20 && document.querySelectorAll('.cherry-markdown figure[data-type="mermaid"] svg').length >= 12 }
];

(async () => {
  const browser = await chromium.launch({
    executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe',
    headless: true,
    args: ['--no-sandbox']
  });
  const ctx = await browser.newContext({ viewport: { width: 1360, height: 900 } });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', e => errors.push('PAGEERROR: ' + e.message));
  page.on('console', m => { if (m.type() === 'error') errors.push('CONSOLE: ' + m.text()); });

  const login = await page.request.post(BASE + '/api/auth/login', {
    data: { username: 'admin', password: 'Smoke@2026' },
    headers: { 'X-Requested-With': 'XMLHttpRequest' }
  });
  console.log('BROWSER_LOGIN', login.status());
  if (login.status() !== 200) {
    console.log('FATAL login failed');
    await browser.close();
    process.exit(1);
  }

  let pass = 0, fail = 0;
  for (const route of ROUTES) {
    await page.goto(BASE + '/#' + route.path, { waitUntil: 'domcontentloaded' });
    let ok = false, info = {};
    for (let i = 0; i < 25; i++) {
      await page.waitForTimeout(300);
      try {
        ok = await page.evaluate(route.probe);
        if (ok) break;
      } catch (e) { ok = false; }
    }
    info = await page.evaluate(() => ({
      rows: document.querySelectorAll('.el-table__row').length,
      tabs: document.querySelectorAll('.el-tabs__item').length,
      h2: document.querySelectorAll('.cherry-markdown h2').length,
      svg: document.querySelectorAll('.cherry-markdown figure[data-type="mermaid"] svg').length
    }));
    if (ok) { pass++; console.log('  PASS', route.name, route.path, JSON.stringify(info)); }
    else { fail++; console.log('  FAIL', route.name, route.path, JSON.stringify(info)); }
  }
  console.log('BROWSER_SUMMARY', JSON.stringify({ pass, fail, errors: errors.slice(0, 10) }));
  await browser.close();
  process.exit(fail || errors.length ? 1 : 0);
})().catch(e => { console.error('FATAL', e); process.exit(1); });

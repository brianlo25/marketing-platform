// Console shell: layout, hash router and the admin identity switcher (ADR-0011).
import { identities } from './api.js';
import { append, clear, el, errorAlert, label } from './ui.js';
import * as dashboard from './pages/dashboard.js';
import * as login from './pages/login.js';
import * as campaigns from './pages/campaigns.js';
import * as audiences from './pages/audiences.js';
import * as templates from './pages/templates.js';
import * as tasks from './pages/tasks.js';
import * as summary from './pages/summary.js';
import * as settings from './pages/settings.js';
import * as ops from './pages/ops.js';
import * as simulator from './pages/simulator.js';

const NAV = [
  ['總覽', [['', '首頁總覽']]],
  ['活動模組', [['campaigns', '活動管理']]],
  ['人群圈選', [['audiences', '人群管理']]],
  ['觸達', [['templates', '訊息模板'], ['tasks', '觸達任務'], ['summary', '成效彙總']]],
  ['系統', [['settings', '觸達與活動設定'], ['ops', '維運工具']]],
  ['模擬', [['simulator', '用戶模擬'], ['login', '登入身分']]],
];

// [pattern, page, needs an admin identity]
const ROUTES = [
  ['', dashboard.page, true],
  ['login', login.page, false],
  ['campaigns', campaigns.list, true],
  ['campaigns/new', campaigns.form, true],
  ['campaigns/:id', campaigns.detail, true],
  ['campaigns/:id/edit', campaigns.form, true],
  ['audiences', audiences.list, true],
  ['audiences/new', audiences.form, true],
  ['audiences/import', audiences.importPage, true],
  ['audiences/:id', audiences.detail, true],
  ['audiences/:id/edit', audiences.form, true],
  ['templates', templates.page, true],
  ['tasks', tasks.list, true],
  ['tasks/new', tasks.form, true],
  ['tasks/:id', tasks.detail, true],
  ['tasks/:id/edit', tasks.form, true],
  ['summary', summary.page, true],
  ['settings', settings.page, true],
  ['ops', ops.page, true],
  ['simulator', simulator.page, false],
];

let leaveHooks = [];

function currentPath() {
  return decodeURIComponent(location.hash.replace(/^#\/?/, '')).split('?')[0].replace(/\/$/, '');
}

function match(path) {
  const parts = path ? path.split('/') : [];
  for (const [pattern, page, secured] of ROUTES) {
    const want = pattern ? pattern.split('/') : [];
    if (want.length !== parts.length) {
      continue;
    }
    const params = {};
    const ok = want.every((w, i) => {
      if (w.startsWith(':')) {
        params[w.slice(1)] = parts[i];
        return /^\d+$/.test(parts[i]);
      }
      return w === parts[i];
    });
    if (ok) {
      return { page, params, secured };
    }
  }
  return null;
}

export function go(path) {
  location.hash = '#/' + path;
}

const ctx = {
  go,
  refresh: () => render(),
  onLeave: fn => leaveHooks.push(fn),
};

function identityBar() {
  const list = identities.list();
  const current = identities.current();
  const box = el('div', { class: 'identity' });
  if (!current) {
    append(box, [el('span', { class: 'muted' }, '尚未登入'), el('a', { class: 'btn small', href: '#/login' }, '登入')]);
    return box;
  }
  const chooser = el('select', {
    'aria-label': '目前身分',
    onchange: e => {
      identities.use(e.target.value);
      render();
    },
  }, list.map(i => el('option', { value: i.adminId, selected: i.adminId === current.adminId },
    `${i.adminId}（${label(i.role)}）${identities.expired(i) ? '・已過期' : ''}`)));
  append(box, [el('span', { class: 'muted' }, '身分'), chooser,
    identities.expired(current) ? el('span', { class: 'badge bad' }, 'token 已過期') : null,
    el('a', { class: 'btn small', href: '#/login' }, '管理身分')]);
  return box;
}

function layout(path) {
  const top = path.split('/')[0];
  const side = el('nav', { class: 'side' },
    el('div', { class: 'brand' }, 'Marketing Console', el('small', null, '電商行銷活動系統・營運後台')),
    NAV.map(([group, items]) => [
      el('div', { class: 'nav-group' }, group),
      items.map(([href, text]) => el('a', { href: '#/' + href, class: top === href ? 'active' : '' }, text)),
    ]));
  const content = el('div', { class: 'content' });
  const main = el('div', { class: 'main' },
    el('header', { class: 'topbar' }, el('span', { class: 'spacer' }), identityBar()), content);
  return { root: el('div', { class: 'layout' }, side, main), content };
}

async function render() {
  leaveHooks.forEach(fn => {
    try {
      fn();
    } catch (e) {
      // a page cleanup must not stop the next page
    }
  });
  leaveHooks = [];
  const path = currentPath();
  const found = match(path);
  if (found && found.secured && !identities.current()) {
    go('login');
    return;
  }
  const app = clear(document.getElementById('app'));
  const { root, content } = layout(path);
  app.appendChild(root);
  if (!found) {
    content.appendChild(errorAlert(new Error('找不到頁面：' + path)));
    return;
  }
  content.appendChild(el('div', { class: 'loading' }, '載入中…'));
  try {
    const node = await found.page(found.params, ctx);
    if (currentPath() !== path) {
      return;
    }
    clear(content);
    append(content, [node]);
  } catch (e) {
    clear(content);
    content.appendChild(errorAlert(e));
  }
  window.scrollTo(0, 0);
}

window.addEventListener('hashchange', render);
render();

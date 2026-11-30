// Home: counts by status, the latest campaigns and tasks, and the demo flow (PRD 4.4).
import { admin, query } from '../api.js';
import { badge, card, el, fmt, label, lazy, link, panel, table } from '../ui.js';

const CAMPAIGN_STATUSES = ['DRAFT', 'PENDING_REVIEW', 'PUBLISHED', 'RUNNING', 'ENDED', 'OFFLINE'];
const TASK_STATUSES = ['SCHEDULED', 'RUNNING', 'ACTIVE', 'PAUSED', 'COMPLETED'];

async function counts(path, statuses) {
  const totals = await Promise.all(statuses.map(status => admin('GET', path + query({ status, page: 1, size: 1 }))
    .then(d => d.total).catch(() => null)));
  return el('div', { class: 'cards' }, statuses.map((s, i) => card(label(s), totals[i] === null ? '—'
    : fmt.num(totals[i]))));
}

const FLOW = [
  ['audiences/new', '建立人群', '用規則樹圈人並預估人數，靜態人群產生快照'],
  ['campaigns/new', '建立活動', '設定玩法、門檻、獎品庫存與預算'],
  ['campaigns', '送審與核准', '營運送審，切換審核主管核准並預熱'],
  ['tasks/new', '建立觸達', '選模板、人群與轉換目標，排程發送'],
  ['simulator', '用戶參與', '模擬用戶點擊推播、領券、下單核銷'],
  ['summary', '查看成效', '送達、點擊、轉換與核銷'],
];

export function page() {
  const flow = panel('Demo 流程',
    el('div', { class: 'steps' }, FLOW.map(([href, title, text], i) => el('a', { class: 'step', href: '#/' + href },
      el('b', null, el('span', { class: 'no' }, String(i + 1)), title), el('span', { class: 'muted' }, text)))));

  const campaigns = panel('活動', lazy(() => counts('/api/v1/admin/campaigns', CAMPAIGN_STATUSES)),
    lazy(async () => {
      const data = await admin('GET', '/api/v1/admin/campaigns' + query({ page: 1, size: 5 }));
      return table([
        { title: '名稱', render: c => link('#/campaigns/' + c.id, c.name) },
        { title: '玩法', render: c => label(c.playType) },
        { title: '狀態', render: c => badge(c.status) },
        { title: '開始', render: c => fmt.time(c.startAt) },
      ], data.items, { empty: '還沒有活動' });
    }));

  const tasks = panel('觸達任務', lazy(() => counts('/api/v1/admin/reach-tasks', TASK_STATUSES)),
    lazy(async () => {
      const data = await admin('GET', '/api/v1/admin/reach-tasks' + query({ page: 1, size: 5 }));
      return table([
        { title: '名稱', render: t => link('#/tasks/' + t.id, t.name) },
        { title: '類型', render: t => label(t.taskType) },
        { title: '通道', render: t => label(t.channel) },
        { title: '狀態', render: t => badge(t.status) },
      ], data.items, { empty: '還沒有觸達任務' });
    }));

  return el('div', null, el('div', { class: 'page-head' }, el('h1', null, '首頁總覽')), flow,
    el('div', { class: 'grid2' }, campaigns, tasks));
}

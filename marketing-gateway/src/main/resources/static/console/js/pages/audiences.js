// Audiences (PRD 5.2, docs/design/03-api.md 2.2): list, rule-tree form with estimate, detail with snapshots,
// versions and a match test, CSV import.
import { admin, query } from '../api.js';
import {
  append, badge, button, card, clear, confirmModal, el, errorAlert, field, fmt, kv, label, lazy, link, modal, pager,
  panel, select, table, textOrNull, toast,
} from '../ui.js';
import { builder, emptyRule, ruleText, serialize } from './rules.js';

const BASE = '/api/v1/admin/audiences';

function loadTags() {
  return admin('GET', '/api/v1/admin/tags');
}

// ------------------------------------------------------------------ list

export function list(params, ctx) {
  const state = { page: 1 };
  const type = select(['STATIC', 'DYNAMIC'], '', {}, '全部類型');
  const status = select(['ACTIVE', 'DISABLED'], '', {}, '全部狀態');
  const keyword = el('input', { placeholder: '名稱關鍵字' });
  const result = el('div');
  const load = async () => {
    clear(result).appendChild(el('div', { class: 'loading' }, '載入中…'));
    try {
      const data = await admin('GET', BASE + query({ type: type.value, status: status.value,
        keyword: keyword.value.trim(), page: state.page, size: 20 }));
      clear(result);
      append(result, [table([
        { title: '名稱', render: a => link('#/audiences/' + a.id, a.name) },
        { title: '類型', render: a => label(a.type) },
        { title: '來源', render: a => label(a.origin) },
        { title: '狀態', render: a => badge(a.status) },
        { title: '版本', render: a => a.currentVersion ? 'v' + a.currentVersion : '—' },
        { title: '最新快照', key: 'latestSnapshotId' },
        { title: '建立者', key: 'createdBy' },
        { title: '更新', render: a => fmt.time(a.updatedAt) },
      ], data.items, { empty: '沒有符合的人群' }), pager(data, p => { state.page = p; load(); })]);
    } catch (e) {
      clear(result).appendChild(errorAlert(e));
    }
  };
  keyword.addEventListener('keydown', e => e.key === 'Enter' && load());
  load();
  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, '人群管理'), el('span', { class: 'spacer' }),
      el('a', { class: 'btn', href: '#/audiences/import' }, '匯入 CSV'),
      el('a', { class: 'btn primary', href: '#/audiences/new' }, '新增人群')),
    el('div', { class: 'panel' },
      el('div', { class: 'filters' }, field('類型', type), field('狀態', status), field('關鍵字', keyword),
        el('button', { class: 'primary', onclick: () => { state.page = 1; load(); } }, '查詢')),
      result));
}

// ------------------------------------------------------------------ form

function estimateView(e) {
  return el('div', { class: 'cards', style: 'margin:12px 0 0' },
    card('預估人數', fmt.num(e.estimatedCount), e.exact ? '精確值' : '抽樣推估'),
    card('資料來源', e.source, e.source === 'ES' ? `ES 候選 ${fmt.num(e.candidateCount)}` : 'ES 不可用，改用 MySQL'),
    card('耗時', fmt.num(e.elapsedMs) + ' ms', e.sampleSize ? `抽樣 ${fmt.num(e.sampleSize)}` : null));
}

export async function form(params, ctx) {
  const [tags, existing] = await Promise.all([loadTags(),
    params.id ? admin('GET', `${BASE}/${params.id}`) : Promise.resolve(null)]);
  if (existing && existing.audience.origin === 'IMPORT') {
    throw new Error('匯入的人群沒有規則，無法修改規則');
  }
  const a = existing ? existing.audience : {};
  const root = existing && existing.ruleTree ? JSON.parse(JSON.stringify(existing.ruleTree)) : emptyRule();
  const original = existing ? JSON.stringify(serialize(root)) : null;
  const name = el('input', { value: a.name || '', maxlength: 100 });
  const description = el('textarea', { value: a.description || '' });
  const type = select([['STATIC', '靜態（快照，發送時名單固定）'], ['DYNAMIC', '動態（即時判斷）']], a.type || 'STATIC',
    { disabled: Boolean(existing) });
  const estimate = el('div');
  const notice = el('div');

  const runEstimate = async () => {
    clear(estimate);
    try {
      estimate.appendChild(estimateView(await admin('POST', `${BASE}/estimate`, { ruleTree: serialize(root) })));
    } catch (e) {
      estimate.appendChild(errorAlert(e));
    }
  };

  const save = async () => {
    clear(notice);
    try {
      const ruleTree = serialize(root);
      let saved;
      if (existing) {
        const body = { name: name.value.trim(), description: textOrNull(description.value) };
        if (JSON.stringify(ruleTree) !== original) {
          body.ruleTree = ruleTree;
        }
        saved = await admin('PUT', `${BASE}/${existing.audience.id}`, body);
      } else {
        saved = await admin('POST', BASE, { name: name.value.trim(), description: textOrNull(description.value),
          type: type.value, ruleTree });
      }
      toast(existing ? '已儲存' : '人群已建立（v1）', 'ok');
      ctx.go('audiences/' + saved.audience.id);
    } catch (e) {
      notice.appendChild(errorAlert(e));
      window.scrollTo(0, 0);
    }
  };

  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, existing ? `修改人群：${a.name}` : '新增人群'),
      el('span', { class: 'spacer' }),
      el('a', { class: 'btn', href: existing ? '#/audiences/' + a.id : '#/audiences' }, '取消')),
    notice,
    panel('基本資訊', el('div', { class: 'form' }, field('名稱', name, { required: true }),
      field('類型', type, { hint: existing ? '建立後不能變更類型' : null }),
      field('說明', description, { wide: true }))),
    panel('圈選規則',
      el('p', { class: 'muted' }, '深度 ≤ 5、條件 ≤ 30 個。屬性沒有值時條件不成立；「近 N 天」含今天（台北時間）。'
        + (existing ? '修改規則會產生新版本，已鎖定舊版本的活動與任務不受影響。' : '')),
      builder(root, tags),
      el('div', { class: 'row', style: 'margin-top:12px' }, button('預估人數', runEstimate)),
      estimate),
    el('div', { class: 'row' }, button(existing ? '儲存' : '建立人群', save, { kind: 'primary' })));
}

// ------------------------------------------------------------------ import

export function importPage(params, ctx) {
  const name = el('input', { maxlength: 100 });
  const description = el('input');
  const file = el('input', { type: 'file', accept: '.csv,text/csv,text/plain' });
  const notice = el('div');
  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, '匯入 CSV 人群'), el('span', { class: 'spacer' }),
      el('a', { class: 'btn', href: '#/audiences' }, '取消')),
    notice,
    panel(null,
      el('p', { class: 'muted' }, 'CSV 一行一個 userId，可有 userId 標題列；最多 10 萬行、4 MB。匯入後直接建立靜態人群與快照。'),
      el('div', { class: 'form' }, field('名稱', name, { required: true }), field('說明', description),
        field('檔案', file, { required: true })),
      el('div', { class: 'row', style: 'margin-top:12px' }, button('匯入', async () => {
        clear(notice);
        if (!file.files[0]) {
          toast('請選擇檔案', 'error');
          return;
        }
        const form = new FormData();
        form.append('name', name.value.trim());
        if (description.value.trim()) {
          form.append('description', description.value.trim());
        }
        form.append('file', file.files[0]);
        try {
          const saved = await admin('POST', `${BASE}/import`, undefined, { form });
          toast('匯入完成', 'ok');
          ctx.go('audiences/' + saved.audience.id);
        } catch (e) {
          notice.appendChild(errorAlert(e));
        }
      }, { kind: 'primary' }))));
}

// ------------------------------------------------------------------ detail

async function showMembers(snapshot) {
  const box = el('div');
  let cursor = null;
  const more = el('button', { type: 'button' }, '載入更多');
  const ids = el('pre', { class: 'json' });
  const all = [];
  const load = async () => {
    const page = await admin('GET', `/api/v1/admin/snapshots/${snapshot.id}/members` + query({ cursor, size: 200 }));
    all.push(...page.items);
    ids.textContent = all.join('\n');
    cursor = page.nextCursor;
    more.hidden = !cursor;
  };
  more.addEventListener('click', () => load().catch(e => box.appendChild(errorAlert(e))));
  try {
    await load();
  } catch (e) {
    box.appendChild(errorAlert(e));
  }
  append(box, [el('p', { class: 'muted' }, `快照 ${snapshot.id}，共 ${fmt.num(snapshot.totalCount)} 人`), ids, more]);
  await modal({ title: '快照成員', body: box });
}

function snapshotsPanel(a, ctx) {
  return panel('快照', lazy(async () => {
    const list = await admin('GET', `${BASE}/${a.id}/snapshots`);
    return table([
      { title: '快照 ID', render: s => el('code', null, s.id) },
      { title: '版本', render: s => s.versionNo ? 'v' + s.versionNo : '—' },
      { title: '用途', key: 'purpose' },
      { title: '狀態', render: s => badge(s.status) },
      { title: '人數', key: 'totalCount', num: true },
      { title: '已掃描', key: 'scannedUsers', num: true },
      { title: '完成', render: s => fmt.time(s.finishedAt) },
      { title: '到期', render: s => fmt.time(s.expireAt) },
      { title: '', render: s => s.status === 'COMPLETED'
          ? el('button', { class: 'small', onclick: () => showMembers(s) }, '成員') : (s.errorMessage || '') },
    ], list, { empty: '還沒有快照' });
  }));
}

function matchPanel(a) {
  const ids = el('input', { class: 'wide', placeholder: '用戶 ID，以逗號分隔（最多 100 個）' });
  const out = el('div');
  return panel('命中測試',
    el('p', { class: 'muted' }, '檢查指定用戶是否在人群內（動態人群用目前版本，靜態人群用最新快照）。'),
    el('div', { class: 'row' }, ids, button('測試', async () => {
      clear(out);
      const userIds = ids.value.split(/[,\s]+/).filter(Boolean);
      try {
        const r = await admin('POST', `${BASE}/${a.id}/match`, { userIds });
        const hit = new Set(r.matchedUserIds.map(String));
        out.appendChild(table([
          { title: '用戶', render: u => u },
          { title: '結果', render: u => hit.has(String(u)) ? el('span', { class: 'badge ok' }, '命中')
              : el('span', { class: 'badge' }, '不在人群') },
        ], userIds));
      } catch (e) {
        out.appendChild(errorAlert(e));
      }
    })), out);
}

export async function detail(params, ctx) {
  const [d, tags] = await Promise.all([admin('GET', `${BASE}/${params.id}`), loadTags()]);
  const a = d.audience;
  const actions = [];
  if (a.origin === 'RULE') {
    actions.push(el('a', { class: 'btn', href: `#/audiences/${a.id}/edit` }, '修改'));
  }
  if (a.type === 'STATIC' && a.origin === 'RULE' && a.status === 'ACTIVE') {
    actions.push(button('產生快照', async () => {
      const s = await admin('POST', `${BASE}/${a.id}/snapshots`);
      toast(`已建立快照 ${s.id}（${label(s.status)}），排程每 5 秒計算`, 'ok');
      ctx.refresh();
    }, { kind: 'primary' }));
  }
  actions.push(a.status === 'ACTIVE'
    ? button('停用', async () => { await admin('POST', `${BASE}/${a.id}/disable`); ctx.refresh(); })
    : button('啟用', async () => { await admin('POST', `${BASE}/${a.id}/enable`); ctx.refresh(); }));
  actions.push(button('刪除', async () => {
    if (await confirmModal('刪除人群', `確定刪除「${a.name}」？被活動或任務引用時無法刪除。`, { kind: 'danger', ok: '刪除' })) {
      await admin('DELETE', `${BASE}/${a.id}`);
      toast('已刪除', 'ok');
      ctx.go('audiences');
    }
  }, { kind: 'danger' }));

  const snap = d.latestSnapshot;
  const info = panel('基本資訊', kv([
    ['人群 ID', el('code', null, a.id)],
    ['類型', label(a.type)], ['來源', label(a.origin)], ['目前版本', a.currentVersion ? 'v' + a.currentVersion : '—'],
    ['最新快照', snap ? el('span', null, badge(snap.status), ` ${fmt.num(snap.totalCount)} 人・${fmt.time(snap.finishedAt)}`)
      : '—'],
    ['引用中', `${d.activeReferences} 個活動／任務`],
    ['建立', `${a.createdBy}・${fmt.time(a.createdAt)}`],
    ['說明', a.description],
  ]));
  const rule = panel('目前規則', el('pre', { class: 'rule-text' }, ruleText(d.ruleTree, tags)),
    a.origin === 'RULE' ? el('div', { class: 'row', style: 'margin-top:12px' }, button('預估人數', async b => {
      const e = await admin('POST', `${BASE}/estimate`, { ruleTree: d.ruleTree });
      b.parentNode.after(estimateView(e));
    })) : null);

  const versions = panel('版本歷史', lazy(async () => table([
    { title: '版本', render: v => 'v' + v.versionNo },
    { title: '條件數', key: 'leafCount', num: true },
    { title: '深度', key: 'depth', num: true },
    { title: '建立', render: v => `${v.createdBy}・${fmt.time(v.createdAt)}` },
    { title: '規則', render: v => el('button', { class: 'small', onclick: () => modal({ title: `v${v.versionNo} 規則`,
        body: el('pre', { class: 'rule-text' }, ruleText(v.ruleTree, tags)) }) }, '檢視') },
  ], await admin('GET', `${BASE}/${a.id}/versions`), { empty: '沒有版本（匯入的人群）' })));

  const refs = panel('引用', lazy(async () => table([
    { title: '類型', key: 'refType' },
    { title: 'ID', render: r => r.refType === 'CAMPAIGN' ? link('#/campaigns/' + r.refId, r.refId)
        : r.refType === 'REACH_TASK' ? link('#/tasks/' + r.refId, r.refId) : String(r.refId) },
    { title: '鎖定', render: r => r.snapshotId ? `快照 ${r.snapshotId}` : r.versionNo ? 'v' + r.versionNo : '—' },
    { title: '狀態', render: r => r.active ? el('span', { class: 'badge ok' }, '引用中') : el('span', { class: 'badge' }, '已釋放') },
    { title: '更新', render: r => fmt.time(r.updatedAt) },
  ], await admin('GET', `${BASE}/${a.id}/references`), { empty: '沒有被引用' })));

  return el('div', null,
    el('div', { class: 'page-head' }, el('a', { href: '#/audiences' }, '← 人群列表'), el('h1', null, a.name),
      badge(a.status), el('span', { class: 'spacer' }), actions,
      el('button', { onclick: () => ctx.refresh() }, '重新整理')),
    el('div', { class: 'grid2' }, info, rule), snapshotsPanel(a, ctx), el('div', { class: 'grid2' }, versions, refs),
    matchPanel(a));
}

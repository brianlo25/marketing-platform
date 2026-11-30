// Campaigns (PRD 5.1, docs/design/03-api.md 1.1): list, draft form, detail with the review flow and outcomes.
import { admin, allPages, identities, query } from '../api.js';
import {
  append, badge, button, card, clear, confirmModal, el, errorAlert, errorText, field, fmt, fromLocalInput, kv, label, lazy, link,
  localInputIn, modal, numberOrNull, pager, panel, promptModal, select, table, textOrNull, toLocalInput, toast,
} from '../ui.js';

const STATUSES = ['DRAFT', 'PENDING_REVIEW', 'PUBLISHED', 'RUNNING', 'ENDED', 'OFFLINE'];
const PLAY_TYPES = ['COUPON_CLAIM', 'LOTTERY'];
const LEVELS = ['NORMAL', 'SILVER', 'GOLD', 'PLATINUM'];
const COUPON_TYPES = ['FIXED_AMOUNT', 'PERCENTAGE', 'FREE_SHIPPING'];
const BASE = '/api/v1/admin/campaigns';

/** Preheat status (NONE / DONE / FAILED): stock and settings loaded into Redis (PRD CMP-008). */
function preheat(status) {
  if (!status || status === 'NONE') {
    return el('span', { class: 'badge' }, '未預熱');
  }
  return status === 'DONE' ? el('span', { class: 'badge ok' }, '已預熱') : badge(status);
}

// ------------------------------------------------------------------ list

export function list(params, ctx) {
  const state = { page: 1, size: 20 };
  const status = select(STATUSES, '', {}, '全部狀態');
  const playType = select(PLAY_TYPES, '', {}, '全部玩法');
  const keyword = el('input', { placeholder: '名稱關鍵字' });
  const result = el('div');

  async function load() {
    clear(result).appendChild(el('div', { class: 'loading' }, '載入中…'));
    try {
      const data = await admin('GET', BASE + query({
        status: status.value, playType: playType.value, keyword: keyword.value.trim(), page: state.page,
        size: state.size,
      }));
      clear(result);
      append(result, [table([
        { title: '名稱', render: c => link('#/campaigns/' + c.id, c.name) },
        { title: '玩法', render: c => label(c.playType) },
        { title: '狀態', render: c => badge(c.status) },
        { title: '預熱', render: c => preheat(c.preheatStatus) },
        { title: '開始', render: c => fmt.time(c.startAt) },
        { title: '結束', render: c => fmt.time(c.endAt) },
        { title: '獎品', key: 'prizeCount', num: true },
        { title: '建立者', key: 'createdBy' },
      ], data.items, { empty: '沒有符合的活動' }), pager(data, p => { state.page = p; load(); })]);
    } catch (e) {
      clear(result).appendChild(errorAlert(e));
    }
  }

  const search = () => { state.page = 1; load(); };
  keyword.addEventListener('keydown', e => e.key === 'Enter' && search());
  load();
  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, '活動管理'), el('span', { class: 'spacer' }),
      el('a', { class: 'btn primary', href: '#/campaigns/new' }, '新增活動')),
    el('div', { class: 'panel' },
      el('div', { class: 'filters' }, field('狀態', status), field('玩法', playType), field('關鍵字', keyword),
        el('button', { class: 'primary', onclick: search }, '查詢')),
      result));
}

// ------------------------------------------------------------------ form

function prizeEditor(prize, playType, onRemove) {
  const coupon = (prize && prize.coupon) || {};
  const validity = coupon.validity || { type: 'RELATIVE', days: 7 };
  const refs = {
    name: el('input', { value: prize ? prize.name : '' }),
    probabilityBp: el('input', { type: 'number', min: 1, max: 10000, value: prize ? prize.probabilityBp ?? '' : '' }),
    stockTotal: el('input', { type: 'number', min: 1, value: prize ? prize.stockTotal ?? '' : 100 }),
    type: select(COUPON_TYPES, coupon.type || 'FIXED_AMOUNT'),
    faceValue: el('input', { type: 'number', step: '0.01', value: coupon.faceValue ?? 100 }),
    discountPercent: el('input', { type: 'number', step: '0.01', value: coupon.discountPercent ?? '' }),
    minSpend: el('input', { type: 'number', step: '0.01', value: coupon.minSpend ?? 0 }),
    maxDiscount: el('input', { type: 'number', step: '0.01', value: coupon.maxDiscount ?? '' }),
    validityType: select([['RELATIVE', '領取後 N 天'], ['FIXED', '固定期間']], validity.type),
    days: el('input', { type: 'number', min: 1, max: 365, value: validity.days ?? 7 }),
    from: el('input', { type: 'datetime-local', value: toLocalInput(validity.from) }),
    to: el('input', { type: 'datetime-local', value: toLocalInput(validity.to) }),
  };
  const probability = field('中獎機率（萬分比）', refs.probabilityBp, { hint: '例：500 = 5%；各獎品合計 ≤ 10000' });
  const face = field('面額', refs.faceValue);
  const percent = field('折扣 %', refs.discountPercent, { hint: '例：15 = 打 85 折' });
  const max = field('最高折抵', refs.maxDiscount);
  const days = field('有效天數', refs.days);
  const from = field('有效起', refs.from);
  const to = field('有效迄', refs.to);
  const sync = () => {
    probability.hidden = playType() !== 'LOTTERY';
    face.hidden = refs.type.value !== 'FIXED_AMOUNT';
    percent.hidden = refs.type.value !== 'PERCENTAGE';
    max.hidden = refs.type.value !== 'PERCENTAGE';
    days.hidden = refs.validityType.value !== 'RELATIVE';
    from.hidden = to.hidden = refs.validityType.value !== 'FIXED';
  };
  refs.type.addEventListener('change', sync);
  refs.validityType.addEventListener('change', sync);
  const node = el('div', { class: 'panel', style: 'background:#fbfcfe' },
    el('div', { class: 'row', style: 'margin-bottom:8px' }, el('b', null, '獎品'), el('span', { class: 'spacer' }),
      el('button', { class: 'small danger', type: 'button', onclick: onRemove }, '移除')),
    el('div', { class: 'form' },
      field('獎品名稱', refs.name, { required: true }), field('庫存', refs.stockTotal), probability,
      field('券類型', refs.type), face, percent, max, field('低消門檻', refs.minSpend),
      field('有效期', refs.validityType), days, from, to));
  sync();
  return {
    node, sync,
    value: () => {
      const type = refs.type.value;
      return {
        name: refs.name.value.trim(),
        probabilityBp: playType() === 'LOTTERY' ? numberOrNull(refs.probabilityBp.value) : null,
        stockTotal: numberOrNull(refs.stockTotal.value),
        coupon: {
          type,
          faceValue: type === 'FIXED_AMOUNT' ? numberOrNull(refs.faceValue.value) : null,
          discountPercent: type === 'PERCENTAGE' ? numberOrNull(refs.discountPercent.value) : null,
          minSpend: numberOrNull(refs.minSpend.value),
          maxDiscount: type === 'PERCENTAGE' ? numberOrNull(refs.maxDiscount.value) : null,
          validity: refs.validityType.value === 'RELATIVE'
            ? { type: 'RELATIVE', days: numberOrNull(refs.days.value) }
            : { type: 'FIXED', from: fromLocalInput(refs.from.value), to: fromLocalInput(refs.to.value) },
        },
      };
    },
  };
}

export async function form(params, ctx) {
  const editing = params.id ? await admin('GET', `${BASE}/${params.id}`) : null;
  if (editing && editing.status !== 'DRAFT') {
    throw new Error('只有草稿可以編輯');
  }
  const audiences = await allPages('/api/v1/admin/audiences', { status: 'ACTIVE' }).catch(() => []);
  const c = editing || {};
  const eligibility = c.eligibility || {};
  const limits = c.limits || {};

  const f = {
    name: el('input', { value: c.name || '', maxlength: 100 }),
    description: el('textarea', { value: c.description || '' }),
    playType: select(PLAY_TYPES, c.playType || 'COUPON_CLAIM'),
    startAt: el('input', { type: 'datetime-local', value: c.startAt ? toLocalInput(c.startAt) : localInputIn(5) }),
    endAt: el('input', { type: 'datetime-local', value: c.endAt ? toLocalInput(c.endAt) : localInputIn(3 * 24 * 60) }),
    budgetAmount: el('input', { type: 'number', step: '0.01', value: c.budgetAmount ?? 10000 }),
    minMemberLevel: select(LEVELS, eligibility.minMemberLevel || '', {}, '不限'),
    newCustomerOnly: el('input', { type: 'checkbox', checked: eligibility.newCustomerOnly }),
    audienceId: select(audiences.map(a => [a.id, `${a.name}（${label(a.type)}）`]),
      eligibility.audienceId || '', {}, '不限人群'),
    total: el('input', { type: 'number', min: 1, value: limits.total ?? 1 }),
    daily: el('input', { type: 'number', min: 1, value: limits.daily ?? '' }),
    mutexGroup: el('input', { value: c.mutexGroup || '', placeholder: '例：double11' }),
  };
  const prizes = [];
  const prizeBox = el('div', { class: 'stack' });
  const addPrize = prize => {
    const editor = prizeEditor(prize, () => f.playType.value, () => {
      prizes.splice(prizes.indexOf(editor), 1);
      editor.node.remove();
    });
    prizes.push(editor);
    prizeBox.appendChild(editor.node);
  };
  (c.prizes && c.prizes.length ? c.prizes : [{ name: '100 元折價券', stockTotal: 100,
    coupon: { type: 'FIXED_AMOUNT', faceValue: 100, minSpend: 500, validity: { type: 'RELATIVE', days: 7 } } }])
    .forEach(addPrize);
  f.playType.addEventListener('change', () => prizes.forEach(p => p.sync()));
  const notice = el('div');

  const body = () => ({
    name: f.name.value.trim(),
    description: textOrNull(f.description.value),
    playType: f.playType.value,
    startAt: fromLocalInput(f.startAt.value),
    endAt: fromLocalInput(f.endAt.value),
    budgetAmount: numberOrNull(f.budgetAmount.value),
    eligibility: {
      minMemberLevel: f.minMemberLevel.value || null,
      newCustomerOnly: f.newCustomerOnly.checked,
      audienceId: f.audienceId.value || null,
    },
    limits: { total: numberOrNull(f.total.value), daily: numberOrNull(f.daily.value) },
    mutexGroup: textOrNull(f.mutexGroup.value),
    prizes: prizes.map(p => p.value()),
    version: editing ? editing.version : undefined,
  });

  const save = async submitAfter => {
    clear(notice);
    try {
      const saved = editing ? await admin('PUT', `${BASE}/${editing.id}`, body())
        : await admin('POST', BASE, body());
      if (submitAfter) {
        try {
          await admin('POST', `${BASE}/${saved.id}/submit`);
          toast('已儲存並提交審核', 'ok');
        } catch (e) {
          toast('草稿已儲存，但提交審核失敗：' + errorText(e), 'error');
          ctx.go(`campaigns/${saved.id}`);
          return;
        }
      } else {
        toast('草稿已儲存', 'ok');
      }
      ctx.go(`campaigns/${saved.id}`);
    } catch (e) {
      notice.appendChild(errorAlert(e));
      window.scrollTo(0, 0);
    }
  };

  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, editing ? '編輯活動草稿' : '新增活動'),
      el('span', { class: 'spacer' }), el('a', { class: 'btn', href: editing ? '#/campaigns/' + editing.id
        : '#/campaigns' }, '取消')),
    notice,
    panel('基本資訊', el('div', { class: 'form' },
      field('活動名稱', f.name, { required: true }), field('玩法', f.playType, { required: true }),
      field('開始時間（台北）', f.startAt), field('結束時間（台北）', f.endAt), field('預算（元）', f.budgetAmount),
      field('互斥群組', f.mutexGroup, { hint: '同群組的活動每人只能參與一個' }),
      field('說明', f.description, { wide: true }))),
    panel('參與門檻與限額', el('div', { class: 'form' },
      field('最低會員等級', f.minMemberLevel),
      field('新客限定', el('label', { class: 'check' }, f.newCustomerOnly, '只限新客')),
      field('指定人群', f.audienceId, { hint: '提交審核時鎖定人群版本或快照' }),
      field('每人總次數', f.total), field('每人每日次數', f.daily, { hint: '留空 = 不限' }))),
    panel('獎品', prizeBox, el('button', { type: 'button', style: 'margin-top:12px', onclick: () => {
      if (prizes.length >= 10) {
        toast('最多 10 個獎品', 'error');
        return;
      }
      addPrize(null);
    } }, '+ 新增獎品')),
    el('p', { class: 'hint' }, '草稿只檢查格式；提交審核時才做完整的業務驗證（PRD 6.1），違規項目會一次列出。'),
    el('div', { class: 'row' }, button('儲存草稿', () => save(false), { kind: 'primary' }),
      button('儲存並提交審核', () => save(true))));
}

// ------------------------------------------------------------------ detail

function eligibilityText(e) {
  if (!e) {
    return '不限';
  }
  const parts = [];
  if (e.minMemberLevel) {
    parts.push(`會員 ≥ ${label(e.minMemberLevel)}`);
  }
  if (e.newCustomerOnly) {
    parts.push('新客限定');
  }
  if (e.audienceId) {
    parts.push(`人群 ${e.audienceId}` + (e.audienceType ? `（${label(e.audienceType)}`
      + (e.audienceVersion ? ` v${e.audienceVersion}` : '') + (e.audienceSnapshotId ? ` 快照 ${e.audienceSnapshotId}` : '')
      + '）' : ''));
  }
  return parts.length ? parts.join('、') : '不限';
}

function couponText(c) {
  if (!c) {
    return '—';
  }
  const value = c.type === 'FIXED_AMOUNT' ? `折 ${fmt.money(c.faceValue)}`
    : c.type === 'PERCENTAGE' ? `${c.discountPercent}% off` + (c.maxDiscount ? `，最高 ${fmt.money(c.maxDiscount)}` : '')
      : '免運';
  const v = c.validity || {};
  const validity = v.type === 'RELATIVE' ? `領取後 ${v.days} 天` : v.type === 'FIXED'
    ? `${fmt.time(v.from)} ~ ${fmt.time(v.to)}` : '';
  return `${label(c.type)}：${value}，低消 ${fmt.money(c.minSpend)}；${validity}`;
}

function statusActions(c, ctx) {
  const id = c.id;
  const act = async (path, body, message) => {
    const r = await admin('POST', `${BASE}/${id}/${path}`, body);
    toast(`${message}：${label(r.status)}` + (r.preheatStatus ? `（預熱 ${label(r.preheatStatus)}）` : ''), 'ok');
    ctx.refresh();
  };
  const me = identities.current();
  const buttons = [];
  switch (c.status) {
    case 'DRAFT':
      buttons.push(el('a', { class: 'btn', href: `#/campaigns/${id}/edit` }, '編輯'));
      buttons.push(button('提交審核', () => act('submit', undefined, '已提交'), { kind: 'primary' }));
      buttons.push(button('刪除', async () => {
        if (await confirmModal('刪除草稿', `確定刪除「${c.name}」？`, { kind: 'danger', ok: '刪除' })) {
          await admin('DELETE', `${BASE}/${id}`);
          toast('已刪除', 'ok');
          ctx.go('campaigns');
        }
      }, { kind: 'danger' }));
      break;
    case 'PENDING_REVIEW':
      buttons.push(button('撤回', () => act('withdraw', undefined, '已撤回')));
      buttons.push(button('核准', () => act('approve', undefined, '已核准'), {
        kind: 'primary', title: me && me.adminId === c.createdBy ? '不能審核自己建立的活動，請切換審核主管身分' : '',
      }));
      buttons.push(button('駁回', async () => {
        const reason = await promptModal('駁回活動', '駁回原因');
        if (reason) {
          await act('reject', { reason }, '已駁回');
        }
      }, { kind: 'danger' }));
      break;
    case 'PUBLISHED':
    case 'RUNNING':
      if (c.status === 'RUNNING') {
        buttons.push(button('延長結束時間', () => extend(c, ctx)));
        buttons.push(button('對帳', async () => {
          const report = await admin('POST', `${BASE}/${id}/reconcile`);
          await modal({ title: '對帳結果', body: report ? el('pre', { class: 'json' }, JSON.stringify(report, null, 2))
            : el('p', null, '活動尚未預熱，沒有可對帳的資料') });
        }));
      }
      buttons.push(button('重新預熱', () => act('preheat', undefined, '已預熱')));
      buttons.push(button('下線', async () => {
        const reason = await promptModal('下線活動', '下線原因（用戶將無法再參與）');
        if (reason) {
          await act('offline', { reason }, '已下線');
        }
      }, { kind: 'danger' }));
      break;
    default:
  }
  return buttons;
}

async function extend(c, ctx) {
  const input = el('input', { type: 'datetime-local', value: toLocalInput(c.endAt) });
  const result = await modal({
    title: '延長結束時間', body: field('新的結束時間（只能延後）', input),
    actions: [{ text: '取消', value: null }, {
      text: '確定', kind: 'primary',
      run: () => admin('POST', `${BASE}/${c.id}/extend`, { endAt: fromLocalInput(input.value), version: c.version }),
    }],
  });
  if (result) {
    toast('已延長', 'ok');
    ctx.refresh();
  }
}

async function increaseStock(c, prize, ctx) {
  const input = el('input', { type: 'number', min: 1, value: 100 });
  const result = await modal({
    title: `追加庫存：${prize.name}`, body: field('追加數量', input),
    actions: [{ text: '取消', value: null }, {
      text: '確定', kind: 'primary',
      run: () => admin('POST', `${BASE}/${c.id}/prizes/${prize.id}/stock-increase`,
        { delta: Number(input.value), version: c.version }),
    }],
  });
  if (result) {
    toast('已追加庫存', 'ok');
    ctx.refresh();
  }
}

function participations(id, prizes = []) {
  const prizeNames = Object.fromEntries(prizes.map(p => [String(p.id), p.name]));
  const state = { page: 1 };
  const userId = el('input', { placeholder: '用戶 ID' });
  const result = select(['WIN', 'MISS'], '', {}, '全部結果');
  const box = el('div');
  const load = async () => {
    clear(box).appendChild(el('div', { class: 'loading' }, '載入中…'));
    try {
      const data = await admin('GET', `${BASE}/${id}/participations` + query({
        userId: userId.value.trim(), result: result.value, page: state.page, size: 20,
      }));
      clear(box);
      append(box, [table([
        { title: '時間', render: p => fmt.time(p.participatedAt) },
        { title: '用戶', key: 'userId' },
        { title: '第幾次', key: 'seq', num: true },
        { title: '結果', render: p => badge(p.result) },
        { title: '獎品', render: p => p.prizeId ? prizeNames[String(p.prizeId)] || String(p.prizeId) : '—' },
        { title: '發獎', render: p => p.grantStatus ? badge(p.grantStatus) : '—' },
        { title: '來源', key: 'source' },
      ], data.items, { empty: '還沒有參與記錄' }), pager(data, p => { state.page = p; load(); })]);
    } catch (e) {
      clear(box).appendChild(errorAlert(e));
    }
  };
  load();
  return el('div', null, el('div', { class: 'filters' }, field('用戶', userId), field('結果', result),
    el('button', { onclick: () => { state.page = 1; load(); } }, '查詢')), box);
}

export async function detail(params, ctx) {
  const c = await admin('GET', `${BASE}/${params.id}`);
  const live = c.status !== 'DRAFT' && c.status !== 'PENDING_REVIEW';

  const info = panel('基本資訊', kv([
    ['活動 ID', el('code', null, c.id)],
    ['玩法', label(c.playType)],
    ['期間', `${fmt.time(c.startAt)} ~ ${fmt.time(c.endAt)}`],
    ['預算', c.budgetAmount ? fmt.money(c.budgetAmount) : '不限'],
    ['參與門檻', eligibilityText(c.eligibility)],
    ['每人限額', `總共 ${c.limits && c.limits.total ? c.limits.total : '不限'} 次，每日 `
      + `${c.limits && c.limits.daily ? c.limits.daily : '不限'} 次`],
    ['互斥群組', c.mutexGroup],
    ['預熱', el('span', null, preheat(c.preheatStatus), ' ', c.preheatedAt ? fmt.time(c.preheatedAt) : '')],
    ['建立', `${c.createdBy}・${fmt.time(c.createdAt)}`],
    c.submittedBy ? ['送審', `${c.submittedBy}・${fmt.time(c.submittedAt)}`] : null,
    c.reviewedBy ? ['審核', `${c.reviewedBy}・${fmt.time(c.reviewedAt)}`] : null,
    c.rejectReason ? ['駁回原因', c.rejectReason] : null,
    c.offlineReason ? ['下線原因', `${c.offlineReason}・${fmt.time(c.offlineAt)}`] : null,
    ['說明', c.description],
  ]));

  const prizes = panel('獎品與庫存', table([
    { title: '獎品', key: 'name' },
    { title: '券', render: p => couponText(p.coupon) },
    c.playType === 'LOTTERY' ? { title: '機率', render: p => p.probabilityBp ? (p.probabilityBp / 100) + '%' : '—' }
      : null,
    { title: '總庫存', key: 'stockTotal', num: true },
    { title: '已發出（DB）', key: 'issuedCount', num: true },
    { title: '即時剩餘（Redis）', key: 'remainingRealtime', num: true },
    { title: '單張成本', render: p => p.unitCost === null || p.unitCost === undefined ? '—' : fmt.money(p.unitCost) },
    c.status === 'RUNNING' ? { title: '', render: p => button('追加庫存', () => increaseStock(c, p, ctx),
      { kind: 'small' }) } : null,
  ].filter(Boolean), c.prizes, { empty: '尚未設定獎品' }));

  const stats = live ? panel('活動成效', lazy(async () => {
    const s = await admin('GET', `${BASE}/${c.id}/stats`);
    return el('div', null, el('div', { class: 'cards' },
      card('參與人數', fmt.num(s.participantCount)), card('參與次數', fmt.num(s.participationCount)),
      card('中獎', fmt.num(s.winCount)), card('已發券', fmt.num(s.issuedCount)),
      card('已核銷', fmt.num(s.redeemedCount), '核銷率 ' + fmt.pct(s.redemptionRate)),
      card('預算使用', fmt.money(s.budgetUsed), '剩餘 ' + fmt.money(s.budgetRemaining))),
    el('p', { class: 'hint' }, '統計時間 ' + fmt.time(s.asOf)));
  })) : null;

  const logs = panel('狀態歷程', lazy(async () => table([
    { title: '時間', render: l => fmt.time(l.createdAt) },
    { title: '動作', key: 'action' },
    { title: '狀態', render: l => el('span', null, l.fromStatus ? badge(l.fromStatus) : '—', ' → ', badge(l.toStatus)) },
    { title: '操作者', render: l => `${l.operatorId || ''}（${l.operatorType}）` },
    { title: '原因', key: 'reason' },
  ], await admin('GET', `${BASE}/${c.id}/status-logs`))));

  return el('div', null,
    el('div', { class: 'page-head' }, el('a', { href: '#/campaigns' }, '← 活動列表'), el('h1', null, c.name),
      badge(c.status), el('span', { class: 'spacer' }), statusActions(c, ctx),
      el('button', { onclick: () => ctx.refresh() }, '重新整理')),
    c.status === 'PENDING_REVIEW' ? el('div', { class: 'alert info' },
      '待審核：活動禁止自審，請切換到審核主管（APPROVER 以上）身分核准；核准後立即預熱庫存到 Redis。') : null,
    stats, info, prizes, logs,
    live ? panel('參與記錄', participations(c.id, c.prizes)) : null);
}

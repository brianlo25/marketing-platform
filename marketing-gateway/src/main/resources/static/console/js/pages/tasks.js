// Reach tasks (PRD 5.3, docs/design/03-api.md 3.2): list, scheduled/event task form, detail with progress, report
// and message records.
import { admin, allPages, query } from '../api.js';
import {
  append, badge, button, card, clear, confirmModal, el, errorAlert, errorText, field, fmt, formatPairs, fromLocalInput, kv, label,
  lazy, link, localInputIn, numberOrNull, pager, panel, parsePairs, select, table, toLocalInput, toast,
} from '../ui.js';
import { CHANNELS } from './templates.js';

const BASE = '/api/v1/admin/reach-tasks';
const STATUSES = ['DRAFT', 'SCHEDULED', 'RUNNING', 'PAUSED', 'COMPLETED', 'CANCELLED', 'FAILED', 'ACTIVE', 'ENDED'];
const MESSAGE_STATUSES = ['PENDING', 'DEFERRED', 'SENT', 'DELIVERED', 'OPENED', 'CLICKED', 'FAILED', 'SKIPPED'];
const SKIP_REASONS = ['FREQ_CAPPED', 'QUIET_HOURS', 'DUPLICATE', 'UNSUBSCRIBED', 'NO_CONTACT', 'EXPIRED',
  'MISSING_VARIABLE', 'AUDIENCE_MISMATCH', 'TASK_CANCELLED'];
let autoRefresh = false;

// ------------------------------------------------------------------ list

export function list(params, ctx) {
  const state = { page: 1 };
  const taskType = select(['SCHEDULED', 'EVENT'], '', {}, '全部類型');
  const status = select(STATUSES, '', {}, '全部狀態');
  const channel = select(CHANNELS, '', {}, '全部通道');
  const result = el('div');
  const load = async () => {
    clear(result).appendChild(el('div', { class: 'loading' }, '載入中…'));
    try {
      const data = await admin('GET', BASE + query({ taskType: taskType.value, status: status.value,
        channel: channel.value, page: state.page, size: 20 }));
      clear(result);
      append(result, [table([
        { title: '名稱', render: t => link('#/tasks/' + t.id, t.name) },
        { title: '類型', render: t => t.taskType === 'EVENT' ? `事件：${label(t.trigger && t.trigger.type)}` : '定時批量' },
        { title: '通道', render: t => label(t.channel) },
        { title: '狀態', render: t => badge(t.status) },
        { title: '人群', key: 'audienceId' },
        { title: '排程', render: t => t.taskType === 'EVENT' ? `${fmt.time(t.activeFrom)} ~ ${fmt.time(t.activeTo)}`
            : t.sendNow ? '立即發送' : fmt.time(t.scheduleAt) },
        { title: '建立者', key: 'createdBy' },
      ], data.items, { empty: '沒有符合的任務' }), pager(data, p => { state.page = p; load(); })]);
    } catch (e) {
      clear(result).appendChild(errorAlert(e));
    }
  };
  load();
  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, '觸達任務'), el('span', { class: 'spacer' }),
      el('a', { class: 'btn primary', href: '#/tasks/new' }, '新增任務')),
    el('div', { class: 'panel' },
      el('div', { class: 'filters' }, field('類型', taskType), field('狀態', status), field('通道', channel),
        el('button', { class: 'primary', onclick: () => { state.page = 1; load(); } }, '查詢')),
      result));
}

// ------------------------------------------------------------------ form

export async function form(params, ctx) {
  const [existing, templates, audiences, campaigns] = await Promise.all([
    params.id ? admin('GET', `${BASE}/${params.id}`) : Promise.resolve(null),
    allPages('/api/v1/admin/templates').catch(() => []),
    allPages('/api/v1/admin/audiences', { status: 'ACTIVE' }).catch(() => []),
    allPages('/api/v1/admin/campaigns').catch(() => []),
  ]);
  if (existing && existing.status !== 'DRAFT') {
    throw new Error('只有草稿可以編輯');
  }
  const t = existing || {};
  const goal = t.conversionGoal || {};
  const trigger = t.trigger || {};
  const liveCampaigns = campaigns.filter(c => !['ENDED', 'OFFLINE'].includes(c.status) || c.id === goal.campaignId);

  const f = {
    name: el('input', { value: t.name || '', maxlength: 100 }),
    taskType: select([['SCHEDULED', '定時批量'], ['EVENT', '事件觸發']], t.taskType || 'SCHEDULED'),
    channel: select(CHANNELS, t.channel || 'APP_PUSH'),
    templateId: el('select'),
    params: el('textarea', { value: formatPairs(t.params), placeholder: 'campaignName=雙 11 新客 100 元券\ncampaignId=…' }),
    audienceId: select(audiences.map(a => [a.id, `${a.name}（${label(a.type)}）`]), t.audienceId || '', {},
      '不限（事件任務）'),
    sendNow: el('input', { type: 'checkbox', checked: existing ? t.sendNow : true }),
    scheduleAt: el('input', { type: 'datetime-local', value: t.scheduleAt ? toLocalInput(t.scheduleAt) : localInputIn(10) }),
    quietPolicy: select(['DEFER', 'SKIP'], t.quietPolicy || 'DEFER'),
    ttl: el('input', { type: 'number', min: 1, value: t.messageTtlMinutes || 1440 }),
    goalType: select(['NONE', 'CAMPAIGN_PARTICIPATION', 'ORDER_PAID'], goal.type || 'CAMPAIGN_PARTICIPATION'),
    goalCampaign: select(liveCampaigns.map(c => [c.id, `${c.name}（${label(c.status)}）`]), goal.campaignId || '', {},
      '選擇活動'),
    triggerType: select(['CART_ABANDONED', 'COUPON_EXPIRING', 'USER_REGISTERED'], trigger.type || 'CART_ABANDONED'),
    delayMinutes: el('input', { type: 'number', min: 10, max: 1440, value: trigger.delayMinutes ?? 30 }),
    triggerCampaign: select(campaigns.map(c => [c.id, c.name]), trigger.campaignId || '', {}, '全部活動'),
    cooldownHours: el('input', { type: 'number', min: 0, value: t.cooldownHours ?? 24 }),
    activeFrom: el('input', { type: 'datetime-local', value: t.activeFrom ? toLocalInput(t.activeFrom) : localInputIn(0) }),
    activeTo: el('input', { type: 'datetime-local', value: t.activeTo ? toLocalInput(t.activeTo) : localInputIn(30 * 24 * 60) }),
  };
  const fillTemplates = () => {
    const current = f.templateId.value || t.templateId;
    const usable = templates.filter(x => x.channel === f.channel.value && x.status === 'ACTIVE');
    append(clear(f.templateId), [el('option', { value: '' }, usable.length ? '選擇模板' : '此通道沒有模板'),
      usable.map(x => el('option', { value: x.id, selected: String(x.id) === String(current) }, x.name))]);
  };
  f.channel.addEventListener('change', fillTemplates);
  fillTemplates();

  const scheduledBox = el('div', { class: 'form' },
    field('立即發送', el('label', { class: 'check' }, f.sendNow, '排程後立即開始')),
    field('排程時間（台北）', f.scheduleAt, { hint: '至少現在＋1 分鐘' }));
  const eventBox = el('div', { class: 'form' },
    field('觸發事件', f.triggerType), field('延遲分鐘', f.delayMinutes, { hint: '加購後 N 分鐘內未付款才發送' }),
    field('限定活動的券', f.triggerCampaign), field('同用戶冷卻（小時）', f.cooldownHours),
    field('生效起', f.activeFrom), field('生效迄', f.activeTo));
  const goalCampaignField = field('轉換目標活動', f.goalCampaign);
  const delayField = eventBox.children[1];
  const campaignField = eventBox.children[2];
  const sync = () => {
    const event = f.taskType.value === 'EVENT';
    scheduledBox.hidden = event;
    eventBox.hidden = !event;
    f.scheduleAt.disabled = f.sendNow.checked;
    goalCampaignField.hidden = f.goalType.value !== 'CAMPAIGN_PARTICIPATION';
    delayField.hidden = f.triggerType.value !== 'CART_ABANDONED';
    campaignField.hidden = f.triggerType.value !== 'COUPON_EXPIRING';
  };
  [f.taskType, f.sendNow, f.goalType, f.triggerType].forEach(x => x.addEventListener('change', sync));
  sync();
  const notice = el('div');

  const body = () => {
    const event = f.taskType.value === 'EVENT';
    return {
      name: f.name.value.trim(),
      taskType: f.taskType.value,
      channel: f.channel.value,
      templateId: f.templateId.value || null,
      params: parsePairs(f.params.value),
      audienceId: f.audienceId.value || null,
      scheduleAt: !event && !f.sendNow.checked ? fromLocalInput(f.scheduleAt.value) : null,
      sendNow: !event && f.sendNow.checked,
      quietPolicy: f.quietPolicy.value,
      messageTtlMinutes: numberOrNull(f.ttl.value),
      conversionGoal: { type: f.goalType.value,
        campaignId: f.goalType.value === 'CAMPAIGN_PARTICIPATION' ? f.goalCampaign.value || null : null },
      trigger: event ? {
        type: f.triggerType.value,
        delayMinutes: f.triggerType.value === 'CART_ABANDONED' ? numberOrNull(f.delayMinutes.value) : null,
        campaignId: f.triggerType.value === 'COUPON_EXPIRING' ? f.triggerCampaign.value || null : null,
      } : null,
      cooldownHours: event ? numberOrNull(f.cooldownHours.value) : null,
      activeFrom: event ? fromLocalInput(f.activeFrom.value) : null,
      activeTo: event ? fromLocalInput(f.activeTo.value) : null,
    };
  };

  const save = async start => {
    clear(notice);
    try {
      const saved = existing ? await admin('PUT', `${BASE}/${existing.id}`, { version: existing.version, task: body() })
        : await admin('POST', BASE, body());
      if (start) {
        try {
          const r = await admin('POST', `${BASE}/${saved.id}/${saved.taskType === 'EVENT' ? 'activate' : 'schedule'}`);
          toast(`任務已${label(r.status)}`, 'ok');
        } catch (e) {
          toast('草稿已儲存，但啟動失敗：' + errorText(e), 'error');
        }
      } else {
        toast('草稿已儲存', 'ok');
      }
      ctx.go('tasks/' + saved.id);
    } catch (e) {
      notice.appendChild(errorAlert(e));
      window.scrollTo(0, 0);
    }
  };

  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, existing ? '編輯任務草稿' : '新增觸達任務'),
      el('span', { class: 'spacer' }), el('a', { class: 'btn', href: existing ? '#/tasks/' + existing.id : '#/tasks' },
        '取消')),
    notice,
    panel('任務設定', el('div', { class: 'form' },
      field('名稱', f.name, { required: true }), field('類型', f.taskType), field('通道', f.channel),
      field('模板', f.templateId, { required: true }), field('人群', f.audienceId, { hint: '定時任務必填；排程時鎖定版本或快照' }),
      field('勿擾時段處理', f.quietPolicy), field('訊息有效分鐘', f.ttl),
      field('任務參數（模板變數）', f.params, { wide: true, hint: '一行一個 name=value' }))),
    panel('發送時機', scheduledBox, eventBox),
    panel('轉換目標', el('div', { class: 'form' }, field('目標', f.goalType), goalCampaignField)),
    el('div', { class: 'row' }, button('儲存草稿', () => save(false), { kind: 'primary' }),
      button('儲存並啟動', () => save(true))));
}

// ------------------------------------------------------------------ detail

function actions(t, ctx) {
  const act = async (path, message) => {
    const r = await admin('POST', `${BASE}/${t.id}/${path}`);
    toast(`${message}：${label(r.status)}`, 'ok');
    ctx.refresh();
  };
  const list = [];
  if (t.status === 'DRAFT') {
    list.push(el('a', { class: 'btn', href: `#/tasks/${t.id}/edit` }, '編輯'));
    list.push(t.taskType === 'EVENT' ? button('啟用', () => act('activate', '已啟用'), { kind: 'primary' })
      : button('排程', () => act('schedule', '已排程'), { kind: 'primary' }));
    list.push(button('刪除', async () => {
      if (await confirmModal('刪除任務', `確定刪除「${t.name}」？`, { kind: 'danger', ok: '刪除' })) {
        await admin('DELETE', `${BASE}/${t.id}`);
        ctx.go('tasks');
      }
    }, { kind: 'danger' }));
  }
  if (t.status === 'RUNNING' || t.status === 'ACTIVE') {
    list.push(button('暫停', () => act('pause', '已暫停')));
  }
  if (t.status === 'PAUSED') {
    list.push(button('恢復', () => act('resume', '已恢復'), { kind: 'primary' }));
  }
  if (t.taskType === 'EVENT' && (t.status === 'ACTIVE' || t.status === 'PAUSED')) {
    list.push(button('結束', () => act('end', '已結束'), { kind: 'danger' }));
  }
  if (t.taskType === 'SCHEDULED' && ['SCHEDULED', 'RUNNING', 'PAUSED'].includes(t.status)) {
    list.push(button('取消任務', async () => {
      if (await confirmModal('取消任務', '尚未送出的訊息將記為「任務取消」，確定？', { kind: 'danger', ok: '取消任務' })) {
        await act('cancel', '已取消');
      }
    }, { kind: 'danger' }));
  }
  return list;
}

function progressPanel(t) {
  return panel('執行進度', lazy(async () => {
    let p;
    try {
      p = await admin('GET', `${BASE}/${t.id}/executions`);
    } catch (e) {
      if (e.status === 404) {
        return el('p', { class: 'muted' }, '尚未開始執行');
      }
      throw e;
    }
    if (!p) {
      return el('p', { class: 'muted' }, '尚未開始執行');
    }
    return el('div', null, el('div', { class: 'cards' },
      card('執行狀態', label(p.status)), card('目標人數', fmt.num(p.targetCount)),
      card('分片', `${fmt.num(p.shardDone)} / ${fmt.num(p.shardTotal)}`, p.dispatchFinished ? '派發完成' : '派發中')),
    kv([['快照', p.snapshotId ? el('code', null, p.snapshotId) : '—'],['開始', fmt.time(p.startedAt)], ['完成', fmt.time(p.finishedAt)],
      ['分片狀態', Object.entries(p.shards || {}).map(([k, v]) => `${k} ${v}`).join('、') || '—'],
      p.errorMessage ? ['錯誤', p.errorMessage] : null]));
  }));
}

function funnel(rows) {
  const max = Math.max(1, ...rows.map(r => Number(r[1]) || 0));
  return el('div', { class: 'funnel' }, rows.map(([name, n, sub]) => [
    el('div', null, name),
    el('div', { class: 'bar' }, el('span', { style: `width:${Math.round((Number(n) || 0) / max * 100)}%` })),
    el('div', { class: 'n' }, fmt.num(n), sub ? el('div', { class: 'hint' }, sub) : null),
  ]));
}

function reportPanel(t) {
  return panel('成效報表', lazy(async () => {
    const r = await admin('GET', `${BASE}/${t.id}/report`);
    const rates = r.rates || {};
    const skipped = Object.entries(r.skipped || {}).filter(([, n]) => Number(n) > 0);
    return el('div', { class: 'grid2' },
      el('div', null, funnel([
        ['目標', r.targetCount], ['已派發', r.dispatched], ['已送出', r.sent],
        ['已送達', r.delivered, '送達率 ' + fmt.pct(rates.deliveryRate)],
        ['已開啟', r.opened, '開啟率 ' + fmt.pct(rates.openRate)],
        ['已點擊', r.clicked, 'CTR ' + fmt.pct(rates.ctr)],
        ['轉換', r.conversions, '轉換率 ' + fmt.pct(rates.conversionRate)],
      ]), el('p', { class: 'hint' }, `統計時間 ${fmt.time(r.asOf)}（快取 30 秒）`)),
      el('div', null, kv([
        ['處理中', fmt.num(r.pending)], ['延後（勿擾）', fmt.num(r.deferred)], ['失敗', fmt.num(r.failed)],
        ['轉換金額', fmt.money(r.conversionAmount)], ['頻控比例', fmt.pct(rates.freqCapRate)],
      ]), el('h3', null, '跳過原因'), table([
        { title: '原因', render: ([k]) => label(k) }, { title: '數量', render: ([, n]) => fmt.num(n), num: true },
      ], skipped, { empty: '沒有跳過的訊息' })));
  }));
}

function messagesPanel(t) {
  const status = select(MESSAGE_STATUSES, '', {}, '全部狀態');
  const skipReason = select(SKIP_REASONS, '', {}, '全部原因');
  const userId = el('input', { placeholder: '用戶 ID' });
  const box = el('div');
  let cursor = null;
  let rows = [];
  const more = el('button', { type: 'button', hidden: true }, '載入更多');
  const draw = () => {
    clear(box).appendChild(table([
      { title: '訊息 ID', render: m => el('code', null, m.messageId) },
      { title: '用戶', key: 'userId' },
      { title: '狀態', render: m => badge(m.status) },
      { title: '原因', render: m => m.skipReason ? label(m.skipReason) : (m.failReason || '—') },
      { title: '預計發送', render: m => fmt.time(m.planSendAt) },
      { title: '送出', render: m => fmt.time(m.sentAt) },
      { title: '送達', render: m => fmt.time(m.deliveredAt) },
      { title: '開啟', render: m => fmt.time(m.openedAt) },
      { title: '點擊', render: m => fmt.time(m.clickedAt) },
    ], rows, { empty: '沒有訊息' }));
  };
  const load = async reset => {
    if (reset) {
      cursor = null;
      rows = [];
    }
    try {
      const page = await admin('GET', `${BASE}/${t.id}/messages` + query({ status: status.value,
        skipReason: skipReason.value, userId: userId.value.trim(), cursor, size: 50 }));
      rows = rows.concat(page.items);
      cursor = page.nextCursor;
      more.hidden = !cursor;
      draw();
    } catch (e) {
      clear(box).appendChild(errorAlert(e));
    }
  };
  more.addEventListener('click', () => load(false));
  load(true);
  return panel('訊息明細',
    el('p', { class: 'muted' }, '查 ES mkt_reach_record（最終一致）；ES 不可用時改查 MySQL。'),
    el('div', { class: 'filters' }, field('狀態', status), field('跳過原因', skipReason), field('用戶', userId),
      el('button', { onclick: () => load(true) }, '查詢')),
    box, el('div', { class: 'pager' }, more));
}

export async function detail(params, ctx) {
  const t = await admin('GET', `${BASE}/${params.id}`);
  const template = await admin('GET', `/api/v1/admin/templates/${t.templateId}`).catch(() => null);
  const goal = t.conversionGoal || {};
  const info = panel('任務設定', kv([
    ['任務 ID', el('code', null, t.id)],
    ['類型', t.taskType === 'EVENT' ? `事件觸發：${label(t.trigger && t.trigger.type)}` : '定時批量'],
    ['通道', label(t.channel)],
    ['模板', template ? `${template.name}` : t.templateId],
    ['人群', t.audienceId ? el('span', null, link('#/audiences/' + t.audienceId, t.audienceId),
      t.audienceType ? `（${label(t.audienceType)}` + (t.audienceVersion ? ` v${t.audienceVersion}` : '')
        + (t.audienceSnapshotId ? ` 快照 ${t.audienceSnapshotId}` : '') + '）' : '') : '不限'],
    t.taskType === 'SCHEDULED' ? ['發送時間', t.sendNow ? '立即' : fmt.time(t.scheduleAt)] : null,
    t.taskType === 'EVENT' ? ['生效期間', `${fmt.time(t.activeFrom)} ~ ${fmt.time(t.activeTo)}`] : null,
    t.taskType === 'EVENT' && t.trigger && t.trigger.delayMinutes ? ['延遲', `${t.trigger.delayMinutes} 分鐘`] : null,
    t.taskType === 'EVENT' ? ['冷卻', `${t.cooldownHours ?? 0} 小時`] : null,
    ['勿擾時段', label(t.quietPolicy)], ['訊息有效', `${t.messageTtlMinutes} 分鐘`],
    ['轉換目標', goal.type === 'CAMPAIGN_PARTICIPATION'
      ? el('span', null, '參與活動 ', link('#/campaigns/' + goal.campaignId, goal.campaignId)) : label(goal.type)],
    ['參數', formatPairs(t.params) || '—'],
    ['建立', `${t.createdBy}・${fmt.time(t.createdAt)}`], ['完成', fmt.time(t.finishedAt)],
  ]));
  const preview = template ? panel('模板內容', template.title ? el('b', null, template.title) : null,
    el('div', { style: 'white-space:pre-wrap;margin-top:6px' }, template.content),
    template.link ? el('div', { class: 'hint' }, template.link) : null) : null;

  const auto = el('input', { type: 'checkbox', checked: autoRefresh, onchange: e => {
    autoRefresh = e.target.checked;
    ctx.refresh();
  } });
  if (autoRefresh) {
    const timer = setInterval(() => ctx.refresh(), 5000);
    ctx.onLeave(() => clearInterval(timer));
  }
  return el('div', null,
    el('div', { class: 'page-head' }, el('a', { href: '#/tasks' }, '← 任務列表'), el('h1', null, t.name),
      badge(t.status), el('span', { class: 'spacer' }), actions(t, ctx),
      el('label', { class: 'check' }, auto, '每 5 秒更新'), el('button', { onclick: () => ctx.refresh() }, '重新整理')),
    el('div', { class: 'grid2' }, info, el('div', null, preview, t.taskType === 'SCHEDULED' ? progressPanel(t) : null)),
    t.status !== 'DRAFT' ? reportPanel(t) : null,
    t.status !== 'DRAFT' ? messagesPanel(t) : null);
}

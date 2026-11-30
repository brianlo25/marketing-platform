// Settings (ADMIN): frequency caps, quiet hours, channel rate limits (PRD RCH-008/017/018), campaign settings
// (PRD 6.4, 6.8) and the per-user frequency audit.
import { admin } from '../api.js';
import { button, el, errorAlert, field, fmt, kv, label, lazy, panel, toast } from '../ui.js';
import { CHANNELS } from './templates.js';

const REACH = '/api/v1/admin/reach-settings';

function frequencyCap() {
  return panel('頻率控制（每用戶每日上限）', lazy(async () => {
    const cap = await admin('GET', `${REACH}/frequency-cap`);
    const global = el('input', { type: 'number', min: 0, value: cap.global });
    const inputs = Object.fromEntries(CHANNELS.map(c => [c, el('input', { type: 'number', min: 0,
      value: (cap.channels || {})[c] ?? '' })]));
    return el('div', null,
      el('p', { class: 'muted' }, '全域上限涵蓋外部通道（推播、簡訊、Email）；站內信自成上限；通道上限不得超過全域。'),
      el('div', { class: 'form' }, field('全域', global), CHANNELS.map(c => field(label(c), inputs[c]))),
      el('div', { class: 'row', style: 'margin-top:12px' }, button('儲存', async () => {
        await admin('PUT', `${REACH}/frequency-cap`, { global: Number(global.value),
          channels: Object.fromEntries(CHANNELS.map(c => [c, Number(inputs[c].value)])) });
        toast('頻控已更新', 'ok');
      }, { kind: 'primary' })));
  }));
}

function quietHours() {
  return panel('勿擾時段（台北時間）', lazy(async () => {
    const q = await admin('GET', `${REACH}/quiet-hours`);
    const start = el('input', { type: 'time', value: String(q.start || '').slice(0, 5) });
    const end = el('input', { type: 'time', value: String(q.end || '').slice(0, 5) });
    const jitter = el('input', { type: 'number', min: 0, max: 120, value: q.deferJitterMinutes ?? 0 });
    const chosen = new Set(q.channels || []);
    const boxes = CHANNELS.map(c => el('label', { class: 'check' },
      el('input', { type: 'checkbox', value: c, checked: chosen.has(c) }), label(c)));
    return el('div', null,
      el('p', { class: 'muted' }, '勾選的通道在時段內不發送：依任務設定延後到時段結束（加上隨機分散）或直接跳過。開始＝結束代表關閉。'),
      el('div', { class: 'form' }, field('開始', start), field('結束', end), field('延後分散（分鐘）', jitter),
        field('適用通道', el('div', { class: 'row' }, boxes), { wide: true })),
      el('div', { class: 'row', style: 'margin-top:12px' }, button('儲存', async () => {
        await admin('PUT', `${REACH}/quiet-hours`, { start: start.value, end: end.value,
          channels: boxes.map(b => b.querySelector('input')).filter(i => i.checked).map(i => i.value),
          deferJitterMinutes: Number(jitter.value) });
        toast('勿擾時段已更新', 'ok');
      }, { kind: 'primary' })));
  }));
}

function channelRates() {
  return panel('通道限流（每秒發送數）', lazy(async () => {
    const rates = await admin('GET', `${REACH}/channel-rate-limit`);
    const inputs = Object.fromEntries(CHANNELS.map(c => [c, el('input', { type: 'number', min: 1, max: 100000,
      value: rates[c] ?? '' })]));
    return el('div', null,
      el('p', { class: 'muted' }, '模擬供應商的 QPS 上限，立即套用到所有副本。'),
      el('div', { class: 'form' }, CHANNELS.map(c => field(label(c), inputs[c]))),
      el('div', { class: 'row', style: 'margin-top:12px' }, button('儲存', async () => {
        await admin('PUT', `${REACH}/channel-rate-limit`,
          Object.fromEntries(CHANNELS.map(c => [c, Number(inputs[c].value)])));
        toast('通道限流已更新', 'ok');
      }, { kind: 'primary' })));
  }));
}

const CAMPAIGN_SETTINGS = [
  ['free_shipping_cost', '免運券成本上限（元）', '計算免運券預算成本'],
  ['participation_user_qps', '用戶參與限流（每秒）', '每位用戶每秒最多參與次數，1–100'],
];

function campaignSettings() {
  return panel('活動設定', lazy(async () => {
    const values = await Promise.all(CAMPAIGN_SETTINGS.map(([key]) =>
      admin('GET', `/api/v1/admin/campaign-settings/${key}`)));
    return el('div', { class: 'stack' }, CAMPAIGN_SETTINGS.map(([key, text, hint], i) => {
      const input = el('input', { type: 'number', step: 'any', value: values[i].value });
      return el('div', { class: 'row' }, field(text, input, {
        hint: `${hint}${values[i].isDefault ? '（目前為預設值）' : ''}` }),
      button('儲存', async () => {
        await admin('PUT', `/api/v1/admin/campaign-settings/${key}`, { value: Number(input.value) });
        toast(`${text} 已更新`, 'ok');
      }));
    }));
  }));
}

function frequencyAudit() {
  const userId = el('input', { placeholder: '用戶 ID' });
  const date = el('input', { type: 'date' });
  const out = el('div');
  return panel('頻控稽核',
    el('div', { class: 'filters' }, field('用戶', userId), field('日期', date, { hint: '預設今天' }),
      button('查詢', async () => {
        out.replaceChildren();
        try {
          const q = date.value ? `?date=${date.value}` : '';
          const a = await admin('GET', `/api/v1/admin/frequency/users/${encodeURIComponent(userId.value.trim())}${q}`);
          out.appendChild(kv([['日期', a.date], ...Object.entries(a.counts || {}).map(([k, v]) =>
            [label(k), `${fmt.num(v)} / ${(a.caps && a.caps.channels && a.caps.channels[k]) ?? (a.caps && a.caps.global)
              ?? '—'}`])]));
        } catch (e) {
          out.appendChild(errorAlert(e));
        }
      })), out);
}

export function page() {
  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, '觸達與活動設定')),
    el('p', { class: 'muted' }, '以下設定需要系統管理員（ADMIN）身分。'),
    el('div', { class: 'grid2' }, frequencyCap(), quietHours(), channelRates(), campaignSettings()),
    frequencyAudit());
}

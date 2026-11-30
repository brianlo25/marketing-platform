// Outcome summary (PRD RCH-028, docs/design/03-api.md 3.2): ES aggregation of mkt_reach_record by channel or day.
import { admin, allPages, query } from '../api.js';
import { append, button, clear, el, errorAlert, field, fmt, label, panel, select, table } from '../ui.js';
import { CHANNELS } from './templates.js';

function today(offsetDays = 0) {
  const d = new Date(Date.now() + 8 * 3600 * 1000 + offsetDays * 86400000);
  return d.toISOString().slice(0, 10);
}

export async function page() {
  const tasks = await allPages('/api/v1/admin/reach-tasks').catch(() => []);
  const taskId = select(tasks.map(t => [t.id, `${t.name}（${label(t.status)}）`]), '', {}, '全部任務');
  const channel = select(CHANNELS, '', {}, '全部通道');
  const from = el('input', { type: 'date', value: today(-6) });
  const to = el('input', { type: 'date', value: today() });
  const groupBy = select([['CHANNEL', '依通道'], ['DAY', '依日期']], 'CHANNEL');
  const result = el('div');

  const run = async () => {
    clear(result).appendChild(el('div', { class: 'loading' }, '查詢中…'));
    try {
      const rows = await admin('GET', '/api/v1/admin/reach-records/summary' + query({
        taskId: taskId.value, channel: channel.value, from: from.value, to: to.value, groupBy: groupBy.value,
      }));
      const totals = rows.reduce((acc, r) => {
        ['messages', 'sent', 'delivered', 'opened', 'clicked', 'converted'].forEach(k => {
          acc[k] = (acc[k] || 0) + Number(r[k] || 0);
        });
        acc.conversionAmount = (acc.conversionAmount || 0) + Number(r.conversionAmount || 0);
        return acc;
      }, {});
      clear(result);
      append(result, [table([
        { title: groupBy.value === 'DAY' ? '日期' : '通道', render: r => groupBy.value === 'DAY' ? r.key : label(r.key) },
        { title: '訊息', key: 'messages', num: true },
        { title: '送出', key: 'sent', num: true },
        { title: '送達', key: 'delivered', num: true },
        { title: '開啟', key: 'opened', num: true },
        { title: '點擊', key: 'clicked', num: true },
        { title: '轉換', key: 'converted', num: true },
        { title: '轉換金額', render: r => fmt.money(r.conversionAmount), num: true },
        { title: '送達率', render: r => fmt.pct(r.rates && r.rates.deliveryRate), num: true },
        { title: '開啟率', render: r => fmt.pct(r.rates && r.rates.openRate), num: true },
        { title: 'CTR', render: r => fmt.pct(r.rates && r.rates.ctr), num: true },
        { title: '轉換率', render: r => fmt.pct(r.rates && r.rates.conversionRate), num: true },
      ], rows, { empty: '這段期間沒有觸達記錄' }),
      rows.length > 1 ? el('p', { class: 'hint' }, `合計：訊息 ${fmt.num(totals.messages)}、送達 ${fmt.num(totals.delivered)}、`
        + `點擊 ${fmt.num(totals.clicked)}、轉換 ${fmt.num(totals.converted)}、金額 ${fmt.money(totals.conversionAmount)}`)
        : null]);
    } catch (e) {
      clear(result).appendChild(errorAlert(e));
    }
  };
  run();
  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, '成效彙總')),
    panel(null,
      el('p', { class: 'muted' }, 'Elasticsearch 彙總（最終一致，PRD 6.7）；ES 不可用時改用 MySQL 彙總，此時必須指定任務。'
        + '日期為台北時間的業務日。'),
      el('div', { class: 'filters' }, field('任務', taskId), field('通道', channel), field('起日', from),
        field('迄日', to), field('分組', groupBy), button('查詢', run, { kind: 'primary' })),
      result));
}

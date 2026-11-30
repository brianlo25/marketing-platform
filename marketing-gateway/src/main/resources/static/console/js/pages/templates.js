// Message templates (PRD RCH-001/002, docs/design/03-api.md 3.1): list, create/edit, preview with variables.
import { admin, query } from '../api.js';
import {
  append, badge, button, clear, confirmModal, el, errorAlert, field, fmt, formatPairs, label, modal, pager, panel,
  parsePairs, select, table, textOrNull, toast,
} from '../ui.js';

const BASE = '/api/v1/admin/templates';
export const CHANNELS = ['APP_PUSH', 'SMS', 'EMAIL', 'IN_APP'];

async function edit(template, onSaved) {
  const t = template || {};
  const name = el('input', { value: t.name || '', maxlength: 100 });
  const channel = select(CHANNELS, t.channel || 'APP_PUSH', { disabled: Boolean(template) });
  const title = el('input', { value: t.title || '' });
  const content = el('textarea', { value: t.content || '' });
  const link = el('input', { value: t.link || '', placeholder: 'app://campaign/{{campaignId}}' });
  const status = select(['ACTIVE', 'DISABLED'], t.status || 'ACTIVE');
  const titleField = field('標題', title, { wide: true, hint: '簡訊沒有標題' });
  const sync = () => { titleField.hidden = channel.value === 'SMS'; };
  channel.addEventListener('change', sync);
  sync();
  const saved = await modal({
    title: template ? `編輯模板：${t.name}` : '新增模板',
    body: el('div', { class: 'stack' },
      el('div', { class: 'form' }, field('名稱', name, { required: true }), field('通道', channel),
        template ? field('狀態', status) : null, titleField,
        field('內容', content, { wide: true, required: true }), field('連結', link, { wide: true })),
      el('p', { class: 'hint' }, '變數語法 {{name}}。系統變數：trackingLink、messageId；用戶：nickname；'
        + '事件：couponName、expireAt、skuId；其他由任務參數提供。')),
    actions: [{ text: '取消', value: null }, {
      text: '儲存', kind: 'primary', run: () => {
        const body = { name: name.value.trim(), title: channel.value === 'SMS' ? null : textOrNull(title.value),
          content: content.value, link: textOrNull(link.value) };
        return template
          ? admin('PUT', `${BASE}/${t.id}`, { ...body, version: t.version, status: status.value })
          : admin('POST', BASE, { ...body, channel: channel.value });
      },
    }],
  });
  if (saved) {
    toast('模板已儲存', 'ok');
    onSaved();
  }
}

async function preview(t) {
  const vars = el('textarea', { value: formatPairs(Object.fromEntries((t.variables || [])
    .filter(v => v !== 'trackingLink' && v !== 'messageId').map(v => [v, ''])))});
  const out = el('div');
  await modal({
    title: `預覽：${t.name}`,
    body: el('div', { class: 'stack' }, field('變數（一行一個 name=value）', vars), out),
    actions: [{ text: '關閉', value: null }, {
      text: '預覽', kind: 'primary', run: async () => {
        clear(out);
        try {
          const p = await admin('POST', `${BASE}/${t.id}/preview`, { variables: parsePairs(vars.value) });
          append(out, [panel(null,
            p.title ? el('div', { style: 'font-weight:600;margin-bottom:6px' }, p.title) : null,
            el('div', { style: 'white-space:pre-wrap' }, p.content),
            p.link ? el('div', { class: 'hint' }, p.link) : null),
          p.missingVariables && p.missingVariables.length
            ? el('div', { class: 'alert warn' }, '缺少變數：' + p.missingVariables.join('、')) : null]);
        } catch (e) {
          out.appendChild(errorAlert(e));
        }
        return false;
      },
    }],
  });
}

export function page(params, ctx) {
  const state = { page: 1 };
  const channel = select(CHANNELS, '', {}, '全部通道');
  const keyword = el('input', { placeholder: '名稱關鍵字' });
  const result = el('div');
  const load = async () => {
    clear(result).appendChild(el('div', { class: 'loading' }, '載入中…'));
    try {
      const data = await admin('GET', BASE + query({ channel: channel.value, keyword: keyword.value.trim(),
        page: state.page, size: 20 }));
      clear(result);
      append(result, [table([
        { title: '名稱', key: 'name' },
        { title: '通道', render: t => label(t.channel) },
        { title: '標題／內容', render: t => el('div', null, t.title ? el('b', null, t.title) : null,
            el('div', { class: 'muted', style: 'white-space:pre-wrap' }, t.content)) },
        { title: '變數', render: t => (t.variables || []).join(', ') || '—' },
        { title: '狀態', render: t => badge(t.status) },
        { title: '更新', render: t => fmt.time(t.updatedAt) },
        { title: '', render: t => el('div', { class: 'row' },
            el('button', { class: 'small', onclick: () => preview(t) }, '預覽'),
            el('button', { class: 'small', onclick: () => edit(t, load) }, '編輯'),
            button('刪除', async () => {
              if (await confirmModal('刪除模板', `確定刪除「${t.name}」？`, { kind: 'danger', ok: '刪除' })) {
                await admin('DELETE', `${BASE}/${t.id}`);
                toast('已刪除', 'ok');
                load();
              }
            }, { kind: 'small danger' })) },
      ], data.items, { empty: '還沒有模板' }), pager(data, p => { state.page = p; load(); })]);
    } catch (e) {
      clear(result).appendChild(errorAlert(e));
    }
  };
  load();
  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, '訊息模板'), el('span', { class: 'spacer' }),
      el('button', { class: 'primary', onclick: () => edit(null, load) }, '新增模板')),
    el('div', { class: 'panel' },
      el('div', { class: 'filters' }, field('通道', channel), field('關鍵字', keyword),
        el('button', { class: 'primary', onclick: () => { state.page = 1; load(); } }, '查詢')),
      result));
}

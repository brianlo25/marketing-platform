// Operations (ADMIN): blacklist (PRD CMP-403), Elasticsearch indices and rebuild (PLT-013), dead letters (RCH-012).
import { admin, query } from '../api.js';
import {
  append, autoTable, button, clear, confirmModal, el, errorAlert, field, fmt, fromLocalInput, lazy, modal,
  pager, panel, select, table, toast,
} from '../ui.js';

function blacklist() {
  const state = { page: 1 };
  const type = select(['USER', 'IP', 'DEVICE'], 'USER');
  const value = el('input', { placeholder: '用戶 ID／IP／裝置 ID' });
  const reason = el('input', { placeholder: '原因' });
  const expireAt = el('input', { type: 'datetime-local' });
  const box = el('div');
  const load = async () => {
    clear(box).appendChild(el('div', { class: 'loading' }, '載入中…'));
    try {
      const data = await admin('GET', '/api/v1/admin/blacklist' + query({ page: state.page, size: 20 }));
      clear(box);
      append(box, [table([
        { title: '類型', key: 'type' }, { title: '值', key: 'value' }, { title: '原因', key: 'reason' },
        { title: '到期', render: b => b.expireAt ? fmt.time(b.expireAt) : '永久' },
        { title: '建立', render: b => `${b.createdBy}・${fmt.time(b.createdAt)}` },
        { title: '', render: b => button('移除', async () => {
          await admin('DELETE', `/api/v1/admin/blacklist/${b.id}`);
          toast('已移除', 'ok');
          load();
        }, { kind: 'small danger' }) },
      ], data.items, { empty: '黑名單是空的' }), pager(data, p => { state.page = p; load(); })]);
    } catch (e) {
      clear(box).appendChild(errorAlert(e));
    }
  };
  load();
  return panel('黑名單',
    el('div', { class: 'filters' }, field('類型', type), field('值', value), field('原因', reason),
      field('到期（留空＝永久）', expireAt), button('加入', async () => {
        await admin('POST', '/api/v1/admin/blacklist', { type: type.value, value: value.value.trim(),
          reason: reason.value.trim(), expireAt: fromLocalInput(expireAt.value) });
        toast('已加入黑名單', 'ok');
        value.value = '';
        load();
      }, { kind: 'primary' })),
    box);
}

async function watchRebuild(service, job) {
  const view = el('pre', { class: 'json' }, JSON.stringify(job, null, 2));
  let timer = null;
  const poll = async () => {
    try {
      const j = await admin('GET', `/api/v1/admin/es/${service}/rebuild-jobs/${job.id}`);
      view.textContent = JSON.stringify(j, null, 2);
      if (['COMPLETED', 'FAILED'].includes(j.status)) {
        clearInterval(timer);
      }
    } catch (e) {
      clearInterval(timer);
      view.textContent = e.message;
    }
  };
  timer = setInterval(poll, 2000);
  await modal({ title: `重建 ${job.indexAlias}`, body: el('div', null,
    el('p', { class: 'muted' }, '從 MySQL 全量讀取寫入新版 index，完成後切換別名。'), view) });
  clearInterval(timer);
}

function esIndices() {
  return panel('Elasticsearch 索引', ['audience', 'reach'].map(service => el('div', null,
    el('h3', null, service + '-service'),
    lazy(async () => table([
      { title: '別名', key: 'alias' },
      { title: 'Mapping 版本', key: 'mappingVersion', num: true },
      { title: '實體 index', render: s => (s.indices || []).join(', ') || '—' },
      { title: '文件數', key: 'documents', num: true },
      { title: '重建中', render: s => (s.rebuilding || []).length ? el('span', { class: 'badge warn' },
          s.rebuilding.join(', ')) : '—' },
      { title: '', render: s => button('全量重建', async () => {
        if (await confirmModal('重建索引', `從 MySQL 重建 ${s.alias}？期間讀取仍使用舊索引。`)) {
          const job = await admin('POST', `/api/v1/admin/es/${service}/indices/${s.alias}/rebuild`);
          await watchRebuild(service, job);
        }
      }, { kind: 'small' }) },
    ], await admin('GET', `/api/v1/admin/es/${service}/indices`))))));
}

function deadLetters() {
  const service = select([['campaign', 'campaign-service'], ['audience', 'audience-service'],
    ['reach', 'reach-service']], 'campaign');
  const status = select(['NEW', 'RESENT', 'IGNORED'], 'NEW', {}, '全部');
  const state = { page: 1 };
  const box = el('div');
  const load = async () => {
    clear(box).appendChild(el('div', { class: 'loading' }, '載入中…'));
    try {
      const s = service.value;
      const data = await admin('GET', `/api/v1/admin/dlq/${s}/messages` + query({ status: status.value,
        page: state.page, size: 20 }));
      clear(box);
      append(box, [autoTable(data.items, { exclude: ['payload'], extra: { title: '', render: m => el('div', { class: 'row' },
        button('內容', async () => {
          const full = await admin('GET', `/api/v1/admin/dlq/${s}/messages/${m.id}`);
          await modal({ title: `死信 ${m.id}`, body: el('pre', { class: 'json' }, JSON.stringify(full, null, 2)) });
        }, { kind: 'small' }),
        m.status === 'NEW' ? button('重送', async () => {
          await admin('POST', `/api/v1/admin/dlq/${s}/messages/${m.id}/resend`);
          toast('已重送', 'ok');
          load();
        }, { kind: 'small' }) : null,
        m.status === 'NEW' ? button('忽略', async () => {
          await admin('POST', `/api/v1/admin/dlq/${s}/messages/${m.id}/ignore`);
          load();
        }, { kind: 'small' }) : null) } }),
      data.items.length ? pager(data, p => { state.page = p; load(); }) : el('p', { class: 'muted' }, '沒有死信')]);
    } catch (e) {
      clear(box).appendChild(errorAlert(e));
    }
  };
  service.addEventListener('change', () => { state.page = 1; load(); });
  status.addEventListener('change', () => { state.page = 1; load(); });
  load();
  return panel('死信佇列（DLQ）',
    el('p', { class: 'muted' }, '消費重試超過上限的訊息；重送以原 topic／tag／keys 送出，consumer 端冪等。'),
    el('div', { class: 'filters' }, field('服務', service), field('狀態', status)), box);
}

export function page() {
  return el('div', null, el('div', { class: 'page-head' }, el('h1', null, '維運工具')),
    el('p', { class: 'muted' }, '以下功能需要系統管理員（ADMIN）身分。'),
    blacklist(), esIndices(), deadLetters());
}

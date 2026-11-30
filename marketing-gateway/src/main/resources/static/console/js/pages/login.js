// Admin identities: development tokens from mock-service (local, PRD PLT-006) or a pasted token.
import { identities, mock } from '../api.js';
import { button, el, errorAlert, field, fmt, label, panel, select, table, toast } from '../ui.js';

const ROLES = ['OPERATOR', 'APPROVER', 'ADMIN'];
const DEMO = [['console-operator', 'OPERATOR'], ['console-approver', 'APPROVER'], ['console-admin', 'ADMIN']];

async function devToken(adminId, role, ttlMinutes) {
  const data = await mock('POST', '/mock/v1/tokens/admin', { adminId, role, ttlMinutes });
  return identities.add(data.token);
}

export function page(params, ctx) {
  const adminId = el('input', { value: 'console-operator', maxlength: 64 });
  const role = select(ROLES, 'OPERATOR');
  const ttl = el('input', { type: 'number', value: 480, min: 1, max: 1440 });
  const pasted = el('textarea', { placeholder: 'eyJhbGciOiJIUzI1NiJ9…' });
  const notice = el('div');

  const dev = panel('開發用登入（local 環境）',
    el('p', { class: 'muted' }, '向 mock-service 的開發用 token API 取得管理端 JWT（只在 local profile 啟用，PRD PLT-006）。'
      + '活動禁止自審，請分別建立「營運」與「審核主管」身分，送審與核准時切換。'),
    el('div', { class: 'form' },
      field('管理者 ID', adminId, { required: true }),
      field('角色', role, { hint: 'ADMIN ⊇ APPROVER ⊇ OPERATOR' }),
      field('有效分鐘', ttl)),
    el('div', { class: 'row', style: 'margin-top:12px' },
      button('取得 token', async () => {
        notice.textContent = '';
        try {
          const identity = await devToken(adminId.value.trim(), role.value, Number(ttl.value) || 480);
          toast(`已登入 ${identity.adminId}（${label(identity.role)}）`, 'ok');
          ctx.refresh();
        } catch (e) {
          notice.replaceChildren(errorAlert(e));
        }
      }, { kind: 'primary' }),
      button('一鍵建立 demo 三個身分', async () => {
        notice.textContent = '';
        try {
          for (const [id, r] of DEMO) {
            await devToken(id, r, Number(ttl.value) || 480);
          }
          identities.use(DEMO[0][0]);
          toast('已建立營運、審核主管、系統管理員三個身分', 'ok');
          ctx.go('');
        } catch (e) {
          notice.replaceChildren(errorAlert(e));
        }
      })),
    notice);

  const paste = panel('貼上 token',
    el('p', { class: 'muted' }, '非 local 環境沒有開發用 token API：貼上由簽發系統取得的管理端 JWT（issuer mkt-admin，需帶 role）。'),
    field('JWT', pasted, { wide: true }),
    el('div', { class: 'row', style: 'margin-top:12px' }, button('加入', () => {
      const identity = identities.add(pasted.value.trim());
      pasted.value = '';
      toast(`已加入 ${identity.adminId}`, 'ok');
      ctx.refresh();
    })));

  const current = identities.current();
  const list = panel('已登入的身分',
    table([
      { title: '管理者', render: i => el('span', null, i.adminId, current && current.adminId === i.adminId
          ? el('span', { class: 'badge info', style: 'margin-left:6px' }, '使用中') : null) },
      { title: '角色', render: i => label(i.role) },
      { title: '到期', render: i => i.exp ? fmt.time(i.exp * 1000) : '—' },
      { title: '狀態', render: i => identities.expired(i) ? el('span', { class: 'badge bad' }, '已過期')
          : el('span', { class: 'badge ok' }, '有效') },
      { title: '', render: i => el('div', { class: 'row' },
          el('button', { class: 'small', onclick: () => { identities.use(i.adminId); ctx.refresh(); } }, '切換'),
          el('button', { class: 'small danger', onclick: () => { identities.remove(i.adminId); ctx.refresh(); } },
            '移除')) },
    ], identities.list(), { empty: '尚未登入任何身分' }),
    el('p', { class: 'hint' }, 'token 只存在這個分頁的 sessionStorage，關閉分頁即清除。'));

  return el('div', null, el('div', { class: 'page-head' }, el('h1', null, '登入身分')), list,
    el('div', { class: 'grid2' }, dev, paste));
}

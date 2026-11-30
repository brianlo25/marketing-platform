// User simulator (PRD 4.4 demo): mock users, events and orders through mock-service, and the app APIs as one
// simulated user: view a campaign, participate, wallet, messages, subscriptions.
import { admin, allPages, app, appUser, identities, idempotencyKey, mock, query } from '../api.js';
import {
  append, badge, button, clear, el, errorAlert, field, fmt, kv, label, lazy, panel, select, table, toast,
} from '../ui.js';

const LEVELS = ['NORMAL', 'SILVER', 'GOLD', 'PLATINUM'];
// temporary refusals: retry with the same Idempotency-Key (docs/design/03-api.md 1.3)
const RETRYABLE = [11003, 11014, 11015];

async function useUser(userId, ctx) {
  const data = await mock('POST', '/mock/v1/tokens/app', { userId: String(userId), deviceId: `console-${userId}`,
    ttlMinutes: 240 });
  appUser.set(userId, data.token);
  toast(`目前模擬用戶：${userId}`, 'ok');
  ctx.refresh();
}

// ------------------------------------------------------------------ mock data

function mockData(ctx, orderForm) {
  const count = el('input', { type: 'number', min: 1, value: 20 });
  const city = el('input', { value: '台北市' });
  const level = select(LEVELS, '', {}, '隨機');
  const days = el('input', { type: 'number', min: 0, max: 3650, value: 3 });
  const generated = el('div');
  const eventUser = el('input', { placeholder: '用戶 ID' });
  const eventType = select(['CART_ADD', 'PAGE_VIEW', 'LOGIN'], 'CART_ADD');
  const sku = el('input', { value: 'SKU-1001' });

  return panel('模擬資料（mock-service）',
    el('h3', null, '產生用戶'),
    el('div', { class: 'filters' }, field('人數', count), field('城市', city), field('會員等級', level),
      field('註冊幾天前', days, { hint: '30 天內為新客' }),
      button('產生', async () => {
        const r = await mock('POST', '/mock/v1/users/generate', { count: Number(count.value),
          city: city.value.trim() || null, memberLevel: level.value || null,
          registeredDaysAgo: days.value === '' ? null : Number(days.value) });
        clear(generated);
        append(generated, [el('p', { class: 'muted' }, `已產生 ${r.generated} 人（送出 USER_REGISTERED，`
          + 'audience-service 同步約需數秒）。前 100 個 ID：'),
        el('div', { class: 'row' }, r.sampleUserIds.slice(0, 100).map(id => el('button', { class: 'small',
          title: '設為目前模擬用戶', onclick: () => useUser(id, ctx).catch(e => toast(e.message, 'error')) }, String(id))))]);
      }, { kind: 'primary' })),
    generated,
    el('h3', null, '送出行為事件'),
    el('div', { class: 'filters' }, field('用戶', eventUser), field('事件', eventType), field('商品', sku),
      button('送出', async () => {
        await mock('POST', '/mock/v1/events', { userId: eventUser.value.trim(), type: eventType.value,
          attributes: eventType.value === 'CART_ADD' ? { skuId: sku.value.trim(), quantity: 1 } : {} });
        toast(`已送出 ${eventType.value}`, 'ok');
      })),
    el('h3', null, '付款下單'),
    orderForm.node);
}

function orderForm() {
  const user = el('input', { placeholder: '用戶 ID' });
  const amount = el('input', { type: 'number', step: '0.01', value: 880 });
  const coupons = el('input', { placeholder: '券 ID，以逗號分隔（選填）' });
  const node = el('div', { class: 'filters' }, field('用戶', user), field('金額', amount), field('使用的券', coupons),
    button('付款', async () => {
      await mock('POST', '/mock/v1/orders', { userId: user.value.trim(), amount: Number(amount.value),
        couponIds: coupons.value.split(/[,\s]+/).filter(Boolean) });
      toast('訂單已付款（ORDER_PAID），券核銷與轉換歸因非同步處理', 'ok');
    }));
  return {
    node,
    fill(userId, couponId) {
      user.value = userId;
      coupons.value = couponId || '';
      node.scrollIntoView({ behavior: 'smooth', block: 'center' });
    },
  };
}

// ------------------------------------------------------------------ as the simulated user

function participation(user) {
  const out = el('div');
  const campaignId = el('input', { placeholder: '活動 ID' });
  const chooser = el('select', { onchange: e => { campaignId.value = e.target.value; } },
    el('option', { value: '' }, '進行中的活動…'));
  if (identities.current()) {
    allPages('/api/v1/admin/campaigns', { status: 'RUNNING' }).then(list => list.forEach(c =>
      chooser.appendChild(el('option', { value: c.id }, c.name)))).catch(() => {});
  }
  let key = idempotencyKey();
  const keyView = el('code', null, key);

  const show = async () => {
    clear(out);
    try {
      const c = await app('GET', `/api/v1/app/campaigns/${campaignId.value.trim()}`);
      append(out, [el('div', { class: 'row', style: 'margin:8px 0' }, el('b', null, c.name), badge(c.status),
        el('span', { class: 'muted' }, `${label(c.playType)}・${fmt.time(c.startAt)} ~ ${fmt.time(c.endAt)}`)),
      table([
        { title: '獎品', key: 'name' }, { title: '券', render: p => label(p.couponType) },
        { title: '機率', render: p => p.probabilityBp ? p.probabilityBp / 100 + '%' : '—' },
        { title: '庫存', render: p => p.available ? el('span', { class: 'badge ok' }, '還有') : el('span', { class: 'badge bad' }, '已搶完') },
      ], c.prizes),
      el('p', null, `我的剩餘次數：總共 ${c.remainingTotal}` + (c.remainingToday !== null ? `，今日 ${c.remainingToday}` : ''))]);
    } catch (e) {
      out.appendChild(errorAlert(e));
    }
  };

  const result = el('div');
  const participate = async () => {
    clear(result);
    try {
      const r = await app('POST', `/api/v1/app/campaigns/${campaignId.value.trim()}/participations`, undefined,
        { headers: { 'Idempotency-Key': key } });
      result.appendChild(el('div', { class: r.result === 'WIN' ? 'alert info' : 'alert warn' },
        r.result === 'WIN' ? `中獎：${r.prize ? r.prize.name : ''}（發券 ${label(r.rewardStatus)}，數秒內入券包）`
          : '未中獎', el('div', { class: 'hint' }, `參與 ID ${r.participationId}；剩餘 ${r.remainingTotal} 次`)));
      key = idempotencyKey();
      keyView.textContent = key;
    } catch (e) {
      result.appendChild(errorAlert(e));
      if (!RETRYABLE.includes(e.code)) {
        key = idempotencyKey();
        keyView.textContent = key;
      } else {
        result.appendChild(el('p', { class: 'hint' }, '暫時性拒絕：可用同一個 Idempotency-Key 重試。'));
      }
    }
  };

  return panel('參與活動',
    el('div', { class: 'filters' }, field('活動', chooser), field('活動 ID', campaignId), button('查看', show),
      button('參與', participate, { kind: 'primary' })),
    el('p', { class: 'hint' }, 'Idempotency-Key：', keyView, '（成功或確定的拒絕後換新的；重送同一個 key 會得到第一次的結果）'),
    out, result);
}

function wallet(orders) {
  const status = select(['AVAILABLE', 'USED', 'EXPIRED'], 'AVAILABLE');
  const box = el('div');
  const load = async () => {
    clear(box);
    try {
      const page = await app('GET', '/api/v1/app/coupons' + query({ status: status.value, size: 50 }));
      box.appendChild(table([
        { title: '券 ID', render: c => el('code', null, c.id) },
        { title: '名稱', key: 'couponName' },
        { title: '類型', render: c => label(c.couponType) },
        { title: '面額／折扣', render: c => c.couponType === 'FIXED_AMOUNT' ? fmt.money(c.faceValue)
            : c.couponType === 'PERCENTAGE' ? c.discountPercent + '%' : '免運' },
        { title: '低消', render: c => fmt.money(c.minSpend) },
        { title: '有效期', render: c => `${fmt.time(c.validFrom)} ~ ${fmt.time(c.validTo)}` },
        { title: '狀態', render: c => badge(c.status) },
        { title: '', render: c => c.status === 'AVAILABLE' ? el('button', { class: 'small',
            onclick: () => orders.fill(c.userId, c.id) }, '用這張下單') : (c.orderId ? `訂單 ${c.orderId}` : '') },
      ], page.items, { empty: '券包是空的（中獎後券非同步發放，請稍候重新整理）' }));
    } catch (e) {
      box.appendChild(errorAlert(e));
    }
  };
  status.addEventListener('change', load);
  load();
  return panel('我的券包', el('div', { class: 'filters' }, field('狀態', status), button('重新整理', load)), box);
}

function messages(user) {
  const box = el('div');
  const load = async () => {
    clear(box);
    try {
      const [inbox, records] = await Promise.all([
        app('GET', '/api/v1/app/inbox' + query({ size: 20 })),
        identities.current() ? admin('GET', '/api/v1/admin/reach-records' + query({ userId: user.userId, size: 20 }))
          .catch(() => null) : Promise.resolve(null),
      ]);
      const report = (m, kind) => button(kind === 'open' ? '開啟' : '點擊', async () => {
        await app('POST', `/api/v1/app/reach/messages/${m.messageId}/${kind}`);
        toast(kind === 'open' ? '已回報開啟' : '已回報點擊（之後參與活動或下單會歸因到此訊息）', 'ok');
        load();
      }, { kind: 'small' });
      append(box, [
        el('h3', null, '收到的推播／簡訊／Email'),
        records ? table([
          { title: '時間', render: m => fmt.time(m.createdAt) },
          { title: '任務', key: 'taskId' }, { title: '通道', render: m => label(m.channel) },
          { title: '狀態', render: m => badge(m.status) },
          { title: '', render: m => ['SENT', 'DELIVERED', 'OPENED'].includes(m.status)
              ? el('div', { class: 'row' }, report(m, 'open'), report(m, 'click')) : '' },
        ], records.items, { empty: '沒有觸達記錄' })
          : el('p', { class: 'muted' }, '需要管理端身分才能查詢觸達記錄（App 端沒有推播列表 API）。'),
        el('h3', null, '站內信'),
        table([
          { title: '時間', render: m => fmt.time(m.createdAt) },
          { title: '標題', key: 'title' },
          { title: '內容', render: m => el('div', { style: 'white-space:pre-wrap' }, m.content) },
          { title: '', render: m => m.read ? el('span', { class: 'badge' }, '已讀') : el('div', { class: 'row' },
              button('標為已讀', async () => {
                await app('POST', `/api/v1/app/inbox/${m.messageId}/read`);
                load();
              }, { kind: 'small' }), report(m, 'click')) },
        ], inbox.items, { empty: '沒有站內信' }),
      ]);
    } catch (e) {
      box.appendChild(errorAlert(e));
    }
  };
  load();
  return panel('我的訊息', el('div', { class: 'row' }, button('重新整理', load)), box);
}

function subscriptions() {
  return panel('行銷訊息訂閱', lazy(async () => {
    const subs = await app('GET', '/api/v1/app/reach/subscriptions');
    return el('div', { class: 'row' }, Object.entries(subs).map(([channel, on]) => el('label', { class: 'check' },
      el('input', { type: 'checkbox', checked: on, onchange: async e => {
        try {
          await app('PUT', `/api/v1/app/reach/subscriptions/${channel}`, { subscribed: e.target.checked });
          toast(`${label(channel)}：${e.target.checked ? '已訂閱' : '已退訂'}`, 'ok');
        } catch (err) {
          e.target.checked = !e.target.checked;
          toast(err.message, 'error');
        }
      } }), label(channel))));
  }));
}

function profile(user) {
  return panel('用戶資料', lazy(async () => {
    const [u, tags] = await Promise.all([
      mock('GET', `/mock/v1/users/${user.userId}`).catch(() => null),
      identities.current() ? admin('GET', `/api/v1/admin/users/${user.userId}/tags`).catch(() => null)
        : Promise.resolve(null),
    ]);
    return el('div', null,
      u ? kv([['暱稱', u.nickname], ['會員', label(u.memberLevel)], ['城市', u.city], ['註冊', fmt.time(u.registerAt)],
        ['手機', u.phone], ['Email', u.email]]) : el('p', { class: 'muted' }, '查不到 mock 用戶資料'),
      tags ? el('div', null, el('h3', null, '標籤（audience-service）'),
        el('pre', { class: 'json' }, JSON.stringify(tags.tags, null, 2)),
        el('h3', null, `近 ${tags.behaviorDays} 天行為`),
        table([{ title: '事件', key: 'eventType' }, { title: '次數', key: 'count', num: true },
          { title: '金額', render: b => b.amount ? fmt.money(b.amount) : '—' }], tags.behavior,
        { empty: '沒有行為記錄' })) : null);
  }));
}

export function page(params, ctx) {
  const orders = orderForm();
  const user = appUser.get();
  const userId = el('input', { placeholder: '用戶 ID', value: user ? user.userId : '' });
  const current = panel('目前模擬的用戶',
    el('div', { class: 'filters' }, field('用戶 ID', userId),
      button('取得 app token', () => useUser(userId.value.trim(), ctx), { kind: 'primary' }),
      user ? el('button', { onclick: () => { appUser.clear(); ctx.refresh(); } }, '清除') : null),
    user ? kv([['用戶', el('code', null, user.userId)], ['token 到期', user.exp ? fmt.time(user.exp * 1000) : '—']])
      : el('p', { class: 'muted' }, '輸入 mock 用戶 ID 後取得 app token（mock-service 開發用 API，只在 local 啟用）。'));

  return el('div', null,
    el('div', { class: 'page-head' }, el('h1', null, '用戶模擬')),
    el('p', { class: 'muted' }, '以 App 用戶身分呼叫 /api/v1/app/**，並用 mock-service 產生用戶、行為事件與訂單，走完 demo 情境。'),
    current,
    user ? el('div', null, el('div', { class: 'grid2' }, participation(user), profile(user)), wallet(orders),
      messages(user), subscriptions()) : null,
    mockData(ctx, orders));
}

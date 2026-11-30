// DOM helpers and widgets. Text is always set through text nodes (never innerHTML), so API data cannot inject markup.

export function el(tag, props, ...children) {
  const node = document.createElement(tag);
  Object.entries(props || {}).forEach(([key, value]) => {
    if (value === undefined || value === null || value === false) {
      return;
    }
    if (key === 'class') {
      node.className = value;
    } else if (key.startsWith('on') && typeof value === 'function') {
      node.addEventListener(key.slice(2).toLowerCase(), value);
    } else if (key === 'value') {
      node.value = value;
    } else if (key === 'checked' || key === 'disabled' || key === 'selected' || key === 'hidden'
      || key === 'multiple') {
      node[key] = Boolean(value);
    } else if (key === 'style') {
      // through the CSSOM: the CSP (style-src 'self') blocks style attributes set with setAttribute
      node.style.cssText = value;
    } else if (key === 'dataset') {
      Object.assign(node.dataset, value);
    } else {
      node.setAttribute(key, value === true ? '' : String(value));
    }
  });
  append(node, children);
  return node;
}

export function append(node, children) {
  children.flat(Infinity).forEach(child => {
    if (child === undefined || child === null || child === false || child === true) {
      return;
    }
    node.appendChild(child instanceof Node ? child : document.createTextNode(String(child)));
  });
  return node;
}

export function clear(node) {
  while (node.firstChild) {
    node.removeChild(node.firstChild);
  }
  return node;
}

// ------------------------------------------------------------------ formatting (Asia/Taipei, PRD 9.5)

const TIME = new Intl.DateTimeFormat('zh-TW', {
  timeZone: 'Asia/Taipei', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  second: '2-digit', hourCycle: 'h23',
});

export const fmt = {
  time(value) {
    if (!value) {
      return '—';
    }
    const d = new Date(value);
    return isNaN(d) ? String(value) : TIME.format(d).replace(/\//g, '-');
  },
  num(value) {
    if (value === undefined || value === null || value === '') {
      return '—';
    }
    const n = Number(value);
    return isNaN(n) ? String(value) : n.toLocaleString('zh-TW');
  },
  money(value) {
    if (value === undefined || value === null || value === '') {
      return '—';
    }
    return Number(value).toLocaleString('zh-TW', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  },
  pct(value) {
    if (value === undefined || value === null) {
      return '—';
    }
    return (Number(value) * 100).toFixed(2) + '%';
  },
  text(value) {
    return value === undefined || value === null || value === '' ? '—' : String(value);
  },
};

/** ISO instant → value of an {@code <input type=datetime-local>} in Asia/Taipei. */
export function toLocalInput(value) {
  if (!value) {
    return '';
  }
  const d = new Date(value);
  if (isNaN(d)) {
    return '';
  }
  const taipei = new Date(d.getTime() + 8 * 3600 * 1000);
  return taipei.toISOString().slice(0, 16);
}

/** {@code datetime-local} value (Asia/Taipei) → ISO-8601 with offset, as the APIs expect. */
export function fromLocalInput(value) {
  return value ? value + ':00+08:00' : null;
}

export function localInputIn(minutes) {
  return toLocalInput(new Date(Date.now() + minutes * 60000).toISOString());
}

// ------------------------------------------------------------------ labels

const LABELS = {
  // campaign
  DRAFT: '草稿', PENDING_REVIEW: '待審核', PUBLISHED: '已發布', RUNNING: '進行中', ENDED: '已結束', OFFLINE: '已下線',
  COUPON_CLAIM: '限量領券', LOTTERY: '抽獎',
  FIXED_AMOUNT: '滿額折抵', PERCENTAGE: '折扣', FREE_SHIPPING: '免運',
  NORMAL: '一般', SILVER: '銀卡', GOLD: '金卡', PLATINUM: '白金',
  WIN: '中獎', MISS: '未中獎', AVAILABLE: '可使用', USED: '已使用', EXPIRED: '已過期',
  PENDING: '處理中', GRANTED: '已發放', DONE: '完成', SUCCESS: '成功', FAILED: '失敗', NOT_PREHEATED: '未預熱', PREHEATED: '已預熱',
  // audience
  STATIC: '靜態', DYNAMIC: '動態', ACTIVE: '啟用', DISABLED: '停用', COMPLETED: '完成', RULE: '規則', IMPORT: '匯入',
  // reach
  SCHEDULED: '已排程', PAUSED: '已暫停', CANCELLED: '已取消', EVENT: '事件觸發',
  APP_PUSH: 'App 推播', SMS: '簡訊', EMAIL: 'Email', IN_APP: '站內信',
  DEFERRED: '延後', SENT: '已送出', DELIVERED: '已送達', OPENED: '已開啟', CLICKED: '已點擊', SKIPPED: '跳過',
  DEFER: '延後到勿擾結束', SKIP: '直接跳過',
  NONE: '無', CAMPAIGN_PARTICIPATION: '參與活動', ORDER_PAID: '付款訂單',
  CART_ABANDONED: '加購未結帳', COUPON_EXPIRING: '優惠券即將到期', USER_REGISTERED: '新用戶註冊',
  FREQ_CAPPED: '頻控', QUIET_HOURS: '勿擾時段', DUPLICATE: '重複', UNSUBSCRIBED: '已退訂', NO_CONTACT: '無聯絡方式',
  MISSING_VARIABLE: '缺少變數', AUDIENCE_MISMATCH: '不在人群', TASK_CANCELLED: '任務取消',
  // roles
  OPERATOR: '營運', APPROVER: '審核主管', ADMIN: '系統管理員',
};

export function label(code) {
  return code === undefined || code === null ? '—' : (LABELS[code] || String(code));
}

const TONE = {
  RUNNING: 'ok', ACTIVE: 'ok', COMPLETED: 'ok', WIN: 'ok', AVAILABLE: 'ok', DELIVERED: 'ok', OPENED: 'ok',
  CLICKED: 'ok', SUCCESS: 'ok', GRANTED: 'ok', PREHEATED: 'ok', DONE: 'ok',
  PENDING_REVIEW: 'warn', PAUSED: 'warn', PENDING: 'warn', DEFERRED: 'warn', SCHEDULED: 'info', PUBLISHED: 'info',
  SENT: 'info',
  FAILED: 'bad', OFFLINE: 'bad', CANCELLED: 'bad', DISABLED: 'bad', SKIPPED: 'bad', EXPIRED: 'bad',
};

export function badge(code) {
  return el('span', { class: 'badge ' + (TONE[code] || ''), title: code || '' }, label(code));
}

export function options(values, selected, { empty } = {}) {
  const list = [];
  if (empty !== undefined) {
    list.push(el('option', { value: '' }, empty));
  }
  values.forEach(v => {
    const [value, text] = Array.isArray(v) ? v : [v, label(v)];
    list.push(el('option', { value, selected: String(value) === String(selected ?? '') }, text));
  });
  return list;
}

export function select(values, selected, props = {}, emptyLabel) {
  return el('select', props, options(values, selected, { empty: emptyLabel }));
}

// ------------------------------------------------------------------ layout pieces

export function panel(title, ...children) {
  return el('section', { class: 'panel' }, title ? el('h2', null, title) : null, children);
}

export function field(text, input, { required, hint, wide } = {}) {
  return el('div', { class: 'field' + (wide ? ' wide' : '') },
    el('label', null, text, required ? el('span', { class: 'req' }, ' *') : null),
    input,
    hint ? el('div', { class: 'hint' }, hint) : null);
}

export function kv(pairs) {
  const dl = el('dl', { class: 'kv' });
  pairs.filter(Boolean).forEach(([k, v]) => {
    append(dl, [el('dt', null, k), el('dd', null, v instanceof Node ? v : fmt.text(v))]);
  });
  return dl;
}

export function card(text, value, sub) {
  return el('div', { class: 'card' }, el('div', { class: 'label' }, text), el('div', { class: 'value' }, value),
    sub ? el('div', { class: 'sub' }, sub) : null);
}

export function link(href, text) {
  return el('a', { href }, text);
}

/**
 * @param columns [{title, key?, render?(row), num?}]
 */
export function table(columns, rows, { empty = '沒有資料' } = {}) {
  const head = el('tr', null, columns.map(c => el('th', { class: c.num ? 'num' : '' }, c.title)));
  const body = el('tbody');
  if (!rows || rows.length === 0) {
    body.appendChild(el('tr', null, el('td', { class: 'empty', colspan: columns.length }, empty)));
  } else {
    rows.forEach(row => {
      body.appendChild(el('tr', null, columns.map(c => {
        const value = c.render ? c.render(row) : row[c.key];
        return el('td', { class: c.num ? 'num' : '' }, value instanceof Node ? value
          : (c.num ? fmt.num(value) : fmt.text(value)));
      })));
    });
  }
  return el('div', { class: 'table-wrap' }, el('table', null, el('thead', null, head), body));
}

/** A table for objects of unknown shape (ops pages): one column per key of the first row. */
export function autoTable(rows, { exclude = [], extra } = {}) {
  if (!rows || rows.length === 0) {
    return table([{ title: '' }], []);
  }
  const keys = Object.keys(rows[0]).filter(k => !exclude.includes(k));
  const columns = keys.map(k => ({
    title: k,
    render: row => {
      const v = row[k];
      if (v !== null && typeof v === 'object') {
        return el('code', null, JSON.stringify(v).slice(0, 120));
      }
      if (typeof v === 'string' && /^\d{4}-\d{2}-\d{2}T/.test(v)) {
        return fmt.time(v);
      }
      return fmt.text(v);
    },
  }));
  if (extra) {
    columns.push(extra);
  }
  return table(columns, rows);
}

export function pager({ page, size, total }, onChange) {
  const pages = Math.max(1, Math.ceil((total || 0) / size));
  return el('div', { class: 'pager' },
    el('span', { class: 'muted' }, `共 ${fmt.num(total)} 筆，第 ${page} / ${pages} 頁`),
    el('button', { class: 'small', disabled: page <= 1, onclick: () => onChange(page - 1) }, '上一頁'),
    el('button', { class: 'small', disabled: page >= pages, onclick: () => onChange(page + 1) }, '下一頁'));
}

// ------------------------------------------------------------------ errors and feedback

function violations(data) {
  if (!Array.isArray(data) || data.length === 0 || typeof data[0] !== 'object') {
    return null;
  }
  return el('ul', null, data.map(v => el('li', null,
    v.field || v.path ? el('code', null, v.field || v.path) : null, (v.field || v.path) ? '：' : '',
    v.message || JSON.stringify(v))));
}

export function errorAlert(error) {
  const code = error && error.code !== undefined && error.code !== null ? `[${error.code}] ` : '';
  return el('div', { class: 'alert error' },
    el('div', null, code + (error && error.message ? error.message : String(error))),
    error ? violations(error.data) : null,
    error && error.traceId ? el('div', { class: 'trace' }, 'traceId ' + error.traceId) : null);
}

export function toast(message, kind = '') {
  let box = document.querySelector('.toasts');
  if (!box) {
    box = el('div', { class: 'toasts' });
    document.body.appendChild(box);
  }
  const node = el('div', { class: 'toast ' + kind }, message);
  box.appendChild(node);
  setTimeout(() => node.remove(), kind === 'error' ? 7000 : 3500);
}

export function errorText(error) {
  const code = error && error.code !== undefined && error.code !== null ? `[${error.code}] ` : '';
  let text = code + (error && error.message ? error.message : String(error));
  if (error && Array.isArray(error.data) && error.data.length && typeof error.data[0] === 'object') {
    text += '：' + error.data.slice(0, 3).map(v => (v.field || v.path || '') + ' ' + (v.message || '')).join('；');
  }
  return text;
}

/**
 * A button running an async action: disabled while it runs; a failure shows a toast unless the action handles it.
 */
export function button(text, action, { kind = '', title } = {}) {
  const node = el('button', { class: kind, title, type: 'button' }, text);
  node.addEventListener('click', async () => {
    node.disabled = true;
    try {
      await action(node);
    } catch (e) {
      toast(errorText(e), 'error');
    } finally {
      node.disabled = false;
    }
  });
  return node;
}

/** Shows a block that loads asynchronously: a loading line, then the content or the error. */
export function lazy(loader) {
  const box = el('div', null, el('div', { class: 'loading' }, '載入中…'));
  Promise.resolve().then(loader).then(content => {
    clear(box);
    append(box, [content]);
  }).catch(e => {
    clear(box);
    box.appendChild(errorAlert(e));
  });
  return box;
}

// ------------------------------------------------------------------ modals

export function modal({ title, body, actions }) {
  return new Promise(resolve => {
    const close = value => {
      backdrop.remove();
      document.removeEventListener('keydown', onKey);
      resolve(value);
    };
    const onKey = e => {
      if (e.key === 'Escape') {
        close(null);
      }
    };
    const footer = el('footer', null, (actions || [{ text: '關閉', value: null }]).map(a => {
      const node = el('button', { class: a.kind || '', type: 'button' }, a.text);
      node.addEventListener('click', async () => {
        if (a.run) {
          node.disabled = true;
          try {
            const result = await a.run();
            if (result === false) {
              return;
            }
            close(result === undefined ? a.value : result);
          } catch (e) {
            toast(errorText(e), 'error');
          } finally {
            node.disabled = false;
          }
        } else {
          close(a.value);
        }
      });
      return node;
    }));
    const backdrop = el('div', { class: 'backdrop' },
      el('div', { class: 'modal', role: 'dialog', 'aria-label': title },
        el('header', null, title), el('div', { class: 'body' }, body), footer));
    backdrop.addEventListener('click', e => {
      if (e.target === backdrop) {
        close(null);
      }
    });
    document.addEventListener('keydown', onKey);
    document.body.appendChild(backdrop);
    const first = backdrop.querySelector('input, textarea, select');
    if (first) {
      first.focus();
    }
  });
}

export function confirmModal(title, text, { kind = 'primary', ok = '確定' } = {}) {
  return modal({
    title, body: el('p', null, text),
    actions: [{ text: '取消', value: false }, { text: ok, kind, value: true }],
  });
}

/** Asks for a line of text (e.g. a reject reason); resolves to the text or null. */
export function promptModal(title, text, { multiline = true, required = true, value = '' } = {}) {
  const input = multiline ? el('textarea', { value }) : el('input', { value });
  const error = el('div', { class: 'hint' });
  return modal({
    title,
    body: el('div', { class: 'stack' }, field(text, input, { required }), error),
    actions: [{ text: '取消', value: null }, {
      text: '確定', kind: 'primary', run: () => {
        if (required && !input.value.trim()) {
          error.textContent = '必填';
          return false;
        }
        return input.value.trim();
      },
    }],
  });
}

// ------------------------------------------------------------------ form helpers

export function numberOrNull(value) {
  if (value === undefined || value === null || String(value).trim() === '') {
    return null;
  }
  const n = Number(value);
  return isNaN(n) ? value : n;
}

export function textOrNull(value) {
  return value === undefined || value === null || String(value).trim() === '' ? null : String(value).trim();
}

/** "a=1\nb=2" ⇄ {a: "1", b: "2"} */
export function parsePairs(text) {
  const result = {};
  String(text || '').split('\n').map(l => l.trim()).filter(Boolean).forEach(line => {
    const i = line.indexOf('=');
    if (i > 0) {
      result[line.slice(0, i).trim()] = line.slice(i + 1).trim();
    }
  });
  return result;
}

export function formatPairs(map) {
  return Object.entries(map || {}).map(([k, v]) => `${k}=${v}`).join('\n');
}

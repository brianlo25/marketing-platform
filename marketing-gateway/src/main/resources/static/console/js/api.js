// API client for the console (ADR-0011). Every call goes to this origin (the gateway) with a Bearer token.
// Tokens stay in sessionStorage: they are gone when the tab closes.

const IDENTITIES_KEY = 'mkt.console.identities';
const CURRENT_KEY = 'mkt.console.current';
const APP_USER_KEY = 'mkt.console.appUser';

export class ApiError extends Error {
  constructor(status, body, method, path) {
    const message = body && typeof body === 'object' && body.message ? body.message : `HTTP ${status}`;
    super(message);
    this.status = status;
    this.code = body && typeof body === 'object' ? body.code : undefined;
    this.data = body && typeof body === 'object' ? body.data : undefined;
    this.traceId = body && typeof body === 'object' ? body.traceId : undefined;
    this.method = method;
    this.path = path;
  }
}

/** Decodes the claims of a JWT (no verification: the gateway verifies). */
export function claims(token) {
  try {
    const part = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const json = decodeURIComponent(Array.from(atob(part), c => '%' + c.charCodeAt(0).toString(16).padStart(2, '0'))
      .join(''));
    return JSON.parse(json);
  } catch (e) {
    return null;
  }
}

function read(key, fallback) {
  try {
    const value = sessionStorage.getItem(key);
    return value ? JSON.parse(value) : fallback;
  } catch (e) {
    return fallback;
  }
}

function write(key, value) {
  if (value === null || value === undefined) {
    sessionStorage.removeItem(key);
  } else {
    sessionStorage.setItem(key, JSON.stringify(value));
  }
}

// ------------------------------------------------------------------ admin identities

export const identities = {
  list() {
    return read(IDENTITIES_KEY, []);
  },
  current() {
    const id = read(CURRENT_KEY, null);
    return this.list().find(i => i.adminId === id) || null;
  },
  add(token) {
    const c = claims(token);
    if (!c || !c.sub || !c.role) {
      throw new Error('不是有效的管理端 token（缺少 sub 或 role）');
    }
    const identity = { adminId: c.sub, role: c.role, token, exp: c.exp || null };
    const list = this.list().filter(i => i.adminId !== identity.adminId);
    list.push(identity);
    write(IDENTITIES_KEY, list);
    write(CURRENT_KEY, identity.adminId);
    return identity;
  },
  use(adminId) {
    write(CURRENT_KEY, adminId);
  },
  remove(adminId) {
    write(IDENTITIES_KEY, this.list().filter(i => i.adminId !== adminId));
    if (read(CURRENT_KEY, null) === adminId) {
      const next = this.list()[0];
      write(CURRENT_KEY, next ? next.adminId : null);
    }
  },
  expired(identity) {
    return identity && identity.exp && identity.exp * 1000 < Date.now();
  },
};

// ------------------------------------------------------------------ simulated app user

export const appUser = {
  get() {
    return read(APP_USER_KEY, null);
  },
  set(userId, token) {
    const c = claims(token);
    write(APP_USER_KEY, { userId: String(userId), token, exp: c ? c.exp : null });
  },
  clear() {
    write(APP_USER_KEY, null);
  },
};

// ------------------------------------------------------------------ requests

export function idempotencyKey() {
  return (crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random().toString(16).slice(2))
    .replace(/-/g, '').slice(0, 32);
}

/** Query string from an object, skipping empty values. */
export function query(params) {
  const q = new URLSearchParams();
  Object.entries(params || {}).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '') {
      q.set(k, v);
    }
  });
  const s = q.toString();
  return s ? '?' + s : '';
}

export async function request(method, path, { body, token, headers, form } = {}) {
  const h = { Accept: 'application/json', ...(headers || {}) };
  if (token) {
    h.Authorization = 'Bearer ' + token;
  }
  let payload;
  if (form) {
    payload = form;
  } else if (body !== undefined) {
    h['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  }
  let response;
  try {
    response = await fetch(path, { method, headers: h, body: payload, credentials: 'omit' });
  } catch (e) {
    throw new ApiError(0, { message: '無法連線到 Gateway：' + e.message }, method, path);
  }
  let json = null;
  const text = await response.text();
  if (text) {
    try {
      json = JSON.parse(text);
    } catch (e) {
      json = { message: text.slice(0, 200) };
    }
  }
  if (!response.ok || !json || json.code !== 0) {
    throw new ApiError(response.status, json, method, path);
  }
  return json.data;
}

/** Calls an admin API with the current identity. */
export function admin(method, path, body, options = {}) {
  const identity = identities.current();
  if (!identity) {
    return Promise.reject(new ApiError(401, { code: 90001, message: '尚未登入：請先在「登入身分」取得管理端 token' },
      method, path));
  }
  return request(method, path, { ...options, body, token: identity.token });
}

/** Calls an app API as the simulated user. */
export function app(method, path, body, options = {}) {
  const user = appUser.get();
  if (!user) {
    return Promise.reject(new ApiError(401, { code: 90001, message: '請先在「用戶模擬」選擇用戶並取得 app token' },
      method, path));
  }
  return request(method, path, { ...options, body, token: user.token });
}

/** mock-service through the gateway (only when mock routes are on, i.e. local). */
export function mock(method, path, body) {
  return request(method, path, { body });
}

/** Fetches every page of a page-numbered list (small lists such as dropdown options). */
export async function allPages(path, params = {}, max = 5) {
  const items = [];
  for (let page = 1; page <= max; page++) {
    const data = await admin('GET', path + query({ ...params, page, size: 100 }));
    items.push(...data.items);
    if (items.length >= data.total || data.items.length === 0) {
      break;
    }
  }
  return items;
}

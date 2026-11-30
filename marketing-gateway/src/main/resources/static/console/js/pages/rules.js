// Rule tree builder and reader (PRD 6.9, docs/design/03-api.md 2.3): AND/OR groups of attribute and behaviour
// conditions. The tag list (with the operators each tag allows) comes from GET /api/v1/admin/tags.
import { append, clear, el, label, options } from '../ui.js';

const NO_VALUE = ['IS_TRUE', 'IS_FALSE'];
const LIST = ['IN', 'NOT_IN'];
const MAX_DEPTH = 5;
const OPERATOR_TEXT = {
  EQ: '=', NE: '≠', IN: '屬於', NOT_IN: '不屬於', GT: '>', GTE: '≥', LT: '<', LTE: '≤', BETWEEN: '介於',
  IS_TRUE: '為是', IS_FALSE: '為否', BEFORE: '早於', AFTER: '晚於', WITHIN_LAST_DAYS: '在近 N 天內',
};

export function emptyRule() {
  return { type: 'AND', children: [] };
}

function behaviourCode(eventType) {
  return String(eventType || '').toLowerCase();
}

function typed(tag, raw) {
  if (raw === '' || raw === null || raw === undefined) {
    return null;
  }
  return tag && tag.dataType === 'NUMBER' ? Number(raw) : raw;
}

/** The rule tree without UI-only state, as the API expects it. */
export function serialize(node) {
  if (node.type === 'AND' || node.type === 'OR') {
    return { type: node.type, children: node.children.map(serialize) };
  }
  const out = { type: node.type, operator: node.operator };
  if (node.type === 'ATTRIBUTE') {
    out.tag = node.tag;
  } else {
    out.eventType = node.eventType;
    out.windowDays = node.windowDays;
    out.aggregation = node.aggregation;
  }
  if (LIST.includes(node.operator) || node.operator === 'BETWEEN') {
    out.values = node.values || [];
  } else if (!NO_VALUE.includes(node.operator)) {
    out.value = node.value;
  }
  return out;
}

/**
 * @param root  the rule tree (mutated in place)
 * @param tags  TagResponse list
 */
export function builder(root, tags) {
  const byCode = Object.fromEntries(tags.map(t => [t.code, t]));
  const attributes = tags.filter(t => t.category === 'ATTRIBUTE' && t.status === 'ACTIVE');
  const behaviours = tags.filter(t => t.category === 'BEHAVIOR' && t.status === 'ACTIVE');
  const container = el('div');

  function rerender() {
    container.replaceChildren(group(root, 1, null));
  }

  function newLeaf(kind) {
    if (kind === 'BEHAVIOR') {
      const tag = behaviours[0];
      return { type: 'BEHAVIOR', eventType: tag ? tag.code.toUpperCase() : 'CART_ADD', windowDays: 30,
        aggregation: 'COUNT', operator: 'GTE', value: 1 };
    }
    const tag = attributes[0];
    return { type: 'ATTRIBUTE', tag: tag ? tag.code : '', operator: tag ? tag.operators[0] : 'EQ', value: null };
  }

  function group(node, depth, onRemove) {
    const head = el('div', { class: 'rule-head' },
      el('select', { onchange: e => { node.type = e.target.value; } },
        options([['AND', '全部符合（AND）'], ['OR', '任一符合（OR）']], node.type)),
      el('button', { type: 'button', class: 'small', onclick: () => { node.children.push(newLeaf('ATTRIBUTE')); rerender(); } },
        '+ 屬性條件'),
      el('button', { type: 'button', class: 'small', onclick: () => { node.children.push(newLeaf('BEHAVIOR')); rerender(); } },
        '+ 行為條件'),
      depth < MAX_DEPTH - 1 ? el('button', { type: 'button', class: 'small', onclick: () => {
        node.children.push({ type: 'AND', children: [] });
        rerender();
      } }, '+ 子群組') : null,
      onRemove ? el('button', { type: 'button', class: 'small danger', onclick: onRemove }, '移除群組') : null);
    const children = el('div', { class: 'rule-children' }, node.children.map((child, i) => {
      const remove = () => { node.children.splice(i, 1); rerender(); };
      return child.type === 'AND' || child.type === 'OR' ? group(child, depth + 1, remove) : leaf(child, remove);
    }));
    if (node.children.length === 0) {
      children.appendChild(el('div', { class: 'muted' }, '尚無條件：用上方按鈕新增'));
    }
    return el('div', { class: 'rule-group' }, head, children);
  }

  function valueEditor(node, tag) {
    const op = node.operator;
    if (NO_VALUE.includes(op)) {
      return null;
    }
    const numeric = node.type === 'BEHAVIOR' || (tag && tag.dataType === 'NUMBER') || op === 'WITHIN_LAST_DAYS';
    const inputType = op === 'WITHIN_LAST_DAYS' || numeric ? 'number'
      : tag && tag.dataType === 'DATE' ? 'date' : 'text';
    const parse = raw => (numeric ? (raw === '' ? null : Number(raw)) : typed(tag, raw));
    if (op === 'BETWEEN') {
      const values = node.values || (node.values = [null, null]);
      const input = i => el('input', { type: inputType, value: values[i] ?? '',
        oninput: e => { values[i] = parse(e.target.value); } });
      return [input(0), el('span', null, '～'), input(1)];
    }
    if (LIST.includes(op)) {
      if (tag && tag.dataType === 'ENUM') {
        const chosen = node.values || (node.values = []);
        return el('select', { multiple: true, size: Math.min(4, (tag.enumValues || []).length),
          onchange: e => { node.values = Array.from(e.target.selectedOptions).map(o => o.value); } },
        (tag.enumValues || []).map(v => el('option', { value: v, selected: chosen.includes(v) }, label(v))));
      }
      return el('input', { class: 'wide', placeholder: '多個值以逗號分隔', value: (node.values || []).join(','),
        oninput: e => {
          node.values = e.target.value.split(',').map(s => s.trim()).filter(Boolean).map(v => parse(v));
        } });
    }
    if (tag && tag.dataType === 'ENUM' && op !== 'WITHIN_LAST_DAYS') {
      if (node.value === null || node.value === undefined) {
        node.value = (tag.enumValues || [])[0] ?? null;
      }
      return el('select', { onchange: e => { node.value = e.target.value; } },
        options((tag.enumValues || []).map(v => [v, label(v)]), node.value));
    }
    return el('input', { type: inputType, value: node.value ?? '', placeholder: op === 'WITHIN_LAST_DAYS' ? '天數' : '值',
      oninput: e => { node.value = parse(e.target.value); } });
  }

  function leaf(node, onRemove) {
    const box = el('div', { class: 'rule-leaf' });
    const draw = () => {
      const tag = node.type === 'ATTRIBUTE' ? byCode[node.tag] : byCode[behaviourCode(node.eventType)];
      const operators = tag ? tag.operators : Object.keys(OPERATOR_TEXT);
      if (!operators.includes(node.operator)) {
        node.operator = operators[0];
      }
      const kind = el('select', { onchange: e => {
        Object.keys(node).forEach(k => delete node[k]);
        Object.assign(node, newLeaf(e.target.value));
        draw();
      } }, options([['ATTRIBUTE', '屬性'], ['BEHAVIOR', '行為']], node.type));
      const operator = el('select', { onchange: e => {
        node.operator = e.target.value;
        delete node.value;
        delete node.values;
        draw();
      } }, options(operators.map(o => [o, OPERATOR_TEXT[o] || o]), node.operator));
      let subject;
      if (node.type === 'ATTRIBUTE') {
        subject = el('select', { onchange: e => {
          node.tag = e.target.value;
          const t = byCode[node.tag];
          node.operator = t ? t.operators[0] : 'EQ';
          delete node.value;
          delete node.values;
          draw();
        } }, options(attributes.map(t => [t.code, `${t.name}（${t.code}）`]), node.tag));
      } else {
        const aggregation = el('select', { onchange: e => { node.aggregation = e.target.value; } },
          options([['COUNT', '次數'], ['SUM', '金額加總']].filter(([v]) => v === 'COUNT' || node.eventType === 'ORDER_PAID'),
            node.aggregation));
        subject = [
          el('span', null, '近'),
          el('input', { type: 'number', min: 1, max: 90, value: node.windowDays ?? 30, style: 'width:70px',
            oninput: e => { node.windowDays = Number(e.target.value); } }),
          el('span', null, '天'),
          el('select', { onchange: e => {
            node.eventType = e.target.value;
            if (node.eventType !== 'ORDER_PAID') {
              node.aggregation = 'COUNT';
            }
            draw();
          } }, options(behaviours.map(t => [t.code.toUpperCase(), t.name]), node.eventType)),
          aggregation,
        ];
      }
      append(clear(box), [kind, subject, operator, valueEditor(node, node.type === 'ATTRIBUTE' ? tag : null),
        el('button', { type: 'button', class: 'small danger', onclick: onRemove }, '×')]);
    };
    draw();
    return box;
  }

  rerender();
  return container;
}

/** A readable rendering of a rule tree for detail pages. */
export function ruleText(node, tags = [], indent = '') {
  if (!node) {
    return '（沒有規則：匯入的人群）';
  }
  const byCode = Object.fromEntries(tags.map(t => [t.code, t]));
  const value = n => {
    if (NO_VALUE.includes(n.operator)) {
      return '';
    }
    if (n.operator === 'BETWEEN') {
      return ` ${(n.values || []).join(' ～ ')}`;
    }
    if (n.values) {
      return ` [${n.values.join(', ')}]`;
    }
    return ` ${n.value}` + (n.operator === 'WITHIN_LAST_DAYS' ? ' 天' : '');
  };
  if (node.type === 'AND' || node.type === 'OR') {
    const head = indent + (node.type === 'AND' ? '全部符合（AND）' : '任一符合（OR）');
    return [head, ...(node.children || []).map(c => ruleText(c, tags, indent + '    '))].join('\n');
  }
  const op = OPERATOR_TEXT[node.operator] || node.operator;
  if (node.type === 'ATTRIBUTE') {
    const tag = byCode[node.tag];
    return `${indent}• ${tag ? tag.name : node.tag} ${op}${value(node)}`;
  }
  const tag = byCode[behaviourCode(node.eventType)];
  return `${indent}• 近 ${node.windowDays} 天 ${tag ? tag.name : node.eventType}`
    + `${node.aggregation === 'SUM' ? '金額' : '次數'} ${op}${value(node)}`;
}

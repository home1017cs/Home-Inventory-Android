// Pure formatting, constants, and item calculation helpers shared by views.

import { LOCATION_ICON_TO_SYMBOL } from './icons.js';

export const UNITS = [
  'pcs', 'kg', 'g', 'L', 'ml', 'packs', 'boxes', 'bottles', 'cans', 'jars',
  'bags', 'rolls', 'tubes', 'tubs', 'pairs', 'sets', 'kits', 'cartons', 'loaves',
];

export const PALETTE = [
  '#2F7D62', '#3F8A8B', '#3F74B8', '#52606D',
  '#7C5CBF', '#C0567A', '#C84B3A', '#C96A3B',
  '#D9A036', '#7A6A58', '#6C7A72', '#A8843C',
];

/** Picks the first palette colour not already used by the given entries. */
export function nextPaletteColor(entries) {
  const list = entries || [];
  const used = new Set(list.map((entry) => String(entry.color || '').toUpperCase()));
  return PALETTE.find((color) => !used.has(color.toUpperCase())) || PALETTE[list.length % PALETTE.length];
}

export const LOCATION_ICON_CHOICES = [
  { key: 'home', label: 'Home' },
  { key: 'kitchen', label: 'Kitchen' },
  { key: 'garage', label: 'Garage' },
  { key: 'pantry', label: 'Pantry' },
  { key: 'fridge', label: 'Fridge' },
  { key: 'storage', label: 'Storage' },
  { key: 'bedroom', label: 'Bedroom' },
  { key: 'bathroom', label: 'Bathroom' },
  { key: 'garden', label: 'Garden' },
  { key: 'office', label: 'Office' },
  { key: 'tools', label: 'Workshop' },
  { key: 'other', label: 'Other' },
];

export const CURRENCY_LABELS = {
  USD: 'US dollar',
  EUR: 'Euro',
  GBP: 'British pound',
  INR: 'Indian rupee',
  AED: 'UAE dirham',
  AUD: 'Australian dollar',
  CAD: 'Canadian dollar',
  SGD: 'Singapore dollar',
  JPY: 'Japanese yen',
  ZAR: 'South African rand',
};

export const STATUS_FILTERS = [
  ['all', 'All stock levels'],
  ['ok', 'In stock'],
  ['low', 'Low stock'],
  ['out', 'Out of stock'],
  ['lowout', 'Low or out of stock'],
  ['expiring', 'Expiring or expired'],
  ['attention', 'Needs attention'],
];

export const SORT_OPTIONS = [
  ['recent', 'Recently added'],
  ['name', 'Name A–Z'],
  ['qty-asc', 'Quantity low to high'],
  ['value-desc', 'Value high to low'],
  ['expiry', 'Expiring first'],
];

export const DEFAULT_QUERY = {
  q: '',
  location: 'all',
  category: 'all',
  status: 'all',
  sort: 'recent',
};

// ------------------------------------------------------------------ escaping
export function esc(value) {
  return String(value ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}

/** Only lets hex colours through into inline style variables. */
export function safeColor(value, fallback = '#2F7D62') {
  return /^#[0-9a-fA-F]{6}$/.test(String(value || '')) ? String(value) : fallback;
}

// ------------------------------------------------------------------ formatting
export function pluralize(count, singular, plural) {
  return `${fmtQty(count)} ${Number(count) === 1 ? singular : (plural || `${singular}s`)}`;
}

const qtyFormatter = new Intl.NumberFormat(undefined, { maximumFractionDigits: 3 });
export function fmtQty(value) {
  const number = Number(value);
  if (!Number.isFinite(number)) return '0';
  return qtyFormatter.format(number);
}

export function money(value, currency, { decimals } = {}) {
  if (value === null || value === undefined || value === '') return '—';
  const number = Number(value);
  if (!Number.isFinite(number)) return '—';
  try {
    const options = { style: 'currency', currency: currency || 'USD' };
    if (decimals !== undefined) {
      options.minimumFractionDigits = decimals;
      options.maximumFractionDigits = decimals;
    } else {
      // Whole amounts stay compact ($25); anything with cents always shows two.
      const hasCents = !Number.isInteger(number);
      options.minimumFractionDigits = hasCents ? 2 : 0;
      options.maximumFractionDigits = 2;
    }
    return new Intl.NumberFormat(undefined, options).format(number);
  } catch {
    return `${currency || ''} ${number.toFixed(2)}`.trim();
  }
}

export function parseISODate(iso) {
  if (!iso) return null;
  const [year, month, day] = String(iso).split('-').map(Number);
  if (!year || !month || !day) return null;
  return new Date(year, month - 1, day);
}

export function formatDate(iso, options = { day: 'numeric', month: 'short', year: 'numeric' }) {
  const date = parseISODate(iso);
  if (!date) return '—';
  try {
    return new Intl.DateTimeFormat(undefined, options).format(date);
  } catch {
    return String(iso);
  }
}

export function formatToday(todayIso) {
  const date = todayIso ? parseISODate(todayIso) : new Date();
  try {
    return new Intl.DateTimeFormat(undefined, {
      weekday: 'long', day: 'numeric', month: 'long',
    }).format(date);
  } catch {
    return '';
  }
}

export function formatRelativeTimestamp(iso) {
  if (!iso) return '';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  const startOfToday = new Date();
  startOfToday.setHours(0, 0, 0, 0);
  const startOfDate = new Date(date);
  startOfDate.setHours(0, 0, 0, 0);
  const days = Math.round((startOfToday - startOfDate) / 86400000);
  if (days <= 0) return 'Today';
  if (days === 1) return 'Yesterday';
  if (days < 7) return `${days} days ago`;
  return formatDate(`${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`);
}

export function locSymbol(iconKey) {
  return LOCATION_ICON_TO_SYMBOL[iconKey] || 'tag';
}

// ------------------------------------------------------------------ item status
export function stockInfo(item) {
  if (item.stock_status === 'out') {
    return { label: 'Out of stock', tone: 'out', icon: 'x', short: 'Out' };
  }
  if (item.stock_status === 'low') {
    return {
      label: 'Low stock', tone: 'low', icon: 'alert', short: 'Low',
      hint: `Below minimum stock of ${fmtQty(item.min_quantity)} ${item.unit}`,
    };
  }
  return { label: 'In stock', tone: 'ok', icon: 'check', short: 'In stock' };
}

export function expiryInfo(item) {
  if (!item.expiry_date || item.expiry_status === 'none') return null;
  const days = Number(item.days_to_expiry);
  if (item.expiry_status === 'expired') {
    const ago = Math.abs(days);
    return {
      label: ago === 1 ? 'Expired yesterday' : `Expired ${ago} days ago`,
      short: 'Expired', tone: 'danger', icon: 'alert',
      title: `Expired on ${formatDate(item.expiry_date)}`,
    };
  }
  if (item.expiry_status === 'expiring') {
    let label = `Expires in ${days} days`;
    if (days === 0) label = 'Expires today';
    else if (days === 1) label = 'Expires tomorrow';
    return {
      label, short: days <= 1 ? label : `Expires in ${days}d`, tone: 'warn', icon: 'clock',
      title: `Expiry date: ${formatDate(item.expiry_date)}`,
    };
  }
  return {
    label: `Best before ${formatDate(item.expiry_date)}`,
    short: `Best before ${formatDate(item.expiry_date, { day: 'numeric', month: 'short' })}`,
    tone: 'neutral', icon: 'clock',
    title: `Expiry date: ${formatDate(item.expiry_date)}`,
  };
}

/** The single most important badge for the overview's attention list. */
export function attentionInfo(item) {
  if (item.stock_status === 'out') {
    return { label: 'Out of stock', tone: 'out', icon: 'x' };
  }
  if (item.stock_status === 'low') {
    return { label: 'Low stock', tone: 'low', icon: 'alert' };
  }
  const expiry = expiryInfo(item);
  if (expiry && (item.expiry_status === 'expired' || item.expiry_status === 'expiring')) {
    return { label: expiry.short, tone: expiry.tone === 'danger' ? 'danger' : 'warn', icon: expiry.icon };
  }
  return stockInfo(item);
}

export function placeText(item) {
  return item.spot ? `${item.location_name} · ${item.spot}` : item.location_name;
}

// ------------------------------------------------------------------ filtering
export function matchesStatus(item, status) {
  switch (status) {
    case 'ok': return item.stock_status === 'ok';
    case 'low': return item.stock_status === 'low';
    case 'out': return item.stock_status === 'out';
    case 'lowout': return item.stock_status === 'low' || item.stock_status === 'out';
    case 'expiring': return item.expiry_status === 'expired' || item.expiry_status === 'expiring';
    case 'attention': return Boolean(item.needs_attention);
    default: return true;
  }
}

export function hasActiveFilters(query) {
  return Boolean(query.q) || query.location !== 'all' || query.category !== 'all'
    || query.status !== 'all' || query.sort !== 'recent';
}

export function highlightMatches(text, query) {
  const source = String(text ?? '');
  const tokens = String(query || '').trim().toLowerCase().split(/\s+/).filter(Boolean);
  if (!tokens.length) return esc(source);
  const pattern = [...new Set(tokens)]
    .sort((a, b) => b.length - a.length)
    .map((token) => token.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
    .join('|');
  const matcher = new RegExp(`(${pattern})`, 'gi');
  return source.split(matcher)
    .map((part, index) => (index % 2 === 1 ? `<mark>${esc(part)}</mark>` : esc(part)))
    .join('');
}

export function filterAndSortItems(items, query) {
  const needle = query.q.trim().toLowerCase();
  const tokens = needle ? needle.split(/\s+/).filter(Boolean) : [];
  const filtered = items.filter((item) => {
    if (query.location !== 'all' && String(item.location_id) !== String(query.location)) return false;
    if (query.category !== 'all') {
      if (query.category === 'uncategorized') {
        if (item.category_id !== null) return false;
      } else if (String(item.category_id) !== String(query.category)) {
        return false;
      }
    }
    if (!matchesStatus(item, query.status)) return false;
    if (tokens.length) {
      const haystack = [
        item.name, item.brand, item.description, item.spot, item.notes, item.barcode,
        item.unit, item.category_name || '', item.location_name || '',
      ].join(' ').toLowerCase();
      if (!tokens.every((token) => haystack.includes(token))) return false;
    }
    return true;
  });

  const sorted = [...filtered];
  switch (query.sort) {
    case 'name':
      sorted.sort((a, b) => a.name.localeCompare(b.name, undefined, { sensitivity: 'base' }) || a.id - b.id);
      break;
    case 'qty-asc':
      sorted.sort((a, b) => a.quantity - b.quantity || a.name.localeCompare(b.name));
      break;
    case 'value-desc':
      sorted.sort((a, b) => (b.value ?? -1) - (a.value ?? -1) || a.name.localeCompare(b.name));
      break;
    case 'expiry':
      sorted.sort((a, b) => {
        const aDate = a.expiry_date || '9999-12-31';
        const bDate = b.expiry_date || '9999-12-31';
        return aDate.localeCompare(bDate) || a.name.localeCompare(b.name);
      });
      break;
    case 'recent':
    default:
      sorted.sort((a, b) => String(b.created_at).localeCompare(String(a.created_at)) || b.id - a.id);
      break;
  }
  return sorted;
}

/** Low/out items ordered for the shopping list: out first, then by place. */
export function shoppingItems(items) {
  const order = { out: 0, low: 1 };
  return items
    .filter((item) => item.stock_status === 'low' || item.stock_status === 'out')
    .sort((a, b) => order[a.stock_status] - order[b.stock_status]
      || a.location_name.localeCompare(b.location_name)
      || a.name.localeCompare(b.name));
}

/** Attention items ordered by urgency for the overview panel. */
export function attentionItems(items) {
  const rank = (item) => {
    if (item.stock_status === 'out') return 0;
    if (item.expiry_status === 'expired') return 1;
    if (item.stock_status === 'low') return 2;
    return 3;
  };
  return items
    .filter((item) => item.needs_attention)
    .sort((a, b) => {
      const diff = rank(a) - rank(b);
      if (diff !== 0) return diff;
      if (a.stock_status === 'low' || a.stock_status === 'out') return b.suggested_qty - a.suggested_qty || a.name.localeCompare(b.name);
      return Number(a.days_to_expiry) - Number(b.days_to_expiry) || a.name.localeCompare(b.name);
    });
}

export function categoryColor(item) {
  return safeColor(item.category_color, '#A8A296');
}

export function categoryName(item) {
  return item.category_name || 'Uncategorized';
}

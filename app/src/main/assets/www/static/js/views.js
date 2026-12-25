// Pure view templates. Every dynamic value is escaped unless it is already HTML
// produced by one of the helpers in this module.

import { icon, LOCATION_ICON_TO_SYMBOL } from './icons.js';
import {
  CURRENCY_LABELS, LOCATION_ICON_CHOICES, PALETTE, SORT_OPTIONS,
  STATUS_FILTERS, UNITS, attentionInfo, attentionItems, categoryColor, categoryName,
  esc, expiryInfo, filterAndSortItems, fmtQty, formatDate, formatRelativeTimestamp,
  formatToday, hasActiveFilters, highlightMatches, locSymbol, money, nextPaletteColor,
  placeText, pluralize, safeColor, shoppingItems, stockInfo,
} from './helpers.js';

const NAV_ITEMS = [
  { page: 'overview', label: 'Overview', icon: 'dashboard' },
  { page: 'inventory', label: 'Inventory', icon: 'package', badge: (s) => s.summary.total_items },
  { page: 'locations', label: 'Locations', icon: 'map-pin' },
  { page: 'shopping', label: 'Shopping list', shortLabel: 'Shopping', icon: 'cart', badge: (s) => s.summary.low_or_out },
  { page: 'settings', label: 'Settings', icon: 'sliders' },
];

function badgeHtml(count, className = '') {
  if (!count) return '';
  return `<span class="nav-badge${className ? ` ${className}` : ''}">${esc(count > 999 ? '999+' : fmtQty(count))}</span>`;
}

export function sidebarNavHtml(activePage, state) {
  return NAV_ITEMS.map((item) => {
    const active = item.page === activePage;
    return `<a class="nav-item${active ? ' active' : ''}" href="#/${item.page}"${active ? ' aria-current="page"' : ''}>
      ${icon(item.icon)}<span>${item.label}</span>${badgeHtml(item.badge ? item.badge(state) : 0)}
    </a>`;
  }).join('');
}

export function bottomNavHtml(activePage, state) {
  return NAV_ITEMS.map((item) => {
    const active = item.page === activePage;
    return `<a class="bottom-item${active ? ' active' : ''}" href="#/${item.page}"${active ? ' aria-current="page"' : ''}>
      <span class="bottom-icon">${icon(item.icon)}${badgeHtml(item.badge ? item.badge(state) : 0, 'bottom-badge')}</span>
      <span>${item.shortLabel || item.label}</span>
    </a>`;
  }).join('');
}

function linkArrow(href, label) {
  return `<a class="link-arrow" href="${href}">${label}${icon('arrow-right')}</a>`;
}

function panelHead(title, subtitle, action = '') {
  return `<div class="panel-head">
    <div><h2 class="panel-title">${title}</h2>${subtitle ? `<p class="panel-sub">${subtitle}</p>` : ''}</div>
    ${action}
  </div>`;
}

function emptyState({ iconName = 'package', title, text, action = '', tone = '' }) {
  return `<div class="empty-state panel">
    <div class="empty-art${tone ? ` ${tone}` : ''}">${icon(iconName)}</div>
    <h3>${title}</h3>
    <p>${text}</p>
    ${action}
  </div>`;
}

function emptyInline({ iconName = 'check', title, text, action = '', tone = '' }) {
  return `<div class="empty-inline">
    <div class="empty-badge${tone ? ` ${tone}` : ''}">${icon(iconName)}</div>
    <div><strong>${title}</strong><p>${text}</p></div>
    ${action}
  </div>`;
}

// ====================================================================== Overview
export function overviewView(state) {
  const s = state.summary;
  const isNew = s.total_items === 0;

  const welcome = isNew ? `
    <section class="welcome-card" aria-labelledby="welcome-title">
      <div class="welcome-copy">
        <p class="welcome-kicker">${icon('sparkles')} Getting started</p>
        <h2 id="welcome-title">A place for everything,<br>and everything in its place.</h2>
        <p>Start with what is in your kitchen, then work through the garage and the rest of the home. Track quantities, set minimum stock levels, and let Home Inventory tell you what needs attention.</p>
        <div class="welcome-actions">
          <button type="button" class="btn btn-light" data-action="add-item">${icon('plus')} Add your first item</button>
          <button type="button" class="btn btn-ghost-light" data-action="scan-inventory">${icon('scan-barcode')} Scan with camera</button>
          <button type="button" class="btn btn-ghost-light" data-action="load-sample">${icon('sparkles')} Load sample inventory</button>
        </div>
      </div>
      <div class="welcome-steps" aria-label="How it works">
        <div class="welcome-step"><span class="step-num">1</span><div><strong>Add what you have</strong><span>Name it, count it, and add a unit price if you want to track value.</span></div></div>
        <div class="welcome-step"><span class="step-num">2</span><div><strong>Give it a place</strong><span>Home, kitchen, garage — or any space you create.</span></div></div>
        <div class="welcome-step"><span class="step-num">3</span><div><strong>Set a minimum stock</strong><span>We will flag it when it runs low and add it to your shopping list.</span></div></div>
      </div>
    </section>` : '';

  const stats = [
    {
      label: 'Items tracked', value: fmtQty(s.total_items), icon: 'package', tone: 'brand',
      meta: isNew ? 'Add your first item to begin' : `${pluralize(s.total_units, 'unit')} across ${pluralize(s.by_location.length, 'space')}`,
    },
    {
      label: 'Stock value', value: money(s.total_value, state.currency), icon: 'coins', tone: 'info',
      meta: s.valued_items ? `${s.valued_items} of ${s.total_items} item${s.total_items === 1 ? '' : 's'} priced` : 'Add unit prices to see value',
    },
    {
      label: 'Low or out', value: fmtQty(s.low_or_out), icon: 'alert', tone: s.out_of_stock ? 'danger' : 'warn',
      meta: isNew ? 'Nothing to restock yet' : `${s.out_of_stock} out of stock · ${s.low_stock} low`, href: '#/inventory?status=lowout',
    },
    {
      label: 'Expiring soon', value: fmtQty(s.expiring_soon), icon: 'clock', tone: s.expired ? 'danger' : 'warn',
      meta: s.expired ? `${s.expired} expired · ${s.expiring} within 30 days` : 'Within the next 30 days', href: '#/inventory?status=expiring',
    },
  ];
  const statsHtml = stats.map((stat) => {
    const tag = stat.href ? 'a' : 'div';
    const attrs = stat.href ? ` href="${stat.href}"` : '';
    return `<${tag} class="stat-card tone-${stat.tone}${stat.href ? ' stat-link' : ''}"${attrs}>
      <div class="stat-top"><span class="stat-label">${stat.label}</span><span class="stat-icon">${icon(stat.icon)}</span></div>
      <div class="stat-value">${stat.value}</div>
      <div class="stat-meta">${stat.meta}</div>
    </${tag}>`;
  }).join('');

  // Spaces
  const denominator = Math.max(s.total_items, 1);
  const locationRows = s.by_location.map((loc) => {
    const share = loc.item_count ? Math.max(3, Math.round((loc.item_count / denominator) * 100)) : 0;
    return `<a class="space-row" href="#/inventory?location=${loc.id}">
      <span class="icon-tile" style="--c:${safeColor(loc.color)}">${icon(locSymbol(loc.icon))}</span>
      <div class="space-main">
        <div class="space-title"><span class="space-name">${esc(loc.name)}</span><span class="space-meta">${pluralize(loc.item_count, 'item')} · ${pluralize(loc.total_units, 'unit')}</span></div>
        <div class="space-bar" aria-hidden="true"><span style="width:${share}%;background:${safeColor(loc.color)}"></span></div>
      </div>
      <div class="space-value"><strong>${money(loc.total_value, state.currency)}</strong><span>value</span></div>
      ${icon('chevron-right')}
    </a>`;
  }).join('');
  const spacesHtml = s.by_location.length
    ? `<div class="space-list">${locationRows}</div>`
    : emptyInline({
        iconName: 'map-pin', title: 'No locations yet',
        text: 'Create a space such as Kitchen or Garage to start filing items.',
        action: `<button type="button" class="btn btn-soft btn-sm" data-action="add-location">${icon('plus')} Add location</button>`,
      });

  // Needs attention
  const attention = attentionItems(state.items);
  const attentionRows = attention.slice(0, 5).map((item) => {
    const info = attentionInfo(item);
    const expiry = expiryInfo(item);
    let meta = placeText(item);
    if (expiry && (item.expiry_status === 'expired' || item.expiry_status === 'expiring')
        && (item.stock_status === 'low' || item.stock_status === 'out')) {
      meta += ` · ${expiry.label.toLowerCase()}`;
    }
    const canRestock = item.stock_status === 'low' || item.stock_status === 'out';
    const quick = canRestock
      ? `<button type="button" class="quick-add" data-action="quick-add" data-id="${item.id}" data-qty="${item.suggested_qty}" title="Add ${fmtQty(item.suggested_qty)} ${esc(item.unit)} to reach the minimum stock" aria-label="Add ${fmtQty(item.suggested_qty)} ${esc(item.unit)} of ${esc(item.name)}">${icon('plus')}${fmtQty(item.suggested_qty)}</button>`
      : '';
    return `<div class="attention-row">
      <span class="cat-dot" style="--c:${categoryColor(item)}" aria-hidden="true"></span>
      <div class="attention-main">
        <div class="attention-name">${esc(item.name)}</div>
        <div class="attention-meta">${esc(meta)}</div>
      </div>
      <span class="pill ${info.tone}">${icon(info.icon)}${info.label}</span>
      ${quick}
    </div>`;
  }).join('');
  let attentionBody;
  if (attention.length) {
    attentionBody = `<div class="attention-list">${attentionRows}</div>
      ${attention.length > 5 ? `<a class="attention-more" href="#/inventory?status=attention">+${attention.length - 5} more item${attention.length - 5 === 1 ? '' : 's'} need attention ${icon('arrow-right')}</a>` : ''}`;
  } else if (isNew) {
    attentionBody = emptyInline({
      iconName: 'clock', title: 'Nothing to watch yet',
      text: 'Add items and set minimum stock levels. Anything running low or expiring will show up here.',
    });
  } else {
    attentionBody = emptyInline({
      iconName: 'check', title: 'Everything looks good',
      text: 'Nothing is low, out of stock, or expiring in the next 30 days.',
    });
  }

  // Recently added
  const recent = [...state.items]
    .sort((a, b) => String(b.created_at).localeCompare(String(a.created_at)) || b.id - a.id)
    .slice(0, 5);
  const recentRows = recent.map((item) => {
    const stock = stockInfo(item);
    return `<div class="recent-row">
      <span class="cat-dot" style="--c:${categoryColor(item)}" aria-hidden="true"></span>
      <div class="recent-main">
        <strong>${esc(item.name)}</strong>
        <span>${esc(placeText(item))} · added ${esc(formatRelativeTimestamp(item.created_at) || formatDate(item.created_at))}</span>
      </div>
      <span class="recent-qty">${fmtQty(item.quantity)} <small>${esc(item.unit)}</small></span>
      <span class="pill ${stock.tone}">${stock.label}</span>
    </div>`;
  }).join('');

  return `<div class="page">
    <header class="page-head">
      <div>
        <p class="eyebrow">${esc(formatToday(state.today))}</p>
        <h1 class="display">Your home, at a glance.</h1>
        <p class="lede">Track what you own, where it lives, and what needs topping up.</p>
      </div>
      <div class="page-actions">
        <button type="button" class="btn btn-primary" data-action="scan-inventory">${icon('scan-barcode')} Scan &amp; inventory</button>
        <button type="button" class="btn btn-ghost hide-mobile" data-action="add-item">${icon('plus')} Add item</button>
      </div>
    </header>

    ${welcome}

    <section class="stats" aria-label="Inventory summary">${statsHtml}</section>

    <div class="overview-grid">
      <section class="panel panel-pad" aria-labelledby="spaces-title">
        ${panelHead('<span id="spaces-title">Spaces</span>', 'Where things live, and what they are worth.', linkArrow('#/locations', 'Manage'))}
        ${spacesHtml}
      </section>
      <section class="panel panel-pad" aria-labelledby="attention-title">
        ${panelHead(`<span id="attention-title">Needs attention</span>${attention.length ? ` <span class="count-chip">${attention.length}</span>` : ''}`, 'Low stock, empty shelves, and dates to watch.', attention.length ? linkArrow('#/inventory?status=attention', 'View all') : '')}
        ${attentionBody}
      </section>
    </div>

    ${recent.length ? `<section class="panel panel-pad" aria-labelledby="recent-title">
      ${panelHead('<span id="recent-title">Recently added</span>', 'The newest additions to your inventory.', linkArrow('#/inventory', 'View inventory'))}
      <div class="recent-list">${recentRows}</div>
    </section>` : ''}
  </div>`;
}

// ====================================================================== Inventory
function optionsHtml(items, selected, { allLabel, noneLabel } = {}) {
  let html = allLabel !== undefined ? `<option value="all"${selected === 'all' ? ' selected' : ''}>${allLabel}</option>` : '';
  html += items.map(([value, label]) => `<option value="${esc(value)}"${String(selected) === String(value) ? ' selected' : ''}>${esc(label)}</option>`).join('');
  if (noneLabel) html += `<option value="uncategorized"${selected === 'uncategorized' ? ' selected' : ''}>${noneLabel}</option>`;
  return html;
}

export function itemCardHtml(item, state) {
  const stock = stockInfo(item);
  const expiry = expiryInfo(item);
  const color = categoryColor(item);
  const safe = esc(item.name);
  const sub = [item.brand, item.description].filter(Boolean).join(' · ');
  const valueHtml = item.value !== null
    ? `<strong>${money(item.value, state.currency)}</strong>${item.price !== null ? `<small>${money(item.price, state.currency)} each</small>` : ''}`
    : '<small class="no-price">No price set</small>';

  return `<article class="item-card" data-item-id="${item.id}">
    <div class="item-top">
      <span class="cat-tag"><i class="cat-dot" style="--c:${color}"></i>${esc(categoryName(item))}</span>
      <div class="item-tools">
        <button type="button" class="icon-btn" data-action="edit-item" data-id="${item.id}" aria-label="Edit ${safe}" title="Edit item">${icon('pencil')}</button>
        <button type="button" class="icon-btn danger" data-action="delete-item" data-id="${item.id}" aria-label="Delete ${safe}" title="Delete item">${icon('trash')}</button>
      </div>
    </div>
    <h3 class="item-name">${safe}</h3>
    ${sub ? `<p class="item-sub">${esc(sub)}</p>` : ''}
    <p class="item-place">${icon('map-pin')}<span class="item-place-text">${esc(item.location_name)}${item.spot ? ` <span class="sep">·</span> ${esc(item.spot)}` : ''}</span></p>
    <div class="item-badges">
      <span class="pill ${stock.tone}"${stock.hint ? ` title="${esc(stock.hint)}"` : ''}>${icon(stock.icon)}${stock.label}</span>
      ${expiry ? `<span class="pill ${expiry.tone}" title="${esc(expiry.title)}">${icon(expiry.icon)}${esc(expiry.label)}</span>` : ''}
    </div>
    <div class="item-foot">
      <div class="qty-stepper" role="group" aria-label="Quantity of ${safe}">
        <button type="button" data-action="dec-item" data-id="${item.id}" data-focus-key="dec-${item.id}" aria-label="Decrease quantity of ${safe}"${item.quantity <= 0 ? ' disabled' : ''}>${icon('minus')}</button>
        <span class="qty-value"><strong>${fmtQty(item.quantity)}</strong><small>${esc(item.unit)}</small></span>
        <button type="button" data-action="inc-item" data-id="${item.id}" data-focus-key="inc-${item.id}" aria-label="Increase quantity of ${safe}">${icon('plus')}</button>
      </div>
      <div class="item-value">${valueHtml}</div>
    </div>
  </article>`;
}

export function inventoryResultsMarkup(state, query) {
  const items = filterAndSortItems(state.items, query);
  const active = hasActiveFilters(query);
  const total = state.items.length;
  const countText = (active || items.length !== total)
    ? `Showing <strong>${fmtQty(items.length)}</strong> of ${pluralize(total, 'item')}`
    : `<strong>${pluralize(total, 'item')}</strong> in your inventory`;
  const clearBtn = active
    ? `<button type="button" class="btn btn-link" data-action="clear-filters">${icon('x')} Clear filters</button>`
    : '';

  let body;
  if (items.length) {
    body = `<div class="item-grid">${items.map((item) => itemCardHtml(item, state)).join('')}</div>`;
  } else if (!total) {
    body = emptyState({
      iconName: 'package', title: 'No items yet',
      text: 'Start with one shelf, one drawer, or one corner of the garage. Add an item by hand, or scan a barcode with your phone camera.',
      action: `<div class="empty-actions">
        <button type="button" class="btn btn-primary" data-action="add-item">${icon('plus')} Add your first item</button>
        <button type="button" class="btn btn-ghost" data-action="scan-inventory">${icon('scan-barcode')} Scan with camera</button>
      </div>`,
    });
  } else {
    body = emptyState({
      iconName: 'search', title: 'No items match',
      text: 'Try a different search, or clear the filters to see everything again.',
      action: `<button type="button" class="btn btn-ghost" data-action="clear-filters">${icon('x')} Clear filters</button>`,
    });
  }

  return `<div class="results-head">
      <p class="results-count">${countText}</p>
      ${clearBtn}
    </div>${body}`;
}

export function inventoryView(state, query) {
  const locationOptions = state.locations.map((loc) => [String(loc.id), loc.name]);
  const categoryOptions = state.categories.map((cat) => [String(cat.id), cat.name]);
  return `<div class="page">
    <header class="page-head">
      <div>
        <p class="eyebrow">Inventory</p>
        <h1 class="display">Everything you own.</h1>
        <p class="lede">Search, filter, and keep quantities up to date across every space.</p>
      </div>
      <div class="page-actions">
        <button type="button" class="btn btn-primary" data-action="scan-inventory">${icon('scan-barcode')} Scan &amp; inventory</button>
        <button type="button" class="btn btn-ghost" data-action="open-search" aria-haspopup="dialog" aria-controls="modal">${icon('search')} Search everything</button>
        <button type="button" class="btn btn-ghost" data-action="export-csv">${icon('download')} Export CSV</button>
        <button type="button" class="btn btn-ghost hide-mobile" data-action="add-item">${icon('plus')} Add item</button>
      </div>
    </header>

    <section class="panel filter-panel" aria-label="Filter inventory">
      <div class="search-box">
        <span class="search-icon">${icon('search')}</span>
        <input id="inv-search" type="search" placeholder="Search name, brand, notes, barcode, place…" aria-label="Search inventory" value="${esc(query.q)}" autocomplete="off" spellcheck="false">
      </div>
      <span class="select-wrap">
        <select id="inv-location" aria-label="Filter by location">${optionsHtml(locationOptions, query.location, { allLabel: 'All locations' })}</select>
      </span>
      <span class="select-wrap">
        <select id="inv-category" aria-label="Filter by category">${optionsHtml(categoryOptions, query.category, { allLabel: 'All categories', noneLabel: 'Uncategorized' })}</select>
      </span>
      <span class="select-wrap">
        <select id="inv-status" aria-label="Filter by stock status">${optionsHtml(STATUS_FILTERS, query.status)}</select>
      </span>
      <span class="select-wrap">
        <select id="inv-sort" aria-label="Sort inventory">${optionsHtml(SORT_OPTIONS, query.sort)}</select>
      </span>
    </section>

    <div id="inventory-results" class="results-region" aria-live="polite">${inventoryResultsMarkup(state, query)}</div>
  </div>`;
}

// ====================================================================== Global search
function searchSnippet(item, query) {
  const tokens = String(query.q || '').trim().toLowerCase().split(/\s+/).filter(Boolean);
  if (!tokens.length) return '';
  const fields = [
    ['Notes', item.notes],
    ['Description', item.description],
    ['Barcode', item.barcode],
  ];
  for (const [label, value] of fields) {
    const text = String(value || '').replace(/\s+/g, ' ').trim();
    if (!text) continue;
    const lower = text.toLowerCase();
    const hits = tokens.map((token) => lower.indexOf(token)).filter((index) => index >= 0);
    if (!hits.length) continue;
    let start = Math.max(0, Math.min(...hits) - 45);
    let end = Math.min(text.length, start + 130);
    if (end === text.length) start = Math.max(0, end - 130);
    const excerpt = `${start > 0 ? '…' : ''}${text.slice(start, end)}${end < text.length ? '…' : ''}`;
    return label === 'Barcode' ? `Barcode: ${excerpt}` : excerpt;
  }
  return '';
}

function searchResultRow(item, query, active, index) {
  const stock = stockInfo(item);
  const expiry = expiryInfo(item);
  const color = categoryColor(item);
  const metaRaw = [item.brand, categoryName(item), placeText(item)].filter(Boolean).join(' · ');
  const snippet = searchSnippet(item, query);
  const showExpiry = expiry && (item.expiry_status === 'expired' || item.expiry_status === 'expiring');
  const expiryPill = showExpiry
    ? `<span class="pill ${expiry.tone}" title="${esc(expiry.title)}">${icon(expiry.icon)}${esc(expiry.short)}</span>`
    : '';
  return `<button type="button" class="search-row${active ? ' is-active' : ''}" id="search-option-${index}" role="option" aria-selected="${active ? 'true' : 'false'}" data-action="search-open-item" data-id="${item.id}" tabindex="-1">
    <span class="cat-dot" style="--c:${color}" aria-hidden="true"></span>
    <span class="search-row-main">
      <span class="search-row-title"><strong>${highlightMatches(item.name, query.q)}</strong><span class="search-row-cat">${esc(categoryName(item))}</span></span>
      <span class="search-row-meta">${highlightMatches(metaRaw, query.q)}</span>
      ${snippet ? `<span class="search-row-snippet">${highlightMatches(snippet, query.q)}</span>` : ''}
    </span>
    <span class="search-row-side">
      <span class="search-row-qty"><strong>${fmtQty(item.quantity)}</strong><small>${esc(item.unit)}</small></span>
      <span class="search-row-pills"><span class="pill ${stock.tone}">${icon(stock.icon)}${stock.label}</span>${expiryPill}</span>
    </span>
  </button>`;
}

export function searchResultsMarkup(state, query, activeIndex = 0) {
  const items = filterAndSortItems(state.items, query);
  const total = state.items.length;
  const active = hasActiveFilters(query);
  const countText = (active || items.length !== total)
    ? `Showing <strong>${fmtQty(items.length)}</strong> of ${pluralize(total, 'item')}`
    : `<strong>${pluralize(total, 'item')}</strong> in your inventory`;
  const clearBtn = active
    ? `<button type="button" class="search-reset" data-action="search-clear">${icon('x')} Reset</button>`
    : '';

  let body;
  if (items.length) {
    const safeActive = Math.min(Math.max(Number(activeIndex) || 0, 0), items.length - 1);
    body = `<div class="search-list" id="search-list" role="listbox" aria-label="Matching inventory items">${items.map((item, index) => searchResultRow(item, query, index === safeActive, index)).join('')}</div>`;
  } else if (!total) {
    body = `<div class="search-empty">
      <span class="search-empty-icon">${icon('package')}</span>
      <strong>No items yet</strong>
      <p>Add an item and it will show up here, searchable by name, brand, notes, place, and more.</p>
      <button type="button" class="btn btn-primary btn-sm" data-action="search-add-item">${icon('plus')} Add an item</button>
    </div>`;
  } else {
    body = `<div class="search-empty">
      <span class="search-empty-icon">${icon('search')}</span>
      <strong>No items match</strong>
      <p>Try different words${active ? ' or reset the search options' : ''}.</p>
      ${active ? `<button type="button" class="btn btn-ghost btn-sm" data-action="search-clear">${icon('x')} Reset search</button>` : ''}
    </div>`;
  }

  return `<div class="search-results-head">
      <p class="search-count">${countText}</p>
      ${clearBtn}
    </div>${body}`;
}

export function searchActionState(state, query) {
  const count = filterAndSortItems(state.items, query).length;
  if (!count) return { label: 'No results', disabled: true };
  const active = hasActiveFilters(query);
  return { label: active ? `View ${fmtQty(count)} in Inventory` : 'Open Inventory', disabled: false };
}

export function searchModalHtml(state, query, activeIndex = 0) {
  const locationOptions = state.locations.map((loc) => [String(loc.id), loc.name]);
  const categoryOptions = state.categories.map((cat) => [String(cat.id), cat.name]);
  const action = searchActionState(state, query);
  return `<div class="modal-panel search-panel">
    <h2 class="visually-hidden" id="modal-title">Search inventory</h2>
    <div class="search-bar">
      <span class="search-bar-icon" aria-hidden="true">${icon('search')}</span>
      <input class="search-input" id="search-input" type="search" placeholder="Search items, brands, notes, barcodes, places…" aria-label="Search inventory" value="${esc(query.q)}" autocomplete="off" spellcheck="false" aria-controls="search-results">
      <button type="button" class="search-close" data-action="close-modal" aria-label="Close search">${icon('x')}<kbd>Esc</kbd></button>
    </div>
    <div class="search-options" aria-label="Search options">
      <label class="search-filter" for="search-location"><span>Location</span><span class="select-wrap"><select id="search-location">${optionsHtml(locationOptions, query.location, { allLabel: 'All locations' })}</select></span></label>
      <label class="search-filter" for="search-category"><span>Category</span><span class="select-wrap"><select id="search-category">${optionsHtml(categoryOptions, query.category, { allLabel: 'All categories', noneLabel: 'Uncategorized' })}</select></span></label>
      <label class="search-filter" for="search-status"><span>Stock status</span><span class="select-wrap"><select id="search-status">${optionsHtml(STATUS_FILTERS, query.status)}</select></span></label>
      <label class="search-filter" for="search-sort"><span>Sort</span><span class="select-wrap"><select id="search-sort">${optionsHtml(SORT_OPTIONS, query.sort)}</select></span></label>
    </div>
    <div class="search-results" id="search-results" aria-live="polite">${searchResultsMarkup(state, query, activeIndex)}</div>
    <div class="search-foot">
      <span class="search-keyhint"><kbd>↑</kbd><kbd>↓</kbd> move <span class="sep">·</span> <kbd>Enter</kbd> open <span class="sep">·</span> <kbd>Esc</kbd> close</span>
      <button type="button" class="btn btn-soft btn-sm" id="search-view-all" data-action="search-view-all"${action.disabled ? ' disabled' : ''}><span id="search-view-all-label">${esc(action.label)}</span>${icon('arrow-right')}</button>
    </div>
  </div>`;
}

// ====================================================================== Locations
export function locationsView(state) {
  const rawById = new Map(state.locations.map((loc) => [loc.id, loc]));
  const cards = state.summary.by_location.map((loc) => {
    const raw = rawById.get(loc.id) || {};
    const description = raw.description
      ? esc(raw.description)
      : '<span class="loc-desc-empty">No description yet.</span>';
    const alertPill = loc.low_or_out > 0
      ? `<span class="pill low">${icon('alert')}${loc.low_or_out} to restock</span>`
      : loc.needs_attention > 0
        ? `<span class="pill warn">${icon('clock')}${loc.needs_attention} to check</span>`
        : '';
    return `<article class="location-card panel" style="--c:${safeColor(loc.color)}">
      <div class="loc-head">
        <span class="icon-tile lg" style="--c:${safeColor(loc.color)}">${icon(locSymbol(loc.icon))}</span>
        <div class="item-tools">
          <button type="button" class="icon-btn" data-action="edit-location" data-id="${loc.id}" aria-label="Edit ${esc(loc.name)}" title="Edit location">${icon('pencil')}</button>
          <button type="button" class="icon-btn danger" data-action="delete-location" data-id="${loc.id}" aria-label="Delete ${esc(loc.name)}" title="Delete location">${icon('trash')}</button>
        </div>
      </div>
      <h2 class="loc-name">${esc(loc.name)}</h2>
      <p class="loc-desc">${description}</p>
      <div class="loc-stats">
        <div><strong>${fmtQty(loc.item_count)}</strong><span>${loc.item_count === 1 ? 'item' : 'items'}</span></div>
        <div><strong>${fmtQty(loc.total_units)}</strong><span>${loc.total_units === 1 ? 'unit' : 'units'}</span></div>
        <div><strong>${money(loc.total_value, state.currency)}</strong><span>value</span></div>
      </div>
      <div class="loc-foot">
        <a class="btn btn-soft btn-sm" href="#/inventory?location=${loc.id}">View items${icon('arrow-right')}</a>
        ${alertPill}
      </div>
    </article>`;
  }).join('');

  return `<div class="page">
    <header class="page-head">
      <div>
        <p class="eyebrow">Locations</p>
        <h1 class="display">Spaces in your home.</h1>
        <p class="lede">Kitchen, garage, pantry, or that one mysterious drawer — give everything a place to live.</p>
      </div>
      <div class="page-actions">
        <button type="button" class="btn btn-primary" data-action="add-location">${icon('plus')} Add location</button>
      </div>
    </header>
    <div class="location-grid">
      ${cards}
      <button type="button" class="location-add" data-action="add-location">
        <span class="location-add-icon">${icon('plus')}</span>
        <strong>Add a location</strong>
        <span>Bedroom, pantry, garden, workshop…</span>
      </button>
    </div>
    <p class="footnote">Items always belong to a location. To remove a location, move or delete its items first. You can also rename one without moving anything.</p>
  </div>`;
}

// ====================================================================== Shopping list
export function shoppingListView(state) {
  const items = shoppingItems(state.items);
  const totalUnits = items.reduce((sum, item) => sum + Number(item.suggested_qty || 0), 0);

  const header = `<header class="page-head">
    <div>
      <p class="eyebrow">Shopping list</p>
      <h1 class="display">What to pick up next.</h1>
      <p class="lede">Built from items below their minimum stock level. Mark something as bought and the quantity goes straight back into your inventory.</p>
    </div>
    <div class="page-actions">
      ${items.length ? `<button type="button" class="btn btn-ghost" data-action="copy-shopping">${icon('copy')} Copy list</button>` : ''}
    </div>
  </header>`;

  if (!items.length) {
    return `<div class="page">${header}
      ${emptyState({
        iconName: 'check', tone: 'ok', title: 'Nothing to buy',
        text: state.summary.total_items
          ? 'Every item is at or above its minimum stock level. When something runs low, it will show up here automatically.'
          : 'Once you add items and set minimum stock levels, anything running low will show up here automatically.',
        action: state.summary.total_items
          ? `<a class="btn btn-ghost" href="#/inventory">${icon('package')} Go to inventory</a>`
          : `<button type="button" class="btn btn-primary" data-action="add-item">${icon('plus')} Add an item</button>`,
      })}
    </div>`;
  }

  const rows = items.map((item) => {
    const out = item.stock_status === 'out';
    const minimum = Number(item.min_quantity) > 0
      ? `minimum stock ${fmtQty(item.min_quantity)}`
      : 'no minimum set';
    const stateText = out ? `Out of stock · ${minimum}` : `${fmtQty(item.quantity)} ${esc(item.unit)} left · ${minimum}`;
    return `<div class="shop-row">
      <span class="cat-dot" style="--c:${categoryColor(item)}" aria-hidden="true"></span>
      <div class="shop-main">
        <div class="shop-name">${esc(item.name)}${item.brand ? ` <span>${esc(item.brand)}</span>` : ''}</div>
        <div class="shop-meta">${icon('map-pin')} ${esc(placeText(item))}<span class="sep">·</span><span class="${out ? 'text-danger' : ''}">${stateText}</span></div>
      </div>
      <div class="shop-need"><strong>Buy ${fmtQty(item.suggested_qty)}</strong><span>${esc(item.unit)}</span></div>
      <button type="button" class="btn btn-ghost btn-sm" data-action="buy-item" data-id="${item.id}" data-qty="${item.suggested_qty}" aria-label="Mark ${esc(item.name)} as bought and add ${fmtQty(item.suggested_qty)} ${esc(item.unit)}">${icon('check')} Mark bought</button>
    </div>`;
  }).join('');

  return `<div class="page">${header}
    <div class="tip-strip">${icon('info')}<p>Buying the suggested amount brings each item back to at least its minimum stock. You can fine-tune quantities from the Inventory page at any time.</p></div>
    <section class="panel shop-panel" aria-labelledby="to-buy-title">
      ${panelHead(`<span id="to-buy-title">To buy</span> <span class="count-chip">${items.length}</span>`, `${pluralize(items.length, 'item')} · ${pluralize(totalUnits, 'unit')} to add back`)}
      <div class="shop-list">${rows}</div>
    </section>
  </div>`;
}

// ====================================================================== Settings
function swatchField(selectedColor, legend = 'Colour') {
  const colors = [selectedColor, ...PALETTE]
    .filter((color, index, list) => color && list.indexOf(color) === index)
    .map((color) => safeColor(color));
  return `<div class="field full">
    <span class="field-label">${legend}</span>
    <div class="swatches" role="radiogroup" aria-label="${legend}">
      ${colors.map((color) => `<label class="swatch" title="${color}">
        <input type="radio" name="color" value="${color}"${color.toUpperCase() === String(selectedColor || '').toUpperCase() ? ' checked' : ''} aria-label="Colour ${color}">
        <span style="--sw:${color}"></span>
      </label>`).join('')}
    </div>
  </div>`;
}

function categoryRows(state) {
  const stats = new Map(state.summary.by_category.map((cat) => [cat.id, cat]));
  const rows = state.categories.map((cat) => {
    const stat = stats.get(cat.id) || { item_count: 0 };
    return `<div class="category-row">
      <span class="cat-dot" style="--c:${safeColor(cat.color, '#6C7A72')}" aria-hidden="true"></span>
      <div class="category-main"><strong>${esc(cat.name)}</strong><span>${pluralize(stat.item_count, 'item')}</span></div>
      <div class="row-tools">
        <button type="button" class="icon-btn" data-action="edit-category" data-id="${cat.id}" aria-label="Edit category ${esc(cat.name)}" title="Edit category">${icon('pencil')}</button>
        <button type="button" class="icon-btn danger" data-action="delete-category" data-id="${cat.id}" aria-label="Delete category ${esc(cat.name)}" title="Delete category">${icon('trash')}</button>
      </div>
    </div>`;
  }).join('');
  const uncat = state.summary.uncategorized;
  const uncatRow = uncat.item_count
    ? `<div class="category-row muted-row">
        <span class="cat-dot" style="--c:#B4ADA0" aria-hidden="true"></span>
        <div class="category-main"><strong>Uncategorized</strong><span>${pluralize(uncat.item_count, 'item')}</span></div>
      </div>`
    : '';
  if (!state.categories.length && !uncatRow) {
    return '<p class="muted-line">No categories yet. Add one to start grouping items.</p>';
  }
  return `<div class="category-grid">${rows}${uncatRow}</div>`;
}

export function currencyOptionsHtml(selected, currencies) {
  return currencies.map((code) => `<option value="${code}"${code === selected ? ' selected' : ''}>${code} — ${esc(CURRENCY_LABELS[code] || code)}</option>`).join('');
}

export function settingsView(state) {
  return `<div class="page">
    <header class="page-head">
      <div>
        <p class="eyebrow">Settings</p>
        <h1 class="display">Categories, currency &amp; backups.</h1>
        <p class="lede">Make Home Inventory fit your home, and keep a copy of your data somewhere safe.</p>
      </div>
    </header>

    <section class="panel panel-pad" aria-labelledby="categories-title">
      ${panelHead('<span id="categories-title">Categories</span>', 'Group items so filters, cards, and summaries make sense at a glance.', `<button type="button" class="btn btn-ghost btn-sm" data-action="add-category">${icon('plus')} New category</button>`)}
      ${categoryRows(state)}
    </section>

    <div class="settings-grid">
      <section class="panel panel-pad" aria-labelledby="currency-title">
        ${panelHead('<span id="currency-title">Currency</span>', 'Used to show prices and estimate the value of your stock. Existing numbers are not converted.')}
        <div class="field">
          <label for="currency-select">Display currency</label>
          <span class="select-wrap">
            <select id="currency-select" class="input" data-focus-key="currency-select" aria-label="Display currency">
              ${currencyOptionsHtml(state.currency, state.currencies)}
            </select>
          </span>
        </div>
      </section>

      <section class="panel panel-pad" aria-labelledby="backup-title">
        ${panelHead('<span id="backup-title">Backup &amp; export</span>', 'Your data lives in a local SQLite file on this machine. Keep a copy somewhere safe.')}
        <div class="data-actions">
          <button type="button" class="data-action" data-action="export-json">
            <span class="data-icon">${icon('download')}</span>
            <span><strong>Download backup</strong><small>Full JSON snapshot of items, locations, categories, and settings</small></span>
          </button>
          <button type="button" class="data-action" data-action="export-csv">
            <span class="data-icon">${icon('archive')}</span>
            <span><strong>Export CSV</strong><small>One row per item, ready for a spreadsheet</small></span>
          </button>
          <button type="button" class="data-action" data-action="import-json">
            <span class="data-icon">${icon('upload')}</span>
            <span><strong>Restore backup</strong><small>Replace everything with a previously downloaded JSON backup</small></span>
          </button>
          ${state.summary.total_items === 0 ? `<button type="button" class="data-action" data-action="load-sample">
            <span class="data-icon">${icon('sparkles')}</span>
            <span><strong>Load sample inventory</strong><small>Add 21 demo items across Home, Kitchen, and Garage to explore the app</small></span>
          </button>` : ''}
        </div>
      </section>
    </div>

    <p class="footnote center">Home Inventory v${esc(state.app_version || '')} · Stored locally · No account, no cloud.</p>
  </div>`;
}

// ====================================================================== Modals
function modalHead(eyebrow, title) {
  return `<div class="modal-head">
    <div><p class="modal-eyebrow">${esc(eyebrow)}</p><h2 class="modal-title" id="modal-title">${title}</h2></div>
    <button type="button" class="icon-btn modal-close" data-action="close-modal" aria-label="Close dialog">${icon('x')}</button>
  </div>`;
}

export function itemModalHtml(item, state, defaults = {}) {
  const editing = Boolean(item);
  const src = item || defaults;
  const text = (key, fallback = '') => esc(src[key] ?? fallback);
  const categoryValue = src.category_id === null || src.category_id === undefined ? '' : String(src.category_id);
  const locationValue = src.location_id === null || src.location_id === undefined ? '' : String(src.location_id);
  const unit = src.unit || 'pcs';
  const title = editing ? esc(item.name) : 'Add an item';
  const categoryOptions = `<option value="">Uncategorized</option>${state.categories.map((cat) => `<option value="${cat.id}"${String(cat.id) === categoryValue ? ' selected' : ''}>${esc(cat.name)}</option>`).join('')}`;
  const hasLocations = state.locations.length > 0;
  const hasCategories = state.categories.length > 0;
  const locationOptions = hasLocations
    ? state.locations.map((loc) => `<option value="${loc.id}"${String(loc.id) === locationValue ? ' selected' : ''}>${esc(loc.name)}</option>`).join('')
    : '<option value="" disabled selected>No locations yet</option>';
  const nextLocationColor = nextPaletteColor(state.locations);
  const nextCategoryColor = nextPaletteColor(state.categories);

  return `<div class="modal-panel">
    ${modalHead(editing ? 'Edit item' : 'Inventory', title)}
    <form id="item-form" class="modal-form" data-editing="${editing ? '1' : '0'}">
      <div class="modal-body">
        <div class="form-error" role="alert" hidden></div>
        <div class="form-grid">
          <div class="field full">
            <label for="item-name">Item name</label>
            <input class="input" id="item-name" name="name" type="text" value="${text('name')}" placeholder="e.g. Basmati rice" maxlength="120" required autocomplete="off" autofocus>
          </div>

          <div class="field">
            <div class="label-row">
              <label for="item-category">Category</label>
              <button type="button" class="inline-link" data-action="toggle-inline-category" aria-expanded="${hasCategories ? 'false' : 'true'}" aria-controls="inline-category-form">${icon('plus')} New category</button>
            </div>
            <span class="select-wrap"><select class="input" id="item-category" name="category_id">${categoryOptions}</select></span>
            <div class="inline-add" id="inline-category-form"${hasCategories ? ' hidden' : ''}>
              <div class="field-row">
                <input class="input" id="new-category-name" type="text" placeholder="e.g. Spices" maxlength="60" autocomplete="off" aria-label="New category name">
                <button type="button" class="btn btn-soft btn-sm" data-action="save-inline-category">Add</button>
              </div>
              <div class="inline-error" role="alert" hidden></div>
              <span class="hint inline-hint"><i class="cat-dot" style="--c:${nextCategoryColor}" aria-hidden="true"></i>Pick a different colour anytime in Settings.</span>
            </div>
          </div>
          <div class="field">
            <div class="label-row">
              <label for="item-location">Location</label>
              <button type="button" class="inline-link" data-action="toggle-inline-location" aria-expanded="${hasLocations ? 'false' : 'true'}" aria-controls="inline-location-form">${icon('plus')} New location</button>
            </div>
            <span class="select-wrap"><select class="input" id="item-location" name="location_id" required>${locationOptions}</select></span>
            <div class="inline-add" id="inline-location-form"${hasLocations ? ' hidden' : ''}>
              <div class="field-row">
                <input class="input" id="new-location-name" type="text" placeholder="e.g. Pantry" maxlength="60" autocomplete="off" aria-label="New location name">
                <button type="button" class="btn btn-soft btn-sm" data-action="save-inline-location">Add</button>
              </div>
              <div class="inline-error" role="alert" hidden></div>
              <span class="hint inline-hint"><i class="cat-dot" style="--c:${nextLocationColor}" aria-hidden="true"></i>Starts with a home icon. Customize it anytime in Locations.</span>
            </div>
          </div>

          <div class="field">
            <label for="item-spot">Spot or container <span class="optional">optional</span></label>
            <input class="input" id="item-spot" name="spot" type="text" value="${text('spot')}" placeholder="e.g. Pantry · Shelf 2" maxlength="80" autocomplete="off">
          </div>
          <div class="field">
            <label for="item-brand">Brand <span class="optional">optional</span></label>
            <input class="input" id="item-brand" name="brand" type="text" value="${text('brand')}" placeholder="e.g. India Gate" maxlength="80" autocomplete="off">
          </div>

          <div class="field">
            <label for="item-quantity">Quantity</label>
            <div class="field-row">
              <input class="input" id="item-quantity" name="quantity" type="number" inputmode="decimal" step="any" min="0" value="${esc(src.quantity ?? 1)}" required>
              <input class="input unit-input" id="item-unit" name="unit" type="text" list="unit-options" value="${esc(unit)}" maxlength="20" placeholder="unit" aria-label="Unit" required autocomplete="off">
            </div>
            <span class="hint">Pick a unit or type your own.</span>
          </div>
          <div class="field">
            <label for="item-min">Minimum stock</label>
            <input class="input" id="item-min" name="min_quantity" type="number" inputmode="decimal" step="any" min="0" value="${esc(src.min_quantity ?? 0)}" required>
            <span class="hint">Flag when quantity drops below this. Use 0 for no alert.</span>
          </div>

          <div class="field">
            <label for="item-price">Unit price <span class="optional">${esc(state.currency)} · optional</span></label>
            <input class="input" id="item-price" name="price" type="number" inputmode="decimal" step="any" min="0" value="${src.price === null || src.price === undefined ? '' : esc(src.price)}" placeholder="0.00">
          </div>
          <div class="field">
            <label for="item-expiry">Expiry date <span class="optional">optional</span></label>
            <input class="input" id="item-expiry" name="expiry_date" type="date" value="${esc(src.expiry_date || '')}">
          </div>

          <div class="field full">
            <label for="item-barcode">Barcode <span class="optional">optional</span></label>
            <div class="field-row">
              <input class="input" id="item-barcode" name="barcode" type="text" value="${text('barcode')}" placeholder="Numbers printed under the barcode" maxlength="64" autocomplete="off">
              <button type="button" class="btn btn-soft btn-scan-field" data-action="scan-barcode-field" aria-label="Scan barcode with camera">${icon('scan-barcode')} Scan</button>
            </div>
            <span class="hint">Type it in, or scan a barcode or QR code with your phone camera.</span>
          </div>

          <div class="field full">
            <label for="item-notes">Notes <span class="optional">optional</span></label>
            <textarea class="input" id="item-notes" name="notes" rows="2" maxlength="1000" placeholder="Where to buy it again, warranty details, anything useful…">${text('notes')}</textarea>
          </div>
        </div>
        <datalist id="unit-options">${UNITS.map((unitName) => `<option value="${unitName}"></option>`).join('')}</datalist>
      </div>
      <div class="modal-foot">
        <button type="button" class="btn btn-ghost" data-action="close-modal">Cancel</button>
        <button type="submit" class="btn btn-primary" id="item-submit">${editing ? 'Save changes' : 'Add item'}</button>
      </div>
    </form>
  </div>`;
}

export function locationModalHtml(location) {
  const editing = Boolean(location);
  const selectedIcon = location?.icon || 'home';
  const selectedColor = location?.color || PALETTE[0];
  return `<div class="modal-panel">
    ${modalHead('Locations', editing ? 'Edit location' : 'Add a location')}
    <form id="location-form" class="modal-form" data-editing="${editing ? '1' : '0'}">
      <div class="modal-body">
        <div class="form-error" role="alert" hidden></div>
        <div class="form-grid">
          <div class="field full">
            <label for="location-name">Name</label>
            <input class="input" id="location-name" name="name" type="text" value="${esc(location?.name || '')}" placeholder="e.g. Pantry" maxlength="60" required autocomplete="off" autofocus>
          </div>
          <div class="field full">
            <label for="location-description">Description <span class="optional">optional</span></label>
            <input class="input" id="location-description" name="description" type="text" value="${esc(location?.description || '')}" placeholder="What lives here?" maxlength="200" autocomplete="off">
          </div>
          ${swatchField(selectedColor)}
          <div class="field full">
            <span class="field-label">Icon</span>
            <div class="icon-options" role="radiogroup" aria-label="Location icon">
              ${LOCATION_ICON_CHOICES.map((choice) => `<label class="icon-choice" title="${choice.label}">
                <input type="radio" name="icon" value="${choice.key}"${choice.key === selectedIcon ? ' checked' : ''}>
                <span>${icon(LOCATION_ICON_TO_SYMBOL[choice.key])}${choice.label}</span>
              </label>`).join('')}
            </div>
          </div>
        </div>
      </div>
      <div class="modal-foot">
        <button type="button" class="btn btn-ghost" data-action="close-modal">Cancel</button>
        <button type="submit" class="btn btn-primary">${editing ? 'Save changes' : 'Add location'}</button>
      </div>
    </form>
  </div>`;
}

export function categoryModalHtml(category) {
  const editing = Boolean(category);
  return `<div class="modal-panel">
    ${modalHead('Categories', editing ? 'Edit category' : 'New category')}
    <form id="category-form" class="modal-form" data-editing="${editing ? '1' : '0'}">
      <div class="modal-body">
        <div class="form-error" role="alert" hidden></div>
        <div class="form-grid">
          <div class="field full">
            <label for="category-name">Name</label>
            <input class="input" id="category-name" name="name" type="text" value="${esc(category?.name || '')}" placeholder="e.g. Spices" maxlength="60" required autocomplete="off" autofocus>
          </div>
          ${swatchField(category?.color || PALETTE[0])}
        </div>
      </div>
      <div class="modal-foot">
        <button type="button" class="btn btn-ghost" data-action="close-modal">Cancel</button>
        <button type="submit" class="btn btn-primary">${editing ? 'Save changes' : 'Add category'}</button>
      </div>
    </form>
  </div>`;
}

function formatBarcodeFormat(format) {
  const labels = {
    QR_CODE: 'QR code', DATA_MATRIX: 'Data Matrix', AZTEC: 'Aztec code',
    CODE_128: 'Code 128', CODE_39: 'Code 39', CODE_93: 'Code 93',
    EAN_13: 'EAN-13', EAN_8: 'EAN-8', UPC_A: 'UPC-A', UPC_E: 'UPC-E',
    ITF: 'ITF', CODABAR: 'Codabar',
  };
  return labels[format] || String(format || 'Barcode').replaceAll('_', ' ');
}

export function scanResultModalHtml(code, format, matches, state) {
  const rows = matches.map((item) => {
    const stock = stockInfo(item);
    return `<div class="scan-match">
      <div class="scan-match-head">
        <span class="cat-dot" style="--c:${categoryColor(item)}" aria-hidden="true"></span>
        <div class="scan-match-main">
          <strong>${esc(item.name)}</strong>
          <span>${esc(categoryName(item))} · ${esc(placeText(item))}</span>
        </div>
        <button type="button" class="icon-btn" data-action="scan-edit-match" data-id="${item.id}" aria-label="Edit ${esc(item.name)}" title="Edit item">${icon('pencil')}</button>
      </div>
      <div class="scan-match-foot">
        <span class="scan-match-qty">${fmtQty(item.quantity)} <small>${esc(item.unit)}</small><span class="pill ${stock.tone}">${icon(stock.icon)}${stock.label}</span></span>
        <button type="button" class="btn btn-primary btn-sm" data-action="scan-add-stock" data-id="${item.id}" data-code="${esc(code)}" data-format="${esc(format)}">${icon('plus')} Add 1 to stock</button>
      </div>
    </div>`;
  }).join('');

  const lead = matches.length === 1
    ? 'This barcode is already in your inventory. Add one to stock when you bring another home.'
    : 'These items share this barcode. Pick the one you want to restock.';

  return `<div class="modal-panel scan-panel">
    ${modalHead('Camera scan', matches.length === 1 ? esc(matches[0].name) : 'Already in your inventory')}
    <div class="modal-body">
      <div class="scan-code">
        <span class="scan-code-icon" aria-hidden="true">${icon('scan-barcode')}</span>
        <div>
          <span class="scan-code-label">${esc(formatBarcodeFormat(format))}</span>
          <strong class="scan-code-value">${esc(code)}</strong>
        </div>
      </div>
      <p class="scan-lead">${lead}</p>
      <div class="scan-matches">${rows}</div>
    </div>
    <div class="modal-foot">
      <button type="button" class="btn btn-ghost" data-action="close-modal">Close</button>
      <button type="button" class="btn btn-primary" data-action="scan-again">${icon('scan-barcode')} Scan another</button>
    </div>
  </div>`;
}

export function confirmModalHtml({
  eyebrow = 'Please confirm', title, message, confirmLabel = 'Confirm',
  danger = true, iconName = 'alert', cancelLabel = 'Cancel', confirmAttrs = 'data-action="confirm-ok"',
}) {
  return `<div class="modal-panel">
    ${modalHead(eyebrow, esc(title))}
    <div class="modal-body">
      <div class="confirm-layout">
        <span class="confirm-icon${danger ? ' danger' : ''}">${icon(iconName)}</span>
        <p class="confirm-text">${message}</p>
      </div>
    </div>
    <div class="modal-foot">
      <button type="button" class="btn btn-ghost" data-action="close-modal" autofocus>${esc(cancelLabel)}</button>
      <button type="button" class="btn ${danger ? 'btn-danger' : 'btn-primary'}" ${confirmAttrs}>${esc(confirmLabel)}</button>
    </div>
  </div>`;
}

export function infoModalHtml({
  eyebrow = 'Heads up', title, message, iconName = 'info',
  primaryLabel = 'Close', primaryAttrs = 'data-action="close-modal"', secondaryLabel = 'Close',
}) {
  return `<div class="modal-panel">
    ${modalHead(eyebrow, esc(title))}
    <div class="modal-body">
      <div class="confirm-layout">
        <span class="confirm-icon">${icon(iconName)}</span>
        <p class="confirm-text">${message}</p>
      </div>
    </div>
    <div class="modal-foot">
      <button type="button" class="btn btn-ghost" data-action="close-modal">${esc(secondaryLabel)}</button>
      <button type="button" class="btn btn-primary" ${primaryAttrs}>${esc(primaryLabel)}</button>
    </div>
  </div>`;
}

export function bootErrorView(message) {
  return `<div class="boot-error panel">
    <div class="empty-art">${icon('alert')}</div>
    <h1>We couldn't load your inventory</h1>
    <p>${esc(message)}</p>
    <button type="button" class="btn btn-primary" data-action="retry-load">${icon('arrow-right')} Try again</button>
  </div>`;
}

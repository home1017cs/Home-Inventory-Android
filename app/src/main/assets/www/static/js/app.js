// Home Inventory — browser controller: state, routing, modals, and events.

import { api } from './api.js';
import { icon, mountIcons } from './icons.js';
import {
  DEFAULT_QUERY, SORT_OPTIONS, STATUS_FILTERS, esc, fmtQty,
  formatDate, nextPaletteColor, placeText, pluralize, shoppingItems,
} from './helpers.js';
import * as views from './views.js';

const appEl = document.getElementById('app');
const modal = document.getElementById('modal');
const toastsEl = document.getElementById('toasts');
const fileInput = document.getElementById('import-file');

const PAGES = new Set(['overview', 'inventory', 'locations', 'shopping', 'settings']);
const PAGE_TITLES = {
  overview: 'Overview', inventory: 'Inventory', locations: 'Locations',
  shopping: 'Shopping list', settings: 'Settings',
};
const STATUS_VALUES = new Set(STATUS_FILTERS.map(([value]) => value));
const SORT_VALUES = new Set(SORT_OPTIONS.map(([value]) => value));
const SAVE_LABELS = { add: 'Adding…', save: 'Saving…' };

let state = null;
let currentPage = 'overview';
let inventoryQuery = { ...DEFAULT_QUERY };
let searchQuery = { ...DEFAULT_QUERY };
let searchActiveIndex = 0;
let editingItemId = null;
let editingLocationId = null;
let editingCategoryId = null;
let pendingConfirm = null;
let pendingScanTarget = null;
let mutationQueue = Promise.resolve();

// ------------------------------------------------------------------ utilities
/** Serialise all writes so responses can never overwrite newer state. */
function enqueue(task) {
  const run = mutationQueue.then(task, task);
  mutationQueue = run.catch(() => {});
  return run;
}

function findItem(id) {
  return state.items.find((item) => item.id === Number(id));
}

function findLocation(id) {
  return state.locations.find((location) => location.id === Number(id));
}

function findCategory(id) {
  return state.categories.find((category) => category.id === Number(id));
}

function toast(message, tone = 'success') {
  const el = document.createElement('div');
  el.className = `toast${tone === 'error' ? ' error' : ''}`;
  el.innerHTML = `${icon(tone === 'error' ? 'alert' : 'check')}<span>${esc(message)}</span>`;
  toastsEl.appendChild(el);
  while (toastsEl.children.length > 3) toastsEl.firstElementChild.remove();
  setTimeout(() => {
    el.classList.add('leaving');
    setTimeout(() => el.remove(), 220);
  }, 3600);
}

// ------------------------------------------------------------------ modal plumbing
function openModal(variant, html) {
  modal.className = `modal ${variant}`;
  modal.innerHTML = html;
  if (!modal.open) modal.showModal();
  document.documentElement.classList.add('modal-open');
}

function cleanupModal() {
  document.documentElement.classList.remove('modal-open');
  modal.innerHTML = '';
  modal.className = 'modal';
  editingItemId = null;
  editingLocationId = null;
  editingCategoryId = null;
  pendingConfirm = null;
}

function closeModal() {
  if (modal.open) modal.close();
  cleanupModal();
}

modal.addEventListener('cancel', (event) => {
  event.preventDefault();
  closeModal();
});
modal.addEventListener('close', () => {
  if (!modal.open && modal.innerHTML) cleanupModal();
});
modal.addEventListener('click', (event) => {
  if (event.target === modal) closeModal();
});

function openInfoModal(options) {
  if (modal.open) closeModal();
  openModal('center', views.infoModalHtml(options));
}

function askConfirm(options, onConfirm) {
  if (modal.open) closeModal();
  pendingConfirm = onConfirm;
  openModal('center', views.confirmModalHtml(options));
}

function setFormBusy(form, busy, label) {
  const submit = form.querySelector('button[type="submit"]');
  if (!submit) return;
  if (busy) {
    submit.dataset.originalLabel = submit.textContent;
    submit.textContent = label;
    submit.disabled = true;
    submit.classList.add('is-busy');
  } else {
    submit.textContent = submit.dataset.originalLabel || submit.textContent;
    submit.disabled = false;
    submit.classList.remove('is-busy');
  }
}

function showFormError(form, message) {
  const box = form.querySelector('.form-error');
  if (!box) {
    toast(message, 'error');
    return;
  }
  box.textContent = message;
  box.hidden = false;
  const body = form.querySelector('.modal-body');
  if (body) body.scrollTo({ top: 0, behavior: 'smooth' });
}

function clearFormError(form) {
  const box = form.querySelector('.form-error');
  if (box) box.hidden = true;
}

// ------------------------------------------------------------------ modal openers
function addItemDefaultsFromContext() {
  if (currentPage !== 'inventory') return {};
  const defaults = {};
  if (inventoryQuery.location !== 'all') defaults.location_id = Number(inventoryQuery.location);
  if (inventoryQuery.category !== 'all' && inventoryQuery.category !== 'uncategorized') {
    defaults.category_id = Number(inventoryQuery.category);
  }
  return defaults;
}

function openItemModal(item = null, extraDefaults = null, options = {}) {
  if (modal.open) closeModal();
  editingItemId = item ? item.id : null;
  const defaults = {
    location_id: state.locations[0]?.id ?? null,
    category_id: null,
    ...addItemDefaultsFromContext(),
    ...(extraDefaults || {}),
  };
  openModal('drawer', views.itemModalHtml(item, state, defaults));
  if (options.focusName) {
    const nameInput = document.getElementById('item-name');
    if (nameInput) {
      nameInput.focus();
      nameInput.select?.();
    }
  }
}

const INLINE_FORMS = {
  location: {
    formId: 'inline-location-form', inputId: 'new-location-name', selectId: 'item-location',
    toggleAction: 'toggle-inline-location', saveAction: 'save-inline-location',
    singular: 'location', list: () => state.locations,
    api: (name) => api.createLocation({ name, description: '', icon: 'home', color: nextPaletteColor(state.locations) }),
  },
  category: {
    formId: 'inline-category-form', inputId: 'new-category-name', selectId: 'item-category',
    toggleAction: 'toggle-inline-category', saveAction: 'save-inline-category',
    singular: 'category', list: () => state.categories,
    api: (name) => api.createCategory({ name, color: nextPaletteColor(state.categories) }),
  },
};

function setInlineError(cfg, message) {
  const box = modal.querySelector(`#${cfg.formId} .inline-error`);
  if (!box) return;
  box.textContent = message || '';
  box.hidden = !message;
}

function toggleInlineForm(kind, show) {
  const cfg = INLINE_FORMS[kind];
  const box = document.getElementById(cfg.formId);
  const input = document.getElementById(cfg.inputId);
  if (!box) return;
  const open = show ?? box.hidden;
  box.hidden = !open;
  setInlineError(cfg, '');
  modal.querySelector(`[data-action="${cfg.toggleAction}"]`)?.setAttribute('aria-expanded', String(open));
  if (open) {
    input?.focus();
    return;
  }
  if (input) input.value = '';
  modal.querySelector(`[data-action="${cfg.toggleAction}"]`)?.focus();
}

async function createInlineEntry(kind) {
  const cfg = INLINE_FORMS[kind];
  const input = document.getElementById(cfg.inputId);
  const button = modal.querySelector(`[data-action="${cfg.saveAction}"]`);
  const select = document.getElementById(cfg.selectId);
  if (!input || !button || !select || button.disabled) return;
  const name = input.value.trim();
  setInlineError(cfg, '');
  if (!name) {
    setInlineError(cfg, `Give the new ${cfg.singular} a name.`);
    input.focus();
    return;
  }
  const existing = cfg.list().find((entry) => entry.name.toLowerCase() === name.toLowerCase());
  if (existing) {
    setInlineError(cfg, `A ${cfg.singular} named "${existing.name}" already exists.`);
    input.focus();
    input.select();
    return;
  }
  button.disabled = true;
  button.textContent = 'Adding…';
  try {
    const result = await enqueue(() => cfg.api(name));
    state = result.state;
    const created = cfg.list().find((entry) => entry.name.toLowerCase() === name.toLowerCase());
    if (created) {
      const option = document.createElement('option');
      option.value = String(created.id);
      option.textContent = created.name;
      select.appendChild(option);
      select.value = option.value;
    }
    if (document.getElementById(cfg.formId)) toggleInlineForm(kind, false);
    if (created) select.focus();
    refreshView();
    toast(`${created ? created.name : name} added as a ${cfg.singular}.`);
  } catch (error) {
    setInlineError(cfg, error.message);
    input.focus();
  } finally {
    button.disabled = false;
    button.textContent = 'Add';
  }
}

function openLocationModal(location = null) {
  if (modal.open) closeModal();
  editingLocationId = location ? location.id : null;
  openModal('drawer', views.locationModalHtml(location));
}

function openCategoryModal(category = null) {
  if (modal.open) closeModal();
  editingCategoryId = category ? category.id : null;
  openModal('drawer', views.categoryModalHtml(category));
}

// ------------------------------------------------------------------ rendering
function inventoryQueryStringFor(query) {
  const params = new URLSearchParams();
  if (query.q) params.set('q', query.q);
  if (query.location !== 'all') params.set('location', query.location);
  if (query.category !== 'all') params.set('category', query.category);
  if (query.status !== 'all') params.set('status', query.status);
  if (query.sort !== 'recent') params.set('sort', query.sort);
  const queryString = params.toString();
  return queryString ? `?${queryString}` : '';
}

function inventoryQueryString() {
  return inventoryQueryStringFor(inventoryQuery);
}

function replaceInventoryUrl() {
  history.replaceState(null, '', `#/inventory${inventoryQueryString()}`);
}

function readInventoryQuery(params) {
  const query = { ...DEFAULT_QUERY };
  query.q = params.get('q') || '';
  const location = params.get('location');
  if (location && state.locations.some((loc) => String(loc.id) === location)) query.location = location;
  const category = params.get('category');
  if (category === 'uncategorized' || (category && state.categories.some((cat) => String(cat.id) === category))) {
    query.category = category;
  }
  const status = params.get('status');
  if (STATUS_VALUES.has(status)) query.status = status;
  const sort = params.get('sort');
  if (SORT_VALUES.has(sort)) query.sort = sort;
  return query;
}

function pageHtml(page) {
  switch (page) {
    case 'inventory': return views.inventoryView(state, inventoryQuery);
    case 'locations': return views.locationsView(state);
    case 'shopping': return views.shoppingListView(state);
    case 'settings': return views.settingsView(state);
    default: return views.overviewView(state);
  }
}

function renderNav() {
  document.getElementById('sidebar-nav').innerHTML = views.sidebarNavHtml(currentPage, state);
  document.getElementById('bottom-nav').innerHTML = views.bottomNavHtml(currentPage, state);
}

function paint({ resetScroll = false, focusKey = null } = {}) {
  const scrollY = window.scrollY;
  appEl.classList.toggle('animate-in', resetScroll);
  appEl.innerHTML = pageHtml(currentPage);
  document.title = `${PAGE_TITLES[currentPage] || 'Overview'} · Home Inventory`;
  renderNav();
  window.scrollTo(0, resetScroll ? 0 : scrollY);
  if (focusKey) {
    const target = appEl.querySelector(`[data-focus-key="${focusKey}"]`);
    if (target && !target.disabled) target.focus({ preventScroll: true });
    else if (document.activeElement === document.body) appEl.focus({ preventScroll: true });
  }
}

function refreshView(options = {}) {
  if (state) paint({ resetScroll: false, ...options });
}

function updateInventoryResults() {
  const region = document.getElementById('inventory-results');
  if (region) region.innerHTML = views.inventoryResultsMarkup(state, inventoryQuery);
}

function updateInventoryFromControls() {
  const value = (id, fallback) => document.getElementById(id)?.value ?? fallback;
  inventoryQuery = {
    q: value('inv-search', ''),
    location: value('inv-location', 'all'),
    category: value('inv-category', 'all'),
    status: value('inv-status', 'all'),
    sort: value('inv-sort', 'recent'),
  };
  replaceInventoryUrl();
  updateInventoryResults();
}

function clearInventoryFilters() {
  inventoryQuery = { ...DEFAULT_QUERY };
  const setValue = (id, value) => {
    const el = document.getElementById(id);
    if (el) el.value = value;
  };
  setValue('inv-search', '');
  setValue('inv-location', 'all');
  setValue('inv-category', 'all');
  setValue('inv-status', 'all');
  setValue('inv-sort', 'recent');
  replaceInventoryUrl();
  updateInventoryResults();
}

// ------------------------------------------------------------------ global search
function openSearchModal() {
  if (modal.open) {
    if (modal.classList.contains('search')) {
      document.getElementById('search-input')?.focus();
      return;
    }
    closeModal();
  }
  searchQuery = currentPage === 'inventory' ? { ...inventoryQuery } : { ...DEFAULT_QUERY };
  searchActiveIndex = 0;
  openModal('search', views.searchModalHtml(state, searchQuery, searchActiveIndex));
  document.getElementById('search-input')?.focus();
  syncSearchActiveDescendant();
}

function syncSearchActiveDescendant() {
  const input = document.getElementById('search-input');
  if (!input) return;
  const rows = document.querySelectorAll('#search-list .search-row');
  if (!rows.length) {
    input.removeAttribute('aria-activedescendant');
    return;
  }
  const index = Math.min(searchActiveIndex, rows.length - 1);
  input.setAttribute('aria-activedescendant', `search-option-${index}`);
}

function updateSearchResults() {
  const region = document.getElementById('search-results');
  if (!region) return;
  region.innerHTML = views.searchResultsMarkup(state, searchQuery, searchActiveIndex);
  const action = views.searchActionState(state, searchQuery);
  const label = document.getElementById('search-view-all-label');
  const button = document.getElementById('search-view-all');
  if (label) label.textContent = action.label;
  if (button) button.disabled = action.disabled;
  region.scrollTop = 0;
  syncSearchActiveDescendant();
}

function updateSearchFromControls() {
  const value = (id, fallback) => document.getElementById(id)?.value ?? fallback;
  searchQuery = {
    q: value('search-input', ''),
    location: value('search-location', 'all'),
    category: value('search-category', 'all'),
    status: value('search-status', 'all'),
    sort: value('search-sort', 'recent'),
  };
  searchActiveIndex = 0;
  updateSearchResults();
}

function resetSearchModal() {
  searchQuery = { ...DEFAULT_QUERY };
  searchActiveIndex = 0;
  openModal('search', views.searchModalHtml(state, searchQuery, searchActiveIndex));
  document.getElementById('search-input')?.focus();
  syncSearchActiveDescendant();
}

function moveSearchSelection(delta) {
  const rows = [...document.querySelectorAll('#search-list .search-row')];
  if (!rows.length) return;
  searchActiveIndex = (searchActiveIndex + delta + rows.length) % rows.length;
  rows.forEach((row, index) => {
    const active = index === searchActiveIndex;
    row.classList.toggle('is-active', active);
    row.setAttribute('aria-selected', active ? 'true' : 'false');
  });
  rows[searchActiveIndex].scrollIntoView({ block: 'nearest' });
  syncSearchActiveDescendant();
}

function openActiveSearchResult() {
  const rows = [...document.querySelectorAll('#search-list .search-row')];
  if (!rows.length) return;
  const row = rows[Math.min(Math.max(searchActiveIndex, 0), rows.length - 1)];
  const item = findItem(row.dataset.id);
  if (!item) return;
  closeModal();
  openItemModal(item);
}

function viewSearchInInventory() {
  const query = { ...searchQuery };
  closeModal();
  const hash = `#/inventory${inventoryQueryStringFor(query)}`;
  if (window.location.hash === hash) {
    if (currentPage === 'inventory') {
      inventoryQuery = query;
      replaceInventoryUrl();
      refreshView();
    }
    return;
  }
  window.location.hash = hash;
}

function isTypingTarget(target) {
  if (!(target instanceof HTMLElement)) return false;
  return target.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName);
}

// ------------------------------------------------------------------ routing
function parseRoute() {
  const raw = window.location.hash.replace(/^#\/?/, '');
  if (!raw) return { page: 'overview' };
  const [page, query = ''] = raw.split('?');
  return { page: page || 'overview', params: new URLSearchParams(query) };
}

function handleRoute() {
  const route = parseRoute();
  if (!PAGES.has(route.page)) {
    history.replaceState(null, '', '#/overview');
    if (modal.open) closeModal();
    currentPage = 'overview';
    paint({ resetScroll: true });
    return;
  }
  if (modal.open) closeModal();
  currentPage = route.page;
  if (currentPage === 'inventory') inventoryQuery = readInventoryQuery(route.params);
  paint({ resetScroll: true });
}

window.addEventListener('hashchange', handleRoute);

// ------------------------------------------------------------------ camera scanning
function normalizeScannedCode(raw) {
  return String(raw ?? '').replace(/[\r\n]/g, ' ').trim();
}

function scanMatchesFor(code) {
  return state.items.filter((item) => String(item.barcode || '').trim() === code);
}

function startCameraScan(target = 'lookup') {
  const bridge = window.AndroidInventory;
  if (!bridge || typeof bridge.scanBarcode !== 'function') {
    toast('Camera scanning is available in the Home Inventory Android app.', 'error');
    return;
  }
  pendingScanTarget = target;
  try {
    bridge.scanBarcode();
  } catch {
    pendingScanTarget = null;
    toast('Could not open the camera scanner.', 'error');
  }
}

function openItemFromScan(code) {
  if (modal.open) closeModal();
  openItemModal(null, { barcode: code }, { focusName: true });
  toast('New barcode scanned — name the item to add it.');
}

function openScanResultModal(code, format = '') {
  const matches = scanMatchesFor(code);
  if (!matches.length) {
    openItemFromScan(code);
    return;
  }
  if (modal.open) closeModal();
  openModal('center', views.scanResultModalHtml(code, format, matches, state));
}

function handleScannedInventoryCode(code, format = '') {
  if (scanMatchesFor(code).length) {
    openScanResultModal(code, format);
  } else {
    openItemFromScan(code);
  }
}

function addStockFromScan(itemId, code, format = '') {
  const item = findItem(itemId);
  if (!item) return;
  modal.querySelectorAll('[data-action="scan-add-stock"]').forEach((button) => { button.disabled = true; });
  enqueue(async () => {
    try {
      const result = await api.adjustItem(itemId, 1);
      state = result.state;
      refreshView();
      const matches = scanMatchesFor(code);
      if (matches.length) {
        openModal('center', views.scanResultModalHtml(code, format, matches, state));
        modal.querySelector(`[data-action="scan-add-stock"][data-id="${itemId}"]`)?.focus();
      } else {
        closeModal();
      }
      const updated = findItem(itemId);
      toast(`Added 1 ${updated ? updated.unit : item.unit} to ${updated ? updated.name : item.name}.`);
    } catch (error) {
      modal.querySelectorAll('[data-action="scan-add-stock"]').forEach((button) => { button.disabled = false; });
      toast(error.message, 'error');
    }
  });
}

window.__homeInventoryBarcodeResult = function (rawCode, rawFormat) {
  const target = pendingScanTarget;
  pendingScanTarget = null;
  if (!state) return;
  const code = normalizeScannedCode(rawCode);
  const format = String(rawFormat || '');
  if (!code) return;
  if (code.length > 64) {
    toast('Scanned codes can be up to 64 characters.', 'error');
    return;
  }
  if (target === 'field') {
    const input = document.getElementById('item-barcode');
    if (input) {
      input.value = code;
      input.dispatchEvent(new Event('input', { bubbles: true }));
      input.focus();
      toast('Barcode scanned.');
      return;
    }
  }
  handleScannedInventoryCode(code, format);
};

window.__homeInventoryBarcodeCancelled = function () {
  pendingScanTarget = null;
};

// ------------------------------------------------------------------ mutations
function adjustItem(itemId, delta, focusKey, { announce = false, bought = false } = {}) {
  const item = findItem(itemId);
  if (!item || !Number.isFinite(delta) || delta === 0) return;
  enqueue(async () => {
    try {
      const result = await api.adjustItem(itemId, delta);
      state = result.state;
      refreshView({ focusKey });
      if (announce) {
        const amount = `${fmtQty(Math.abs(delta))} ${item.unit}`;
        toast(bought
          ? `Marked ${item.name} as bought — added ${amount}.`
          : `Added ${amount} to ${item.name}.`);
      }
    } catch (error) {
      toast(error.message, 'error');
    }
  });
}

function confirmDeleteItem(item) {
  askConfirm({
    eyebrow: 'Delete item', title: `Delete ${item.name}?`, iconName: 'trash',
    message: `<strong>${esc(item.name)}</strong> will be removed from ${esc(placeText(item))}. This cannot be undone.`,
    confirmLabel: 'Delete item',
  }, async () => {
    try {
      const result = await enqueue(() => api.deleteItem(item.id));
      state = result.state;
      refreshView();
      toast(`${item.name} deleted.`);
    } catch (error) {
      toast(error.message, 'error');
    }
  });
}

function confirmDeleteLocation(location) {
  const summary = state.summary.by_location.find((loc) => loc.id === location.id);
  const count = summary?.item_count || 0;
  if (count > 0) {
    openInfoModal({
      eyebrow: 'Location in use', title: `${location.name} is not empty`, iconName: 'map-pin',
      message: `<strong>${esc(location.name)}</strong> still holds ${pluralize(count, 'item')}. Move those items to another location or delete them first, then you can remove this space.`,
      primaryLabel: 'View items', primaryAttrs: `data-action="info-view-items" data-location="${location.id}"`, secondaryLabel: 'Close',
    });
    return;
  }
  askConfirm({
    eyebrow: 'Delete location', title: `Delete ${location.name}?`, iconName: 'trash',
    message: `<strong>${esc(location.name)}</strong> is empty and will be removed. This cannot be undone.`,
    confirmLabel: 'Delete location',
  }, async () => {
    try {
      const result = await enqueue(() => api.deleteLocation(location.id));
      state = result.state;
      refreshView();
      toast(`${location.name} deleted.`);
    } catch (error) {
      toast(error.message, 'error');
    }
  });
}

function confirmDeleteCategory(category) {
  const count = state.summary.by_category.find((cat) => cat.id === category.id)?.item_count || 0;
  const message = count > 0
    ? `<strong>${esc(category.name)}</strong> will be removed. Its ${pluralize(count, 'item')} will become uncategorized — nothing is deleted.`
    : `<strong>${esc(category.name)}</strong> has no items and will be removed. This cannot be undone.`;
  askConfirm({
    eyebrow: 'Delete category', title: `Delete ${category.name}?`, iconName: 'trash',
    message, confirmLabel: 'Delete category',
  }, async () => {
    try {
      const result = await enqueue(() => api.deleteCategory(category.id));
      const affected = Number(result.affected_items || 0);
      state = result.state;
      refreshView();
      toast(affected
        ? `${category.name} deleted. ${pluralize(affected, 'item')} now uncategorized.`
        : `${category.name} deleted.`);
    } catch (error) {
      toast(error.message, 'error');
    }
  });
}

function confirmLoadSample() {
  askConfirm({
    eyebrow: 'Sample inventory', title: 'Load 21 demo items?', iconName: 'sparkles', danger: false,
    confirmLabel: 'Load sample inventory',
    message: 'This adds 21 ready-made items across Home, Kitchen, and Garage so you can try filters, low-stock alerts, and the shopping list. It only works while your inventory is empty.',
  }, async () => {
    try {
      const result = await enqueue(() => api.loadSample());
      state = result.state;
      refreshView();
      toast('Sample inventory loaded. Explore away!');
    } catch (error) {
      toast(error.message, 'error');
    }
  });
}

function changeCurrency(select) {
  const currency = select.value;
  enqueue(async () => {
    try {
      const result = await api.updateSettings({ currency });
      state = result.state;
      refreshView({ focusKey: 'currency-select' });
      toast(`Currency changed to ${currency}.`);
    } catch (error) {
      select.value = state.currency;
      toast(error.message, 'error');
    }
  });
}

// ------------------------------------------------------------------ forms
function itemPayloadFromForm(form) {
  const data = new FormData(form);
  const text = (key) => String(data.get(key) ?? '').trim();
  const numberOrNull = (key) => (text(key) === '' ? null : Number(text(key)));
  return {
    name: text('name'),
    category_id: numberOrNull('category_id'),
    location_id: numberOrNull('location_id'),
    spot: text('spot'),
    brand: text('brand'),
    quantity: numberOrNull('quantity'),
    unit: text('unit'),
    min_quantity: text('min_quantity') === '' ? 0 : Number(text('min_quantity')),
    price: numberOrNull('price'),
    expiry_date: text('expiry_date') === '' ? null : text('expiry_date'),
    barcode: text('barcode'),
    notes: text('notes'),
  };
}

async function submitItemForm(form) {
  clearFormError(form);
  const payload = itemPayloadFromForm(form);
  const itemId = editingItemId;
  const wasEditing = itemId !== null;
  setFormBusy(form, true, wasEditing ? SAVE_LABELS.save : SAVE_LABELS.add);
  try {
    const result = await enqueue(() => (wasEditing ? api.updateItem(itemId, payload) : api.createItem(payload)));
    state = result.state;
    closeModal();
    if (!wasEditing && currentPage === 'inventory') {
      inventoryQuery = { ...DEFAULT_QUERY };
      replaceInventoryUrl();
    }
    refreshView();
    if (wasEditing) {
      toast(`${payload.name} updated.`);
    } else {
      const location = findLocation(payload.location_id);
      toast(`${payload.name} added to ${location ? location.name : 'your inventory'}.`);
    }
  } catch (error) {
    setFormBusy(form, false);
    showFormError(form, error.message);
  }
}

async function submitLocationForm(form) {
  clearFormError(form);
  const data = new FormData(form);
  const payload = {
    name: String(data.get('name') ?? '').trim(),
    description: String(data.get('description') ?? '').trim(),
    color: String(data.get('color') ?? ''),
    icon: String(data.get('icon') ?? ''),
  };
  const locationId = editingLocationId;
  const wasEditing = locationId !== null;
  setFormBusy(form, true, wasEditing ? SAVE_LABELS.save : 'Adding…');
  try {
    const result = await enqueue(() => (wasEditing ? api.updateLocation(locationId, payload) : api.createLocation(payload)));
    state = result.state;
    closeModal();
    refreshView();
    toast(wasEditing ? `${payload.name} updated.` : `${payload.name} added as a location.`);
  } catch (error) {
    setFormBusy(form, false);
    showFormError(form, error.message);
  }
}

async function submitCategoryForm(form) {
  clearFormError(form);
  const data = new FormData(form);
  const payload = {
    name: String(data.get('name') ?? '').trim(),
    color: String(data.get('color') ?? ''),
  };
  const categoryId = editingCategoryId;
  const wasEditing = categoryId !== null;
  setFormBusy(form, true, wasEditing ? SAVE_LABELS.save : 'Adding…');
  try {
    const result = await enqueue(() => (wasEditing ? api.updateCategory(categoryId, payload) : api.createCategory(payload)));
    state = result.state;
    closeModal();
    refreshView();
    toast(wasEditing ? `${payload.name} updated.` : `${payload.name} added as a category.`);
  } catch (error) {
    setFormBusy(form, false);
    showFormError(form, error.message);
  }
}

document.addEventListener('submit', (event) => {
  const form = event.target;
  if (!(form instanceof HTMLFormElement)) return;
  if (form.id === 'item-form') {
    event.preventDefault();
    submitItemForm(form);
  } else if (form.id === 'location-form') {
    event.preventDefault();
    submitLocationForm(form);
  } else if (form.id === 'category-form') {
    event.preventDefault();
    submitCategoryForm(form);
  }
});

// ------------------------------------------------------------------ export / import / copy
function triggerDownload(url) {
  const bridge = window.AndroidInventory;
  if (bridge && typeof bridge.download === 'function') {
    bridge.download(url);
    return;
  }
  const link = document.createElement('a');
  link.href = url;
  link.rel = 'noopener';
  document.body.appendChild(link);
  link.click();
  link.remove();
}

async function handleImportFile(input) {
  const file = input.files && input.files[0];
  if (!file) return;
  let payload = null;
  try {
    payload = JSON.parse(await file.text());
  } catch {
    toast('That file is not valid JSON, so it cannot be restored.', 'error');
    input.value = '';
    return;
  }
  input.value = '';
  if (!payload || typeof payload !== 'object'
      || !Array.isArray(payload.locations) || !Array.isArray(payload.categories) || !Array.isArray(payload.items)) {
    toast('That file does not look like a Home Inventory backup.', 'error');
    return;
  }
  const exported = payload.exported_at
    ? ` from ${esc(formatDate(String(payload.exported_at).slice(0, 10)))}`
    : '';
  askConfirm({
    eyebrow: 'Restore backup', title: 'Replace all current data?', iconName: 'upload', confirmLabel: 'Replace everything',
    message: `This will replace your current inventory with the backup${exported}: <strong>${pluralize(payload.items.length, 'item')}, ${pluralize(payload.locations.length, 'location')}, and ${pluralize(payload.categories.length, 'category', 'categories')}</strong>, plus its currency setting. Current data cannot be recovered unless you have another backup.`,
  }, async () => {
    try {
      const result = await enqueue(() => api.importData(payload));
      state = result.state;
      if (currentPage === 'inventory') {
        inventoryQuery = { ...DEFAULT_QUERY };
        replaceInventoryUrl();
      }
      refreshView();
      toast('Backup restored.');
    } catch (error) {
      toast(error.message, 'error');
    }
  });
}

/** Legacy copy path for browsers without the async Clipboard API (e.g. plain-HTTP LAN sessions). */
function fallbackCopy(text) {
  const area = document.createElement('textarea');
  area.value = text;
  area.setAttribute('readonly', '');
  area.style.position = 'fixed';
  area.style.opacity = '0';
  document.body.appendChild(area);
  area.select();
  let copied = false;
  try {
    copied = document.execCommand('copy');
  } catch {
    copied = false;
  }
  area.remove();
  return copied;
}

async function copyShoppingList() {
  const items = shoppingItems(state.items);
  if (!items.length) return;
  const lines = items.map((item, index) => `${index + 1}. ${item.name} — buy ${fmtQty(item.suggested_qty)} ${item.unit} (${placeText(item)})`);
  const text = `Home Inventory — Shopping list\n${lines.join('\n')}`;

  let copied = false;
  const bridge = window.AndroidInventory;
  if (bridge && typeof bridge.copyText === 'function') {
    try {
      copied = Boolean(bridge.copyText(text));
    } catch {
      copied = false;
    }
  }
  if (!copied && navigator.clipboard && window.isSecureContext) {
    try {
      await navigator.clipboard.writeText(text);
      copied = true;
    } catch {
      // Fall through to the legacy path and, if that fails too, the manual copy dialog.
    }
  }
  if (!copied) copied = fallbackCopy(text);
  if (copied) {
    toast('Shopping list copied to clipboard.');
    return;
  }

  openInfoModal({
    eyebrow: 'Shopping list', title: 'Copy the list manually', iconName: 'copy',
    message: `Clipboard access is blocked in this browser, so select the list below and copy it yourself.<textarea class="input copy-area" readonly rows="9" aria-label="Shopping list text">${esc(text)}</textarea>`,
    primaryLabel: 'Select text', primaryAttrs: 'data-action="select-copy-text"', secondaryLabel: 'Close',
  });
}

// ------------------------------------------------------------------ events
document.addEventListener('click', (event) => {
  const trigger = event.target.closest('[data-action]');
  if (!trigger) return;
  const action = trigger.dataset.action;
  const id = trigger.dataset.id ? Number(trigger.dataset.id) : null;

  switch (action) {
    case 'add-item':
      openItemModal();
      break;
    case 'scan-inventory':
      startCameraScan('lookup');
      break;
    case 'scan-barcode-field':
      startCameraScan('field');
      break;
    case 'scan-again':
      closeModal();
      startCameraScan('lookup');
      break;
    case 'scan-add-stock':
      addStockFromScan(id, trigger.dataset.code || '', trigger.dataset.format || '');
      break;
    case 'scan-edit-match': {
      const item = findItem(id);
      if (item) {
        closeModal();
        openItemModal(item);
      }
      break;
    }
    case 'toggle-inline-location':
      toggleInlineForm('location');
      break;
    case 'save-inline-location':
      createInlineEntry('location');
      break;
    case 'toggle-inline-category':
      toggleInlineForm('category');
      break;
    case 'save-inline-category':
      createInlineEntry('category');
      break;
    case 'edit-item': {
      const item = findItem(id);
      if (item) openItemModal(item);
      break;
    }
    case 'delete-item': {
      const item = findItem(id);
      if (item) confirmDeleteItem(item);
      break;
    }
    case 'inc-item':
      adjustItem(id, 1, `inc-${id}`);
      break;
    case 'dec-item':
      adjustItem(id, -1, `dec-${id}`);
      break;
    case 'quick-add':
      adjustItem(id, Number(trigger.dataset.qty) || 1, null, { announce: true });
      break;
    case 'buy-item':
      adjustItem(id, Number(trigger.dataset.qty) || 1, null, { announce: true, bought: true });
      break;
    case 'clear-filters':
      clearInventoryFilters();
      break;
    case 'open-search':
      openSearchModal();
      break;
    case 'search-open-item': {
      const item = findItem(id);
      if (item) {
        closeModal();
        openItemModal(item);
      }
      break;
    }
    case 'search-clear':
      resetSearchModal();
      break;
    case 'search-view-all':
      viewSearchInInventory();
      break;
    case 'search-add-item':
      closeModal();
      openItemModal();
      break;
    case 'add-location':
      openLocationModal();
      break;
    case 'edit-location': {
      const location = findLocation(id);
      if (location) openLocationModal(location);
      break;
    }
    case 'delete-location': {
      const location = findLocation(id);
      if (location) confirmDeleteLocation(location);
      break;
    }
    case 'add-category':
      openCategoryModal();
      break;
    case 'edit-category': {
      const category = findCategory(id);
      if (category) openCategoryModal(category);
      break;
    }
    case 'delete-category': {
      const category = findCategory(id);
      if (category) confirmDeleteCategory(category);
      break;
    }
    case 'close-modal':
      closeModal();
      break;
    case 'confirm-ok': {
      const actionToRun = pendingConfirm;
      closeModal();
      if (actionToRun) actionToRun();
      break;
    }
    case 'info-view-items': {
      const locationId = trigger.dataset.location;
      closeModal();
      window.location.hash = `#/inventory?location=${locationId}`;
      break;
    }
    case 'export-csv':
      triggerDownload('/api/export.csv');
      toast('Preparing your CSV download…');
      break;
    case 'export-json':
      triggerDownload('/api/export');
      toast('Preparing your backup download…');
      break;
    case 'import-json':
      fileInput.value = '';
      fileInput.click();
      break;
    case 'load-sample':
      confirmLoadSample();
      break;
    case 'copy-shopping':
      copyShoppingList();
      break;
    case 'select-copy-text': {
      const area = modal.querySelector('.copy-area');
      if (area) {
        area.focus();
        area.select();
      }
      break;
    }
    case 'retry-load':
      window.location.reload();
      break;
    default:
      break;
  }
});

document.addEventListener('input', (event) => {
  const target = event.target;
  if (!(target instanceof HTMLElement)) return;
  if (target.id === 'inv-search' && currentPage === 'inventory') {
    updateInventoryFromControls();
  } else if (target.id === 'search-input' && modal.open && modal.classList.contains('search')) {
    updateSearchFromControls();
  }
});

document.addEventListener('keydown', (event) => {
  const inSearch = modal.open && modal.classList.contains('search');
  if ((event.ctrlKey || event.metaKey) && !event.altKey && event.key.toLowerCase() === 'k') {
    event.preventDefault();
    if (inSearch) {
      document.getElementById('search-input')?.focus();
    } else if (!modal.open) {
      openSearchModal();
    }
    return;
  }
  if (event.key === '/' && !event.ctrlKey && !event.metaKey && !event.altKey
      && !modal.open && !isTypingTarget(event.target)) {
    event.preventDefault();
    openSearchModal();
    return;
  }
  if (inSearch) {
    if (event.key === 'Escape') {
      event.preventDefault();
      event.stopImmediatePropagation();
      closeModal();
      return;
    }
    if (event.target instanceof HTMLElement && event.target.id === 'search-input') {
      if (event.key === 'ArrowDown') {
        event.preventDefault();
        moveSearchSelection(1);
        return;
      }
      if (event.key === 'ArrowUp') {
        event.preventDefault();
        moveSearchSelection(-1);
        return;
      }
      if (event.key === 'Enter') {
        event.preventDefault();
        openActiveSearchResult();
        return;
      }
    }
  }
  if (event.key === 'Escape') {
    const openForm = modal.querySelector('.inline-add:not([hidden])');
    if (openForm) {
      // Intercept before the dialog's native Escape handling (capture phase).
      event.preventDefault();
      event.stopImmediatePropagation();
      const kind = openForm.id === INLINE_FORMS.category.formId ? 'category' : 'location';
      toggleInlineForm(kind, false);
    }
    return;
  }
  if (event.key === 'Enter' && event.target instanceof HTMLElement) {
    const kind = Object.keys(INLINE_FORMS).find((key) => INLINE_FORMS[key].inputId === event.target.id);
    if (kind) {
      event.preventDefault();
      createInlineEntry(kind);
    }
  }
}, true);

document.addEventListener('change', (event) => {
  const target = event.target;
  if (!(target instanceof HTMLElement)) return;
  if (['search-location', 'search-category', 'search-status', 'search-sort'].includes(target.id)) {
    updateSearchFromControls();
  } else if (['inv-location', 'inv-category', 'inv-status', 'inv-sort'].includes(target.id)) {
    updateInventoryFromControls();
  } else if (target.id === 'currency-select') {
    changeCurrency(target);
  } else if (target === fileInput) {
    handleImportFile(fileInput);
  }
});

// ------------------------------------------------------------------ boot
async function boot() {
  try {
    const result = await api.getState();
    state = result.state;
    handleRoute();
  } catch (error) {
    appEl.innerHTML = views.bootErrorView(error.message);
    document.title = 'Home Inventory';
  }
}

mountIcons();
boot();

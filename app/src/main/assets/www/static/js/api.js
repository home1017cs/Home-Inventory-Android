// Thin wrapper around the Home Inventory storage API.
// On Android the API is handled locally in SQLite through the native bridge;
// the fetch fallback keeps the same frontend usable in a regular browser.

function parseJson(text) {
  if (text === null || text === undefined || text === '') return null;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

async function request(path, { method = 'GET', body } = {}) {
  const bridge = window.AndroidInventory;
  if (bridge && typeof bridge.request === 'function') {
    let raw;
    try {
      raw = bridge.request(method, path, body === undefined ? null : JSON.stringify(body));
    } catch {
      throw new Error('Could not read your inventory. Please try again.');
    }
    const envelope = parseJson(raw);
    if (!envelope || typeof envelope.status !== 'number') {
      throw new Error('Could not read your inventory. Please try again.');
    }
    const data = parseJson(envelope.body);
    if (envelope.status < 200 || envelope.status >= 300) {
      throw new Error((data && data.error) || `Request failed (${envelope.status}).`);
    }
    return data;
  }

  const options = { method, headers: { Accept: 'application/json' } };
  if (body !== undefined) {
    options.headers['Content-Type'] = 'application/json';
    options.body = JSON.stringify(body);
  }
  let response;
  try {
    response = await fetch(path, options);
  } catch {
    throw new Error('Could not reach the Home Inventory server. Is it still running?');
  }
  let data = null;
  try {
    data = await response.json();
  } catch {
    // Non-JSON response; handled below.
  }
  if (!response.ok) {
    throw new Error((data && data.error) || `Request failed (${response.status}).`);
  }
  return data;
}

export const api = {
  getState: () => request('/api/state'),
  createItem: (payload) => request('/api/items', { method: 'POST', body: payload }),
  updateItem: (id, payload) => request(`/api/items/${id}`, { method: 'PATCH', body: payload }),
  deleteItem: (id) => request(`/api/items/${id}`, { method: 'DELETE' }),
  adjustItem: (id, delta) => request(`/api/items/${id}/adjust`, { method: 'POST', body: { delta } }),
  createLocation: (payload) => request('/api/locations', { method: 'POST', body: payload }),
  updateLocation: (id, payload) => request(`/api/locations/${id}`, { method: 'PATCH', body: payload }),
  deleteLocation: (id) => request(`/api/locations/${id}`, { method: 'DELETE' }),
  createCategory: (payload) => request('/api/categories', { method: 'POST', body: payload }),
  updateCategory: (id, payload) => request(`/api/categories/${id}`, { method: 'PATCH', body: payload }),
  deleteCategory: (id) => request(`/api/categories/${id}`, { method: 'DELETE' }),
  updateSettings: (payload) => request('/api/settings', { method: 'PATCH', body: payload }),
  importData: (payload) => request('/api/import', { method: 'POST', body: payload }),
  loadSample: () => request('/api/sample', { method: 'POST' }),
};

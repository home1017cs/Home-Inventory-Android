package com.homeinventory.app.core;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Local JSON API mirroring the original Home Inventory HTTP server. */
public class InventoryApi {
    private static final Pattern DIGITS_RE = Pattern.compile("^[0-9]+$");
    private final InventoryStore store;

    public InventoryApi(InventoryStore store) {
        this.store = store;
    }

    public InventoryStore getStore() {
        return store;
    }

    public synchronized ApiResponse handle(String method, String rawPath, String rawBody) {
        try {
            return dispatch(method == null ? "GET" : method.toUpperCase(Locale.ROOT), rawPath, rawBody);
        } catch (InventoryException exc) {
            return errorResponse(exc.status, exc.getMessage());
        } catch (Exception exc) {
            exc.printStackTrace();
            return errorResponse(500, "Something went wrong on the server.");
        }
    }

    private static ApiResponse errorResponse(int status, String message) {
        try {
            return json(status, new JSONObject().put("error", message));
        } catch (Exception exc) {
            throw new RuntimeException(exc);
        }
    }

    private static ApiResponse json(int status, JSONObject payload) {
        return new ApiResponse(status, "application/json; charset=utf-8",
                payload.toString().getBytes(StandardCharsets.UTF_8), null);
    }

    private static ApiResponse stateResponse(InventoryStore store, int status) throws Exception {
        return json(status, new JSONObject().put("state", store.getState()));
    }

    private static List<String> routeParts(String rawPath) {
        List<String> parts = new ArrayList<>();
        if (rawPath == null) return parts;
        int queryIndex = rawPath.indexOf('?');
        String path = queryIndex >= 0 ? rawPath.substring(0, queryIndex) : rawPath;
        for (String raw : path.split("/")) {
            if (raw.isEmpty()) continue;
            try {
                parts.add(URLDecoder.decode(raw, "UTF-8"));
            } catch (UnsupportedEncodingException exc) {
                parts.add(raw);
            }
        }
        return parts;
    }

    private static long intId(String raw, String label) {
        if (raw == null || !DIGITS_RE.matcher(raw).matches()) {
            throw InventoryException.notFound(label + " not found.");
        }
        try {
            long value = Long.parseLong(raw);
            if (value < 0) throw InventoryException.notFound(label + " not found.");
            return value;
        } catch (NumberFormatException exc) {
            throw InventoryException.notFound(label + " not found.");
        }
    }

    private static Object readJson(String rawBody) throws Exception {
        if (rawBody == null) {
            throw InventoryException.validation("Request body is required.");
        }
        if (rawBody.isEmpty()) {
            throw InventoryException.validation("Request body is empty.");
        }
        try {
            JSONTokener tokener = new JSONTokener(rawBody);
            Object value = tokener.nextValue();
            if (tokener.nextClean() != 0) {
                throw InventoryException.validation("Request body must be valid JSON.");
            }
            return value;
        } catch (InventoryException exc) {
            throw exc;
        } catch (Exception exc) {
            throw InventoryException.validation("Request body must be valid JSON.");
        }
    }

    private static JSONObject readObject(String rawBody) throws Exception {
        Object value = readJson(rawBody);
        if (!(value instanceof JSONObject)) {
            throw InventoryException.validation("Request body must be a JSON object.");
        }
        return (JSONObject) value;
    }

    private ApiResponse dispatch(String method, String rawPath, String rawBody) throws Exception {
        List<String> parts = routeParts(rawPath);
        if (parts.isEmpty() || !"api".equals(parts.get(0))) {
            throw InventoryException.notFound("Endpoint not found.");
        }
        List<String> route = parts.subList(1, parts.size());

        switch (method) {
            case "GET":
            case "HEAD":
                return dispatchGet(route);
            case "POST":
                return dispatchPost(route, rawBody);
            case "PATCH":
                return dispatchPatch(route, rawBody);
            case "DELETE":
                return dispatchDelete(route);
            default:
                throw InventoryException.notFound("Endpoint not found.");
        }
    }

    private ApiResponse dispatchGet(List<String> route) throws Exception {
        if (route.equals(List.of("health"))) {
            JSONObject payload = new JSONObject();
            payload.put("ok", true);
            payload.put("app", InventoryStore.APP_NAME);
            payload.put("version", InventoryStore.APP_VERSION);
            return json(200, payload);
        }
        if (route.equals(List.of("state"))) {
            return stateResponse(store, 200);
        }
        if (route.equals(List.of("export"))) {
            String body = store.exportData().toString(2);
            String filename = "home-inventory-backup-" + LocalDate.now() + ".json";
            return new ApiResponse(200, "application/json; charset=utf-8",
                    body.getBytes(StandardCharsets.UTF_8), filename);
        }
        if (route.equals(List.of("export.csv"))) {
            String body = store.exportCsv();
            String filename = "home-inventory-" + LocalDate.now() + ".csv";
            return new ApiResponse(200, "text/csv; charset=utf-8",
                    body.getBytes(StandardCharsets.UTF_8), filename);
        }
        throw InventoryException.notFound("Endpoint not found.");
    }

    private ApiResponse dispatchPost(List<String> route, String rawBody) throws Exception {
        if (route.equals(List.of("items"))) {
            store.createItem(readJson(rawBody));
            return stateResponse(store, 201);
        }
        if (route.size() == 3 && "items".equals(route.get(0)) && "adjust".equals(route.get(2))) {
            long itemId = intId(route.get(1), "Item");
            JSONObject body = readObject(rawBody);
            Object delta = body.has("delta") ? body.get("delta") : null;
            if (delta == JSONObject.NULL) delta = null;
            store.adjustItem(itemId, delta);
            return stateResponse(store, 200);
        }
        if (route.equals(List.of("locations"))) {
            store.createLocation(readJson(rawBody));
            return stateResponse(store, 201);
        }
        if (route.equals(List.of("categories"))) {
            store.createCategory(readJson(rawBody));
            return stateResponse(store, 201);
        }
        if (route.equals(List.of("import"))) {
            store.importData(readJson(rawBody));
            return stateResponse(store, 200);
        }
        if (route.equals(List.of("sample"))) {
            store.loadSampleData();
            return stateResponse(store, 201);
        }
        throw InventoryException.notFound("Endpoint not found.");
    }

    private static void requireObject(Object value) {
        if (!(value instanceof JSONObject)) {
            throw InventoryException.validation("Request body must be a JSON object.");
        }
    }

    private ApiResponse dispatchPatch(List<String> route, String rawBody) throws Exception {
        if (route.equals(List.of("settings"))) {
            JSONObject body = readObject(rawBody);
            store.updateSettings(body);
            return stateResponse(store, 200);
        }
        if (route.size() != 2) {
            throw InventoryException.notFound("Endpoint not found.");
        }
        Object body = readJson(rawBody);
        requireObject(body);
        String collection = route.get(0);
        String rawId = route.get(1);
        switch (collection) {
            case "items":
                store.updateItem(intId(rawId, "Item"), body);
                return stateResponse(store, 200);
            case "locations":
                store.updateLocation(intId(rawId, "Location"), body);
                return stateResponse(store, 200);
            case "categories":
                store.updateCategory(intId(rawId, "Category"), body);
                return stateResponse(store, 200);
            default:
                throw InventoryException.notFound("Endpoint not found.");
        }
    }

    private ApiResponse dispatchDelete(List<String> route) throws Exception {
        if (route.size() != 2) {
            throw InventoryException.notFound("Endpoint not found.");
        }
        String collection = route.get(0);
        String rawId = route.get(1);
        switch (collection) {
            case "items":
                store.deleteItem(intId(rawId, "Item"));
                return stateResponse(store, 200);
            case "locations":
                store.deleteLocation(intId(rawId, "Location"));
                return stateResponse(store, 200);
            case "categories": {
                int affected = store.deleteCategory(intId(rawId, "Category"));
                JSONObject payload = new JSONObject();
                payload.put("state", store.getState());
                payload.put("affected_items", affected);
                return json(200, payload);
            }
            default:
                throw InventoryException.notFound("Endpoint not found.");
        }
    }
}

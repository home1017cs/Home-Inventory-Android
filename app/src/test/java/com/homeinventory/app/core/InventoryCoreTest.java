package com.homeinventory.app.core;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** JVM tests for the Android app's SQLite core, mirroring the Python suite. */
public class InventoryCoreTest {
    private Path tempDir;
    private Path dbPath;
    private JdbcSqlDb db;
    private InventoryStore store;

    @Before
    public void setUp() throws Exception {
        tempDir = Files.createTempDirectory("hi-core-test");
        dbPath = tempDir.resolve("test.db");
        db = new JdbcSqlDb(dbPath.toString());
        store = new InventoryStore(db);
    }

    @After
    public void tearDown() throws Exception {
        try {
            if (db != null) db.close();
        } finally {
            if (tempDir != null) {
                try (Stream<Path> paths = Files.walk(tempDir)) {
                    paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception ignored) {
                        }
                    });
                }
            }
        }
    }

    private static JSONObject obj(Object... pairs) throws Exception {
        JSONObject object = new JSONObject();
        for (int index = 0; index < pairs.length; index += 2) {
            object.put((String) pairs[index], pairs[index + 1]);
        }
        return object;
    }

    private JSONObject item(Object... pairs) throws Exception {
        return store.createItem(obj(pairs));
    }

    private interface Action {
        void run() throws Exception;
    }

    private static String error(Action runnable, int status) throws Exception {
        try {
            runnable.run();
            fail("Expected InventoryException");
            return null;
        } catch (InventoryException exc) {
            assertEquals(exc.getMessage(), status, exc.status);
            return exc.getMessage();
        }
    }

    private static JSONObject itemNamed(JSONObject state, String name) throws Exception {
        JSONArray items = state.getJSONArray("items");
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.getJSONObject(index);
            if (name.equals(item.getString("name"))) return item;
        }
        fail("Item not found: " + name);
        return null;
    }

    private static List<String> names(JSONArray items) throws Exception {
        List<String> names = new ArrayList<>();
        for (int index = 0; index < items.length(); index++) {
            names.add(items.getJSONObject(index).getString("name"));
        }
        return names;
    }

    // ================================================================ seeding
    @Test
    public void seedingAndReopen() throws Exception {
        JSONObject state = store.getState();
        assertEquals("Home Inventory", state.getString("app"));
        assertEquals("0.1.0", state.getString("app_version"));
        assertEquals(1, state.getInt("version"));
        assertEquals("USD", state.getString("currency"));
        assertEquals(30, state.getInt("expiring_window_days"));
        List<String> locNames = new ArrayList<>();
        for (int i = 0; i < state.getJSONArray("locations").length(); i++) {
            locNames.add(state.getJSONArray("locations").getJSONObject(i).getString("name"));
        }
        assertEquals(Arrays.asList("Home", "Kitchen", "Garage"), locNames);
        assertEquals(10, state.getJSONArray("categories").length());
        assertEquals(0, state.getJSONArray("items").length());
        JSONObject summary = state.getJSONObject("summary");
        assertEquals(0, summary.getInt("total_items"));
        assertEquals(0.0, summary.getDouble("total_value"), 0.001);
        assertEquals(3, summary.getJSONArray("by_location").length());
        assertEquals(10, summary.getJSONArray("by_category").length());
        JSONObject uncat = summary.getJSONObject("uncategorized");
        assertEquals(0, uncat.getInt("item_count"));
        assertEquals(0.0, uncat.getDouble("total_value"), 0.001);
        assertEquals(0, uncat.getInt("needs_attention"));

        item("name", "Keep me", "location_id", 1);
        db.close();
        db = new JdbcSqlDb(dbPath.toString());
        InventoryStore reopened = new InventoryStore(db);
        state = reopened.getState();
        assertEquals(3, state.getJSONArray("locations").length());
        assertEquals(10, state.getJSONArray("categories").length());
        assertEquals(1, state.getJSONArray("items").length());
    }

    // ================================================================ items
    @Test
    public void createItemEnrichesAndDefaults() throws Exception {
        LocalDate today = LocalDate.now();
        JSONObject created = store.createItem(obj(
                "name", "  Dish soap  ",
                "location_id", 2,
                "category_id", 2,
                "quantity", 2,
                "min_quantity", 3,
                "price", 2.5,
                "unit", "  ",
                "expiry_date", today.plusDays(5).toString()));
        assertEquals("Dish soap", created.getString("name"));
        assertEquals("pcs", created.getString("unit"));
        assertEquals("", created.getString("description"));
        assertEquals("low", created.getString("stock_status"));
        assertEquals(1, created.getInt("suggested_qty"));
        assertEquals(5.0, created.getDouble("value"), 0.001);
        assertEquals("expiring", created.getString("expiry_status"));
        assertEquals(5, created.getInt("days_to_expiry"));
        assertTrue(created.getBoolean("needs_attention"));
        assertEquals("Cleaning", created.getString("category_name"));
        assertEquals("Kitchen", created.getString("location_name"));
        assertNotNull(created.getString("created_at"));
        assertEquals(created.getString("created_at"), created.getString("updated_at"));
    }

    @Test
    public void stockStatusBoundaries() throws Exception {
        Object[][] cases = {
                {0, 0, "out", 1},
                {0, 4, "out", 4},
                {5, 5, "ok", 0},
                {4, 5, "low", 1},
                {0.5, 2, "low", 2},
                {1.2, 2, "low", 1},
                {10, 0, "ok", 0},
        };
        for (int index = 0; index < cases.length; index++) {
            Object[] c = cases[index];
            JSONObject created = item("name", "Case " + index, "location_id", 1,
                    "quantity", c[0], "min_quantity", c[1]);
            assertEquals("status for " + c[0] + "/" + c[1], c[2], created.getString("stock_status"));
            assertEquals("suggested for " + c[0] + "/" + c[1], c[3], created.getInt("suggested_qty"));
            assertEquals(Arrays.asList("low", "out").contains(c[2]), created.getBoolean("needs_attention"));
        }
    }

    @Test
    public void expiryStatusBoundaries() throws Exception {
        LocalDate today = LocalDate.now();
        Object[][] cases = {
                {null, "none", null, false},
                {today.minusDays(1).toString(), "expired", -1, true},
                {today.toString(), "expiring", 0, true},
                {today.plusDays(30).toString(), "expiring", 30, true},
                {today.plusDays(31).toString(), "fresh", 31, false},
        };
        for (int index = 0; index < cases.length; index++) {
            Object[] c = cases[index];
            JSONObject created = item("name", "Expiry " + index, "location_id", 1,
                    "expiry_date", c[0] == null ? JSONObject.NULL : c[0]);
            assertEquals(c[1], created.getString("expiry_status"));
            if (c[2] == null) {
                assertTrue(created.isNull("days_to_expiry"));
            } else {
                assertEquals(c[2], created.getInt("days_to_expiry"));
            }
            assertEquals(c[3], created.getBoolean("needs_attention"));
        }
    }

    @Test
    public void valueIsNullWithoutPrice() throws Exception {
        JSONObject created = item("name", "Unpriced", "location_id", 1, "quantity", 3);
        assertTrue(created.isNull("price"));
        assertTrue(created.isNull("value"));
        JSONObject summary = store.getState().getJSONObject("summary");
        assertEquals(1, summary.getInt("total_items"));
        assertEquals(3.0, summary.getDouble("total_units"), 0.001);
        assertEquals(0.0, summary.getDouble("total_value"), 0.001);
        assertEquals(0, summary.getInt("valued_items"));
    }

    @Test
    public void summaryCountsAndGrouping() throws Exception {
        LocalDate today = LocalDate.now();
        item("name", "Rice", "location_id", 2, "category_id", 1, "quantity", 2, "min_quantity", 1, "price", 2.0);
        item("name", "Soap", "location_id", 2, "category_id", 2, "quantity", 1, "min_quantity", 2, "price", 3.0);
        item("name", "Oil", "location_id", 2, "category_id", 1, "quantity", 0, "min_quantity", 2, "price", 12.5);
        item("name", "Mystery", "location_id", 1, "category_id", JSONObject.NULL, "quantity", 4,
                "price", 1.25, "expiry_date", today.plusDays(2).toString());
        JSONObject summary = store.getState(today).getJSONObject("summary");
        assertEquals(4, summary.getInt("total_items"));
        assertEquals(7.0, summary.getDouble("total_units"), 0.001);
        assertEquals(12.0, summary.getDouble("total_value"), 0.001);
        assertEquals(4, summary.getInt("valued_items"));
        assertEquals(1, summary.getInt("low_stock"));
        assertEquals(1, summary.getInt("out_of_stock"));
        assertEquals(2, summary.getInt("low_or_out"));
        assertEquals(1, summary.getInt("expiring"));
        assertEquals(0, summary.getInt("expired"));
        assertEquals(3, summary.getInt("needs_attention"));

        JSONArray byLoc = summary.getJSONArray("by_location");
        JSONObject kitchen = byLoc.getJSONObject(1);
        assertEquals("Kitchen", kitchen.getString("name"));
        assertEquals(3, kitchen.getInt("item_count"));
        assertEquals(3.0, kitchen.getDouble("total_units"), 0.001);
        assertEquals(7.0, kitchen.getDouble("total_value"), 0.001);
        assertEquals(2, kitchen.getInt("low_or_out"));
        assertEquals(2, kitchen.getInt("needs_attention"));
        JSONObject home = byLoc.getJSONObject(0);
        assertEquals("Home", home.getString("name"));
        assertEquals(1, home.getInt("item_count"));
        assertEquals(5.0, home.getDouble("total_value"), 0.001);
        assertEquals(1, home.getInt("needs_attention"));
        JSONObject garage = byLoc.getJSONObject(2);
        assertEquals("Garage", garage.getString("name"));
        assertEquals(0, garage.getInt("item_count"));
        assertEquals(0.0, garage.getDouble("total_value"), 0.001);

        JSONArray byCat = summary.getJSONArray("by_category");
        JSONObject food = byCat.getJSONObject(0);
        assertEquals("Food & Drinks", food.getString("name"));
        assertEquals(2, food.getInt("item_count"));
        assertEquals(4.0, food.getDouble("total_value"), 0.001);
        JSONObject cleaning = byCat.getJSONObject(1);
        assertEquals("Cleaning", cleaning.getString("name"));
        assertEquals(1, cleaning.getInt("item_count"));
        assertEquals(1, cleaning.getInt("needs_attention"));
        JSONObject uncat = summary.getJSONObject("uncategorized");
        assertEquals(1, uncat.getInt("item_count"));
        assertEquals(5.0, uncat.getDouble("total_value"), 0.001);
        assertEquals(1, uncat.getInt("needs_attention"));
    }

    @Test
    public void updateMergeClearAndDelete() throws Exception {
        JSONObject created = item("name", "Batteries", "location_id", 1, "brand", "Duracell",
                "quantity", 4, "min_quantity", 2, "price", 0.6);
        long id = created.getLong("id");
        JSONObject updated = store.updateItem(id, obj(
                "quantity", 1, "bogus", "ignored", "id", 999, "value", 12345));
        assertEquals(id, updated.getLong("id"));
        assertEquals("Batteries", updated.getString("name"));
        assertEquals("Duracell", updated.getString("brand"));
        assertEquals(1.0, updated.getDouble("quantity"), 0.001);
        assertEquals("low", updated.getString("stock_status"));
        assertEquals(0.6, updated.getDouble("value"), 0.001);
        assertEquals("Batteries", store.getState().getJSONArray("items").getJSONObject(0).getString("name"));

        JSONObject coffee = item("name", "Coffee", "location_id", 1, "category_id", 1,
                "price", 7.25, "expiry_date", "2027-01-01");
        JSONObject cleared = store.updateItem(coffee.getLong("id"),
                obj("category_id", JSONObject.NULL, "price", JSONObject.NULL, "expiry_date", JSONObject.NULL));
        assertTrue(cleared.isNull("category_id"));
        assertTrue(cleared.isNull("price"));
        assertTrue(cleared.isNull("value"));
        assertTrue(cleared.isNull("expiry_date"));
        assertEquals("none", cleared.getString("expiry_status"));

        store.deleteItem(coffee.getLong("id"));
        assertEquals(1, store.getState().getJSONArray("items").length());
        error(() -> store.deleteItem(coffee.getLong("id")), 404);
        error(() -> store.updateItem(coffee.getLong("id"), obj("name", "Nope")), 404);
    }

    @Test
    public void adjustItemClampsAndValidates() throws Exception {
        JSONObject created = item("name", "Paper towels", "location_id", 1, "quantity", 2, "min_quantity", 1);
        long id = created.getLong("id");
        JSONObject adjusted = store.adjustItem(id, -5);
        assertEquals(0.0, adjusted.getDouble("quantity"), 0.001);
        assertEquals("out", adjusted.getString("stock_status"));
        assertEquals(1.5, store.adjustItem(id, 1.5).getDouble("quantity"), 0.001);
        assertEquals(4.0, store.adjustItem(id, 2.5).getDouble("quantity"), 0.001);
        for (Object bad : new Object[]{0, "abc", null, true, new JSONArray().put(1)}) {
            error(() -> store.adjustItem(id, bad), 400);
        }
        error(() -> store.adjustItem(9999, 1), 404);
        assertEquals(4.0, store.getState().getJSONArray("items").getJSONObject(0).getDouble("quantity"), 0.001);
    }

    @Test
    public void itemValidationErrors() throws Exception {
        Object[][] badPayloads = {
                {obj("location_id", 1), "Item name is required."},
                {obj("name", "   ", "location_id", 1), "Item name is required."},
                {obj("name", "x".repeat(121), "location_id", 1), "Item name must be 120 characters or fewer."},
                {obj("name", "Soap"), "Location is required."},
                {obj("name", "Soap", "location_id", 999), "Choose a valid location."},
                {obj("name", "Soap", "location_id", 1, "category_id", 999), "Choose a valid category."},
                {obj("name", "Soap", "location_id", 1, "quantity", -1), "Quantity cannot be less than 0."},
                {obj("name", "Soap", "location_id", 1, "min_quantity", -1), "Minimum stock cannot be less than 0."},
                {obj("name", "Soap", "location_id", 1, "price", -0.5), "Unit price cannot be less than 0."},
                {obj("name", "Soap", "location_id", 1, "quantity", "many"), "Quantity must be a number."},
                {obj("name", "Soap", "location_id", 1, "quantity", true), "Quantity must be a number."},
                {obj("name", "Soap", "location_id", 1, "quantity", "Infinity"), "Quantity must be a number."},
                {obj("name", "Soap", "location_id", 1, "expiry_date", "20/06/2026"),
                        "Expiry date must use the YYYY-MM-DD format."},
                {obj("name", "Soap", "location_id", 1, "expiry_date", "2026-02-30"),
                        "Expiry date is not a real calendar date."},
                {obj("name", 42, "location_id", 1), "Item name must be text."},
        };
        for (Object[] row : badPayloads) {
            String message = error(() -> store.createItem(row[0]), 400);
            assertEquals(row[1], message);
        }
        for (Object bad : new Object[]{null, new JSONArray(), "nope"}) {
            error(() -> store.createItem(bad), 400);
        }
        assertEquals(0, store.getState().getJSONArray("items").length());
    }

    // ================================================================ locations & categories
    @Test
    public void locationCrudAndValidation() throws Exception {
        JSONObject created = store.createLocation(obj(
                "name", " Attic ", "description", "Boxes and seasonal gear", "icon", "storage", "color", "#3f74b8"));
        assertEquals("Attic", created.getString("name"));
        assertEquals("#3F74B8", created.getString("color"));
        assertEquals("storage", created.getString("icon"));
        JSONObject updated = store.updateLocation(created.getLong("id"), obj("name", "Loft", "color", "#c96a3b"));
        assertEquals("Loft", updated.getString("name"));
        assertEquals("storage", updated.getString("icon"));
        assertEquals("Boxes and seasonal gear", updated.getString("description"));
        store.deleteLocation(created.getLong("id"));
        error(() -> store.updateLocation(created.getLong("id"), obj("name", "Nope")), 404);
        error(() -> store.deleteLocation(created.getLong("id")), 404);
        assertEquals("Location name is required.", error(() -> store.createLocation(obj("name", "")), 400));
        assertEquals("Choose one of the available location icons.",
                error(() -> store.createLocation(obj("name", "Den", "icon", "rocket")), 400));
        assertEquals("Location colour must be a hex colour such as #2F7D62.",
                error(() -> store.createLocation(obj("name", "Den", "color", "green")), 400));

        store.createLocation(obj("name", "Attic"));
        error(() -> store.createLocation(obj("name", " attic ")), 409);
        error(() -> store.updateLocation(2, obj("name", "ATTIC")), 409);
    }

    @Test
    public void locationInUseCannotBeDeleted() throws Exception {
        JSONObject created = item("name", "Drill", "location_id", 3);
        String message = error(() -> store.deleteLocation(3), 409);
        assertTrue(message.contains("1 item"));
        assertTrue(names(store.getState().getJSONArray("locations")).contains("Garage"));
        store.deleteItem(created.getLong("id"));
        store.deleteLocation(3);
        assertFalse(names(store.getState().getJSONArray("locations")).contains("Garage"));
    }

    @Test
    public void categoryCrudAndDeleteUncategorises() throws Exception {
        JSONObject created = store.createCategory(obj("name", "Spices", "color", "#d9a036"));
        assertEquals("Spices", created.getString("name"));
        assertEquals("#D9A036", created.getString("color"));
        JSONObject updated = store.updateCategory(created.getLong("id"), obj("name", "Herbs & Spices"));
        assertEquals("Herbs & Spices", updated.getString("name"));
        assertEquals("#D9A036", updated.getString("color"));
        error(() -> store.createCategory(obj("name", "cleaning")), 409);
        error(() -> store.updateCategory(created.getLong("id"), obj("name", "Food & Drinks")), 409);
        error(() -> store.updateCategory(9999, obj("name", "Nope")), 404);
        error(() -> store.deleteCategory(9999), 404);
        error(() -> store.createCategory(obj("name", "Bad", "color", "red")), 400);

        item("name", "Cumin", "location_id", 1, "category_id", created.getLong("id"), "price", 3.0);
        item("name", "Salt", "location_id", 1, "category_id", created.getLong("id"), "price", 1.0);
        item("name", "Unrelated", "location_id", 1, "category_id", 1, "price", 2.0);
        int affected = store.deleteCategory(created.getLong("id"));
        assertEquals(2, affected);
        JSONObject state = store.getState();
        assertFalse(names(state.getJSONArray("categories")).contains("Herbs & Spices"));
        assertTrue(itemNamed(state, "Cumin").isNull("category_id"));
        assertTrue(itemNamed(state, "Cumin").isNull("category_name"));
        assertEquals(1, itemNamed(state, "Unrelated").getLong("category_id"));
        assertEquals(2, state.getJSONObject("summary").getJSONObject("uncategorized").getInt("item_count"));
        assertEquals(4.0, state.getJSONObject("summary").getJSONObject("uncategorized").getDouble("total_value"), 0.001);
        assertEquals(1, store.deleteCategory(1));
        assertEquals(0, store.deleteCategory(10));
    }

    // ================================================================ settings & backup
    @Test
    public void settings() throws Exception {
        store.updateSettings(obj("currency", "eur"));
        assertEquals("EUR", store.getState().getString("currency"));
        for (Object bad : new Object[]{obj(), obj("currency", "XYZ"), obj("currency", JSONObject.NULL), obj("currency", 5)}) {
            error(() -> store.updateSettings(bad), 400);
        }
        error(() -> store.updateSettings("EUR"), 400);
        assertEquals("EUR", store.getState().getString("currency"));
    }

    @Test
    public void exportImportRoundtrip() throws Exception {
        item("name", "Rice", "location_id", 2, "category_id", 1, "quantity", 2, "price", 1.8, "spot", "Pantry");
        item("name", "Mystery", "location_id", 1, "category_id", JSONObject.NULL, "quantity", 4);
        store.updateSettings(obj("currency", "EUR"));
        JSONObject backup = store.exportData();
        assertEquals("Home Inventory", backup.getString("app"));
        assertEquals("EUR", backup.getJSONObject("settings").getString("currency"));
        assertEquals(2, backup.getJSONArray("items").length());
        assertFalse(backup.getJSONArray("items").getJSONObject(0).has("stock_status"));

        store.createLocation(obj("name", "Attic"));
        store.createCategory(obj("name", "Spices"));
        item("name", "Temporary", "location_id", 2);
        store.deleteItem(1);
        store.updateSettings(obj("currency", "INR"));

        store.importData(new JSONObject(backup.toString()));
        JSONObject state = store.getState();
        assertEquals("EUR", state.getString("currency"));
        assertEquals(Arrays.asList("Home", "Kitchen", "Garage"), names(state.getJSONArray("locations")));
        assertEquals(10, state.getJSONArray("categories").length());
        List<String> itemNames = names(state.getJSONArray("items"));
        itemNames.sort(String::compareTo);
        assertEquals(Arrays.asList("Mystery", "Rice"), itemNames);
        JSONObject rice = itemNamed(state, "Rice");
        assertEquals(2, rice.getLong("location_id"));
        assertEquals(1, rice.getLong("category_id"));
        assertEquals("Pantry", rice.getString("spot"));
        assertEquals(3.6, rice.getDouble("value"), 0.001);
        JSONObject fresh = item("name", "After restore", "location_id", 1);
        assertTrue(fresh.getLong("id") > 2);
        assertEquals(3, store.getState().getJSONArray("items").length());
    }

    @Test
    public void importMinimalBackup() throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("locations", new JSONArray().put(obj("id", 7, "name", "Cabin")));
        payload.put("categories", new JSONArray().put(obj("id", 3, "name", "Gear")));
        payload.put("items", new JSONArray().put(obj("id", 11, "name", "Lantern",
                "location_id", 7, "category_id", 3, "quantity", 2)));
        store.importData(payload);
        JSONObject state = store.getState();
        assertEquals(Arrays.asList("Cabin"), names(state.getJSONArray("locations")));
        assertEquals("home", state.getJSONArray("locations").getJSONObject(0).getString("icon"));
        assertEquals(Arrays.asList("Gear"), names(state.getJSONArray("categories")));
        JSONObject created = state.getJSONArray("items").getJSONObject(0);
        assertEquals(11, created.getLong("id"));
        assertEquals("Cabin", created.getString("location_name"));
        assertEquals("Gear", created.getString("category_name"));
        assertEquals("USD", state.getString("currency"));
    }

    @Test
    public void invalidBackupsLeaveDataUntouched() throws Exception {
        item("name", "Keep me", "location_id", 1, "price", 5.0);
        store.updateSettings(obj("currency", "GBP"));
        JSONObject before = store.getState();
        JSONObject validLocation = obj("id", 1, "name", "Home");
        JSONObject validCategory = obj("id", 1, "name", "Food");
        JSONObject validItem = obj("id", 1, "name", "Thing", "location_id", 1);

        List<Object> badPayloads = new ArrayList<>();
        badPayloads.add("not a dict");
        badPayloads.add(obj());
        badPayloads.add(obj("locations", new JSONArray(), "categories", new JSONArray()));
        badPayloads.add(obj("locations", "nope", "categories", new JSONArray(), "items", new JSONArray()));
        badPayloads.add(obj("locations", new JSONArray().put(obj("id", 0, "name", "Home")),
                "categories", new JSONArray(), "items", new JSONArray()));
        badPayloads.add(obj("locations", new JSONArray().put(obj("id", 1, "name", "Home", "icon", "rocket")),
                "categories", new JSONArray(), "items", new JSONArray()));
        badPayloads.add(obj("locations", new JSONArray().put(validLocation).put(obj("id", 1, "name", "Other")),
                "categories", new JSONArray(), "items", new JSONArray()));
        badPayloads.add(obj("locations", new JSONArray().put(obj("id", 1, "name", "Home")).put(obj("id", 2, "name", "home")),
                "categories", new JSONArray(), "items", new JSONArray()));
        badPayloads.add(obj("locations", new JSONArray().put("nope"), "categories", new JSONArray(), "items", new JSONArray()));
        badPayloads.add(obj("locations", new JSONArray().put(validLocation),
                "categories", new JSONArray().put(validCategory).put(obj("id", 1, "name", "Dup")), "items", new JSONArray()));
        badPayloads.add(obj("locations", new JSONArray().put(validLocation),
                "categories", new JSONArray().put(validCategory),
                "items", new JSONArray().put(obj("id", 1, "name", "Thing", "location_id", 2))));
        badPayloads.add(obj("locations", new JSONArray().put(validLocation),
                "categories", new JSONArray().put(validCategory),
                "items", new JSONArray().put(obj("id", 1, "name", "Thing", "location_id", 1, "category_id", 9))));
        badPayloads.add(obj("locations", new JSONArray().put(validLocation),
                "categories", new JSONArray().put(validCategory),
                "items", new JSONArray().put(new JSONObject(validItem.toString())).put(obj("id", 1, "name", "Twin", "location_id", 1))));
        badPayloads.add(obj("locations", new JSONArray().put(validLocation),
                "categories", new JSONArray().put(validCategory),
                "items", new JSONArray().put(obj("id", 1, "name", "Thing", "location_id", 1, "quantity", -1))));
        badPayloads.add(obj("locations", new JSONArray().put(validLocation),
                "categories", new JSONArray().put(validCategory), "items", new JSONArray().put("nope")));

        for (Object payload : badPayloads) {
            error(() -> store.importData(payload), 400);
            JSONObject after = store.getState();
            assertEquals("GBP", after.getString("currency"));
            assertEquals(Arrays.asList("Keep me"), names(after.getJSONArray("items")));
            assertEquals(names(before.getJSONArray("locations")), names(after.getJSONArray("locations")));
            assertEquals(before.getJSONArray("categories").length(), after.getJSONArray("categories").length());
        }
    }

    @Test
    public void sampleDataTotalsAndReuse() throws Exception {
        store.loadSampleData();
        JSONObject state = store.getState();
        JSONObject summary = state.getJSONObject("summary");
        assertEquals(21, summary.getInt("total_items"));
        assertEquals(78.0, summary.getDouble("total_units"), 0.001);
        assertEquals(297.85, summary.getDouble("total_value"), 0.001);
        assertEquals(5, summary.getInt("low_stock"));
        assertEquals(2, summary.getInt("out_of_stock"));
        assertEquals(7, summary.getInt("low_or_out"));
        assertEquals(1, summary.getInt("expiring"));
        assertEquals(1, summary.getInt("expired"));
        assertEquals(9, summary.getInt("needs_attention"));
        assertEquals(3, state.getJSONArray("locations").length());
        assertEquals(10, state.getJSONArray("categories").length());
        assertEquals("out", itemNamed(state, "Ground coffee").getString("stock_status"));
        assertEquals(1, itemNamed(state, "Ground coffee").getInt("suggested_qty"));
        assertEquals("expired", itemNamed(state, "Dijon mustard").getString("expiry_status"));
        assertEquals("expiring", itemNamed(state, "Greek yogurt").getString("expiry_status"));
        assertEquals("fresh", itemNamed(state, "Basmati rice").getString("expiry_status"));
        assertEquals("Pantry · Shelf 2", itemNamed(state, "Basmati rice").getString("spot"));
        assertEquals(Arrays.asList("Home", "Kitchen", "Garage"), names(state.getJSONArray("locations")));
        error(store::loadSampleData, 409);
        assertEquals(21, store.getState().getJSONObject("summary").getInt("total_items"));
    }

    // ================================================================ API
    private InventoryApi api() {
        return new InventoryApi(store);
    }

    private static JSONObject json(ApiResponse response) throws Exception {
        return new JSONObject(response.bodyText());
    }

    private JSONObject postObj(String path, Object payload) throws Exception {
        ApiResponse response = api().handle("POST", path, String.valueOf(payload));
        assertEquals(response.bodyText(), 201, response.status);
        return json(response);
    }

    @Test
    public void apiHealthStateAndStaticContract() throws Exception {
        ApiResponse health = api().handle("GET", "/api/health", null);
        assertEquals(200, health.status);
        JSONObject healthJson = json(health);
        assertTrue(healthJson.getBoolean("ok"));
        assertEquals("Home Inventory", healthJson.getString("app"));
        assertEquals("0.1.0", healthJson.getString("version"));
        assertEquals("application/json; charset=utf-8", health.contentType);

        ApiResponse stateRes = api().handle("GET", "/api/state", null);
        assertEquals(200, stateRes.status);
        JSONObject state = json(stateRes).getJSONObject("state");
        assertEquals("Home Inventory", state.getString("app"));
        assertEquals(3, state.getJSONArray("locations").length());
        assertEquals(10, state.getJSONArray("categories").length());
        assertEquals(0, state.getJSONArray("items").length());
        assertEquals(404, api().handle("GET", "/api/nope", null).status);
    }

    @Test
    public void apiItemLifecycle() throws Exception {
        JSONObject created = postObj("/api/items", obj("name", "Dish soap", "location_id", 2,
                "quantity", 2, "min_quantity", 3, "price", 2.5, "unit", "bottles", "category_id", 2));
        JSONObject state = created.getJSONObject("state");
        JSONObject item = state.getJSONArray("items").getJSONObject(0);
        assertEquals("low", item.getString("stock_status"));
        assertEquals(1, item.getInt("suggested_qty"));
        assertEquals(5.0, item.getDouble("value"), 0.001);
        assertEquals("Cleaning", item.getString("category_name"));
        assertEquals(1, state.getJSONObject("summary").getInt("needs_attention"));
        long id = item.getLong("id");

        ApiResponse adjusted = api().handle("POST", "/api/items/" + id + "/adjust", "{\"delta\":-5}");
        assertEquals(200, adjusted.status);
        item = json(adjusted).getJSONObject("state").getJSONArray("items").getJSONObject(0);
        assertEquals(0.0, item.getDouble("quantity"), 0.001);
        assertEquals("out", item.getString("stock_status"));
        assertEquals(3, item.getInt("suggested_qty"));
        ApiResponse bought = api().handle("POST", "/api/items/" + id + "/adjust", "{\"delta\":3}");
        assertEquals("ok", json(bought).getJSONObject("state").getJSONArray("items").getJSONObject(0)
                .getString("stock_status"));

        ApiResponse patched = api().handle("PATCH", "/api/items/" + id,
                "{\"quantity\":10,\"price\":2.0,\"brand\":\"Fairy\"}");
        assertEquals(200, patched.status);
        item = json(patched).getJSONObject("state").getJSONArray("items").getJSONObject(0);
        assertEquals("Dish soap", item.getString("name"));
        assertEquals(10.0, item.getDouble("quantity"), 0.001);
        assertEquals(20.0, item.getDouble("value"), 0.001);
        assertEquals("Fairy", item.getString("brand"));
        assertEquals("ok", item.getString("stock_status"));

        ApiResponse deleted = api().handle("DELETE", "/api/items/" + id, null);
        assertEquals(200, deleted.status);
        assertEquals(0, json(deleted).getJSONObject("state").getJSONArray("items").length());
    }

    @Test
    public void apiErrorResponses() throws Exception {
        postObj("/api/items", obj("name", "Dish soap", "location_id", 2, "quantity", 2, "min_quantity", 3,
                "price", 2.5, "unit", "bottles"));
        Object[][] cases = {
                {"PATCH", "/api/settings/1", "{\"currency\":\"EUR\"}", 404, "Endpoint not found."},
                {"POST", "/api/items", "{\"name\":\"Bad\",\"location_id\":99}", 400, "Choose a valid location."},
                {"POST", "/api/items", "{\"name\":\"\",\"location_id\":1}", 400, "Item name is required."},
                {"PATCH", "/api/items/1", "{\"price\":-2}", 400, "Unit price cannot be less than 0."},
                {"PATCH", "/api/items/999", "{\"quantity\":2}", 404, "Item not found."},
                {"PATCH", "/api/items/abc", "{\"quantity\":2}", 404, "Item not found."},
                {"DELETE", "/api/items/999", null, 404, "Item not found."},
                {"POST", "/api/items/999/adjust", "{\"delta\":1}", 404, "Item not found."},
                {"POST", "/api/items/1/adjust", "{\"delta\":0}", 400, "Quantity change cannot be zero."},
                {"POST", "/api/items/1/adjust", "{}", 400, "Quantity change is required."},
                {"POST", "/api/items/1/adjust", "[1]", 400, "Request body must be a JSON object."},
                {"PATCH", "/api/items/1", "[1]", 400, "Request body must be a JSON object."},
                {"POST", "/api/locations", "{\"name\":\"Home\"}", 409, "A location named \"Home\" already exists."},
                {"POST", "/api/locations", "{\"name\":\"Den\",\"icon\":\"rocket\"}", 400,
                        "Choose one of the available location icons."},
                {"PATCH", "/api/locations/999", "{\"name\":\"Den\"}", 404, "Location not found."},
                {"DELETE", "/api/locations/2", null, 409,
                        "\"Kitchen\" still has 1 item. Move or delete those items before removing this location."},
                {"DELETE", "/api/locations/999", null, 404, "Location not found."},
                {"POST", "/api/categories", "{\"name\":\"cleaning\"}", 409,
                        "A category named \"cleaning\" already exists."},
                {"PATCH", "/api/categories/999", "{\"name\":\"Den\"}", 404, "Category not found."},
                {"DELETE", "/api/categories/999", null, 404, "Category not found."},
                {"PATCH", "/api/settings", "{\"currency\":\"XYZ\"}", 400, "That currency is not supported."},
                {"PATCH", "/api/settings", "{}", 400, "Currency is required."},
                {"POST", "/api/nope", "{}", 404, "Endpoint not found."},
        };
        for (Object[] c : cases) {
            ApiResponse response = api().handle((String) c[0], (String) c[1], (String) c[2]);
            assertEquals(c[0] + " " + c[1], c[3], response.status);
            assertEquals(c[0] + " " + c[1], c[4], json(response).getString("error"));
        }
    }

    @Test
    public void apiBadRequestBodies() throws Exception {
        ApiResponse empty = api().handle("POST", "/api/items", "");
        assertEquals(400, empty.status);
        assertEquals("Request body is empty.", json(empty).getString("error"));
        ApiResponse malformed = api().handle("POST", "/api/items", "{not json");
        assertEquals(400, malformed.status);
        assertEquals("Request body must be valid JSON.", json(malformed).getString("error"));
        ApiResponse missing = api().handle("POST", "/api/items", null);
        assertEquals(400, missing.status);
        assertEquals("Request body is required.", json(missing).getString("error"));
    }

    @Test
    public void apiLocationsCategoriesAndSettings() throws Exception {
        ApiResponse location = api().handle("POST", "/api/locations",
                "{\"name\":\"Attic\",\"icon\":\"storage\",\"color\":\"#3F74B8\"}");
        assertEquals(201, location.status);
        JSONObject state = json(location).getJSONObject("state");
        JSONObject newLoc = state.getJSONArray("locations").getJSONObject(3);
        assertEquals("Attic", newLoc.getString("name"));
        assertEquals("storage", newLoc.getString("icon"));
        assertEquals(4, state.getJSONObject("summary").getJSONArray("by_location").length());

        ApiResponse renamed = api().handle("PATCH", "/api/locations/" + newLoc.getLong("id"), "{\"name\":\"Loft\"}");
        assertEquals(200, renamed.status);
        assertTrue(names(json(renamed).getJSONObject("state").getJSONArray("locations")).contains("Loft"));

        JSONObject created = postObj("/api/items", obj("name", "Dish soap", "location_id", 2, "category_id", 2));
        long itemId = created.getJSONObject("state").getJSONArray("items").getJSONObject(0).getLong("id");
        ApiResponse category = api().handle("POST", "/api/categories", "{\"name\":\"Spices\",\"color\":\"#D9A036\"}");
        assertEquals(201, category.status);
        JSONObject newCat = json(category).getJSONObject("state").getJSONArray("categories").getJSONObject(10);
        assertEquals("Spices", newCat.getString("name"));
        ApiResponse updatedItem = api().handle("PATCH", "/api/items/" + itemId,
                "{\"category_id\":" + newCat.getLong("id") + "}");
        assertEquals(200, updatedItem.status);

        ApiResponse removed = api().handle("DELETE", "/api/categories/" + newCat.getLong("id"), null);
        assertEquals(200, removed.status);
        JSONObject payload = json(removed);
        assertEquals(1, payload.getInt("affected_items"));
        assertTrue(payload.getJSONObject("state").getJSONArray("items").getJSONObject(0).isNull("category_id"));
        assertFalse(names(payload.getJSONObject("state").getJSONArray("categories")).contains("Spices"));

        ApiResponse removedLocation = api().handle("DELETE", "/api/locations/" + newLoc.getLong("id"), null);
        assertEquals(200, removedLocation.status);
        assertFalse(names(json(removedLocation).getJSONObject("state").getJSONArray("locations")).contains("Loft"));

        ApiResponse currency = api().handle("PATCH", "/api/settings", "{\"currency\":\"inr\"}");
        assertEquals(200, currency.status);
        assertEquals("INR", json(currency).getJSONObject("state").getString("currency"));
        assertEquals("INR", json(api().handle("GET", "/api/state", null))
                .getJSONObject("state").getString("currency"));

        ApiResponse unused = api().handle("DELETE", "/api/categories/2", null);
        assertEquals(200, unused.status);
        assertEquals(0, json(unused).getInt("affected_items"));
        assertEquals(1, json(unused).getJSONObject("state").getJSONObject("summary")
                .getJSONObject("uncategorized").getInt("item_count"));
    }

    @Test
    public void apiExportImportAndSample() throws Exception {
        postObj("/api/items", obj("name", "Rice", "location_id", 2, "category_id", 1, "quantity", 2, "price", 1.8));
        postObj("/api/items", obj("name", "Drill", "location_id", 3, "category_id", 4, "quantity", 2,
                "min_quantity", 1, "price", 89.0));
        api().handle("PATCH", "/api/settings", "{\"currency\":\"EUR\"}");

        ApiResponse exported = api().handle("GET", "/api/export", null);
        assertEquals(200, exported.status);
        assertTrue(exported.contentType.contains("application/json"));
        assertTrue(exported.filename.startsWith("home-inventory-backup-"));
        JSONObject backup = json(exported);
        assertEquals(2, backup.getJSONArray("items").length());
        assertEquals("EUR", backup.getJSONObject("settings").getString("currency"));
        assertEquals("Home", backup.getJSONArray("locations").getJSONObject(0).getString("name"));

        ApiResponse csv = api().handle("GET", "/api/export.csv", null);
        assertEquals(200, csv.status);
        assertTrue(csv.contentType.contains("text/csv"));
        assertEquals("home-inventory-" + LocalDate.now() + ".csv", csv.filename);
        assertEquals((byte) 0xEF, csv.body[0]);
        assertEquals((byte) 0xBB, csv.body[1]);
        assertEquals((byte) 0xBF, csv.body[2]);
        String csvText = new String(csv.body, 3, csv.body.length - 3, StandardCharsets.UTF_8);
        String[] lines = csvText.split("\r\n");
        assertEquals("id,name,category,location,spot,brand,quantity,unit,minimum_stock,stock_status,"
                + "unit_price,total_value,currency,expiry_date,expiry_status,barcode,notes,created_at,updated_at", lines[0]);
        assertTrue(csvText.contains("Rice"));
        assertTrue(csvText.contains("Kitchen"));
        assertTrue(csvText.contains("Food & Drinks"));
        assertTrue(csvText.contains("EUR"));
        assertTrue(csvText.contains("3.60"));
        assertTrue(csvText.contains("1.8"));
        assertTrue(csvText.contains("Drill"));
        assertEquals(3, lines.length);

        ApiResponse sampleTaken = api().handle("POST", "/api/sample", null);
        assertEquals(409, sampleTaken.status);
        assertEquals("Sample data can only be loaded when the inventory is empty.",
                json(sampleTaken).getString("error"));

        api().handle("DELETE", "/api/items/1", null);
        api().handle("DELETE", "/api/items/2", null);
        ApiResponse sample = api().handle("POST", "/api/sample", null);
        assertEquals(201, sample.status);
        JSONObject sampleState = json(sample).getJSONObject("state");
        assertEquals(21, sampleState.getJSONObject("summary").getInt("total_items"));
        assertEquals(297.85, sampleState.getJSONObject("summary").getDouble("total_value"), 0.001);
        assertEquals("EUR", sampleState.getString("currency"));

        ApiResponse restored = api().handle("POST", "/api/import", backup.toString());
        assertEquals(200, restored.status);
        JSONObject restoredState = json(restored).getJSONObject("state");
        List<String> restoredNames = names(restoredState.getJSONArray("items"));
        restoredNames.sort(String::compareTo);
        assertEquals(Arrays.asList("Drill", "Rice"), restoredNames);
        assertEquals("EUR", restoredState.getString("currency"));

        ApiResponse invalid = api().handle("POST", "/api/import", "{\"locations\":\"nope\"}");
        assertEquals(400, invalid.status);
        assertEquals(2, json(api().handle("GET", "/api/state", null))
                .getJSONObject("state").getJSONObject("summary").getInt("total_items"));
        assertEquals(400, api().handle("POST", "/api/import", "{oops").status);
    }

    @Test
    public void apiEmptyInventorySampleAndRestore() throws Exception {
        ApiResponse res = api().handle("POST", "/api/sample", null);
        assertEquals(201, res.status);
        JSONObject state = json(res).getJSONObject("state");
        assertEquals(21, state.getJSONObject("summary").getInt("total_items"));
        assertEquals(3, state.getJSONArray("locations").length());
        assertEquals(10, state.getJSONArray("categories").length());
        assertEquals(409, api().handle("POST", "/api/sample", null).status);

        // restore a minimal downloaded backup after deleting items
        db = new JdbcSqlDb(tempDir.resolve("restore.db").toString());
        InventoryStore second = new InventoryStore(db);
        InventoryApi secondApi = new InventoryApi(second);
        assertEquals(201, secondApi.handle("POST", "/api/items",
                "{\"name\":\"Dish soap\",\"location_id\":2,\"quantity\":2,\"min_quantity\":3,\"price\":2.5}").status);
        ApiResponse backup = secondApi.handle("GET", "/api/export", null);
        assertEquals(200, secondApi.handle("DELETE", "/api/items/1", null).status);
        ApiResponse restore = secondApi.handle("POST", "/api/import", backup.bodyText());
        assertEquals(200, restore.status);
        assertEquals(1, json(restore).getJSONObject("state").getJSONArray("items").length());
    }
}

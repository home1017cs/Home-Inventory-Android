package com.homeinventory.app.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SQLite storage and business rules for Home Inventory, ported from the
 * original Python server so the Android app keeps identical behaviour.
 */
public class InventoryStore {
    public static final String APP_NAME = "Home Inventory";
    public static final String APP_VERSION = "0.1.0";
    public static final int SCHEMA_VERSION = 1;
    public static final String DEFAULT_CURRENCY = "USD";
    public static final int EXPIRING_WINDOW_DAYS = 30;
    public static final List<String> CURRENCIES = Arrays.asList(
            "USD", "EUR", "GBP", "INR", "AED", "AUD", "CAD", "SGD", "JPY", "ZAR"
    );
    private static final List<String> LOCATION_ICONS = Arrays.asList(
            "home", "kitchen", "garage", "pantry", "fridge", "storage",
            "bedroom", "bathroom", "garden", "office", "tools", "other"
    );
    private static final Pattern HEX_COLOR_RE = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Pattern ISO_DATE_RE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern DIGITS_RE = Pattern.compile("^[0-9]+$");

    private static final String[] SEED_LOCATION_NAMES = {"Home", "Kitchen", "Garage"};
    private static final String[] SEED_LOCATION_DESCRIPTIONS = {
            "Everything that lives in the house.",
            "Pantry, fridge, and everyday cooking supplies.",
            "Tools, car care, and outdoor gear."
    };
    private static final String[] SEED_LOCATION_ICONS = {"home", "kitchen", "garage"};
    private static final String[] SEED_LOCATION_COLORS = {"#2F7D62", "#C96A3B", "#3F74B8"};
    private static final String[][] SEED_CATEGORIES = {
            {"Food & Drinks", "#C96A3B"},
            {"Cleaning", "#3F8A8B"},
            {"Cookware & Dining", "#D9A036"},
            {"Tools & Hardware", "#3F74B8"},
            {"Automotive", "#52606D"},
            {"Electronics", "#7C5CBF"},
            {"Household", "#7A6A58"},
            {"Personal Care", "#C0567A"},
            {"Safety", "#C84B3A"},
            {"Other", "#6C7A72"},
    };

    private final SqlDb db;

    public InventoryStore(SqlDb db) {
        this.db = db;
        initDb();
    }

    // ------------------------------------------------------------------ schema
    public static String nowIso() {
        return java.time.Instant.now().atOffset(java.time.ZoneOffset.UTC)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx"));
    }

    private void initDb() {
        db.exec("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
        db.exec("CREATE TABLE IF NOT EXISTS locations ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT NOT NULL UNIQUE COLLATE NOCASE,"
                + "description TEXT NOT NULL DEFAULT '',"
                + "icon TEXT NOT NULL DEFAULT 'home',"
                + "color TEXT NOT NULL DEFAULT '#2F7D62',"
                + "created_at TEXT NOT NULL)");
        db.exec("CREATE TABLE IF NOT EXISTS categories ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT NOT NULL UNIQUE COLLATE NOCASE,"
                + "color TEXT NOT NULL DEFAULT '#2F7D62',"
                + "created_at TEXT NOT NULL)");
        db.exec("CREATE TABLE IF NOT EXISTS items ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT NOT NULL,"
                + "description TEXT NOT NULL DEFAULT '',"
                + "brand TEXT NOT NULL DEFAULT '',"
                + "category_id INTEGER REFERENCES categories(id) ON DELETE SET NULL,"
                + "location_id INTEGER NOT NULL REFERENCES locations(id) ON DELETE RESTRICT,"
                + "spot TEXT NOT NULL DEFAULT '',"
                + "quantity REAL NOT NULL DEFAULT 1 CHECK (quantity >= 0),"
                + "unit TEXT NOT NULL DEFAULT 'pcs',"
                + "min_quantity REAL NOT NULL DEFAULT 0 CHECK (min_quantity >= 0),"
                + "expiry_date TEXT,"
                + "price REAL CHECK (price IS NULL OR price >= 0),"
                + "barcode TEXT NOT NULL DEFAULT '',"
                + "notes TEXT NOT NULL DEFAULT '',"
                + "created_at TEXT NOT NULL,"
                + "updated_at TEXT NOT NULL)");
        db.exec("CREATE INDEX IF NOT EXISTS idx_items_location ON items(location_id)");
        db.exec("CREATE INDEX IF NOT EXISTS idx_items_category ON items(category_id)");

        List<Map<String, Object>> seeded = db.query("SELECT value FROM meta WHERE key = 'seeded'");
        if (seeded.isEmpty()) {
            String now = nowIso();
            db.begin();
            try {
                for (int index = 0; index < SEED_LOCATION_NAMES.length; index++) {
                    db.insert("INSERT INTO locations (name, description, icon, color, created_at) VALUES (?, ?, ?, ?, ?)",
                            SEED_LOCATION_NAMES[index], SEED_LOCATION_DESCRIPTIONS[index],
                            SEED_LOCATION_ICONS[index], SEED_LOCATION_COLORS[index], now);
                }
                for (String[] category : SEED_CATEGORIES) {
                    db.insert("INSERT INTO categories (name, color, created_at) VALUES (?, ?, ?)",
                            category[0], category[1], now);
                }
                db.update("INSERT OR REPLACE INTO meta (key, value) VALUES ('seeded', '1')");
                db.commit();
            } catch (RuntimeException exc) {
                db.rollback();
                throw exc;
            }
        }
        db.update("INSERT OR IGNORE INTO meta (key, value) VALUES ('currency', ?)", DEFAULT_CURRENCY);
        db.update("INSERT OR REPLACE INTO meta (key, value) VALUES ('schema_version', ?)",
                String.valueOf(SCHEMA_VERSION));
    }

    // ------------------------------------------------------------------ helpers
    private static Object unwrap(Object value) {
        return value == null || value == JSONObject.NULL ? null : value;
    }

    private static boolean isBlank(Object value) {
        value = unwrap(value);
        return value == null || (value instanceof String && ((String) value).trim().isEmpty());
    }

    private static Object pick(JSONObject data, Map<String, Object> base, String key, Object def) throws Exception {
        if (data != null && data.has(key)) return unwrap(data.get(key));
        if (base != null && base.containsKey(key)) return unwrap(base.get(key));
        return def;
    }

    private static String text(Object raw, String label, int maxLen, boolean required) {
        raw = unwrap(raw);
        if (raw == null) raw = "";
        if (!(raw instanceof String)) {
            throw InventoryException.validation(label + " must be text.");
        }
        String value = ((String) raw).trim();
        if (required && value.isEmpty()) {
            throw InventoryException.validation(label + " is required.");
        }
        if (value.length() > maxLen) {
            throw InventoryException.validation(label + " must be " + maxLen + " characters or fewer.");
        }
        return value;
    }

    private static String formatG(double value) {
        BigDecimal decimal = BigDecimal.valueOf(value).stripTrailingZeros();
        if (decimal.scale() < 0) decimal = decimal.setScale(0);
        return decimal.toPlainString();
    }

    private static double round(double value, int places) {
        if (!Double.isFinite(value)) return value;
        return BigDecimal.valueOf(value).setScale(places, RoundingMode.HALF_EVEN).doubleValue();
    }

    private static Double number(Object raw, String label, boolean hasMinimum, double minimum,
                                 boolean allowNone, Double noneValue, Integer decimals) {
        raw = unwrap(raw);
        if (isBlank(raw)) {
            if (allowNone) return noneValue;
            throw InventoryException.validation(label + " is required.");
        }
        if (raw instanceof Boolean) {
            throw InventoryException.validation(label + " must be a number.");
        }
        double value;
        if (raw instanceof Number) {
            value = ((Number) raw).doubleValue();
        } else if (raw instanceof String) {
            try {
                value = Double.parseDouble(((String) raw).trim());
            } catch (NumberFormatException exc) {
                throw InventoryException.validation(label + " must be a number.");
            }
        } else {
            throw InventoryException.validation(label + " must be a number.");
        }
        if (!Double.isFinite(value)) {
            throw InventoryException.validation(label + " must be a number.");
        }
        if (hasMinimum && value < minimum) {
            throw InventoryException.validation(label + " cannot be less than " + formatG(minimum) + ".");
        }
        if (decimals != null) {
            value = BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_EVEN).doubleValue();
        }
        return value;
    }

    private static Long idValue(Object raw, String label, boolean allowNone) {
        raw = unwrap(raw);
        if (isBlank(raw)) {
            if (allowNone) return null;
            throw InventoryException.validation(label + " is required.");
        }
        if (raw instanceof Boolean) {
            throw InventoryException.validation(label + " is invalid.");
        }
        if (raw instanceof Number) {
            double number = ((Number) raw).doubleValue();
            if (!Double.isFinite(number) || number <= 0 || number != Math.rint(number) || number > 9.0e15) {
                throw InventoryException.validation(label + " is invalid.");
            }
            return (long) number;
        }
        if (raw instanceof String) {
            String value = ((String) raw).trim();
            if (!DIGITS_RE.matcher(value).matches()) {
                throw InventoryException.validation(label + " is invalid.");
            }
            try {
                long parsed = Long.parseLong(value);
                if (parsed <= 0) throw InventoryException.validation(label + " is invalid.");
                return parsed;
            } catch (NumberFormatException exc) {
                throw InventoryException.validation(label + " is invalid.");
            }
        }
        throw InventoryException.validation(label + " is invalid.");
    }

    private static String color(Object raw, String label, String defaultColor) {
        if (isBlank(raw)) return defaultColor;
        String value = String.valueOf(unwrap(raw)).trim();
        if (!HEX_COLOR_RE.matcher(value).matches()) {
            throw InventoryException.validation(label + " must be a hex colour such as #2F7D62.");
        }
        return value.toUpperCase(Locale.ROOT);
    }

    private static String expiry(Object raw) {
        if (isBlank(raw)) return null;
        String value = String.valueOf(unwrap(raw)).trim();
        if (!ISO_DATE_RE.matcher(value).matches()) {
            throw InventoryException.validation("Expiry date must use the YYYY-MM-DD format.");
        }
        try {
            LocalDate.parse(value);
        } catch (DateTimeParseException exc) {
            throw InventoryException.validation("Expiry date is not a real calendar date.");
        }
        return value;
    }

    private static Map<String, Object> validateItemFields(JSONObject data, Map<String, Object> base) throws Exception {
        String name = text(pick(data, base, "name", null), "Item name", 120, true);
        String description = text(pick(data, base, "description", ""), "Description", 300, false);
        String brand = text(pick(data, base, "brand", ""), "Brand", 80, false);
        String spot = text(pick(data, base, "spot", ""), "Spot", 80, false);
        String barcode = text(pick(data, base, "barcode", ""), "Barcode", 64, false);
        String notes = text(pick(data, base, "notes", ""), "Notes", 1000, false);

        double quantity = number(pick(data, base, "quantity", 1), "Quantity", true, 0, false, null, 3);
        double minQuantity = number(pick(data, base, "min_quantity", 0), "Minimum stock", true, 0, false, null, 3);

        String unit = text(pick(data, base, "unit", "pcs"), "Unit", 20, false);
        if (unit.isEmpty()) unit = "pcs";

        Double price = number(pick(data, base, "price", null), "Unit price", true, 0, true, null, 4);
        Long categoryId = idValue(pick(data, base, "category_id", null), "Category", true);
        Long locationId = idValue(pick(data, base, "location_id", null), "Location", false);
        String expiryDate = expiry(pick(data, base, "expiry_date", null));

        Map<String, Object> cleaned = new LinkedHashMap<>();
        cleaned.put("name", name);
        cleaned.put("description", description);
        cleaned.put("brand", brand);
        cleaned.put("category_id", categoryId);
        cleaned.put("location_id", locationId);
        cleaned.put("spot", spot);
        cleaned.put("quantity", quantity);
        cleaned.put("unit", unit);
        cleaned.put("min_quantity", minQuantity);
        cleaned.put("expiry_date", expiryDate);
        cleaned.put("price", price);
        cleaned.put("barcode", barcode);
        cleaned.put("notes", notes);
        return cleaned;
    }

    private static Map<String, Object> validateLocationFields(JSONObject data, Map<String, Object> base) throws Exception {
        Object icon = pick(data, base, "icon", "home");
        if (!(icon instanceof String) || !LOCATION_ICONS.contains(icon)) {
            throw InventoryException.validation("Choose one of the available location icons.");
        }
        Map<String, Object> cleaned = new LinkedHashMap<>();
        cleaned.put("name", text(pick(data, base, "name", null), "Location name", 60, true));
        cleaned.put("description", text(pick(data, base, "description", ""), "Description", 200, false));
        cleaned.put("icon", icon);
        cleaned.put("color", color(pick(data, base, "color", "#2F7D62"), "Location colour", "#2F7D62"));
        return cleaned;
    }

    private static Map<String, Object> validateCategoryFields(JSONObject data, Map<String, Object> base) throws Exception {
        Map<String, Object> cleaned = new LinkedHashMap<>();
        cleaned.put("name", text(pick(data, base, "name", null), "Category name", 60, true));
        cleaned.put("color", color(pick(data, base, "color", "#2F7D62"), "Category colour", "#2F7D62"));
        return cleaned;
    }

    private static long asLong(Object value) {
        if (value == null) return 0L;
        if (value instanceof Number) return ((Number) value).longValue();
        return Long.parseLong(String.valueOf(value));
    }

    private static double asDouble(Object value) {
        if (value == null) return 0.0;
        if (value instanceof Number) return ((Number) value).doubleValue();
        return Double.parseDouble(String.valueOf(value));
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Object jsonValue(Object value) {
        return value == null ? JSONObject.NULL : value;
    }

    private static boolean isUniqueViolation(Throwable throwable) {
        for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("unique constraint") || lower.contains("unique failed")) return true;
            }
        }
        return false;
    }

    private String currency() {
        List<Map<String, Object>> rows = db.query("SELECT value FROM meta WHERE key = 'currency'");
        return rows.isEmpty() ? DEFAULT_CURRENCY : String.valueOf(rows.get(0).get("value"));
    }

    private static JSONObject rawLocation(Map<String, Object> row) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("id", asLong(row.get("id")));
        obj.put("name", asString(row.get("name")));
        obj.put("description", asString(row.get("description")));
        obj.put("icon", asString(row.get("icon")));
        obj.put("color", asString(row.get("color")));
        obj.put("created_at", asString(row.get("created_at")));
        return obj;
    }

    private static JSONObject rawCategory(Map<String, Object> row) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("id", asLong(row.get("id")));
        obj.put("name", asString(row.get("name")));
        obj.put("color", asString(row.get("color")));
        obj.put("created_at", asString(row.get("created_at")));
        return obj;
    }

    private static JSONObject rawItem(Map<String, Object> row) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("id", asLong(row.get("id")));
        obj.put("name", asString(row.get("name")));
        obj.put("description", asString(row.get("description")));
        obj.put("brand", asString(row.get("brand")));
        obj.put("category_id", jsonValue(row.get("category_id") == null ? null : asLong(row.get("category_id"))));
        obj.put("location_id", asLong(row.get("location_id")));
        obj.put("spot", asString(row.get("spot")));
        obj.put("quantity", asDouble(row.get("quantity")));
        obj.put("unit", asString(row.get("unit")));
        obj.put("min_quantity", asDouble(row.get("min_quantity")));
        obj.put("expiry_date", jsonValue(row.get("expiry_date") == null ? null : asString(row.get("expiry_date"))));
        obj.put("price", jsonValue(row.get("price") == null ? null : asDouble(row.get("price"))));
        obj.put("barcode", asString(row.get("barcode")));
        obj.put("notes", asString(row.get("notes")));
        obj.put("created_at", asString(row.get("created_at")));
        obj.put("updated_at", asString(row.get("updated_at")));
        return obj;
    }

    // ------------------------------------------------------------------ derivation
    private static JSONObject enrichItem(Map<String, Object> row, LocalDate today) throws Exception {
        JSONObject item = new JSONObject();
        item.put("id", asLong(row.get("id")));
        item.put("name", asString(row.get("name")));
        item.put("description", asString(row.get("description")));
        item.put("brand", asString(row.get("brand")));
        item.put("category_id", jsonValue(row.get("category_id") == null ? null : asLong(row.get("category_id"))));
        item.put("location_id", asLong(row.get("location_id")));
        item.put("spot", asString(row.get("spot")));
        double quantity = asDouble(row.get("quantity"));
        item.put("quantity", quantity);
        item.put("unit", asString(row.get("unit")));
        double minQuantity = asDouble(row.get("min_quantity"));
        item.put("min_quantity", minQuantity);
        String expiryDate = row.get("expiry_date") == null ? null : asString(row.get("expiry_date"));
        item.put("expiry_date", jsonValue(expiryDate));
        Double price = row.get("price") == null ? null : asDouble(row.get("price"));
        item.put("price", jsonValue(price));
        item.put("barcode", asString(row.get("barcode")));
        item.put("notes", asString(row.get("notes")));
        item.put("created_at", asString(row.get("created_at")));
        item.put("updated_at", asString(row.get("updated_at")));
        item.put("category_name", jsonValue(row.get("category_name") == null ? null : asString(row.get("category_name"))));
        item.put("category_color", jsonValue(row.get("category_color") == null ? null : asString(row.get("category_color"))));
        item.put("location_name", asString(row.get("location_name")));
        item.put("location_icon", asString(row.get("location_icon")));
        item.put("location_color", asString(row.get("location_color")));

        String stockStatus;
        if (quantity <= 0) {
            stockStatus = "out";
        } else if (minQuantity > 0 && quantity < minQuantity) {
            stockStatus = "low";
        } else {
            stockStatus = "ok";
        }
        int suggested = 0;
        if (stockStatus.equals("low") || stockStatus.equals("out")) {
            suggested = Math.max(1, (int) Math.ceil(round(minQuantity - quantity, 6)));
        }

        String expiryStatus = "none";
        Integer daysToExpiry = null;
        if (expiryDate != null && !expiryDate.isEmpty()) {
            LocalDate date = LocalDate.parse(expiryDate);
            long days = ChronoUnit.DAYS.between(today, date);
            daysToExpiry = (int) days;
            if (days < 0) {
                expiryStatus = "expired";
            } else if (days <= EXPIRING_WINDOW_DAYS) {
                expiryStatus = "expiring";
            } else {
                expiryStatus = "fresh";
            }
        }

        item.put("value", price == null ? JSONObject.NULL : round(quantity * price, 2));
        item.put("stock_status", stockStatus);
        item.put("suggested_qty", suggested);
        item.put("expiry_status", expiryStatus);
        item.put("days_to_expiry", daysToExpiry == null ? JSONObject.NULL : daysToExpiry);
        item.put("needs_attention",
                stockStatus.equals("low") || stockStatus.equals("out")
                        || expiryStatus.equals("expired") || expiryStatus.equals("expiring"));
        return item;
    }

    private List<Map<String, Object>> itemRows() {
        return db.query(
                "SELECT i.*, c.name AS category_name, c.color AS category_color,"
                        + " l.name AS location_name, l.icon AS location_icon, l.color AS location_color"
                        + " FROM items i"
                        + " JOIN locations l ON l.id = i.location_id"
                        + " LEFT JOIN categories c ON c.id = i.category_id"
                        + " ORDER BY i.created_at DESC, i.id DESC");
    }

    private JSONObject itemById(long id) throws Exception {
        List<Map<String, Object>> rows = db.query(
                "SELECT i.*, c.name AS category_name, c.color AS category_color,"
                        + " l.name AS location_name, l.icon AS location_icon, l.color AS location_color"
                        + " FROM items i JOIN locations l ON l.id = i.location_id"
                        + " LEFT JOIN categories c ON c.id = i.category_id WHERE i.id = ?", id);
        if (rows.isEmpty()) throw InventoryException.notFound("Item not found.");
        return enrichItem(rows.get(0), LocalDate.now());
    }

    private static JSONObject summary(JSONArray items, Map<Long, JSONObject> locStats,
                                      Map<Long, JSONObject> catStats, JSONObject uncategorized) throws Exception {
        double totalUnits = 0.0;
        double totalValue = 0.0;
        int valuedItems = 0;
        int lowStock = 0;
        int outOfStock = 0;
        int expiring = 0;
        int expired = 0;
        int needsAttention = 0;

        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            if (item == null) continue;
            double qty = item.optDouble("quantity", 0);
            boolean hasValue = !item.isNull("value");
            double value = hasValue ? item.optDouble("value", 0) : 0;
            totalUnits += qty;
            totalValue += value;
            if (hasValue) valuedItems++;

            boolean isLow = "low".equals(item.optString("stock_status"));
            boolean isOut = "out".equals(item.optString("stock_status"));
            boolean expiringItem = "expiring".equals(item.optString("expiry_status"));
            boolean expiredItem = "expired".equals(item.optString("expiry_status"));
            boolean attention = item.optBoolean("needs_attention");
            if (isLow) lowStock++;
            if (isOut) outOfStock++;
            if (expiringItem) expiring++;
            if (expiredItem) expired++;
            if (attention) needsAttention++;

            long locationId = item.optLong("location_id");
            JSONObject loc = locStats.get(locationId);
            if (loc != null) {
                loc.put("item_count", loc.optInt("item_count") + 1);
                loc.put("total_units", loc.optDouble("total_units") + qty);
                loc.put("total_value", loc.optDouble("total_value") + value);
                loc.put("needs_attention", loc.optInt("needs_attention") + (attention ? 1 : 0));
                loc.put("low_or_out", loc.optInt("low_or_out") + ((isLow || isOut) ? 1 : 0));
            }

            JSONObject bucket;
            if (item.isNull("category_id")) {
                bucket = uncategorized;
            } else {
                bucket = catStats.get(item.optLong("category_id"));
                if (bucket == null) bucket = uncategorized;
            }
            bucket.put("item_count", bucket.optInt("item_count") + 1);
            bucket.put("total_value", bucket.optDouble("total_value") + value);
            bucket.put("needs_attention", bucket.optInt("needs_attention") + (attention ? 1 : 0));
        }

        JSONArray byLocation = new JSONArray();
        for (JSONObject loc : locStats.values()) {
            loc.put("total_units", round(loc.optDouble("total_units"), 3));
            loc.put("total_value", round(loc.optDouble("total_value"), 2));
            byLocation.put(loc);
        }
        JSONArray byCategory = new JSONArray();
        for (JSONObject cat : catStats.values()) {
            cat.put("total_value", round(cat.optDouble("total_value"), 2));
            byCategory.put(cat);
        }
        uncategorized.put("total_value", round(uncategorized.optDouble("total_value"), 2));

        JSONObject summary = new JSONObject();
        summary.put("total_items", items.length());
        summary.put("total_units", round(totalUnits, 3));
        summary.put("total_value", round(totalValue, 2));
        summary.put("valued_items", valuedItems);
        summary.put("low_stock", lowStock);
        summary.put("out_of_stock", outOfStock);
        summary.put("low_or_out", lowStock + outOfStock);
        summary.put("expiring", expiring);
        summary.put("expired", expired);
        summary.put("expiring_soon", expiring + expired);
        summary.put("needs_attention", needsAttention);
        summary.put("by_location", byLocation);
        summary.put("by_category", byCategory);
        summary.put("uncategorized", uncategorized);
        return summary;
    }

    // ------------------------------------------------------------------ state
    public synchronized JSONObject getState() throws Exception {
        return getState(LocalDate.now());
    }

    public synchronized JSONObject getState(LocalDate today) throws Exception {
        List<Map<String, Object>> locationRows = db.query("SELECT * FROM locations ORDER BY id");
        List<Map<String, Object>> categoryRows = db.query("SELECT * FROM categories ORDER BY id");
        List<Map<String, Object>> rows = itemRows();

        JSONArray locations = new JSONArray();
        Map<Long, JSONObject> locStats = new LinkedHashMap<>();
        for (Map<String, Object> row : locationRows) {
            JSONObject loc = rawLocation(row);
            locations.put(loc);
            JSONObject stats = new JSONObject();
            stats.put("id", loc.optLong("id"));
            stats.put("name", loc.optString("name"));
            stats.put("icon", loc.optString("icon"));
            stats.put("color", loc.optString("color"));
            stats.put("item_count", 0);
            stats.put("total_units", 0.0);
            stats.put("total_value", 0.0);
            stats.put("needs_attention", 0);
            stats.put("low_or_out", 0);
            locStats.put(loc.optLong("id"), stats);
        }

        JSONArray categories = new JSONArray();
        Map<Long, JSONObject> catStats = new LinkedHashMap<>();
        for (Map<String, Object> row : categoryRows) {
            JSONObject cat = rawCategory(row);
            categories.put(cat);
            JSONObject stats = new JSONObject();
            stats.put("id", cat.optLong("id"));
            stats.put("name", cat.optString("name"));
            stats.put("color", cat.optString("color"));
            stats.put("item_count", 0);
            stats.put("total_value", 0.0);
            stats.put("needs_attention", 0);
            catStats.put(cat.optLong("id"), stats);
        }

        JSONArray items = new JSONArray();
        for (Map<String, Object> row : rows) {
            items.put(enrichItem(row, today));
        }

        JSONObject uncategorized = new JSONObject();
        uncategorized.put("item_count", 0);
        uncategorized.put("total_value", 0.0);
        uncategorized.put("needs_attention", 0);

        JSONObject state = new JSONObject();
        state.put("app", APP_NAME);
        state.put("app_version", APP_VERSION);
        state.put("version", SCHEMA_VERSION);
        state.put("today", today.toString());
        state.put("generated_at", nowIso());
        state.put("currency", currency());
        state.put("currencies", new JSONArray(CURRENCIES));
        state.put("expiring_window_days", EXPIRING_WINDOW_DAYS);
        state.put("locations", locations);
        state.put("categories", categories);
        state.put("items", items);
        state.put("summary", summary(items, locStats, catStats, uncategorized));
        return state;
    }

    // ------------------------------------------------------------------ items
    private static JSONObject requireObject(Object payload) {
        if (!(payload instanceof JSONObject)) {
            throw InventoryException.validation("Request body must be a JSON object.");
        }
        return (JSONObject) payload;
    }

    private void checkItemRefs(Map<String, Object> cleaned) {
        long locationId = ((Number) cleaned.get("location_id")).longValue();
        List<Map<String, Object>> loc = db.query("SELECT id FROM locations WHERE id = ?", locationId);
        if (loc.isEmpty()) throw InventoryException.validation("Choose a valid location.");
        if (cleaned.get("category_id") != null) {
            long categoryId = ((Number) cleaned.get("category_id")).longValue();
            List<Map<String, Object>> cat = db.query("SELECT id FROM categories WHERE id = ?", categoryId);
            if (cat.isEmpty()) throw InventoryException.validation("Choose a valid category.");
        }
    }

    public synchronized JSONObject createItem(Object payload) throws Exception {
        JSONObject data = requireObject(payload);
        Map<String, Object> cleaned = validateItemFields(data, null);
        checkItemRefs(cleaned);
        String now = nowIso();
        long id = db.insert(
                "INSERT INTO items (name, description, brand, category_id, location_id, spot,"
                        + " quantity, unit, min_quantity, expiry_date, price, barcode, notes,"
                        + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                cleaned.get("name"), cleaned.get("description"), cleaned.get("brand"),
                cleaned.get("category_id"), cleaned.get("location_id"), cleaned.get("spot"),
                cleaned.get("quantity"), cleaned.get("unit"), cleaned.get("min_quantity"),
                cleaned.get("expiry_date"), cleaned.get("price"), cleaned.get("barcode"),
                cleaned.get("notes"), now, now);
        return itemById(id);
    }

    public synchronized JSONObject updateItem(long itemId, Object payload) throws Exception {
        JSONObject data = requireObject(payload);
        List<Map<String, Object>> existing = db.query("SELECT * FROM items WHERE id = ?", itemId);
        if (existing.isEmpty()) throw InventoryException.notFound("Item not found.");
        Map<String, Object> cleaned = validateItemFields(data, existing.get(0));
        checkItemRefs(cleaned);
        db.update(
                "UPDATE items SET name = ?, description = ?, brand = ?, category_id = ?,"
                        + " location_id = ?, spot = ?, quantity = ?, unit = ?, min_quantity = ?,"
                        + " expiry_date = ?, price = ?, barcode = ?, notes = ?, updated_at = ?"
                        + " WHERE id = ?",
                cleaned.get("name"), cleaned.get("description"), cleaned.get("brand"),
                cleaned.get("category_id"), cleaned.get("location_id"), cleaned.get("spot"),
                cleaned.get("quantity"), cleaned.get("unit"), cleaned.get("min_quantity"),
                cleaned.get("expiry_date"), cleaned.get("price"), cleaned.get("barcode"),
                cleaned.get("notes"), nowIso(), itemId);
        return itemById(itemId);
    }

    public synchronized void deleteItem(long itemId) {
        int changed = db.update("DELETE FROM items WHERE id = ?", itemId);
        if (changed == 0) throw InventoryException.notFound("Item not found.");
    }

    public synchronized JSONObject adjustItem(long itemId, Object delta) throws Exception {
        double deltaValue = number(delta, "Quantity change", false, 0, false, null, null);
        if (deltaValue == 0) throw InventoryException.validation("Quantity change cannot be zero.");
        List<Map<String, Object>> rows = db.query("SELECT quantity FROM items WHERE id = ?", itemId);
        if (rows.isEmpty()) throw InventoryException.notFound("Item not found.");
        double current = asDouble(rows.get(0).get("quantity"));
        double newQuantity = Math.max(0.0, round(current + deltaValue, 3));
        db.update("UPDATE items SET quantity = ?, updated_at = ? WHERE id = ?",
                newQuantity, nowIso(), itemId);
        return itemById(itemId);
    }

    // ------------------------------------------------------------------ locations
    public synchronized JSONObject createLocation(Object payload) throws Exception {
        JSONObject data = requireObject(payload);
        Map<String, Object> cleaned = validateLocationFields(data, null);
        long id;
        try {
            id = db.insert("INSERT INTO locations (name, description, icon, color, created_at) VALUES (?, ?, ?, ?, ?)",
                    cleaned.get("name"), cleaned.get("description"), cleaned.get("icon"),
                    cleaned.get("color"), nowIso());
        } catch (RuntimeException exc) {
            if (isUniqueViolation(exc)) {
                throw InventoryException.conflict(
                        "A location named \"" + cleaned.get("name") + "\" already exists.");
            }
            throw exc;
        }
        return rawLocation(db.query("SELECT * FROM locations WHERE id = ?", id).get(0));
    }

    public synchronized JSONObject updateLocation(long locationId, Object payload) throws Exception {
        JSONObject data = requireObject(payload);
        List<Map<String, Object>> rows = db.query("SELECT * FROM locations WHERE id = ?", locationId);
        if (rows.isEmpty()) throw InventoryException.notFound("Location not found.");
        Map<String, Object> cleaned = validateLocationFields(data, rows.get(0));
        try {
            db.update("UPDATE locations SET name = ?, description = ?, icon = ?, color = ? WHERE id = ?",
                    cleaned.get("name"), cleaned.get("description"), cleaned.get("icon"),
                    cleaned.get("color"), locationId);
        } catch (RuntimeException exc) {
            if (isUniqueViolation(exc)) {
                throw InventoryException.conflict("A location with that name already exists.");
            }
            throw exc;
        }
        return rawLocation(db.query("SELECT * FROM locations WHERE id = ?", locationId).get(0));
    }

    public synchronized void deleteLocation(long locationId) {
        List<Map<String, Object>> rows = db.query("SELECT name FROM locations WHERE id = ?", locationId);
        if (rows.isEmpty()) throw InventoryException.notFound("Location not found.");
        long count = asLong(db.query("SELECT COUNT(*) AS n FROM items WHERE location_id = ?", locationId)
                .get(0).get("n"));
        if (count > 0) {
            throw InventoryException.conflict("\"" + rows.get(0).get("name") + "\" still has " + count
                    + (count == 1 ? " item" : " items")
                    + ". Move or delete those items before removing this location.");
        }
        db.update("DELETE FROM locations WHERE id = ?", locationId);
    }

    // ------------------------------------------------------------------ categories
    public synchronized JSONObject createCategory(Object payload) throws Exception {
        JSONObject data = requireObject(payload);
        Map<String, Object> cleaned = validateCategoryFields(data, null);
        long id;
        try {
            id = db.insert("INSERT INTO categories (name, color, created_at) VALUES (?, ?, ?)",
                    cleaned.get("name"), cleaned.get("color"), nowIso());
        } catch (RuntimeException exc) {
            if (isUniqueViolation(exc)) {
                throw InventoryException.conflict(
                        "A category named \"" + cleaned.get("name") + "\" already exists.");
            }
            throw exc;
        }
        return rawCategory(db.query("SELECT * FROM categories WHERE id = ?", id).get(0));
    }

    public synchronized JSONObject updateCategory(long categoryId, Object payload) throws Exception {
        JSONObject data = requireObject(payload);
        List<Map<String, Object>> rows = db.query("SELECT * FROM categories WHERE id = ?", categoryId);
        if (rows.isEmpty()) throw InventoryException.notFound("Category not found.");
        Map<String, Object> cleaned = validateCategoryFields(data, rows.get(0));
        try {
            db.update("UPDATE categories SET name = ?, color = ? WHERE id = ?",
                    cleaned.get("name"), cleaned.get("color"), categoryId);
        } catch (RuntimeException exc) {
            if (isUniqueViolation(exc)) {
                throw InventoryException.conflict("A category with that name already exists.");
            }
            throw exc;
        }
        return rawCategory(db.query("SELECT * FROM categories WHERE id = ?", categoryId).get(0));
    }

    public synchronized int deleteCategory(long categoryId) {
        List<Map<String, Object>> rows = db.query("SELECT id FROM categories WHERE id = ?", categoryId);
        if (rows.isEmpty()) throw InventoryException.notFound("Category not found.");
        db.begin();
        try {
            int affected = db.update("UPDATE items SET category_id = NULL, updated_at = ? WHERE category_id = ?",
                    nowIso(), categoryId);
            db.update("DELETE FROM categories WHERE id = ?", categoryId);
            db.commit();
            return affected;
        } catch (RuntimeException exc) {
            db.rollback();
            throw exc;
        }
    }

    // ------------------------------------------------------------------ settings
    public synchronized JSONObject updateSettings(Object payload) throws Exception {
        JSONObject data = requireObject(payload);
        Object raw = data.has("currency") ? unwrap(data.get("currency")) : null;
        if (raw == null) throw InventoryException.validation("Currency is required.");
        String currency = String.valueOf(raw).trim().toUpperCase(Locale.ROOT);
        if (!CURRENCIES.contains(currency)) {
            throw InventoryException.validation("That currency is not supported.");
        }
        db.update("INSERT OR REPLACE INTO meta (key, value) VALUES ('currency', ?)", currency);
        return new JSONObject().put("currency", currency);
    }

    // ------------------------------------------------------------------ backup
    public synchronized JSONObject exportData() throws Exception {
        JSONArray locations = new JSONArray();
        for (Map<String, Object> row : db.query("SELECT * FROM locations ORDER BY id")) {
            locations.put(rawLocation(row));
        }
        JSONArray categories = new JSONArray();
        for (Map<String, Object> row : db.query("SELECT * FROM categories ORDER BY id")) {
            categories.put(rawCategory(row));
        }
        JSONArray items = new JSONArray();
        for (Map<String, Object> row : db.query("SELECT * FROM items ORDER BY id")) {
            items.put(rawItem(row));
        }
        JSONObject backup = new JSONObject();
        backup.put("app", APP_NAME);
        backup.put("version", SCHEMA_VERSION);
        backup.put("exported_at", nowIso());
        backup.put("settings", new JSONObject().put("currency", currency()));
        backup.put("locations", locations);
        backup.put("categories", categories);
        backup.put("items", items);
        return backup;
    }

    public synchronized String exportCsv() throws Exception {
        JSONObject state = getState(LocalDate.now());
        JSONArray items = state.optJSONArray("items");
        String currency = state.optString("currency", DEFAULT_CURRENCY);
        StringBuilder builder = new StringBuilder();
        builder.append('\ufeff');
        appendCsvRow(builder, "id", "name", "category", "location", "spot", "brand", "quantity", "unit",
                "minimum_stock", "stock_status", "unit_price", "total_value", "currency",
                "expiry_date", "expiry_status", "barcode", "notes", "created_at", "updated_at");
        if (items != null) {
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                if (item == null) continue;
                String category = item.isNull("category_name") ? "Uncategorized" : item.optString("category_name");
                String unitPrice = item.isNull("price") ? "" : formatPrice(item.optDouble("price", 0));
                String totalValue = item.isNull("value") ? "" : formatFixed2(item.optDouble("value", 0));
                appendCsvRow(builder,
                        String.valueOf(item.optLong("id")),
                        item.optString("name"),
                        category,
                        item.optString("location_name"),
                        item.optString("spot"),
                        item.optString("brand"),
                        formatG(item.optDouble("quantity", 0)),
                        item.optString("unit"),
                        formatG(item.optDouble("min_quantity", 0)),
                        item.optString("stock_status"),
                        unitPrice,
                        totalValue,
                        currency,
                        item.isNull("expiry_date") ? "" : item.optString("expiry_date"),
                        item.optString("expiry_status"),
                        item.optString("barcode"),
                        item.optString("notes"),
                        item.optString("created_at"),
                        item.optString("updated_at"));
            }
        }
        return builder.toString();
    }

    private static String formatPrice(double value) {
        BigDecimal decimal = BigDecimal.valueOf(value).setScale(4, RoundingMode.HALF_EVEN).stripTrailingZeros();
        if (decimal.scale() < 0) decimal = decimal.setScale(0);
        return decimal.toPlainString();
    }

    private static String formatFixed2(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_EVEN).toPlainString();
    }

    private static void appendCsvRow(StringBuilder builder, String... cells) {
        for (int index = 0; index < cells.length; index++) {
            if (index > 0) builder.append(',');
            builder.append(csvCell(cells[index]));
        }
        builder.append("\r\n");
    }

    private static String csvCell(String value) {
        if (value == null) value = "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private static String orDefault(Object value, String fallback) {
        value = unwrap(value);
        if (value == null) return fallback;
        String text = String.valueOf(value);
        return text.isEmpty() ? fallback : text;
    }

    @SuppressWarnings("unchecked")
    public synchronized void importData(Object payload) throws Exception {
        if (!(payload instanceof JSONObject)) {
            throw InventoryException.validation("Backup must be a JSON object.");
        }
        JSONObject root = (JSONObject) payload;
        Object rawLocations = root.has("locations") ? unwrap(root.get("locations")) : null;
        Object rawCategories = root.has("categories") ? unwrap(root.get("categories")) : null;
        Object rawItems = root.has("items") ? unwrap(root.get("items")) : null;
        if (!(rawLocations instanceof JSONArray) || !(rawCategories instanceof JSONArray)
                || !(rawItems instanceof JSONArray)) {
            throw InventoryException.validation("This file doesn't look like a Home Inventory backup.");
        }
        JSONArray locationArray = (JSONArray) rawLocations;
        JSONArray categoryArray = (JSONArray) rawCategories;
        JSONArray itemArray = (JSONArray) rawItems;

        List<Map<String, Object>> locations = new ArrayList<>();
        Set<Long> locIds = new LinkedHashSet<>();
        Set<String> locNames = new HashSet<>();
        for (int index = 0; index < locationArray.length(); index++) {
            Object raw = unwrap(locationArray.opt(index));
            if (!(raw instanceof JSONObject)) {
                throw InventoryException.validation("Location #" + (index + 1) + " in the backup is invalid.");
            }
            JSONObject obj = (JSONObject) raw;
            Long id = idValue(obj.has("id") ? unwrap(obj.get("id")) : null,
                    "Location #" + (index + 1) + " id", false);
            if (id == null) throw InventoryException.validation("Location #" + (index + 1) + " id is required.");
            if (locIds.contains(id)) {
                throw InventoryException.validation("The backup contains duplicate location ids.");
            }
            Map<String, Object> cleaned = validateLocationFields(obj, null);
            String folded = String.valueOf(cleaned.get("name")).toLowerCase(Locale.ROOT);
            if (locNames.contains(folded)) {
                throw InventoryException.validation("The backup contains duplicate location names.");
            }
            locIds.add(id);
            locNames.add(folded);
            cleaned.put("id", id);
            cleaned.put("created_at", orDefault(obj.has("created_at") ? obj.get("created_at") : null, nowIso()));
            locations.add(cleaned);
        }

        List<Map<String, Object>> categories = new ArrayList<>();
        Set<Long> catIds = new LinkedHashSet<>();
        Set<String> catNames = new HashSet<>();
        for (int index = 0; index < categoryArray.length(); index++) {
            Object raw = unwrap(categoryArray.opt(index));
            if (!(raw instanceof JSONObject)) {
                throw InventoryException.validation("Category #" + (index + 1) + " in the backup is invalid.");
            }
            JSONObject obj = (JSONObject) raw;
            Long id = idValue(obj.has("id") ? unwrap(obj.get("id")) : null,
                    "Category #" + (index + 1) + " id", false);
            if (id == null) throw InventoryException.validation("Category #" + (index + 1) + " id is required.");
            if (catIds.contains(id)) {
                throw InventoryException.validation("The backup contains duplicate category ids.");
            }
            Map<String, Object> cleaned = validateCategoryFields(obj, null);
            String folded = String.valueOf(cleaned.get("name")).toLowerCase(Locale.ROOT);
            if (catNames.contains(folded)) {
                throw InventoryException.validation("The backup contains duplicate category names.");
            }
            catIds.add(id);
            catNames.add(folded);
            cleaned.put("id", id);
            cleaned.put("created_at", orDefault(obj.has("created_at") ? obj.get("created_at") : null, nowIso()));
            categories.add(cleaned);
        }

        List<Map<String, Object>> items = new ArrayList<>();
        Set<Long> itemIds = new LinkedHashSet<>();
        for (int index = 0; index < itemArray.length(); index++) {
            Object raw = unwrap(itemArray.opt(index));
            if (!(raw instanceof JSONObject)) {
                throw InventoryException.validation("Item #" + (index + 1) + " in the backup is invalid.");
            }
            JSONObject obj = (JSONObject) raw;
            Long id = idValue(obj.has("id") ? unwrap(obj.get("id")) : null,
                    "Item #" + (index + 1) + " id", false);
            if (id == null) throw InventoryException.validation("Item #" + (index + 1) + " id is required.");
            if (itemIds.contains(id)) {
                throw InventoryException.validation("The backup contains duplicate item ids.");
            }
            Map<String, Object> cleaned = validateItemFields(obj, null);
            long locationId = ((Number) cleaned.get("location_id")).longValue();
            if (!locIds.contains(locationId)) {
                throw InventoryException.validation("Item \"" + cleaned.get("name")
                        + "\" points to a location that is not in the backup.");
            }
            if (cleaned.get("category_id") != null) {
                long categoryId = ((Number) cleaned.get("category_id")).longValue();
                if (!catIds.contains(categoryId)) {
                    throw InventoryException.validation("Item \"" + cleaned.get("name")
                            + "\" points to a category that is not in the backup.");
                }
            }
            String now = nowIso();
            Object createdRaw = obj.has("created_at") ? obj.get("created_at") : null;
            Object updatedRaw = obj.has("updated_at") ? obj.get("updated_at") : null;
            String created = orDefault(createdRaw, null);
            String stamp = orDefault(updatedRaw, created != null ? created : now);
            if (created == null) created = stamp;
            cleaned.put("id", id);
            cleaned.put("created_at", created);
            cleaned.put("updated_at", stamp);
            items.add(cleaned);
            itemIds.add(id);
        }

        String currency = DEFAULT_CURRENCY;
        Object rawSettings = root.has("settings") ? unwrap(root.get("settings")) : null;
        if (rawSettings instanceof JSONObject) {
            JSONObject settings = (JSONObject) rawSettings;
            Object rawCurrency = settings.has("currency") ? unwrap(settings.get("currency")) : DEFAULT_CURRENCY;
            String candidate = String.valueOf(rawCurrency).toUpperCase(Locale.ROOT);
            if (CURRENCIES.contains(candidate)) currency = candidate;
        }

        db.begin();
        try {
            db.update("DELETE FROM items");
            db.update("DELETE FROM categories");
            db.update("DELETE FROM locations");
            for (Map<String, Object> loc : locations) {
                db.insert("INSERT INTO locations (id, name, description, icon, color, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                        loc.get("id"), loc.get("name"), loc.get("description"), loc.get("icon"),
                        loc.get("color"), loc.get("created_at"));
            }
            for (Map<String, Object> cat : categories) {
                db.insert("INSERT INTO categories (id, name, color, created_at) VALUES (?, ?, ?, ?)",
                        cat.get("id"), cat.get("name"), cat.get("color"), cat.get("created_at"));
            }
            for (Map<String, Object> item : items) {
                db.insert("INSERT INTO items (id, name, description, brand, category_id, location_id, spot,"
                                + " quantity, unit, min_quantity, expiry_date, price, barcode, notes,"
                                + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        item.get("id"), item.get("name"), item.get("description"), item.get("brand"),
                        item.get("category_id"), item.get("location_id"), item.get("spot"),
                        item.get("quantity"), item.get("unit"), item.get("min_quantity"),
                        item.get("expiry_date"), item.get("price"), item.get("barcode"),
                        item.get("notes"), item.get("created_at"), item.get("updated_at"));
            }
            db.update("INSERT OR REPLACE INTO meta (key, value) VALUES ('currency', ?)", currency);
            db.update("INSERT OR REPLACE INTO meta (key, value) VALUES ('seeded', '1')");
            db.commit();
        } catch (RuntimeException exc) {
            db.rollback();
            throw exc;
        }
    }

    // ------------------------------------------------------------------ sample data
    public synchronized void loadSampleData() {
        long count = asLong(db.query("SELECT COUNT(*) AS n FROM items").get(0).get("n"));
        if (count > 0) {
            throw InventoryException.conflict("Sample data can only be loaded when the inventory is empty.");
        }
        String now = nowIso();
        LocalDate today = LocalDate.now();

        db.begin();
        try {
            long home = sampleLocation("Home", "home", "#2F7D62", "Everything that lives in the house.", now);
            long kitchen = sampleLocation("Kitchen", "kitchen", "#C96A3B", "Pantry, fridge, and everyday cooking supplies.", now);
            long garage = sampleLocation("Garage", "garage", "#3F74B8", "Tools, car care, and outdoor gear.", now);

            long food = sampleCategory("Food & Drinks", "#C96A3B", now);
            long cleaning = sampleCategory("Cleaning", "#3F8A8B", now);
            long cookware = sampleCategory("Cookware & Dining", "#D9A036", now);
            long tools = sampleCategory("Tools & Hardware", "#3F74B8", now);
            long automotive = sampleCategory("Automotive", "#52606D", now);
            long electronics = sampleCategory("Electronics", "#7C5CBF", now);
            long household = sampleCategory("Household", "#7A6A58", now);
            long personal = sampleCategory("Personal Care", "#C0567A", now);
            long safety = sampleCategory("Safety", "#C84B3A", now);
            long other = sampleCategory("Other", "#6C7A72", now);

            // name, brand, category, location, spot, qty, unit, min, price, expiry offset in days (null = none)
            Object[][] samples = {
                    {"Basmati rice", "India Gate", food, kitchen, "Pantry · Shelf 2", 2.0, "kg", 1.0, 1.80, 240},
                    {"Olive oil", "Filippo Berio", food, kitchen, "Pantry · Shelf 1", 1.0, "bottle", 2.0, 9.50, 180},
                    {"Ground coffee", "Lavazza", food, kitchen, "Counter", 0.0, "bag", 1.0, 7.25, null},
                    {"Wholegrain pasta", "Barilla", food, kitchen, "Pantry · Shelf 2", 4.0, "boxes", 2.0, 2.10, 300},
                    {"Greek yogurt", "Fage", food, kitchen, "Fridge · Top shelf", 2.0, "tubs", 1.0, 3.40, 4},
                    {"Dijon mustard", "Maille", food, kitchen, "Fridge · Door", 1.0, "jar", 0.0, 4.25, -3},
                    {"Dish soap", "Fairy", cleaning, kitchen, "Under sink", 1.0, "bottle", 2.0, 3.40, null},
                    {"Paper towels", "Bounty", household, kitchen, "Pantry · Bottom shelf", 6.0, "rolls", 2.0, 1.20, null},
                    {"Cast iron skillet", "Lodge", cookware, kitchen, "Lower cabinet", 1.0, "pcs", 0.0, 34.00, null},
                    {"Toothpaste", "Sensodyne", personal, home, "Bathroom cabinet", 2.0, "tubes", 1.0, 3.10, 150},
                    {"Laundry detergent", "Persil", cleaning, home, "Laundry cupboard", 2.0, "bottles", 1.0, 11.90, null},
                    {"LED light bulbs", "Philips", household, home, "Hall closet", 3.0, "pcs", 4.0, 4.50, null},
                    {"First aid kit", "Boots", safety, home, "Hall closet", 1.0, "kit", 0.0, 22.00, null},
                    {"AA batteries", "Duracell", electronics, home, "Utility drawer", 6.0, "pcs", 8.0, 0.60, null},
                    {"Board game", "Catan Studio", other, home, "Living room shelf", 1.0, "pcs", 0.0, 25.00, null},
                    {"Cordless drill", "DeWalt", tools, garage, "Workbench · Drawer 1", 1.0, "pcs", 0.0, 89.00, null},
                    {"Wood screws", "", tools, garage, "Workbench · Bin 3", 40.0, "pcs", 20.0, 0.08, null},
                    {"Motor oil 5W-30", "Castrol", automotive, garage, "Oil shelf", 0.0, "bottles", 2.0, 12.50, null},
                    {"Windshield washer fluid", "Rain-X", automotive, garage, "Oil shelf", 2.0, "bottles", 1.0, 4.20, null},
                    {"Extension cord", "Masterplug", tools, garage, "Wall hook", 1.0, "pcs", 0.0, 18.00, null},
                    {"Car wash shampoo", "Meguiar's", automotive, garage, "Car care tote", 1.0, "bottle", 2.0, 8.00, null},
            };
            for (Object[] sample : samples) {
                String expiry = sample[9] == null ? null
                        : today.plusDays(((Number) sample[9]).longValue()).toString();
                db.insert("INSERT INTO items (name, brand, category_id, location_id, spot, quantity, unit,"
                                + " min_quantity, expiry_date, price, created_at, updated_at)"
                                + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        sample[0], sample[1], sample[2], sample[3], sample[4], sample[5], sample[6],
                        sample[7], expiry, sample[8], now, now);
            }
            db.commit();
        } catch (RuntimeException exc) {
            db.rollback();
            throw exc;
        }
    }

    private long sampleLocation(String name, String icon, String color, String description, String now) {
        List<Map<String, Object>> rows = db.query(
                "SELECT id FROM locations WHERE name = ? COLLATE NOCASE", name);
        if (!rows.isEmpty()) return asLong(rows.get(0).get("id"));
        return db.insert("INSERT INTO locations (name, description, icon, color, created_at) VALUES (?, ?, ?, ?, ?)",
                name, description, icon, color, now);
    }

    private long sampleCategory(String name, String color, String now) {
        List<Map<String, Object>> rows = db.query(
                "SELECT id FROM categories WHERE name = ? COLLATE NOCASE", name);
        if (!rows.isEmpty()) return asLong(rows.get(0).get("id"));
        return db.insert("INSERT INTO categories (name, color, created_at) VALUES (?, ?, ?)",
                name, color, now);
    }

    // Accessors kept for the API layer.
    public SqlDb getDb() {
        return db;
    }
}

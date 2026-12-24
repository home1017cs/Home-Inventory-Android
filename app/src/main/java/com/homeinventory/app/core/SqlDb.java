package com.homeinventory.app.core;

import java.util.List;
import java.util.Map;

/**
 * Minimal SQLite access used by {@link InventoryStore}.
 *
 * Keeping the store on this small interface lets the exact same business rules
 * run on Android's SQLiteDatabase and on a plain JVM with sqlite-jdbc in tests.
 */
public interface SqlDb extends AutoCloseable {
    /** Execute DDL or a statement without arguments. */
    void exec(String sql);

    /** Execute a single INSERT/UPDATE/DELETE statement, returning the number of changed rows. */
    int update(String sql, Object... args);

    /** Execute an INSERT and return the generated row id. */
    long insert(String sql, Object... args);

    /** Run a SELECT and return rows as ordered column-name maps. */
    List<Map<String, Object>> query(String sql, Object... args);

    void begin();

    void commit();

    void rollback();

    @Override
    void close();
}

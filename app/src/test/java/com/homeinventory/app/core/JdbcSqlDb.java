package com.homeinventory.app.core;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JVM SqlDb implementation used by the standalone core test suite. */
public class JdbcSqlDb implements SqlDb {
    private final Connection connection;
    private boolean inTransaction;

    public JdbcSqlDb(String path) {
        try {
            Class.forName("org.sqlite.JDBC");
            connection = DriverManager.getConnection("jdbc:sqlite:" + path);
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA foreign_keys = ON");
                st.execute("PRAGMA busy_timeout = 5000");
            }
        } catch (Exception exc) {
            throw new RuntimeException("Could not open SQLite database: " + exc.getMessage(), exc);
        }
    }

    private static void bind(PreparedStatement statement, Object... args) throws SQLException {
        if (args == null) return;
        for (int index = 0; index < args.length; index++) {
            Object value = args[index];
            int position = index + 1;
            if (value == null) {
                statement.setNull(position, Types.NULL);
            } else if (value instanceof Boolean) {
                statement.setBoolean(position, (Boolean) value);
            } else if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
                statement.setLong(position, ((Number) value).longValue());
            } else if (value instanceof Number) {
                statement.setDouble(position, ((Number) value).doubleValue());
            } else if (value instanceof byte[]) {
                statement.setBytes(position, (byte[]) value);
            } else {
                statement.setString(position, String.valueOf(value));
            }
        }
    }

    @Override
    public synchronized void exec(String sql) {
        try (Statement st = connection.createStatement()) {
            st.execute(sql);
        } catch (SQLException exc) {
            throw new RuntimeException(exc);
        }
    }

    @Override
    public synchronized int update(String sql, Object... args) {
        try (PreparedStatement st = connection.prepareStatement(sql)) {
            bind(st, args);
            return st.executeUpdate();
        } catch (SQLException exc) {
            throw new RuntimeException(exc);
        }
    }

    @Override
    public synchronized long insert(String sql, Object... args) {
        try (PreparedStatement st = connection.prepareStatement(sql)) {
            bind(st, args);
            st.executeUpdate();
        } catch (SQLException exc) {
            throw new RuntimeException(exc);
        }
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT last_insert_rowid()")) {
            return rs.next() ? rs.getLong(1) : 0L;
        } catch (SQLException exc) {
            throw new RuntimeException(exc);
        }
    }

    @Override
    public synchronized List<Map<String, Object>> query(String sql, Object... args) {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (PreparedStatement st = connection.prepareStatement(sql)) {
            bind(st, args);
            try (ResultSet rs = st.executeQuery()) {
                ResultSetMetaData meta = rs.getMetaData();
                int columns = meta.getColumnCount();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int column = 1; column <= columns; column++) {
                        Object value = rs.getObject(column);
                        if (value instanceof Integer) value = ((Integer) value).longValue();
                        row.put(meta.getColumnLabel(column), value);
                    }
                    rows.add(row);
                }
            }
        } catch (SQLException exc) {
            throw new RuntimeException(exc);
        }
        return rows;
    }

    @Override
    public synchronized void begin() {
        if (inTransaction) throw new IllegalStateException("Transaction already active");
        try {
            connection.setAutoCommit(false);
            inTransaction = true;
        } catch (SQLException exc) {
            throw new RuntimeException(exc);
        }
    }

    @Override
    public synchronized void commit() {
        if (!inTransaction) return;
        try {
            connection.commit();
            connection.setAutoCommit(true);
        } catch (SQLException exc) {
            throw new RuntimeException(exc);
        } finally {
            inTransaction = false;
        }
    }

    @Override
    public synchronized void rollback() {
        if (!inTransaction) return;
        try {
            connection.rollback();
            connection.setAutoCommit(true);
        } catch (SQLException exc) {
            throw new RuntimeException(exc);
        } finally {
            inTransaction = false;
        }
    }

    @Override
    public synchronized void close() {
        try {
            connection.close();
        } catch (SQLException exc) {
            throw new RuntimeException(exc);
        }
    }
}

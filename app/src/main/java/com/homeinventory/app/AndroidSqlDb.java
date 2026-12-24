package com.homeinventory.app;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import com.homeinventory.app.core.SqlDb;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Android SQLiteDatabase implementation of the small SqlDb interface. */
public class AndroidSqlDb implements SqlDb {
    private final SQLiteDatabase db;
    private boolean inTransaction;

    public AndroidSqlDb(Context context) {
        File file = context.getDatabasePath("home_inventory.db");
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        db = SQLiteDatabase.openOrCreateDatabase(file, null);
        db.enableWriteAheadLogging();
        db.setForeignKeyConstraintsEnabled(true);
        // busy_timeout is a pragma that returns a row, so it needs rawQuery.
        try (Cursor cursor = db.rawQuery("PRAGMA busy_timeout = 5000", null)) {
            cursor.moveToFirst();
        }
    }

    private static void bind(SQLiteStatement statement, Object... args) {
        if (args == null) return;
        for (int index = 0; index < args.length; index++) {
            Object value = args[index];
            int position = index + 1;
            if (value == null) {
                statement.bindNull(position);
            } else if (value instanceof Boolean) {
                statement.bindLong(position, (Boolean) value ? 1L : 0L);
            } else if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
                statement.bindLong(position, ((Number) value).longValue());
            } else if (value instanceof Number) {
                statement.bindDouble(position, ((Number) value).doubleValue());
            } else if (value instanceof byte[]) {
                statement.bindBlob(position, (byte[]) value);
            } else {
                statement.bindString(position, String.valueOf(value));
            }
        }
    }

    @Override
    public synchronized void exec(String sql) {
        db.execSQL(sql);
    }

    @Override
    public synchronized int update(String sql, Object... args) {
        SQLiteStatement statement = db.compileStatement(sql);
        try {
            bind(statement, args);
            return statement.executeUpdateDelete();
        } finally {
            statement.close();
        }
    }

    @Override
    public synchronized long insert(String sql, Object... args) {
        SQLiteStatement statement = db.compileStatement(sql);
        try {
            bind(statement, args);
            long id = statement.executeInsert();
            if (id >= 0) return id;
        } finally {
            statement.close();
        }
        try (Cursor cursor = db.rawQuery("SELECT last_insert_rowid()", null)) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0L;
        }
    }

    @Override
    public synchronized List<Map<String, Object>> query(String sql, Object... args) {
        String[] selectionArgs = null;
        if (args != null && args.length > 0) {
            selectionArgs = new String[args.length];
            for (int index = 0; index < args.length; index++) {
                Object value = args[index];
                selectionArgs[index] = value == null ? null : String.valueOf(value);
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        try (Cursor cursor = db.rawQuery(sql, selectionArgs)) {
            String[] columns = cursor.getColumnNames();
            while (cursor.moveToNext()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int index = 0; index < columns.length; index++) {
                    Object value;
                    switch (cursor.getType(index)) {
                        case Cursor.FIELD_TYPE_NULL:
                            value = null;
                            break;
                        case Cursor.FIELD_TYPE_INTEGER:
                            value = cursor.getLong(index);
                            break;
                        case Cursor.FIELD_TYPE_FLOAT:
                            value = cursor.getDouble(index);
                            break;
                        case Cursor.FIELD_TYPE_BLOB:
                            value = cursor.getBlob(index);
                            break;
                        default:
                            value = cursor.getString(index);
                            break;
                    }
                    row.put(columns[index], value);
                }
                rows.add(row);
            }
        }
        return rows;
    }

    @Override
    public synchronized void begin() {
        if (inTransaction) throw new IllegalStateException("Transaction already active");
        db.beginTransaction();
        inTransaction = true;
    }

    @Override
    public synchronized void commit() {
        if (!inTransaction) return;
        try {
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
            inTransaction = false;
        }
    }

    @Override
    public synchronized void rollback() {
        if (!inTransaction) return;
        try {
            db.endTransaction();
        } finally {
            inTransaction = false;
        }
    }

    @Override
    public synchronized void close() {
        db.close();
    }
}

package com.homeinventory.app.core;

/** Error carrying the HTTP status the local API should return. */
public class InventoryException extends RuntimeException {
    public final int status;

    public InventoryException(String message, int status) {
        super(message);
        this.status = status;
    }

    public static InventoryException validation(String message) {
        return new InventoryException(message, 400);
    }

    public static InventoryException notFound(String message) {
        return new InventoryException(message, 404);
    }

    public static InventoryException conflict(String message) {
        return new InventoryException(message, 409);
    }
}

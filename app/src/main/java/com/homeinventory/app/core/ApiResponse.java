package com.homeinventory.app.core;

import java.nio.charset.StandardCharsets;

/** Result of a local API request. */
public final class ApiResponse {
    public final int status;
    public final String contentType;
    public final byte[] body;
    public final String filename;

    public ApiResponse(int status, String contentType, byte[] body, String filename) {
        this.status = status;
        this.contentType = contentType;
        this.body = body;
        this.filename = filename;
    }

    public String bodyText() {
        return new String(body, StandardCharsets.UTF_8);
    }

    public String reasonPhrase() {
        switch (status) {
            case 200: return "OK";
            case 201: return "Created";
            case 400: return "Bad Request";
            case 404: return "Not Found";
            case 409: return "Conflict";
            case 500: return "Internal Server Error";
            default: return "OK";
        }
    }
}

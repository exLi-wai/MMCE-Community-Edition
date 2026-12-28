package com.lw.modularmachine.util.json;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;

import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

/** Shared JSON syntax and formatting. Callers own their schemas and size limits. */
public final class JsonIO {

    private static final Gson COMPACT = new Gson();
    private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().create();

    private JsonIO() {}

    public static JsonObject parseObject(String source) {
        return parseObject(new StringReader(source));
    }

    public static JsonObject parseObject(Reader source) {
        return JsonParser.parseReader(source).getAsJsonObject();
    }

    /** Reject malformed UTF-8 instead of silently inserting replacement characters. */
    public static JsonElement parseUtf8(byte[] bytes) {
        var input = new ByteArrayInputStream(bytes);

        return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8.newDecoder()));
    }

    /** For callers that must check duplicate keys and budgets before building a tree. */
    public static JsonReader strictReader(String source) {
        var reader = new JsonReader(new StringReader(source));
        reader.setLenient(false);

        return reader;
    }

    /** Preserve explicit null members and leave HTML characters unescaped. */
    public static String compactWithNulls(JsonObject root) {
        return root.toString();
    }

    public static String compact(JsonObject root) {
        return COMPACT.toJson(root);
    }

    public static String pretty(JsonObject root) {
        return PRETTY.toJson(root);
    }
}

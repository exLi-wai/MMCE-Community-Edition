package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.util.json.JsonIO;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;

/**
 * Charge every value before allocating it. The longest valid path includes eight nested conditions and their arrays.
 */
final class UiTemplateJson {

    private static final int MAX_DEPTH = 24;
    private static final int MAX_NODES = 4096;
    private int nodes;

    static JsonObject read(String source) {
        try (var reader = JsonIO.strictReader(source)) {
            var root = new UiTemplateJson().readValue(reader, 1).getAsJsonObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IllegalArgumentException("Trailing UI data");
            }
            return root;
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Invalid UI JSON", invalid);
        }
    }

    private JsonElement readValue(JsonReader reader, int depth) throws IOException {
        if (depth > MAX_DEPTH || ++nodes > MAX_NODES) {
            throw new IllegalArgumentException("UI JSON depth or node budget exceeded");
        }
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var value = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (value.has(name)) {
                        throw new IllegalArgumentException("Duplicate UI field " + name);
                    }
                    value.add(name, readValue(reader, depth + 1));
                }
                reader.endObject();
                yield value;
            }
            case BEGIN_ARRAY -> {
                var value = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    if (value.size() >= UiTemplateLoader.MAX_ELEMENTS) {
                        throw new IllegalArgumentException("Too many UI entries");
                    }
                    value.add(readValue(reader, depth + 1));
                }
                reader.endArray();
                yield value;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> number(reader.nextString());
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            default -> throw new IllegalArgumentException("Invalid UI value");
        };
    }

    private static JsonPrimitive number(String token) {
        // Keep the lexical distinction even for 1.0 and 1e0. Never round an integer through double.
        if (token.indexOf('.') < 0 && token.indexOf('e') < 0 && token.indexOf('E') < 0) {
            return new JsonPrimitive(Long.parseLong(token));
        }
        double number = Double.parseDouble(token);
        if (!Double.isFinite(number)) {
            throw new IllegalArgumentException("Non-finite UI number");
        }
        return new JsonPrimitive(number);
    }
}

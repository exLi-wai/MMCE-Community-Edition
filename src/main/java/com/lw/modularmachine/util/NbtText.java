package com.lw.modularmachine.util;

import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/**
 * Lossless storage across the unsigned-short byte length of NBT modified UTF-8.
 */
public final class NbtText {

    // Each UTF-16 code unit needs at most three bytes in DataOutput.writeUTF.
    private static final int CHUNK = 65535 / 3;

    private NbtText() {}

    public static Tag encode(String value) {
        if (value.length() <= CHUNK) {
            return StringTag.valueOf(value);
        }
        return chunks(value);
    }

    private static ListTag chunks(String value) {
        var parts = new ListTag();
        int start = 0;
        do {
            int end = start + Math.min(CHUNK, value.length() - start);
            if (end < value.length() && Character.isHighSurrogate(value.charAt(end - 1))) {
                end--;
            }
            parts.add(StringTag.valueOf(value.substring(start, end)));
            start = end;
        } while (start < value.length());
        return parts;
    }

    public static String decode(Tag tag) {
        if (tag instanceof StringTag text) {
            return text.getAsString();
        }
        if (!(tag instanceof ListTag parts) || parts.isEmpty() || parts.getElementType() != Tag.TAG_STRING) {
            throw new IllegalArgumentException("Invalid NBT text segments");
        }
        var value = new StringBuilder();
        for (var part : parts) {
            value.append(part.getAsString());
        }
        return value.toString();
    }

    /**
     * Keep normal string lists intact. NBT requires every element of a list to have
     * the same type.
     */
    public static ListTag encodeLines(ListTag lines) {
        if (lines.stream().noneMatch(line -> line.getAsString().length() > CHUNK)) {
            return lines;
        }
        var encoded = new ListTag();
        for (var line : lines) {
            encoded.add(chunks(line.getAsString()));
        }
        return encoded;
    }

    public static ListTag decodeLines(ListTag lines) {
        if (lines.getElementType() != Tag.TAG_LIST) {
            return lines;
        }
        var decoded = new ListTag();
        for (var line : lines) {
            decoded.add(StringTag.valueOf(decode(line)));
        }
        return decoded;
    }
}

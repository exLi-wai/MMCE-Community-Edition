package com.lw.modularmachine.network.upgrade;

import net.minecraft.network.RegistryFriendlyByteBuf;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Internal UTF-8 text inside a fully assembled upgrade snapshot. */
final class UpgradeTextCodec {

    private UpgradeTextCodec() {}

    static void write(RegistryFriendlyByteBuf buffer, List<String> lines) {
        buffer.writeVarInt(lines.size());
        for (String line : lines) {
            buffer.writeByteArray(line.getBytes(StandardCharsets.UTF_8));
        }
    }

    static List<String> read(RegistryFriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 0 || count > buffer.readableBytes()) {
            throw new IllegalArgumentException("Invalid description count");
        }
        var lines = new ArrayList<String>();
        for (int i = 0; i < count; i++) {
            int length = buffer.readVarInt();
            if (length < 0 || length > buffer.readableBytes()) {
                throw new IllegalArgumentException("Incomplete description");
            }
            lines.add(buffer.toString(buffer.readerIndex(), length, StandardCharsets.UTF_8));
            buffer.skipBytes(length);
        }
        return List.copyOf(lines);
    }
}

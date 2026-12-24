package com.lw.modularmachine.network.machine;

import net.minecraft.network.RegistryFriendlyByteBuf;

import static com.lw.modularmachine.network.machine.MachinePayloads.MAX_TEXT_LENGTH;

/** Shared bounded text encoding for machine payloads. */
final class MachinePayloadText {

    private MachinePayloadText() {}

    static void writeText(RegistryFriendlyByteBuf buffer, String value) {
        requireText(value);
        buffer.writeUtf(value, MAX_TEXT_LENGTH);
    }

    static String readText(RegistryFriendlyByteBuf buffer) {
        return buffer.readUtf(MAX_TEXT_LENGTH);
    }

    static void requireText(String value) {
        if (value == null || value.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("Invalid payload text");
        }
    }
}

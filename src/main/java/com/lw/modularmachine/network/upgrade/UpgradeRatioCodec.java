package com.lw.modularmachine.network.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeRatio.Display;

import net.minecraft.network.RegistryFriendlyByteBuf;

/** Internal menu projection. Neither wire form carries production factors. */
public final class UpgradeRatioCodec {

    private UpgradeRatioCodec() {}

    public static void write(RegistryFriendlyByteBuf buffer, Display value) {
        if (value.exponent() == 0) {
            buffer.writeByte(0);
            buffer.writeVarLong(value.whole());
        } else {
            buffer.writeByte(1);
            buffer.writeVarLong(value.exponent());
            buffer.writeByte((int) value.whole());
        }
        buffer.writeByte(value.cents());
    }

    public static Display read(RegistryFriendlyByteBuf buffer) {
        return switch (buffer.readUnsignedByte()) {
            case 0 -> new Display(readPositiveOrZero(buffer), buffer.readUnsignedByte(), 0);
            case 1 -> {
                long exponent = readPositiveOrZero(buffer);
                if (exponent == 0) {
                    throw new IllegalArgumentException("Missing scientific exponent");
                }
                yield new Display(buffer.readUnsignedByte(), buffer.readUnsignedByte(), exponent);
            }
            default -> throw new IllegalArgumentException("Unknown upgrade ratio encoding");
        };
    }

    private static long readPositiveOrZero(RegistryFriendlyByteBuf buffer) {
        int start = buffer.readerIndex();
        long value = buffer.readVarLong();
        if (value < 0 || buffer.readerIndex() - start > 9) {
            throw new IllegalArgumentException("Invalid upgrade display integer");
        }

        return value;
    }
}

package com.lw.modularmachine.network.appearance;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.network.MachineNetwork;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.Objects;

/**
 * Compact client update for machine casing tint; never sends component
 * inventories.
 */
public final class MachineColorPayloads {

    public static final MachineNetwork.Message<Update> TYPE = MachineNetwork.message(Update.class,
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "machine_color"));
    public static final StreamCodec<RegistryFriendlyByteBuf, Update> CODEC = StreamCodec.composite(
            ResourceLocation.STREAM_CODEC,
            Update::dimension,
            BlockPos.STREAM_CODEC,
            Update::position,
            ByteBufCodecs.INT,
            Update::color,
            Update::new);

    private MachineColorPayloads() {}

    public record Update(ResourceLocation dimension, BlockPos position, int color) {

        public Update {
            Objects.requireNonNull(dimension, "dimension");
            position = position.immutable();
            if ((color & ~0xFFFFFF) != 0) {
                throw new IllegalArgumentException("Invalid machine RGB color");
            }
        }
    }

    public static void publish(ServerLevel level, BlockPos position, int color) {
        var update = new Update(level.dimension().location(), position, color & 0xFFFFFF);
        MachineNetwork.sendToTrackingChunk(level, new ChunkPos(position), TYPE, update);
    }
}

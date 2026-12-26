package com.lw.modularmachine.network.assembly;

import com.lw.modularmachine.machine.assembly.AssemblyPattern;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.util.minecraft.state.BlockStateValues;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Request-scoped projection; no client-supplied coordinates or material
 * authority.
 */
public final class ProjectionPayloads {

    private static final int MAX_PACKET_ENTRIES = 256;
    private static final int PACKET_BYTE_TARGET = 48 * 1024;
    public static final MachineNetwork.Message<Snapshot> TYPE = MachineNetwork.message(Snapshot.class,
            ResourceLocation.fromNamespaceAndPath("mmcece", "projection"));
    public static final MachineNetwork.Message<Stop> STOP = MachineNetwork.message(Stop.class,
            ResourceLocation.fromNamespaceAndPath("mmcece", "projection_stop"));

    public record Stop(long request) {

        public Stop {
            if (request < 0) {
                throw new IllegalArgumentException("Invalid projection request");
            }
        }
    }

    public record Entry(BlockPos position, List<BlockState> states, List<String> properties) {

        public Entry {
            position = position.immutable();
            states = List.copyOf(states);
            properties = List.copyOf(properties);
        }

        public boolean matches(BlockState actual) {
            return BlockStateValues.matchesAny(states, properties, actual);
        }
    }

    public record Snapshot(
                           long request,
                           long epoch,
                           ResourceLocation dimension,
                           ResourceLocation machine,
                           BlockPos origin,
                           int start,
                           int total,
                           List<Entry> entries) {

        public Snapshot {
            origin = origin.immutable();
            entries = List.copyOf(entries);
            if (request < 0 || epoch < 0 || start < -1 || total < 0 || entries.size() > MAX_PACKET_ENTRIES || start >= 0 && start + entries.size() > total) {
                throw new IllegalArgumentException("Invalid projection chunk");
            }
        }
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, Snapshot> CODEC = StreamCodec.of(ProjectionPayloads::write, ProjectionPayloads::read);
    public static final StreamCodec<RegistryFriendlyByteBuf, Stop> STOP_CODEC = StreamCodec.of(
            (buffer, value) -> buffer.writeVarLong(value.request()), buffer -> new Stop(buffer.readVarLong()));

    private ProjectionPayloads() {}

    public static void stop(long request) {
        MachineNetwork.sendToServer(STOP, new Stop(request));
    }

    public static void begin(ServerPlayer player, long request, long epoch, ResourceLocation machine, BlockPos origin, int total) {
        MachineNetwork.sendToPlayer(
                player,
                TYPE,
                new Snapshot(request, epoch, player.level().dimension().location(), machine, origin, 0, total, List.of()));
    }

    /** One bounded packet per call. The caller controls fair per-tick streaming. */
    public static int sendChunk(ServerPlayer player, AssemblyPattern pattern, long request, List<Entry> entries, int start) {
        int end = chunkEnd(entries, start);
        MachineNetwork.sendToPlayer(
                player,
                TYPE,
                new Snapshot(
                        request,
                        pattern.epoch(),
                        player.level().dimension().location(),
                        pattern.machine(),
                        pattern.origin(),
                        start,
                        entries.size(),
                        entries.subList(start, end)));
        return end;
    }

    /** Internal: shared bounded projection packet chunking. */
    public static int chunkEnd(List<Entry> entries, int start) {
        int end = start;
        long bytes = 512;
        while (end < entries.size() && end - start < MAX_PACKET_ENTRIES) {
            var entry = entries.get(end);
            long cost = 32L + (long) entry.states().size() * 5;
            for (String property : entry.properties()) {
                cost += 5L + (long) property.length() * 3;
            }
            if (end > start && bytes + cost > PACKET_BYTE_TARGET) {
                break;
            }
            bytes += cost;
            end++;
        }
        return end;
    }

    public static void clear(ServerPlayer player, long request) {
        MachineNetwork.sendToPlayer(
                player,
                TYPE,
                new Snapshot(
                        request,
                        0,
                        player.level().dimension().location(),
                        ResourceLocation.fromNamespaceAndPath("mmcece", "none"),
                        BlockPos.ZERO,
                        -1,
                        0,
                        List.of()));
    }

    /** Internal: shared projection snapshot wire codec. */
    public static void write(RegistryFriendlyByteBuf b, Snapshot s) {
        b.writeVarLong(s.request());
        b.writeVarLong(s.epoch());
        b.writeResourceLocation(s.dimension());
        b.writeResourceLocation(s.machine());
        b.writeBlockPos(s.origin());
        b.writeInt(s.start());
        b.writeVarInt(s.total());
        b.writeVarInt(s.entries().size());
        for (var entry : s.entries()) {
            b.writeVarInt(entry.properties().size());
            for (String property : entry.properties()) {
                b.writeUtf(property, 64);
            }
            b.writeBlockPos(entry.position());
            b.writeVarInt(entry.states().size());
            for (var state : entry.states()) {
                b.writeVarInt(Block.getId(state));
            }
        }
    }

    /** Internal: shared projection snapshot wire codec. */
    public static Snapshot read(RegistryFriendlyByteBuf b) {
        long request = b.readVarLong(), epoch = b.readVarLong();
        var dimension = b.readResourceLocation();
        var machine = b.readResourceLocation();
        var origin = b.readBlockPos();
        int start = b.readInt(), total = b.readVarInt(), size = b.readVarInt();
        if (size < 0 || size > MAX_PACKET_ENTRIES) {
            throw new IllegalArgumentException("Too many projection entries");
        }
        var entries = new ArrayList<Entry>();
        for (int i = 0; i < size; i++) {
            int constraints = b.readVarInt();
            if (constraints < 0 || constraints > b.readableBytes()) {
                throw new IllegalArgumentException("Invalid preview constraints");
            }
            var properties = new ArrayList<String>();
            for (int j = 0; j < constraints; j++) {
                properties.add(b.readUtf(64));
            }
            var pos = b.readBlockPos();
            int count = b.readVarInt();
            // Each state ID needs at least one byte; never trust a count beyond this
            // packet.
            if (count < 0 || count > b.readableBytes()) {
                throw new IllegalArgumentException("Invalid projection candidate count");
            }
            var states = new ArrayList<BlockState>();
            for (int j = 0; j < count; j++) {
                states.add(Block.stateById(b.readVarInt()));
            }
            entries.add(new Entry(pos, states, properties));
        }
        return new Snapshot(request, epoch, dimension, machine, origin, start, total, entries);
    }
}

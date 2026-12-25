package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * Internal capture adapters. Callers establish server affinity and live hatch
 * identity before accessing storage.
 */
public final class HatchResourceAccess {

    @FunctionalInterface
    public interface Quantity {

        long read(HatchChannel hatch, int tank);
    }

    public record Adapter(
                          ToIntFunction<HatchChannel> tanks,
                          Quantity amount,
                          Quantity capacity,
                          Function<HatchChannel, Component> status) {

        public Adapter {
            Objects.requireNonNull(tanks, "tanks");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(capacity, "capacity");
            Objects.requireNonNull(status, "status");
        }
    }

    private static final Map<ResourceType, Adapter> ADAPTERS = new LinkedHashMap<>();
    private static Map<ResourceType, Adapter> frozen;

    static {
        register(
                ResourceType.ITEM,
                new Adapter(
                        hatch -> 1,
                        (hatch, tank) -> 0,
                        (hatch, tank) -> 0,
                        hatch -> Component.translatable("message.mmcece.item_port", hatch.resources().inventory().getSlots())));
        register(
                ResourceType.FLUID,
                new Adapter(
                        hatch -> hatch.resources().fluids().count(),
                        (hatch, tank) -> hatch.resources().fluidTank(tank).getFluidAmount(),
                        (hatch, tank) -> hatch.resources().fluidTank(tank).getCapacity(),
                        hatch -> Component.translatable(
                                "message.mmcece.fluid_port",
                                hatch.resources().fluidTank().getFluidAmount(),
                                hatch.resources().fluidTank().getCapacity())));
        register(
                ResourceType.ENERGY,
                new Adapter(
                        hatch -> 1,
                        (hatch, tank) -> hatch.resources().energy().committedAmount(),
                        (hatch, tank) -> hatch.resources().energy().capacity(),
                        hatch -> Component.translatable(
                                "message.mmcece.energy_port",
                                hatch.resources().energy().committedAmount(),
                                hatch.resources().energy().capacity(),
                                hatch.resources().energy().transferLimit())));
        register(
                ResourceType.CHEMICAL,
                new Adapter(
                        hatch -> hatch.resources().chemicals().count(),
                        (hatch, tank) -> hatch.resources().chemicalTank(tank).getAmount(),
                        (hatch, tank) -> hatch.resources().chemicalTank(tank).getCapacity(),
                        hatch -> Component.translatable(
                                "message.mmcece.chemical_port",
                                hatch.resources().chemicalTank().getAmount(),
                                hatch.resources().chemicalTank().getCapacity())));
    }

    private HatchResourceAccess() {}

    /**
     * Main-thread lookup only. Callers decide whether a busy hatch can participate.
     */
    public static @Nullable ResourceHatchHost loaded(ServerLevel level, BlockPos position) {
        if (!level.hasChunkAt(position) || !(level.getBlockEntity(position) instanceof ResourceHatchHost host) || host.isRemoved() || host.getLevel() != level || !position.equals(host.getBlockPos())) {
            return null;
        }
        return host;
    }

    /** The fixed energy bridge still uses the single, primary hatch. */
    public static @Nullable ResourceHatchHost loaded(ServerLevel level, BlockPos position, HatchKind kind) {
        var host = loaded(level, position);
        if (host == null || host.hatchChannels().size() != 1 || host.resources().owner() != host || host.resources().kind() != kind || !host.resources().schemaSupported()) {
            return null;
        }
        return host;
    }

    /** Reject foreign owners and aliases which expose another channel's storage. */
    public static @Nullable HatchChannel channel(ResourceHatchHost host, String id, HatchKind kind) {
        var channel = host.hatchChannel(id).orElse(null);
        if (channel == null || channel.host() != host || !id.equals(channel.id()) || channel.kind() != kind) {
            return null;
        }
        var resources = channel.resources();
        if (resources.owner() != host || resources.host() != host || !id.equals(resources.id()) || resources.kind() != kind || !resources.storage().ownedBy(resources.owner()) || !resources.schemaSupported()) {
            return null;
        }
        return channel;
    }

    public static boolean current(ServerLevel level, BlockPos position, ResourceHatchHost host, HatchChannel channel, ResourceHatchComponent resources) {
        return loaded(level, position) == host && channel(host, resources.id(), resources.kind()) == channel && channel.resources() == resources;
    }

    public static synchronized void register(ResourceType type, Adapter adapter) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(adapter, "adapter");
        if (frozen != null) {
            throw new IllegalStateException("Resource capture registration is closed");
        }
        if (ADAPTERS.putIfAbsent(type, adapter) != null) {
            throw new IllegalArgumentException("Duplicate resource capture adapter: " + type.id());
        }
    }

    public static synchronized Adapter require(ResourceType type) {
        if (frozen == null) {
            for (var registered : ADAPTERS.keySet()) {
                ResourceTypeRegistry.requireRegistered(registered);
            }
            frozen = Map.copyOf(ADAPTERS);
        }
        var adapter = frozen.get(type);
        if (adapter == null) {
            throw new IllegalArgumentException("No storage capture adapter for resource: " + type.id());
        }
        return adapter;
    }
}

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
 * Internal capture adapters. Callers establish server affinity and live port
 * identity before accessing storage.
 */
public final class PortResourceAccess {

    @FunctionalInterface
    public interface Quantity {

        long read(ResourcePortHost port, int tank);
    }

    public record Adapter(
                          ToIntFunction<ResourcePortHost> tanks,
                          Quantity amount,
                          Quantity capacity,
                          Function<ResourcePortHost, Component> status) {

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
                        port -> 1,
                        (port, tank) -> 0,
                        (port, tank) -> 0,
                        port -> Component.translatable("message.mmcece.item_port", port.resources().inventory().getSlots())));
        register(
                ResourceType.FLUID,
                new Adapter(
                        port -> port.resources().fluids().count(),
                        (port, tank) -> port.resources().fluidTank(tank).getFluidAmount(),
                        (port, tank) -> port.resources().fluidTank(tank).getCapacity(),
                        port -> Component.translatable(
                                "message.mmcece.fluid_port",
                                port.resources().fluidTank().getFluidAmount(),
                                port.resources().fluidTank().getCapacity())));
        register(
                ResourceType.ENERGY,
                new Adapter(
                        port -> 1,
                        (port, tank) -> port.resources().energy().committedAmount(),
                        (port, tank) -> port.resources().energy().capacity(),
                        port -> Component.translatable(
                                "message.mmcece.energy_port",
                                port.resources().energy().committedAmount(),
                                port.resources().energy().capacity(),
                                port.resources().energy().transferLimit())));
        register(
                ResourceType.CHEMICAL,
                new Adapter(
                        port -> port.resources().chemicals().count(),
                        (port, tank) -> port.resources().chemicalTank(tank).getAmount(),
                        (port, tank) -> port.resources().chemicalTank(tank).getCapacity(),
                        port -> Component.translatable(
                                "message.mmcece.chemical_port",
                                port.resources().chemicalTank().getAmount(),
                                port.resources().chemicalTank().getCapacity())));
    }

    private PortResourceAccess() {}

    /**
     * Main-thread lookup only. Callers decide whether a busy port can participate.
     */
    public static @Nullable ResourcePortHost loaded(ServerLevel level, BlockPos position, PortKind kind) {
        if (!level.hasChunkAt(position) || !(level.getBlockEntity(position) instanceof ResourcePortHost port) || port.isRemoved() || port.getLevel() != level || port.resources().owner() != port || port.resources().kind() != kind || !port.resources().schemaSupported()) {
            return null;
        }
        return port;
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

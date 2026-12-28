package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidUtil;

import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Internal capture adapters. Callers establish server affinity and live hatch
 * identity before accessing storage.
 */
public final class HatchResourceAccess {

    @FunctionalInterface
    public interface Transfer {

        boolean interact(Player player, InteractionHand hand, ResourceHatchComponent target);
    }

    public record Container(Predicate<ItemStack> accepts, Transfer transfer) {}

    /** Compile once per block. A menu already has an exact channel and skips this search. */
    public static final class Containers {

        private final List<HatchChannelSpec> ordered;

        public Containers(HatchDefinition definition) {
            ordered = definition.channels().stream().filter(channel -> channel.spec().supportsContainer())
                    .sorted(Comparator.comparingInt((HatchChannelSpec channel) -> channel.spec().containerPriority()).reversed()).toList();
        }

        public boolean accepts(ItemStack stack) {
            for (var channel : ordered) {
                var container = require(channel.spec().resource()).container();
                if (container != null && container.accepts().test(stack)) {
                    return true;
                }
            }
            return false;
        }

        public boolean interact(ResourceHatchHost host, Player player, InteractionHand hand) {
            for (var channel : ordered) {
                var target = host.hatchChannel(channel.id()).orElse(null);
                if (target != null && target.host() == host && target.id().equals(channel.id()) && target.spec().equals(channel.spec()) && target.resources().interact(player, hand)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Only interaction and localized status need a per-resource runtime binding. */
    public record Adapter(@Nullable Container container, Function<ResourceHatchComponent, Component> status) {

        public Adapter {
            Objects.requireNonNull(status, "status");
        }
    }

    private static final Map<ResourceType, Adapter> ADAPTERS = new LinkedHashMap<>();
    private static Map<ResourceType, Adapter> frozen;

    static {
        register(ResourceType.ITEM, new Adapter(null,
                hatch -> Component.translatable("message.mmcece.item_port", hatch.inventory().getSlots())));
        register(ResourceType.FLUID, new Adapter(
                new Container(stack -> FluidUtil.getFluidHandler(stack).isPresent(),
                        (player, hand, target) -> target.fluids().interact(player, hand)),
                hatch -> Component.translatable("message.mmcece.fluid_port",
                        hatch.fluidTank().getFluidAmount(), hatch.fluidTank().getCapacity())));
        register(ResourceType.ENERGY, new Adapter(null,
                hatch -> Component.translatable("message.mmcece.energy_port",
                        hatch.energy().committedAmount(), hatch.energy().capacity(), hatch.energy().transferLimit())));
        register(ResourceType.CHEMICAL, new Adapter(
                new Container(ChemicalPlatform::hasContainer, ChemicalPlatform::interact),
                hatch -> Component.translatable("message.mmcece.chemical_port",
                        hatch.chemicalTank().getAmount(), hatch.chemicalTank().getCapacity())));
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

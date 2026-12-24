package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.upgrade.UpgradeDescriptions;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeScriptType;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Server-authored presentation snapshots; no tooltip callback receives a live
 * bus or stack.
 */
public final class UpgradeDescriptionService {

    private record Cached(long epoch, long revision, long bindingRevision, List<String> lines) {}

    private static final Map<UpgradeBusBlockEntity, Cached> BUS = new WeakHashMap<>();
    private static final Set<ResourceLocation> REPORTED = new HashSet<>();
    private static long reportedEpoch = -1;

    private UpgradeDescriptionService() {}

    public static List<String> bus(UpgradeBusBlockEntity bus) {
        var catalog = UpgradeCatalogService.snapshot();
        var cached = BUS.get(bus);
        if (cached != null && cached.epoch() == catalog.epoch() && cached.revision() == bus.upgradeRevision() && cached.bindingRevision() == bus.bindingRevision()) {
            return cached.lines();
        }
        var lines = new ArrayList<String>();
        for (int slot = 0; slot < bus.slotCount(); slot++) {
            var stack = bus.inventory().getStackInSlot(slot).copy();
            var next = describe(stack, true, bus.boundMachine().orElse(null), bus.getBlockPos());
            lines.addAll(next);
        }
        var result = List.copyOf(lines);
        BUS.put(bus, new Cached(catalog.epoch(), bus.upgradeRevision(), bus.bindingRevision(), result));
        return result;
    }

    public static List<String> describe(ItemStack stack, boolean bus, ResourceLocation machine, BlockPos position) {
        var server = UpgradeHandlerRegistry.requireServer();
        var catalog = UpgradeCatalogService.snapshot();
        var lines = new ArrayList<String>();
        for (var definition : catalog.matches(stack)) {
            var registered = catalog.types().get(definition.effect().id());
            if (registered == null) {
                continue;
            }
            var next = describeType(stack, bus, machine, position, catalog, registered, definition, server);
            if (UpgradeCatalogService.snapshot() != catalog) {
                return List.of();
            }
            lines.addAll(next);
        }
        return List.copyOf(lines);
    }

    private static List<String> describeType(ItemStack stack, boolean bus, ResourceLocation machine, BlockPos position, UpgradeCatalogService.Snapshot catalog, UpgradeScriptType registered, UpgradeDefinition definition, MinecraftServer server) {
        var lines = new ArrayList<String>();
        lines.add(registered.type().localizedName());
        var handler = bus ? registered.busDescription() : registered.description();
        if (handler == null) {
            lines.addAll(registered.type().descriptions());
        } else {
            try {
                var encoded = stack.save(server.registryAccess());
                if (!(encoded instanceof CompoundTag data)) {
                    return List.of();
                }
                UpgradeDataSnapshots.validate(data, 65_536, 4096, 32);
                var context = new UpgradeDescriptions.Context(
                        registered.type(),
                        definition.item(),
                        stack.getCount(),
                        data,
                        machine,
                        position);
                UpgradeCallbackGuard.enterDescription();
                try {
                    lines.addAll(UpgradeDescriptions.validate(handler.describe(context)));
                } finally {
                    UpgradeCallbackGuard.exitDescription();
                }
            } catch (RuntimeException invalid) {
                if (reportedEpoch != catalog.epoch()) {
                    REPORTED.clear();
                    reportedEpoch = catalog.epoch();
                }
                if (REPORTED.add(definition.effect().id())) {
                    ModularMachine.LOGGER.warn("Invalid upgrade description: {}", definition.effect().id(), invalid);
                }
            }
        }
        return lines;
    }

    static void clear() {
        BUS.clear();
        REPORTED.clear();
        reportedEpoch = -1;
    }
}

package com.lw.modularmachine.integration.mekanism;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.util.thread.ServerThreadGuard;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.fluids.FluidStack;

import mekanism.common.MekanismLang;
import mekanism.common.integration.lookingat.FluidElement;
import mekanism.common.integration.lookingat.jade.JadeLookingAtHelper;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IServerDataProvider;
import snownee.jade.api.IWailaCommonRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.WailaPlugin;

import java.util.ArrayList;
import java.util.LinkedHashMap;

/** Keep Mekanism's native tooltip within Jade's response budget. */
@WailaPlugin("mekanism")
public final class CombinedHatchJadePlugin implements IWailaPlugin, IServerDataProvider<BlockAccessor> {

    private static final ResourceLocation UID = ResourceLocation.fromNamespaceAndPath("mmcece", "compact_mek_tanks");
    private static final String DATA = "mek_data";
    // Jade removes the largest field above 16 KiB. Leave space for items and other providers.
    private static final int MAX_BYTES = 8192;
    private static final int CHEMICAL_BYTES = 5400;

    @Override
    public void register(IWailaCommonRegistration registration) {
        registration.registerBlockDataProvider(this, MachineHatchBlockEntity.class);
    }

    @Override
    public ResourceLocation getUid() {
        return UID;
    }

    @Override
    public int getDefaultPriority() {
        // Run after Mekanism has written its list, before Jade drops oversized fields.
        return 10000;
    }

    @Override
    public boolean shouldRequestData(BlockAccessor accessor) {
        return accessor.getBlockEntity() instanceof MachineHatchBlockEntity hatch && hatch.hatchChannels().size() > 1 &&
                hatch.hatchChannels().stream().anyMatch(channel -> channel.kind().resource() == ResourceType.CHEMICAL);
    }

    @Override
    public void appendServerData(CompoundTag data, BlockAccessor accessor) {
        if (!(accessor.getBlockEntity() instanceof MachineHatchBlockEntity hatch) || hatch.hatchChannels().size() < 2 || !(hatch.getLevel() instanceof ServerLevel level)) {
            return;
        }
        ServerThreadGuard.require(level, "Combined hatch Jade data");
        var source = data.getList(DATA, Tag.TAG_COMPOUND);
        if (source.isEmpty()) {
            return;
        }
        var result = new ListTag();
        var tanks = new LinkedHashMap<String, Tank>();
        var fullGroups = new ArrayList<Tank>();
        CompoundTag label = null;
        for (int i = 0; i < source.size(); i++) {
            var row = source.getCompound(i);
            if (row.contains("text")) {
                label = row;
                continue;
            }
            if (row.contains("chemical", Tag.TAG_COMPOUND)) {
                var chemical = row.getCompound("chemical");
                String id = chemical.getString("id");
                var tank = tanks.get(id);
                if (tank == null || !tank.merge(row)) {
                    if (tank != null) {
                        fullGroups.add(tank);
                    }
                    tanks.put(id, new Tank(label, row.copy()));
                }
            } else {
                if (label != null) {
                    result.add(label);
                }
                result.add(row);
            }
            label = null;
        }
        if (label != null) {
            result.add(label);
        }
        if (tanks.isEmpty()) {
            return;
        }
        var empty = tanks.remove("");
        fullGroups.addAll(tanks.values());
        for (var tank : fullGroups) {
            tank.append(result);
        }
        if (empty != null) {
            empty.append(result);
        }

        appendFluids(hatch, level, result);
        data.put(DATA, result);
    }

    private static void appendFluids(MachineHatchBlockEntity hatch, ServerLevel level, ListTag result) {
        // Mekanism hides Jade's fluid bars when mek_data is present, but only
        // collects fluids from its own block entities.
        var groups = new ArrayList<FluidElement>();
        channels:
        for (var channel : hatch.supported(ResourceType.FLUID)) {
            if (!channel.gaugeAvailable()) {
                continue;
            }
            var tank = channel.fluidTank();
            var fluid = tank.getFluid();
            if (fluid.isEmpty()) {
                continue;
            }
            int capacity = tank.getCapacity();
            for (int i = 0; i < groups.size(); i++) {
                var group = groups.get(i);
                if (FluidStack.isSameFluidSameComponents(group.getStored(), fluid) && group.getCapacity() <= Integer.MAX_VALUE - capacity) {
                    fluid.grow(group.getStored().getAmount());
                    capacity += group.getCapacity();
                    groups.set(i, new FluidElement(fluid, capacity));
                    continue channels;
                }
            }
            if (groups.size() < 8) {
                groups.add(new FluidElement(fluid, capacity));
            }
        }
        for (var group : groups) {
            var helper = new JadeLookingAtHelper(level.registryAccess());
            var fluid = group.getStored();
            helper.addText(MekanismLang.LIQUID.translate(fluid));
            helper.addFluidElement(group);
            var encoded = new CompoundTag();
            helper.finalizeData(encoded);
            var pair = encoded.getList(DATA, Tag.TAG_COMPOUND);
            if (result.sizeInBytes() + pair.sizeInBytes() > MAX_BYTES) {
                break;
            }
            result.addAll(pair);
        }
    }

    private record Tank(CompoundTag label, CompoundTag row) {

        boolean merge(CompoundTag next) {
            long capacity = row.getLong("max");
            long extra = next.getLong("max");
            if (extra > Long.MAX_VALUE - capacity) {
                return false;
            }
            row.putLong("max", capacity + extra);
            var chemical = row.getCompound("chemical");
            if (!chemical.isEmpty()) {
                chemical.putLong("amount", chemical.getLong("amount") + next.getCompound("chemical").getLong("amount"));
            }
            return true;
        }

        void append(ListTag rows) {
            int bytes = row.sizeInBytes();
            if (label != null) {
                bytes += label.sizeInBytes();
            }
            if (rows.sizeInBytes() + bytes <= CHEMICAL_BYTES) {
                if (label != null) {
                    rows.add(label);
                }
                rows.add(row);
            }
        }
    }
}

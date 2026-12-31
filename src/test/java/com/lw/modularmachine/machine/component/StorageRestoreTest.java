package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.BlockEntityComponent;
import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.storage.TransactionalFluidTank;
import com.lw.modularmachine.storage.TransactionalItemStackHandler;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.items.ItemStackHandler;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class StorageRestoreTest {

    private static final ResourceLocation GAS = ResourceLocation.parse("test:gas");
    private static RegistryAccess registries;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    private static final class Host extends MMBaseBlockEntity {

        final ItemStorageComponent items = addComponent(
                new ItemStorageComponent(this, "bus", 2, 64, StorageAccess.BOTH, 8, null));
        final ItemStorageComponent bulk = addComponent(new ItemStorageComponent(this, "bulk", 1, 256, StorageAccess.BOTH));
        final FluidStorageComponent fluids = addComponent(
                new FluidStorageComponent(this, "liquid", 2, 1000, StorageAccess.BOTH));
        final ChemicalStorageComponent chemicals = addComponent(
                new ChemicalStorageComponent(this, "gas", 2, 1000, StorageAccess.BOTH, null, id -> id.equals(GAS)));
        final EnergyStorageComponent energy = addComponent(
                new EnergyStorageComponent(this, "battery", 1000, 100, StorageAccess.BOTH));

        Host() {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), ClientSync.VISUAL);
        }

        void addProbe(BlockEntityComponent probe) {
            addComponent(probe);
        }
    }

    private static Host populated() {
        var host = new Host();
        var saved = new CompoundTag();
        var bus = new CompoundTag();
        var slots = new ItemStackHandler(4);
        slots.setStackInSlot(3, new ItemStack(Items.DIAMOND));
        bus.put("items", slots.serializeNBT(registries));
        saved.put("bus", bus);
        var battery = new CompoundTag();
        battery.putLong("energy", 37);
        var fraction = new CompoundTag();
        fraction.putString("numerator", "1");
        fraction.putString("denominator", "2");
        battery.put("energy_fraction", fraction);
        saved.put("battery", battery);
        var fluids = new ListTag();
        var chemicals = new ListTag();
        for (int i = 0; i < 2; i++) {
            var tank = new CompoundTag();
            tank.put("Fluid", new FluidStack(Fluids.WATER, 100 + i).save(registries));
            fluids.add(tank);
            chemicals.add(new ChemicalStackData(GAS, 10 + i).save());
        }
        var liquid = new CompoundTag();
        liquid.put("fluid", fluids);
        saved.put("liquid", liquid);
        var gas = new CompoundTag();
        gas.put("chemical", chemicals);
        saved.put("gas", gas);
        host.loadWithComponents(saved, registries);
        host.bulk.menuInventory().setStackInSlot(0, new ItemStack(Items.DIRT, 120));
        assertEquals(10, host.chemicals.tank(0).getAmount());
        assertEquals(4, host.items.capability().getSlots());
        assertEquals(37, host.energy.committedAmount());
        assertTrue(host.saveWithoutMetadata(registries).getCompound("battery").contains("energy_fraction"));
        return host;
    }

    @Test
    void fullLoadWithoutContentsMatchesFreshHost() {
        for (boolean includeKeys : List.of(false, true)) {
            var tag = new CompoundTag();
            if (includeKeys) {
                for (String key : List.of("bus", "bulk", "liquid", "gas", "battery")) {
                    tag.put(key, new CompoundTag());
                }
            }
            var reused = populated();
            var fresh = new Host();
            fresh.loadWithComponents(tag, registries);
            reused.loadWithComponents(tag, registries);
            assertEquals(2, reused.items.capability().getSlots());
            assertEquals(fresh.saveWithoutMetadata(registries), reused.saveWithoutMetadata(registries));
        }
    }

    @Test
    void retainedSlotResizeExpiresOpenMenusEvenIfTheOldSizeReturns() {
        var host = populated();
        var saved = host.saveWithoutMetadata(registries);
        var menu = host.items.menuInventory();
        host.loadWithComponents(saved, registries);
        assertTrue(menu.currentLayout());
        assertTrue(menu.getStackInSlot(3).is(Items.DIAMOND));

        host.loadWithComponents(new CompoundTag(), registries);
        assertFalse(menu.currentLayout());
        for (int slot = 0; slot < menu.getSlots(); slot++) {
            assertTrue(menu.getStackInSlot(slot).isEmpty());
        }
        var smaller = host.items.menuInventory();
        assertEquals(2, smaller.getSlots());
        host.loadWithComponents(saved, registries);
        assertFalse(smaller.currentLayout());
        assertFalse(menu.currentLayout());
        assertTrue(menu.extractItem(3, 1, false).isEmpty());
        assertTrue(host.items.menuInventory().getStackInSlot(3).is(Items.DIAMOND));
    }

    @Test
    void invalidLayoutsAreNotTreatedAsMissingContents() {
        var host = populated();
        var before = host.saveWithoutMetadata(registries);
        var invalid = new CompoundTag();
        var liquid = new CompoundTag();
        liquid.putString("fluid", "invalid");
        invalid.put("liquid", liquid);
        assertThrows(IllegalArgumentException.class, () -> host.loadWithComponents(invalid, registries));
        assertEquals(before, host.saveWithoutMetadata(registries));
        assertEquals(4, host.items.capability().getSlots());
        assertTrue(host.items.capability().getStackInSlot(3).is(Items.DIAMOND));
        assertEquals(120, host.bulk.capability().getStackInSlot(0).getCount());
        assertEquals(101, host.fluids.tank(1).getFluidAmount());
        host.loadWithComponents(new CompoundTag(), registries);
        assertTrue(host.fluids.tank(1).isEmpty());
    }

    @Test
    void invalidEnergyValuesStayQuarantinedWithoutLosingTheirOriginalTags() {
        var definition = HatchBuilder.create("battery").energyInput("power", 2048).energyOutput("other", 2048).build();
        var hatch = MultiChannelHostAndCapabilitiesTest.host(definition);
        var saved = hatch.saveWithoutMetadata(registries);
        saved.getCompound("mmcece_other").putLong("energy", 13);
        for (Tag value : List.of(LongTag.valueOf(-1), LongTag.valueOf(Long.MIN_VALUE), IntTag.valueOf(1),
                FloatTag.valueOf(1), DoubleTag.valueOf(1.75), DoubleTag.valueOf(Double.NaN),
                DoubleTag.valueOf(Double.POSITIVE_INFINITY), FloatTag.valueOf(Float.NEGATIVE_INFINITY), StringTag.valueOf("bad"))) {
            var damaged = saved.copy();
            var raw = damaged.getCompound("mmcece_power");
            raw.put("energy", value);
            raw.putString("extra", "preserve");
            hatch.loadWithComponents(damaged.copy(), registries);
            assertFalse(hatch.resources("power").schemaSupported(), value::toString);
            assertEquals(0, hatch.resources("power").energy().receiveEnergy(1, false));
            assertEquals(13, hatch.resources("other").energy().committedAmount());
            assertEquals(raw, hatch.saveWithoutMetadata(registries).getCompound("mmcece_power"));
        }
        for (long amount : new long[] { 0, 4096, Long.MAX_VALUE }) {
            saved.getCompound("mmcece_power").putLong("energy", amount);
            hatch.loadWithComponents(saved, registries);
            assertTrue(hatch.resources("power").schemaSupported());
            assertEquals(amount, hatch.resources("power").energy().committedAmount());
            assertEquals(saved.getCompound("mmcece_power"), hatch.saveWithoutMetadata(registries).getCompound("mmcece_power"));
        }
    }

    @Test
    void malformedRemaindersPreserveTheEntireEnergyChannel() {
        var hatch = MultiChannelHostAndCapabilitiesTest.host(HatchBuilder.create("battery").energyInput(2048).build());
        var saved = hatch.saveWithoutMetadata(registries);
        var raw = saved.getCompound("mmcece");
        raw.putLong("energy", 4096);
        for (Tag value : List.of(StringTag.valueOf("bad"), new CompoundTag(), fraction("-1", "2"),
                fraction("1", "0"), fraction("1", "-2"), fraction("2", "2"), fraction("3", "2"), fraction("1.5", "2"))) {
            raw.put("energy_fraction", value);
            hatch.loadWithComponents(saved.copy(), registries);
            assertFalse(hatch.resources().schemaSupported());
            assertEquals(raw, hatch.saveWithoutMetadata(registries).getCompound("mmcece"));
        }
        raw.remove("energy");
        raw.put("energy_fraction", fraction("1", "2"));
        hatch.loadWithComponents(saved.copy(), registries);
        assertFalse(hatch.resources().schemaSupported());
        assertEquals(raw, hatch.saveWithoutMetadata(registries).getCompound("mmcece"));
    }

    private static CompoundTag fraction(String numerator, String denominator) {
        var data = new CompoundTag();
        data.putString("numerator", numerator);
        data.putString("denominator", denominator);
        return data;
    }

    @Test
    void laterDecodeFailuresPreserveEveryStoreAndAllowRetry() {
        var host = populated();
        var before = host.saveWithoutMetadata(registries);
        var fluidView = host.fluids.tank(0);
        var chemicalView = host.chemicals.tank(0);
        var revisions = List.of(host.items, host.bulk, host.fluids, host.chemicals, host.energy).stream()
                .map(StorageComponent::revision).toList();
        for (String field : List.of("fluid", "chemical", "energy", "energy_fraction")) {
            var invalid = before.copy();
            invalid.remove("bus");
            invalid.remove("bulk");
            var fluids = invalid.getCompound("liquid").getList("fluid", Tag.TAG_COMPOUND);
            fluids.set(0, new CompoundTag());
            var chemicals = invalid.getCompound("gas").getList("chemical", Tag.TAG_COMPOUND);
            chemicals.set(0, new CompoundTag());
            switch (field) {
                case "fluid" -> fluids.getCompound(1).putString("Fluid", "broken");
                case "chemical" -> chemicals.getCompound(1).putLong("amount", -1);
                case "energy" -> invalid.getCompound("battery").putDouble(field, 1.75);
                case "energy_fraction" -> invalid.getCompound("battery").getCompound(field).putString("denominator", "0");
            }
            assertThrows(IllegalArgumentException.class, () -> host.loadWithComponents(invalid, registries), field);
            assertEquals(before, host.saveWithoutMetadata(registries), field);
            assertEquals(
                    revisions,
                    List.of(host.items, host.bulk, host.fluids, host.chemicals, host.energy).stream()
                            .map(StorageComponent::revision).toList());
        }
        host.loadWithComponents(new CompoundTag(), registries);
        assertTrue(fluidView.isEmpty());
        assertTrue(chemicalView.isEmpty());
        host.loadWithComponents(before, registries);
        assertEquals(100, fluidView.getFluidAmount());
        assertEquals(10, chemicalView.getAmount());
        assertEquals(before, host.saveWithoutMetadata(registries));
    }

    @Test
    void failedPreparationDoesNotInstallOrPublishAndBlocksReentrantLoads() {
        var host = populated();
        var before = host.saveWithoutMetadata(registries);
        var events = new ArrayList<String>();
        host.addProbe(new BlockEntityComponent.Staged() {

            @Override
            public PreparedLoad prepareLoad(CompoundTag tag, HolderLookup.Provider lookup) {
                assertThrows(IllegalStateException.class, () -> host.loadWithComponents(new CompoundTag(), lookup));
                assertThrows(IllegalStateException.class, () -> host.bulk.menuInventory().setStackInSlot(0, ItemStack.EMPTY));
                assertEquals(before, host.saveWithoutMetadata(lookup));
                return new PreparedLoad(() -> events.add("install"), () -> events.add("publish"));
            }
        });
        host.addProbe(new BlockEntityComponent.Staged() {

            @Override
            public PreparedLoad prepareLoad(CompoundTag tag, HolderLookup.Provider lookup) {
                if (tag.getBoolean("reject")) {
                    throw new IllegalArgumentException("Late decode failure");
                }
                return new PreparedLoad(() -> events.add("last"));
            }
        });
        var rejected = new CompoundTag();
        rejected.putBoolean("reject", true);
        assertThrows(IllegalArgumentException.class, () -> host.loadWithComponents(rejected, registries));
        assertTrue(events.isEmpty());
        assertEquals(before, host.saveWithoutMetadata(registries));
        host.loadWithComponents(new CompoundTag(), registries);
        assertEquals(List.of("install", "last", "publish"), events);
    }

    @Test
    void menuMovesNotifyOnceWhileOrdinaryReadsStayDetached() {
        var host = new Host();
        var wakes = new AtomicInteger();
        var bus = new ItemStorageComponent(host, "menu", 1, 64, StorageAccess.INPUT, 0, wakes::incrementAndGet);
        host.addProbe(bus);
        var menu = bus.menuInventory();
        menu.setStackInSlot(0, new ItemStack(Items.DIAMOND, 8));
        bus.inventory().getStackInSlot(0).shrink(1);
        bus.capability().getStackInSlot(0).shrink(1);
        assertEquals(8, menu.getStackInSlot(0).getCount());
        menu.getStackInSlot(0).shrink(3);
        assertEquals(0, wakes.get());
        menu.menuSlotChanged(0);
        menu.menuSlotChanged(0);
        assertEquals(1, wakes.get());
        assertEquals(5, bus.inventory().getStackInSlot(0).getCount());
        bus.detach();
        assertEquals(0, bus.capability().getSlots());
        assertTrue(bus.capability().getStackInSlot(0).isEmpty());
    }

    @Test
    void failedFluidDebitRollsBackItemsAndPublicationWaitsForResolution() {
        Runnable noop = () -> {};
        var items = new TransactionalItemStackHandler(1, noop, noop, noop);
        items.setStackInSlot(0, new ItemStack(Items.DIAMOND, 8));
        var tank = new TransactionalFluidTank(1000, noop, noop, noop, new FluidStack(Fluids.WATER, 100));
        var events = new ArrayList<String>();
        var leases = new ResourceStartLeases(noop, () -> events.add("revision"), () -> {
            assertFalse(items.isInTransaction());
            assertFalse(tank.isInTransaction());
            events.add("published");
        });
        for (int requested : List.of(101, 60)) {
            var transaction = new RecipeResourceTransaction();
            var item = transaction.phase().enlist(leases.item(items.acquire()), ResourceStartLeases.ItemStartLease::resolve);
            var fluid = transaction.phase()
                    .enlist(leases.fluid(tank.acquire()), ResourceStartLeases.FluidStartLease::resolve);
            item.replacePrepared(NonNullList.withSize(1, new ItemStack(Items.DIAMOND, 5)));
            boolean paid = fluid.drainExact(new FluidStack(Fluids.WATER, requested));
            assertEquals(requested == 60, paid);
            transaction.resolve(paid);
            assertEquals(paid ? 5 : 8, items.getStackInSlot(0).getCount());
            assertEquals(paid ? 40 : 100, tank.getFluidAmount());
            assertEquals(paid ? List.of("revision", "revision") : List.of(), events);
            item.publish();
            fluid.publish();
            item.publish();
            assertEquals(paid ? List.of("revision", "revision", "published", "published") : List.of(), events);
        }
    }

    @Test
    void fluidQueriesReturnDetachedStacks() {
        var host = populated();
        long revision = host.fluids.revision();
        host.fluids.getFluidInTank(0).shrink(1);
        host.fluids.tank(1).getFluid().shrink(1);
        assertEquals(100, host.fluids.getFluidInTank(0).getAmount());
        assertEquals(101, host.fluids.tank(1).getFluidAmount());
        assertEquals(revision, host.fluids.revision());
    }

    @Test
    void partialVisualUpdateAndUnauthorizedRestoreLeaveContentsIntact() {
        var host = populated();
        var before = host.saveWithoutMetadata(registries);
        host.handleUpdateTag(new CompoundTag(), registries);
        assertThrows(IllegalStateException.class, () -> host.items.restore(new CompoundTag(), registries));
        assertThrows(IllegalStateException.class, () -> host.fluids.prepareLoad(new CompoundTag(), registries));
        assertThrows(IllegalStateException.class, () -> host.chemicals.restore(new CompoundTag(), registries));
        assertThrows(IllegalStateException.class, () -> host.energy.restore(new CompoundTag(), registries));
        host.items.capability().getStackInSlot(3).shrink(1);
        host.items.inventory().getStackInSlot(3).shrink(1);
        assertThrows(IllegalStateException.class, () -> host.items.inventory().setStackInSlot(3, ItemStack.EMPTY));
        assertEquals(before, host.saveWithoutMetadata(registries));
    }
}

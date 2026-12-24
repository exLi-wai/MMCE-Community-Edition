package com.lw.modularmachine.blockentity.mmcece;

import com.lw.modularmachine.api.upgrade.UpgradeStartCost;

import net.minecraft.SharedConstants;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class UpgradeBusInventoryTest {

    private static final Runnable QUIET = () -> {};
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

    private static UpgradeBusInventory bus(int slots) {
        return new UpgradeBusInventory(slots, QUIET, QUIET, QUIET);
    }

    private static ItemStack marked(int count) {
        var stack = new ItemStack(Items.AMETHYST_SHARD, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Upgrade " + count));

        return stack;
    }

    @ParameterizedTest
    @CsvSource({ "3,3", "3,6", "3,2", "2,3", "1,18", "18,1" })
    void restoresEmptyFullAndLastOnlyTwice(int saved, int configured) {
        for (int start : new int[] { saved, 0, saved - 1 }) {
            var original = bus(saved);
            for (int slot = start; slot < saved; slot++) {
                original.setStackInSlot(slot, marked(slot + 1));
            }
            var data = original.save(registries);
            for (int pass = 0; pass < 2; pass++) {
                var restored = bus(configured);
                restored.restore(registries, data);
                assertEquals(configured, restored.writableSlots());
                assertEquals(start == saved ? configured : Math.max(saved, configured), restored.getSlots());
                for (int slot = 0; slot < restored.getSlots(); slot++) {
                    var expected = slot >= start && slot < saved ? marked(slot + 1) : ItemStack.EMPTY;
                    assertTrue(ItemStack.matches(expected, restored.getStackInSlot(slot)));
                    assertEquals(slot < configured, restored.isItemValid(slot, marked(1)));
                }
                data = restored.save(registries);
                assertEquals(restored.getSlots(), data.getInt("Size"));
            }
        }
    }

    @Test
    void retainedSlotsOnlyAllowRemovalUntilReloadAndReexpansion() {
        var original = bus(18);
        var upgrade = marked(5);
        original.setStackInSlot(4, upgrade);
        var changes = new AtomicInteger();
        var restored = new UpgradeBusInventory(2, QUIET, QUIET, changes::incrementAndGet);
        restored.restore(registries, original.save(registries));
        assertEquals(5, restored.getSlots());
        assertEquals(0, changes.get());
        for (boolean simulate : new boolean[] { true, false }) {
            assertSame(upgrade, restored.insertItem(4, upgrade, simulate));
            assertSame(upgrade, restored.insertItem(2, upgrade, simulate));
        }
        assertThrows(IllegalArgumentException.class, () -> restored.setStackInSlot(2, upgrade));
        assertThrows(IllegalArgumentException.class, () -> restored.setStackInSlot(4, marked(1)));
        assertThrows(IllegalArgumentException.class, () -> restored.setStackInSlot(4, upgrade.copyWithCount(6)));
        restored.getStackInSlot(4).grow(1);
        assertTrue(ItemStack.matches(upgrade, restored.getStackInSlot(4)));
        assertEquals(0, changes.get());
        var expanded = bus(6);
        expanded.restore(registries, restored.save(registries));
        assertTrue(expanded.insertItem(4, upgrade, false).isEmpty());
        assertEquals(10, expanded.getStackInSlot(4).getCount());
        assertTrue(ItemStack.matches(upgrade.copyWithCount(2), restored.extractItem(4, 2, false)));
        assertTrue(ItemStack.matches(upgrade.copyWithCount(3), restored.extractItem(4, 64, false)));
        assertEquals(2, changes.get());
        assertEquals(5, restored.getSlots());
        assertSame(upgrade, restored.insertItem(4, upgrade, false));
        restored.restore(registries, restored.save(registries));
        assertEquals(2, restored.getSlots());
        restored.setStackInSlot(0, upgrade.copy());
        restored.getStackInSlot(0).grow(1);
        restored.menuSlotChanged(0);
        restored.menuSlotChanged(0);
        assertEquals(4, changes.get());
    }

    @Test
    void wholeBusPaymentAllowsRetainedDurabilityAndComponentsButRejectsInserts() {
        var original = bus(5);
        original.setStackInSlot(1, new ItemStack(Items.IRON_PICKAXE));
        original.setStackInSlot(3, marked(7));
        original.setStackInSlot(4, marked(4));
        var restored = bus(1);
        restored.restore(registries, original.save(registries));
        var contents = NonNullList.withSize(5, ItemStack.EMPTY);
        contents.set(1, new UpgradeStartCost(3, 0).apply(restored.getStackInSlot(1), 2));
        contents.get(1).set(DataComponents.CUSTOM_NAME, Component.literal("Updated"));
        contents.set(3, new UpgradeStartCost(0, 2).apply(restored.getStackInSlot(3), 3));
        contents.set(4, restored.getStackInSlot(4));
        contents.set(2, marked(1));
        assertThrows(IllegalArgumentException.class, () -> restored.acquirePayment(contents));
        assertFalse(restored.isInTransaction());
        contents.set(2, ItemStack.EMPTY);
        try (var lease = restored.acquirePayment(contents)) {
            assertThrows(IllegalStateException.class, () -> restored.extractItem(3, 1, false));
            assertThrows(IllegalStateException.class, () -> restored.restore(registries, null));
            lease.resolve(false);
        }
        assertEquals(original.save(registries), restored.save(registries));
        try (var lease = restored.acquirePayment(contents)) {
            lease.resolve(true);
        }
        assertEquals(6, restored.getStackInSlot(1).getDamageValue());
        assertEquals("Updated", restored.getStackInSlot(1).getHoverName().getString());
        assertEquals(1, restored.getStackInSlot(3).getCount());
        assertTrue(ItemStack.matches(marked(4), restored.getStackInSlot(4)));
    }

    @Test
    void corruptSavedSizesAndEntriesCannotPublishPartialInventory() {
        var original = bus(3);
        original.setStackInSlot(0, marked(2));
        original.setStackInSlot(2, marked(7));
        var existing = bus(6);
        existing.setStackInSlot(5, marked(9));
        var before = existing.save(registries);
        var edits = List.<Consumer<CompoundTag>>of(
                data -> data.remove("Size"),
                data -> data.putByte("Size", (byte) 3),
                data -> data.putInt("Size", 0),
                data -> data.putInt("Size", 19),
                data -> data.remove("Items"),
                data -> data.putString("Items", "bad"),
                data -> {
                    var items = new ListTag();
                    items.add(StringTag.valueOf("bad"));
                    data.put("Items", items);
                },
                data -> entry(data).putInt("Slot", -1),
                data -> entry(data).putInt("Slot", 0),
                data -> entry(data).putInt("Slot", 3),
                data -> entry(data).putByte("Slot", (byte) 2),
                data -> entry(data).putInt("count", 65),
                data -> entry(data).putString("id", "minecraft:air"));
        for (var edit : edits) {
            var corrupt = original.save(registries);
            edit.accept(corrupt);
            assertThrows(IllegalArgumentException.class, () -> existing.restore(registries, corrupt), corrupt::toString);
            assertEquals(before, existing.save(registries));
        }
    }

    private static CompoundTag entry(CompoundTag data) {
        return data.getList("Items", Tag.TAG_COMPOUND).getCompound(1);
    }
}

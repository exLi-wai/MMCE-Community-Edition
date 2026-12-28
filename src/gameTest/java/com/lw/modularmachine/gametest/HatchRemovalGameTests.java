package com.lw.modularmachine.gametest;

import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class HatchRemovalGameTests {

    private HatchRemovalGameTests() {}

    @GameTest(template = "empty16")
    public static void removalDuringRollbackLeavesReplacementInventoryUntouched(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var state = MachineRegistries.HATCHES.get("item_input_bus_tiny").get().defaultBlockState();
        var area = new AABB(pos).inflate(2);
        level.setBlockAndUpdate(pos, state);
        var old = (MachineHatchBlockEntity) level.getBlockEntity(pos);
        var resources = old.resources();
        resources.inventory().setStackInSlot(0, new ItemStack(Items.EMERALD, 13));
        var provisional = NonNullList.withSize(resources.inventory().getSlots(), ItemStack.EMPTY);
        provisional.set(0, new ItemStack(Items.EMERALD, 2));
        try (var lease = resources.items().acquire(resources.resourceRevision())) {
            lease.replacePrepared(provisional);
            helper.assertTrue(level.destroyBlock(pos, false), "Could not remove the leased hatch");
            helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Provisional inventory escaped");
            level.setBlockAndUpdate(pos, state);
            var replacement = (MachineHatchBlockEntity) level.getBlockEntity(pos);
            helper.assertTrue(replacement != old, "Expected a new hatch at the same position");
            replacement.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 7));
            lease.resolve(false);
        }
        helper.runAfterDelay(5, () -> {
            var drops = level.getEntitiesOfClass(ItemEntity.class, area);
            helper.assertTrue(
                    drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(), new ItemStack(Items.EMERALD, 13)),
                    "Expected only the original, rolled-back inventory");
            helper.assertTrue(resources.inventory().getStackInSlot(0).isEmpty(), "Old hatch retained its contents");
            var replacement = (MachineHatchBlockEntity) level.getBlockEntity(pos);
            helper.assertTrue(
                    ItemStack.matches(replacement.resources().inventory().getStackInSlot(0), new ItemStack(Items.DIAMOND, 7)),
                    "Removal drained the replacement hatch");
            helper.succeed();
        });
    }

    @GameTest(template = "empty16")
    public static void unloadedInventoryDropsOnlyAfterReloadAndRemoval(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var state = MachineRegistries.HATCHES.get("item_input_bus_tiny").get().defaultBlockState();
        var area = new AABB(pos).inflate(1);
        level.setBlockAndUpdate(pos, state);
        var hatch = (MachineHatchBlockEntity) level.getBlockEntity(pos);
        var stock = new ItemStack(Items.GOLD_INGOT, 11);
        hatch.resources().inventory().setStackInSlot(0, stock);
        var saved = hatch.saveWithFullMetadata(level.registryAccess());
        hatch.onChunkUnloaded();
        hatch.dropContents(stack -> helper.fail("Detached storage accepted a removal claim"));
        level.removeBlockEntity(pos);
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "Unloading spawned an item");
        helper.assertTrue(ItemStack.matches(stock, hatch.resources().inventory().getStackInSlot(0)), "Unloading drained inventory");
        var restored = BlockEntity.loadStatic(pos, state, saved, level.registryAccess());
        helper.assertTrue(restored instanceof MachineHatchBlockEntity, "Could not restore the unloaded inventory");
        level.setBlockEntity(restored);
        helper.assertTrue(level.destroyBlock(pos, false), "Could not remove the restored hatch");
        var drops = level.getEntitiesOfClass(ItemEntity.class, area);
        helper.assertTrue(drops.size() == 1 && ItemStack.matches(drops.getFirst().getItem(), stock), "Restored inventory must drop exactly once");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void networkBufferTravelsOnlyInsideItsBlockDrop(GameTestHelper helper) {
        if (!Mods.AE2.isLoaded()) {
            helper.succeed();
            return;
        }
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(5, 4, 5));
        var block = MachineRegistries.NETWORK_HATCHES.get("me_item_output_bus").get();
        var state = block.defaultBlockState();
        level.setBlockAndUpdate(pos, state);
        var hatch = (NetworkHatchBlockEntity) level.getBlockEntity(pos);
        var bulk = new ItemStack(Items.DIAMOND, 81);
        hatch.resources().inventory().setStackInSlot(0, bulk);
        helper.assertTrue(level.destroyBlock(pos, true), "Could not break the network output bus");
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1));
        helper.assertValueEqual(drops.size(), 1, "Network bus must not scatter its buffer");
        var carrier = drops.getFirst().getItem();
        helper.assertTrue(
                carrier.is(block.asItem()) && carrier.getCount() == 1 && carrier.has(DataComponents.BLOCK_ENTITY_DATA),
                "Missing network bus carrier");
        var data = carrier.get(DataComponents.BLOCK_ENTITY_DATA).copyTag();
        var restored = BlockEntity.loadStatic(pos, state, data, level.registryAccess());
        helper.assertTrue(
                restored instanceof NetworkHatchBlockEntity bus && ItemStack.matches(bus.resources().inventory().getStackInSlot(0), bulk),
                "Portable network buffer lost its bulk amount");
        helper.succeed();
    }
}

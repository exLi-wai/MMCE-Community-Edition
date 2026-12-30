package com.lw.modularmachine.gametest;

import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("mmcece_external_port")
@PrefixGameTestTemplate(false)
public final class CombinedHatchDropsGameTest {

    @GameTest(template = "empty16")
    public static void stonePickaxeRecoversHatchAndContentsOnce(GameTestHelper helper) {
        if (!Mods.MEKANISM.isLoaded()) {
            helper.succeed();
            return;
        }
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(4, 3, 4));
        var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("mmcece:quad_input_hatch"));
        var state = block.defaultBlockState();
        helper.assertTrue(state.is(BlockTags.MINEABLE_WITH_PICKAXE) && state.is(BlockTags.NEEDS_STONE_TOOL), "Missing hatch mining tags");
        helper.assertTrue(state.requiresCorrectToolForDrops() && !new ItemStack(Items.WOODEN_PICKAXE).isCorrectToolForDrops(state), "Wood should be insufficient");
        helper.assertTrue(new ItemStack(Items.STONE_PICKAXE).isCorrectToolForDrops(state), "Stone pickaxe should work");
        level.setBlockAndUpdate(pos, state);
        var inventory = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.NORTH);
        helper.assertTrue(inventory != null && inventory.insertItem(0, new ItemStack(Items.DIAMOND, 7), false).isEmpty(), "Cannot seed hatch");
        helper.assertTrue(level.destroyBlock(pos, true), "Cannot break hatch");
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(1));
        helper.assertTrue(drops.stream().map(ItemEntity::getItem).filter(stack -> stack.is(block.asItem())).mapToInt(ItemStack::getCount).sum() == 1, "Expected one hatch");
        helper.assertTrue(drops.stream().map(ItemEntity::getItem).filter(stack -> stack.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum() == 7, "Contents lost or duplicated");
        helper.succeed();
    }
}

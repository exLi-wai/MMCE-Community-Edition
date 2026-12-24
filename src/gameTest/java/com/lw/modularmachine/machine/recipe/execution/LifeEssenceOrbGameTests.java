package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.blockentity.neovitae.LifeEssenceHatchBlockEntity;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.breakinblocks.neovitae.common.item.BloodOrbItem;

/** Real NeoVitae unbound orbs cannot authorize input or output capacity. */
@GameTestHolder("mmcece_life_essence_orb")
@PrefixGameTestTemplate(false)
public final class LifeEssenceOrbGameTests {

    private LifeEssenceOrbGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void unbound_real_blood_orbs_reject_input_and_output_without_throwing(GameTestHelper helper) {
        helper.assertTrue(Mods.NEO_VITAE.isLoaded(), "Run with the real current NeoVitae adapter");
        var level = helper.getLevel();
        var input = helper.absolutePos(new BlockPos(4, 3, 4));
        var output = helper.absolutePos(new BlockPos(8, 3, 4));
        try {
            level.setBlockAndUpdate(input, MachineRegistries.LIFE_ESSENCE_INPUT.get().defaultBlockState());
            level.setBlockAndUpdate(output, MachineRegistries.LIFE_ESSENCE_OUTPUT.get().defaultBlockState());
            var orb = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("neovitae:blood_orb_weak")));
            helper.assertTrue(orb.getItem() instanceof BloodOrbItem, "Use an actual registered weak blood orb");
            for (var position : new BlockPos[] { input, output }) {
                var hatch = (LifeEssenceHatchBlockEntity) level.getBlockEntity(position);
                var saved = hatch.saveWithoutMetadata(level.registryAccess());
                saved.put("blood_orb", orb.save(level.registryAccess()));
                hatch.loadWithComponents(saved, level.registryAccess());
                helper.assertTrue(
                        hatch.recipeBuffer().available() == 0 && hatch.recipeBuffer().space() == 0 && hatch.recipeBuffer().snapshot(false).amount() == 0 && hatch.recipeBuffer().snapshot(true).amount() == 0,
                        "An unbound actual orb must expose zero usable capacity without crashing any buffer query");
            }
            helper.succeed();
        } finally {
            level.removeBlock(input, false);
            level.removeBlock(output, false);
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void unbound_restored_buffers_survive_real_ticks_and_drop_each_carried_balance_once(GameTestHelper helper) {
        helper.assertTrue(Mods.NEO_VITAE.isLoaded(), "Run with the real current NeoVitae adapter");
        var level = helper.getLevel();
        var positions = new BlockPos[] { helper.absolutePos(new BlockPos(4, 3, 4)),
                helper.absolutePos(new BlockPos(8, 3, 4)) };
        int[] balances = { 7, 11 };
        var hatches = new LifeEssenceHatchBlockEntity[2];
        var area = new AABB(positions[0]).minmax(new AABB(positions[1])).inflate(2);
        helper.assertTrue(
                level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(),
                "Begin with no carried-orb drops in this fixture");
        for (int index = 0; index < 2; index++) {
            var block = index == 0 ? MachineRegistries.LIFE_ESSENCE_INPUT.get() : MachineRegistries.LIFE_ESSENCE_OUTPUT.get();
            level.setBlockAndUpdate(positions[index], block.defaultBlockState());
            var hatch = (LifeEssenceHatchBlockEntity) level.getBlockEntity(positions[index]);
            hatches[index] = hatch;
            var orb = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("neovitae:blood_orb_weak")));
            helper.assertTrue(orb.getItem() instanceof BloodOrbItem, "Use an actual weak blood orb");
            var saved = hatch.saveWithoutMetadata(level.registryAccess());
            saved.put("blood_orb", orb.save(level.registryAccess()));
            saved.putLong("life_essence", balances[index]);
            hatch.loadWithComponents(saved, level.registryAccess());
        }
        helper.startSequence().thenExecuteAfter(12, () -> {
            for (int index = 0; index < 2; index++) {
                var hatch = hatches[index];
                helper.assertTrue(
                        level.getBlockEntity(positions[index]) == hatch && hatch.recipeBuffer().stored() == balances[index] && hatch.recipeBuffer().available() == 0 && hatch.recipeBuffer().space() == 0,
                        "Unbound restored stock must remain retained and unavailable across actual scheduled hatch ticks");
            }
        }).thenExecute(() -> {
            for (var position : positions) {
                level.removeBlock(position, false);
            }
        }).thenExecuteAfter(2, () -> {
            var drops = level.getEntitiesOfClass(ItemEntity.class, area);
            helper.assertValueEqual(drops.size(), 2, "Each actual removal must drop exactly one original orb");
            long total = 0;
            boolean seven = false;
            boolean eleven = false;
            for (var drop : drops) {
                var orb = drop.getItem();
                var data = orb.get(DataComponents.CUSTOM_DATA);
                helper.assertTrue(
                        orb.getItem() instanceof BloodOrbItem && orb.getCount() == 1 && data != null,
                        "Each drop must retain its actual orb and carried balance");
                long carried = data.copyTag().getLong("mmcece:carried_life_essence");
                total += carried;
                seven |= carried == 7;
                eleven |= carried == 11;
            }
            helper.assertTrue(
                    total == 18 && seven && eleven,
                    "Missing bindings cannot erase or duplicate the independent retained input/output balances");
            drops.forEach(ItemEntity::discard);
        }).thenSucceed();
    }
}

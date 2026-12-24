package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.CompressedAirRecipeData;
import com.lw.modularmachine.api.recipe.EmberRecipeData;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.ItemPaymentData;
import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.WorldPoolRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRequirement;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.data.ItemRecipeData;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.fluids.FluidStack;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Real registrations shared by production, adapter and reload GameTests. */
@EventBusSubscriber(modid = "mmcece")
public final class MachineRecipeFixtures {

    public static int incrementalDuration;
    public static boolean firstFactoryRecipe;
    public static String rejectMachine;

    private MachineRecipeFixtures() {}

    private static MachineRecipeBuilder recipe(String name, String machine, int ticks) {
        return MachineRecipeBuilder
                .create(ResourceLocation.parse("mmcece:mmcece/" + name), ResourceLocation.parse("mmcece:" + machine), ticks);
    }

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (incrementalDuration > 0) {
            event.add(delta("test_incremental_edit"));
            if (incrementalDuration == 40) {
                event.add(delta("test_incremental_delete"));
            }
        }
        if (firstFactoryRecipe) {
            event.add(
                    recipe("first_factory_recipe", "test_axis", 1).itemInput(new ItemStack(Items.STONE), 1)
                            .itemOutput(new ItemStack(Items.DIRT), 1));
        }
        if (rejectMachine != null) {
            event.add(
                    recipe("test_rejected_generation", rejectMachine, 1).itemInput(new ItemStack(Items.DIRT), 1)
                            .itemOutput(new ItemStack(Items.STONE), 1));
        }
        event.add(
                recipe("test_aura_native_atomic", "test_aura_native_atomic", 3).energyPerTick(4L).parallelized(false)
                        .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).auraInput(7));
        event.add(
                recipe("test_buffered_native_atomic", "test_buffered_native_atomic", 3).energyPerTick(4L).parallelized(false)
                        .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).heat(7, 9));
        if (Mods.MEKANISM.isLoaded()) {
            event.add(
                    recipe("test_buffered_planning", "test_buffered_planning", 40).itemInput(new ItemStack(Items.DIRT), 1L)
                            .itemOutput(new ItemStack(Items.STONE), 1L).heat(1, 1));
        }
        event.add(
                recipe("test_chemical_finish_pending", "test_chemical_finish_pending", 1).energyPerTick(3L).parallelized(true)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.STONE), 1L)
                        .chemicalOutput(ResourceLocation.parse("mekanism:hydrogen"), 1, ""));
        event.add(
                recipe("test_chemical_start_budgeted", "test_chemical_start_budgeted", 100).parallelized(false)
                        .randomSeed(918273L).itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.STONE), 1L)
                        .chemicalInput(ResourceLocation.parse("mekanism:hydrogen"), 2, "feed"));
        if (Mods.ASTRAL_SORCERY.isLoaded()) {
            event.add(
                    recipe("test_constellation_native_atomic", "test_constellation_native_atomic", 3).energyPerTick(4L)
                            .parallelized(false).failureAction(RecipeFailureAction.STILL)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3))
                            .constellations(new ConstellationRecipeData(List.of(ResourceLocation.parse("astralsorcery:discidia")))));
        }
        if (Mods.ASTRAL_SORCERY.isLoaded()) {
            event.add(
                    recipe("test_constellation_planning", "test_constellation_planning", 20)
                            .itemInput(new ItemStack(Items.IRON_INGOT), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .constellations(new ConstellationRecipeData(List.of(ResourceLocation.parse("astralsorcery:discidia")))));
        }
        event.add(
                recipe("test_cpu_mirror_production", "test_cpu_mirror_production", 40).parallelized(false)
                        .itemInput(
                                new ItemInputMatcher.AnyOf(
                                        List.of(
                                                new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:iron_ingot")),
                                                new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:gold_ingot")))),
                                4L)
                        .setInputAllocation(ItemAllocationMode.MIXED).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .fluidPerTickInput(new FluidStack(Fluids.WATER, 1)));
        event.add(
                recipe("test_ember_native_atomic", "test_ember_native_atomic", 3).energyPerTick(4L).parallelized(false)
                        .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3))
                        .emberInput(new EmberRecipeData(7)));
        event.add(
                recipe("test_energy_paid_dirt", "test_recipe_energy_lifecycle", 2).energyPerTick(5L)
                        .failureAction(RecipeFailureAction.RESET).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        event.add(
                recipe("test_energy_paid_gravel", "test_recipe_energy_lifecycle", 1).energyPerTick(8L)
                        .itemInput(new ItemStack(Items.GRAVEL), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L));
        event.add(
                recipe("test_energy_paid_sand", "test_recipe_energy_lifecycle", 1).energyPerTick(5L)
                        .itemInput(new ItemStack(Items.SAND), 1L).itemOutput(new ItemStack(Items.GOLD_INGOT), 1L));
        event.add(
                recipe("test_energy_paid_sand_decrease", "test_recipe_energy_lifecycle", 20).energyPerTick(5L)
                        .failureAction(RecipeFailureAction.DECREASE).itemInput(new ItemStack(Items.MAGMA_BLOCK), 1L)
                        .itemOutput(new ItemStack(Items.GOLD_INGOT), 1L));
        event.add(
                recipe("test_environment_native_atomic", "test_environment_native_atomic", 3).energyPerTick(4L)
                        .parallelized(false).failureAction(RecipeFailureAction.STILL).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                        .itemOutput(new ItemStack(Items.DIAMOND), 1L).fluidInput(new FluidStack(Fluids.WATER, 5))
                        .fluidOutput(new FluidStack(Fluids.LAVA, 3)).environment(new EnvironmentRequirement.Time(0, 12000)));
        event.add(
                recipe("test_environment_planning", "test_environment_planning", 20)
                        .itemInput(new ItemStack(Items.IRON_INGOT), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .environment(new EnvironmentRequirement.Time(0, 12000)));
        event.add(
                recipe("test_essentia_native_atomic", "test_essentia_native_atomic", 3).energyPerTick(4L).parallelized(false)
                        .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).essentia(
                                new KeyedAmountRecipeData(
                                        Map.of(ResourceLocation.parse("thaumaturge:aer"), 7L),
                                        Map.of(ResourceLocation.parse("thaumaturge:aer"), 9L))));
        event.add(
                recipe("test_factory_chemical_pending", "test_factory_chemical_pending", 100).energyPerTick(3L)
                        .parallelized(true).itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.STONE), 1L)
                        .chemicalPerTickOutput(ResourceLocation.parse("mekanism:hydrogen"), 1, ""));
        event.add(
                recipe("test_factory_fluid_pending_parallel", "test_factory_fluid_pending_parallel", 100).energyPerTick(3L)
                        .parallelized(true).itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.STONE), 1L)
                        .fluidPerTickOutput(new FluidStack(Fluids.WATER, 1)));
        event.add(
                recipe("test_factory_free_lifecycle", "test_factory_free_lifecycle", 3).parallelized(false)
                        .itemInput(new ItemStack(Items.IRON_INGOT), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L));
        event.add(
                recipe("test_factory_output_planning", "test_factory_output_planning", 2)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.IRON_INGOT), 1L)
                        .fluidOutput(new FluidStack(Fluids.WATER, 40)));
        event.add(
                recipe("test_factory_parallel_paid", "test_factory_parallel_paid", 5).energyPerTick(1L)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        event.add(
                recipe("test_factory_scoped_output", "test_factory_scoped_output", 2).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        event.add(
                recipe("test_factory_search_alignment", "test_factory_search_alignment", 20).parallelized(false)
                        .itemInput(new ItemStack(Items.IRON_INGOT), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L));
        event.add(
                recipe("test_factory_shared_output", "test_factory_shared_output", 2).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        triggered(
                event,
                recipe("test_factory_triggered_item_pending", "test_factory_triggered_item_pending", 100).energyPerTick(3L)
                        .parallelized(true).itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.STONE), 1L),
                new TriggeredResourceData.Row(
                        "item",
                        RecipeModifier.Io.OUTPUT,
                        1,
                        false,
                        1,
                        1,
                        "",
                        Optional.of(new ItemStack(Items.IRON_INGOT)),
                        Optional.empty(),
                        Optional.empty(),
                        false,
                        "exact"));
        event.add(
                recipe("test_fluid_allocation", "test_recipe_fluid_allocation", 1)
                        .itemInput(new ItemStack(Items.CHORUS_FRUIT), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .fluidOutput(new FluidStack(Fluids.WATER, 60)).fluidOutput(new FluidStack(Fluids.WATER, 40))
                        .fluidOutput(new FluidStack(Fluids.LAVA, 1000)));
        event.add(
                recipe("test_fluid_hybrid_fee", "test_recipe_energy_lifecycle", 1).energyPerTick(5L)
                        .itemInput(new ItemStack(Items.NETHERRACK), 1L).itemOutput(new ItemStack(Items.EMERALD), 1L)
                        .fluidPerTickInput(new FluidStack(Fluids.WATER, 50)));
        event.add(
                recipe("test_fluid_input_start", "test_recipe_energy_lifecycle", 1)
                        .itemInput(new ItemStack(Items.ENDER_PEARL), 1L).itemOutput(new ItemStack(Items.QUARTZ), 1L)
                        .fluidInput(new FluidStack(Fluids.WATER, 20)).fluidInput(new FluidStack(Fluids.WATER, 20)));
        event.add(
                recipe("test_fluid_output", "test_recipe_fluid_output", 1).itemInput(new ItemStack(Items.CHORUS_FRUIT), 1L)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 1L).fluidOutput(new FluidStack(Fluids.WATER, 40)));
        event.add(
                recipe("test_fluid_output_fallback", "test_recipe_fluid_output", 1).priority(-1)
                        .itemInput(new ItemStack(Items.CHORUS_FRUIT), 1L).itemOutput(new ItemStack(Items.GOLD_INGOT), 1L)
                        .fluidOutput(new FluidStack(Fluids.LAVA, 40)));
        event.add(
                recipe("test_fluid_row_routes", "test_fluid_row_routes", 10)
                        .selectors(new RecipeSelectors("feed", "product", "", "")).fluidInput(new FluidStack(Fluids.WATER, 30))
                        .fluidInput(new FluidStack(Fluids.WATER, 70), 1, "coolant").fluidOutput(new FluidStack(Fluids.WATER, 13))
                        .fluidOutput(new FluidStack(Fluids.WATER, 27), 1, ""));
        event.add(
                recipe("test_fluid_split_fee", "test_recipe_energy_lifecycle", 1).itemInput(new ItemStack(Items.OBSIDIAN), 1L)
                        .itemOutput(new ItemStack(Items.AMETHYST_SHARD), 1L).fluidPerTickInput(new FluidStack(Fluids.WATER, 50)));
        if (Mods.THAUMATURGE.isLoaded()) {
            event.add(
                    recipe("test_flux_natural_cycle", "test_flux_natural_cycle", 3).energyPerTick(4L).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).flux(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("", 7000, false, 0, 0)),
                                            Optional.of(new WorldPoolRecipeData.Claim("", 9000, false, 0, 200000)))));
        }
        if (Mods.THAUMATURGE.isLoaded()) {
            event.add(
                    recipe("test_flux_world_native_atomic", "test_flux_world_native_atomic", 3).energyPerTick(4L)
                            .parallelized(false).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                            .itemOutput(new ItemStack(Items.DIAMOND), 1L).fluidInput(new FluidStack(Fluids.WATER, 5))
                            .fluidOutput(new FluidStack(Fluids.LAVA, 3)).flux(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("", 7000, false, 0, 0)),
                                            Optional.of(new WorldPoolRecipeData.Claim("", 9000, false, 0, 20000)))));
        }
        event.add(
                recipe("test_keyed_preparation", "test_keyed_preparation", 1).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.STONE), 1L).essentia(
                                new KeyedAmountRecipeData(
                                        Map.of(ResourceLocation.parse("thaumaturge:aer"), 5L),
                                        Map.of(ResourceLocation.parse("thaumaturge:aer"), 3L))));
        event.add(
                recipe("test_keyed_queue_missing_a", "test_keyed_waiting_queue", 3).priority(20).parallelized(false)
                        .itemInput(new ItemStack(Items.PAPER), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .essentia(new KeyedAmountRecipeData(Map.of(ResourceLocation.parse("thaumaturge:aer"), 7L), Map.of())));
        event.add(
                recipe("test_keyed_queue_missing_b", "test_keyed_waiting_queue", 3).priority(10).parallelized(false)
                        .itemInput(new ItemStack(Items.PAPER), 1L).itemOutput(new ItemStack(Items.EMERALD), 1L)
                        .essentia(new KeyedAmountRecipeData(Map.of(ResourceLocation.parse("thaumaturge:ignis"), 7L), Map.of())));
        event.add(
                recipe("test_keyed_queue_ready", "test_keyed_waiting_queue", 3).parallelized(false)
                        .itemInput(new ItemStack(Items.PAPER), 1L).itemOutput(new ItemStack(Items.REDSTONE), 1L)
                        .essentia(new KeyedAmountRecipeData(Map.of(ResourceLocation.parse("thaumaturge:terra"), 7L), Map.of())));
        event.add(
                recipe("test_laser_native_atomic", "test_laser_native_atomic", 3).energyPerTick(4L).parallelized(false)
                        .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).laserInput(7));
        event.add(
                recipe("test_life_essence_native_atomic", "test_life_essence_native_atomic", 3).energyPerTick(4L)
                        .parallelized(false).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                        .itemOutput(new ItemStack(Items.DIAMOND), 1L).fluidInput(new FluidStack(Fluids.WATER, 5))
                        .fluidOutput(new FluidStack(Fluids.LAVA, 3)).lifeEssence(7, 9));
        event.add(
                recipe("test_lifecycle_large", "test_recipe_lifecycle", 8).itemInput(new ItemStack(Items.GRAVEL), 1L)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 70L));
        event.add(
                recipe("test_lifecycle_locked_item_only", "test_recipe_lifecycle", 2).priority(-100000)
                        .executionOptions(new RecipeExecutionOptions("output_thread", 0))
                        .itemInputIgnoringComponents(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.PAPER), 1L));
        event.add(
                recipe("test_lifecycle_multi", "test_recipe_lifecycle", 8).itemInput(new ItemStack(Items.SAND), 1L)
                        .itemOutput(new ItemStack(Items.DIAMOND), 1L).itemOutput(new ItemStack(Items.EMERALD), 1L));
        event.add(
                recipe("test_lifecycle_simple", "test_recipe_lifecycle", 8).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        event.add(
                recipe("test_lifecycle_zero_chance", "test_recipe_lifecycle", 4).priority(9)
                        .itemInput(new ItemStack(Items.CLAY_BALL), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L, 0.0, ""));
        event.add(
                recipe("test_mana_lp_tick_atomic", "test_mana_lp_tick_atomic", 2).energyPerTick(4L).parallelized(false)
                        .failureAction(RecipeFailureAction.STILL).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                        .itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .mana(
                                new BufferedAmountRecipeData(
                                        List.of(new BufferedAmountRecipeData.Amount(2, "mana")),
                                        List.of(new BufferedAmountRecipeData.Amount(3, "mana")),
                                        List.of(new BufferedAmountRecipeData.Amount(3, "mana")),
                                        List.of(new BufferedAmountRecipeData.Amount(5, "mana"))))
                        .lifeEssence(
                                new BufferedAmountRecipeData(
                                        List.of(new BufferedAmountRecipeData.Amount(4, "lp")),
                                        List.of(new BufferedAmountRecipeData.Amount(6, "lp")),
                                        List.of(new BufferedAmountRecipeData.Amount(7, "lp")),
                                        List.of(new BufferedAmountRecipeData.Amount(11, "lp")))));
        event.add(
                recipe("test_mana_native_atomic", "test_mana_native_atomic", 3).energyPerTick(4L).parallelized(false)
                        .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).mana(7, 9));
        event.add(
                recipe("test_me_essentia_native_atomic", "test_me_essentia_native_atomic", 3).energyPerTick(4L)
                        .parallelized(false).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                        .itemOutput(new ItemStack(Items.DIAMOND), 1L).fluidInput(new FluidStack(Fluids.WATER, 5))
                        .fluidOutput(new FluidStack(Fluids.LAVA, 3)).essentia(
                                new KeyedAmountRecipeData(
                                        Map.of(ResourceLocation.parse("thaumaturge:aer"), 7L),
                                        Map.of(ResourceLocation.parse("thaumaturge:aer"), 9L))));
        if (Mods.APPLIED_THAUMATURGE.isLoaded()) {
            event.add(
                    recipe("test_me_essentia_output_native_atomic", "test_me_essentia_output_native_atomic", 3).energyPerTick(4L)
                            .parallelized(false).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                            .itemOutput(new ItemStack(Items.DIAMOND), 1L).fluidInput(new FluidStack(Fluids.WATER, 5))
                            .fluidOutput(new FluidStack(Fluids.LAVA, 3)).essentia(
                                    new KeyedAmountRecipeData(
                                            Map.of(ResourceLocation.parse("thaumaturge:aer"), 7L),
                                            Map.of(ResourceLocation.parse("thaumaturge:aer"), 9L))));
        }
        if (Mods.APPLIED_THAUMATURGE.isLoaded()) {
            event.add(
                    recipe("test_me_source_switch_aer", "test_me_source_switch_aer", 3).energyPerTick(4L).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).essentia(
                                    new KeyedAmountRecipeData(
                                            Map.of(ResourceLocation.parse("thaumaturge:aer"), 7L),
                                            Map.of(ResourceLocation.parse("thaumaturge:aer"), 9L))));
        }
        if (Mods.APPLIED_THAUMATURGE.isLoaded()) {
            event.add(
                    recipe("test_me_source_switch_ignis", "test_me_source_switch_ignis", 3).energyPerTick(4L).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).essentia(
                                    new KeyedAmountRecipeData(
                                            Map.of(ResourceLocation.parse("thaumaturge:ignis"), 7L),
                                            Map.of(ResourceLocation.parse("thaumaturge:ignis"), 9L))));
        }
        if (Mods.NEO_VITAE.isLoaded()) {
            event.add(
                    recipe("test_meteor_budgeted_output", "test_meteor_budgeted_output", 1)
                            .itemInput(new ItemStack(Items.DIRT), 1L)
                            .meteorOutput(ResourceLocation.parse("minecraft:iron_block"), 2));
        }
        if (Mods.NEO_VITAE.isLoaded()) {
            event.add(
                    recipe("test_meteor_native_atomic", "test_meteor_native_atomic", 3).energyPerTick(4L).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3))
                            .meteorOutput(ResourceLocation.parse("minecraft:iron_block"), 1));
        }
        event.add(
                recipe("test_missing_resource_energy", "test_missing_resource_ports", 20).energyPerTick(32L)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        event.add(
                recipe("test_native_a", "test_recipe_resources", 40).priority(100).itemInput(new ItemStack(Items.DIRT), 2L)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        event.add(
                recipe("test_native_b", "test_recipe_resources", 20).priority(10).itemInput(new ItemStack(Items.DIRT), 2L)
                        .itemOutput(new ItemStack(Items.DIAMOND), 1L));
        event.add(
                recipe("test_native_multi", "test_recipe_multi_input", 30).itemInput(new ItemStack(Items.DIRT), 2L)
                        .itemOutput(new ItemStack(Items.DIAMOND), 1L));
        event.add(
                recipe("test_native_reentrant", "test_recipe_reentrant", 5).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        if (Mods.NATURES_AURA.isLoaded()) {
            event.add(
                    recipe("test_natural_aura_native_atomic", "test_natural_aura_native_atomic", 3).energyPerTick(4L)
                            .parallelized(false).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                            .itemOutput(new ItemStack(Items.DIAMOND), 1L).fluidInput(new FluidStack(Fluids.WATER, 5))
                            .fluidOutput(new FluidStack(Fluids.LAVA, 3))
                            .auraOutput(new WorldPoolRecipeData.Claim("naturesaura:overworld", 9000, false, 0, 1100000)));
        }
        var repeated255 = recipe("test_paid_many_keys", "test_paid_many_keys", 3).energyPerTick(4L).parallelized(false)
                .itemInput(new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:iron_ingot")), 2L)
                .setInputAllocation(ItemAllocationMode.MIXED);
        for (int index = 0; index < 255; index++) {
            repeated255.itemInput(new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:iron_ingot")), 1L)
                    .setInputAllocation(ItemAllocationMode.MIXED);
        }
        event.add(repeated255.itemOutput(new ItemStack(Items.DIAMOND), 1L));
        event.add(
                recipe("test_parallel_capacity_budgeted", "test_parallel_capacity_budgeted", 20).parallelized(true)
                        .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.IRON_INGOT), 1L, 1, "feed"));
        event.add(
                recipe("test_pattern_lock", "test_pattern_color", 2).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        event.add(
                recipe("test_pattern_mirror_production", "test_pattern_mirror_production", 40).parallelized(false)
                        .itemInput(
                                new ItemInputMatcher.AnyOf(
                                        List.of(
                                                new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:iron_ingot")),
                                                new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:gold_ingot")))),
                                4L)
                        .setInputAllocation(ItemAllocationMode.MIXED).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .fluidPerTickInput(new FluidStack(Fluids.WATER, 1)));
        if (Mods.PNEUMATIC_CRAFT.isLoaded()) {
            event.add(
                    recipe("test_pneumatic_budgeted", "test_pneumatic_budgeted", 40).itemInput(new ItemStack(Items.DIRT), 1L)
                            .compressedAir(
                                    new CompressedAirRecipeData(
                                            Optional.of(new CompressedAirRecipeData.Amount(2f, 4000, "")),
                                            Optional.of(new CompressedAirRecipeData.Amount(0f, 4000, "")))));
        }
        event.add(
                recipe("test_pneumatic_native_atomic", "test_pneumatic_native_atomic", 3).energyPerTick(4L).parallelized(false)
                        .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                        .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).compressedAir(
                                new CompressedAirRecipeData(
                                        Optional.of(new CompressedAirRecipeData.Amount(2f, 4000, "")),
                                        Optional.of(new CompressedAirRecipeData.Amount(0f, 9000, "")))));
        event.add(
                recipe("test_prepared_outer_ownership", "test_prepared_outer_ownership", 1).energyPerTick(3L)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.STONE), 1L).essentia(
                                new KeyedAmountRecipeData(
                                        Map.of(ResourceLocation.parse("thaumaturge:aer"), 5L),
                                        Map.of(ResourceLocation.parse("thaumaturge:aer"), 3L))));
        event.add(
                recipe("test_provider_queue_missing_a", "test_provider_waiting_queue", 3).priority(20).parallelized(false)
                        .itemInput(new ItemStack(Items.IRON_INGOT), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L));
        event.add(
                recipe("test_provider_queue_missing_b", "test_provider_waiting_queue", 3).priority(10).parallelized(false)
                        .itemInput(new ItemStack(Items.GOLD_INGOT), 1L).itemOutput(new ItemStack(Items.EMERALD), 1L));
        event.add(
                recipe("test_provider_queue_ready", "test_provider_waiting_queue", 3).parallelized(false)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.REDSTONE), 1L));
        event.add(
                recipe("test_restart_hybrid_fee", "test_recipe_energy_lifecycle", 40).energyPerTick(5L).randomSeed(123456789L)
                        .itemInput(new ItemStack(Items.COBBLESTONE), 1L).itemOutput(new ItemStack(Items.EMERALD), 1L)
                        .itemOutput(new ItemStack(Items.DIAMOND), 1L, 0.75, "")
                        .fluidPerTickInput(new FluidStack(Fluids.WATER, 50)));
        var repeated64 = recipe("test_solver_owner_load", "test_solver_owner_load", 5).parallelized(false);
        for (int index = 0; index < 64; index++) {
            repeated64.itemInput(new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:iron_ingot")), 4L)
                    .setInputAllocation(ItemAllocationMode.MIXED);
        }
        event.add(repeated64.itemOutput(new ItemStack(Items.DIAMOND), 1L));
        event.add(
                recipe("test_source_roundtrip_native", "test_source_roundtrip", 100).parallelized(false)
                        .itemInput(new ItemInputMatcher.Tag(ResourceLocation.parse("mmcece_test:source_roundtrip_members")), 2L)
                        .setInputAllocation(ItemAllocationMode.MIXED).itemOutput(new ItemStack(Items.DIRT), 1L));
        if (Mods.ASTRAL_SORCERY.isLoaded()) {
            event.add(
                    recipe("test_starlight_discidia_native_atomic", "test_starlight_discidia_native_atomic", 3).energyPerTick(4L)
                            .parallelized(false).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                            .itemOutput(new ItemStack(Items.DIAMOND), 1L).fluidInput(new FluidStack(Fluids.WATER, 5))
                            .fluidOutput(new FluidStack(Fluids.LAVA, 3)).starlight(
                                    new KeyedAmountRecipeData(
                                            Map.of(ResourceLocation.parse("astralsorcery:discidia"), 7000L),
                                            Map.of(ResourceLocation.parse("astralsorcery:discidia"), 9000L))));
        }
        if (Mods.ASTRAL_SORCERY.isLoaded()) {
            event.add(
                    recipe("test_starlight_native_atomic", "test_starlight_native_atomic", 3).energyPerTick(4L)
                            .parallelized(false).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                            .itemOutput(new ItemStack(Items.DIAMOND), 1L).fluidInput(new FluidStack(Fluids.WATER, 5))
                            .fluidOutput(new FluidStack(Fluids.LAVA, 3)).starlight(
                                    new KeyedAmountRecipeData(
                                            Map.of(ResourceLocation.parse("mmcece:unattuned"), 7000L),
                                            Map.of(ResourceLocation.parse("mmcece:unattuned"), 9000L))));
        }
        event.add(
                recipe("test_tag_tool_capacity", "test_recipe_resources", 40).priority(100).parallelized(true)
                        .setResource(RecipeResourceDefinitions.ITEM, toolPayment()));
        triggered(
                event,
                recipe("test_tick_input_budgeted", "test_tick_input_budgeted", 100).energyPerTick(3L).parallelized(true)
                        .failureAction(RecipeFailureAction.STILL).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.STONE), 1L).fluidPerTickInput(new FluidStack(Fluids.WATER, 1))
                        .fluidPerTickOutput(new FluidStack(Fluids.WATER, 1))
                        .chemicalPerTick(ResourceLocation.parse("mekanism:hydrogen"), 1, "")
                        .chemicalPerTickOutput(ResourceLocation.parse("mekanism:hydrogen"), 1, ""),
                new TriggeredResourceData.Row(
                        "fluid",
                        RecipeModifier.Io.INPUT,
                        1,
                        false,
                        1,
                        1,
                        "",
                        Optional.empty(),
                        Optional.of(new FluidStack(Fluids.WATER, 1)),
                        Optional.empty(),
                        false,
                        "exact"),
                new TriggeredResourceData.Row(
                        "chemical",
                        RecipeModifier.Io.INPUT,
                        1,
                        false,
                        1,
                        1,
                        "",
                        Optional.empty(),
                        Optional.empty(),
                        Optional.of(ResourceLocation.parse("mekanism:hydrogen")),
                        false,
                        "exact"));
        event.add(
                recipe("test_tick_pending_chemicals", "test_tick_pending_chemicals", 10)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.STONE), 1L)
                        .chemicalPerTickOutput(ResourceLocation.parse("mekanism:hydrogen"), 1, ""));
        event.add(
                recipe("test_tick_pending_fluids", "test_tick_pending_fluids", 10).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.STONE), 1L).fluidPerTickOutput(new FluidStack(Fluids.WATER, 1)));
        triggered(
                event,
                recipe("test_tick_pending_triggered_items", "test_tick_pending_triggered_items", 10)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.STONE), 1L),
                new TriggeredResourceData.Row(
                        "item",
                        RecipeModifier.Io.OUTPUT,
                        1,
                        false,
                        1,
                        1,
                        "",
                        Optional.of(new ItemStack(Items.IRON_INGOT)),
                        Optional.empty(),
                        Optional.empty(),
                        false,
                        "exact"));
        triggered(
                event,
                recipe("test_triggered_item_input_budgeted", "test_triggered_item_input_budgeted", 100).energyPerTick(3L)
                        .parallelized(true).failureAction(RecipeFailureAction.STILL).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.STONE), 1L),
                new TriggeredResourceData.Row(
                        "item",
                        RecipeModifier.Io.INPUT,
                        1,
                        false,
                        1,
                        1,
                        "",
                        Optional.of(new ItemStack(Items.IRON_INGOT)),
                        Optional.empty(),
                        Optional.empty(),
                        false,
                        "item"),
                new TriggeredResourceData.Row(
                        "item",
                        RecipeModifier.Io.INPUT,
                        1,
                        false,
                        1,
                        1,
                        "",
                        Optional.of(reservedIron()),
                        Optional.empty(),
                        Optional.empty(),
                        false,
                        "exact"),
                new TriggeredResourceData.Row(
                        "item",
                        RecipeModifier.Io.OUTPUT,
                        1,
                        false,
                        1,
                        1,
                        "",
                        Optional.of(new ItemStack(Items.GOLD_INGOT)),
                        Optional.empty(),
                        Optional.empty(),
                        false,
                        "exact"));
        triggered(
                event,
                recipe("test_upgrade_atomic_acceptance", "test_upgrade_atomic_acceptance", 3).energyPerTick(3L)
                        .parallelized(true).failureAction(RecipeFailureAction.STILL)
                        .setResource(RecipeResourceDefinitions.ITEM, fixedEmerald()),
                new TriggeredResourceData.Row(
                        "item",
                        RecipeModifier.Io.OUTPUT,
                        1,
                        false,
                        1,
                        1,
                        "",
                        Optional.of(new ItemStack(Items.IRON_INGOT)),
                        Optional.empty(),
                        Optional.empty(),
                        false,
                        "exact"));
        event.add(
                recipe("test_upgrade_check_a", "test_upgrade_recipe_checks", 20).priority(100)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        event.add(
                recipe("test_upgrade_check_array", "test_upgrade_recipe_checks", 20)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 1L).ingredientArrayInput(
                                new IngredientArrayData.Group(List.of(choice(Items.BRICK), choice(Items.CLAY_BALL)), 1, false, "")));
        event.add(
                recipe("test_upgrade_check_b", "test_upgrade_recipe_checks", 20).priority(10)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.GOLD_INGOT), 1L)
                        .itemOutput(new ItemStack(Items.DIAMOND), 1L, 0, ""));
        event.add(
                recipe("test_upgrade_compatibility_run", "test_upgrade_compatibility_run", 20)
                        .itemInput(new ItemStack(Items.DIRT), 1L).itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        event.add(
                recipe("test_upgrade_start_costs", "test_upgrade_start_costs", 20).itemInput(new ItemStack(Items.DIRT), 1L)
                        .itemOutput(new ItemStack(Items.IRON_INGOT), 1L));
        if (Mods.THAUMATURGE.isLoaded()) {
            event.add(
                    recipe("test_vis_natural_cycle", "test_vis_natural_cycle", 3).energyPerTick(4L).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).vis(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("", 7000, false, 0, 0)),
                                            Optional.of(new WorldPoolRecipeData.Claim("", 9000, false, 0, 200000)))));
        }
        if (Mods.THAUMATURGE.isLoaded()) {
            event.add(
                    recipe("test_vis_world_native_atomic", "test_vis_world_native_atomic", 3).energyPerTick(4L)
                            .parallelized(false).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                            .itemOutput(new ItemStack(Items.DIAMOND), 1L).fluidInput(new FluidStack(Fluids.WATER, 5))
                            .fluidOutput(new FluidStack(Fluids.LAVA, 3)).vis(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("", 7000, false, 0, 0)),
                                            Optional.of(new WorldPoolRecipeData.Claim("", 9000, false, 0, 20000)))));
        }
        if (Mods.NEO_VITAE.isLoaded()) {
            event.add(
                    recipe("test_will_coverage_invictus", "test_will_coverage_invictus", 3).energyPerTick(4L).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).will(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("invictus", 7000, true, 1, 0)),
                                            Optional.of(new WorldPoolRecipeData.Claim("invictus", 9000, true, 1, 20000)))));
        }
        if (Mods.NEO_VITAE.isLoaded()) {
            event.add(
                    recipe("test_will_coverage_nihilum", "test_will_coverage_nihilum", 3).energyPerTick(4L).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).will(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("nihilum", 7000, true, 1, 0)),
                                            Optional.of(new WorldPoolRecipeData.Claim("nihilum", 9000, true, 1, 20000)))));
        }
        if (Mods.NEO_VITAE.isLoaded()) {
            event.add(
                    recipe("test_will_coverage_raw", "test_will_coverage_raw", 3).energyPerTick(4L).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).will(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("raw", 7000, true, 4, 0)),
                                            Optional.of(new WorldPoolRecipeData.Claim("raw", 9000, true, 4, 20000)))));
        }
        if (Mods.NEO_VITAE.isLoaded()) {
            event.add(
                    recipe("test_will_coverage_ruina", "test_will_coverage_ruina", 3).energyPerTick(4L).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).will(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("ruina", 7000, true, 1, 0)),
                                            Optional.of(new WorldPoolRecipeData.Claim("ruina", 9000, true, 1, 20000)))));
        }
        if (Mods.NEO_VITAE.isLoaded()) {
            event.add(
                    recipe("test_will_coverage_vindicta", "test_will_coverage_vindicta", 3).energyPerTick(4L).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L)
                            .fluidInput(new FluidStack(Fluids.WATER, 5)).fluidOutput(new FluidStack(Fluids.LAVA, 3)).will(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("vindicta", 7000, true, 1, 0)),
                                            Optional.of(new WorldPoolRecipeData.Claim("vindicta", 9000, true, 1, 20000)))));
        }
        if (Mods.NEO_VITAE.isLoaded()) {
            event.add(
                    recipe("test_will_world_native_atomic", "test_will_world_native_atomic", 3).energyPerTick(4L)
                            .parallelized(false).itemInput(new ItemStack(Items.ECHO_SHARD), 1L)
                            .itemOutput(new ItemStack(Items.DIAMOND), 1L).fluidInput(new FluidStack(Fluids.WATER, 5))
                            .fluidOutput(new FluidStack(Fluids.LAVA, 3)).will(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("raw", 7000, false, 0, 0)),
                                            Optional.of(new WorldPoolRecipeData.Claim("raw", 9000, false, 0, 20000)))));
        }
        if (Mods.NEO_VITAE.isLoaded()) {
            event.add(
                    recipe("test_world_pool_unload", "test_world_pool_unload", 1).parallelized(false)
                            .itemInput(new ItemStack(Items.ECHO_SHARD), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L).will(
                                    new WorldPoolRecipeData(
                                            Optional.of(new WorldPoolRecipeData.Claim("raw", 7000, true, 4, 0)),
                                            Optional.empty())));
        }
    }

    private static MachineRecipeBuilder delta(String name) {
        return recipe(name, "test_recipe_reentrant", incrementalDuration).priority(7)
                .itemInput(new ItemStack(Items.DIRT), 2).itemOutput(new ItemStack(Items.IRON_INGOT), 3);
    }

    private static ItemStack reservedIron() {
        var stack = new ItemStack(Items.IRON_INGOT);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("reserved trigger input"));
        return stack;
    }

    private static IngredientArrayData.Choice choice(Item item) {
        return new IngredientArrayData.Choice(
                "item",
                Optional.of(new ItemStack(item)),
                Optional.empty(),
                Optional.empty(),
                1,
                1,
                Optional.empty(),
                List.of());
    }

    private static ItemAmount item(Item item, String match, boolean fixed) {
        return new ItemAmount(new ItemStack(item), 1, 1, "", match, ItemStack.EMPTY, fixed, 0, 0, false);
    }

    private static ItemRecipeData toolPayment() {
        var tools = new ItemInputMatcher.Tag(ResourceLocation.parse("mmcece_test:tool_choices"));
        return new ItemRecipeData(
                List.of(item(Items.IRON_PICKAXE, "item", false), new ItemAmount(tools, 1, 1, "")),
                List.of(item(Items.STONE, "exact", false)),
                new ItemPaymentData(List.of(new ItemPaymentData.Tool(1, 5))));
    }

    private static ItemRecipeData fixedEmerald() {
        return new ItemRecipeData(
                List.of(item(Items.DIRT, "exact", false), item(Items.EMERALD, "exact", true)),
                List.of(item(Items.DIAMOND, "exact", false)));
    }

    private static void triggered(RegisterMachineRecipesEvent event, MachineRecipeBuilder builder, TriggeredResourceData.Row... rows) {
        var source = builder.build(event.registries());
        event.add(
                builder.id(),
                new MachineRecipeDeclaration(
                        source.machineId(),
                        source.priority(),
                        source.duration(),
                        source.resources(),
                        source.failureAction(),
                        source.parallelized(),
                        source.randomSeed(),
                        source.selectors(),
                        source.executionOptions(),
                        source.scriptOptions(),
                        source.ingredientArrays(),
                        new TriggeredResourceData(List.of(rows)),
                        source.modifiers(),
                        source.legacyFluidPerTick(),
                        source.declaredSelectorFields()));
    }
}

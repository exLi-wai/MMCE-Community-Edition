package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.resource.buffered.RecipeBufferComponent;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeCompatibility;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.breakinblocks.neovitae.api.soul.AnimaTicket;
import com.breakinblocks.neovitae.common.datacomponent.Anima;
import com.breakinblocks.neovitae.common.datacomponent.Binding;
import com.breakinblocks.neovitae.common.datacomponent.NVDataComponents;
import com.breakinblocks.neovitae.common.item.BloodOrbItem;
import com.breakinblocks.neovitae.util.helper.AnimaHelper;

import java.util.List;
import java.util.UUID;

/**
 * One real ordinary-owner transaction spanning Mana, LP, FE, upgrade fees and
 * run progress.
 */
@GameTestHolder("mmcece_mana_lp_tick_atomic")
@PrefixGameTestTemplate(false)
public final class ManaLifeEssenceTickAtomicGameTests {

    private static final String BATCH = "mana_lp_tick_atomic";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_mana_lp_tick_atomic");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_mana_lp_tick_atomic");
    private static List<UpgradeDefinition> savedDefinitions;

    @AfterBatch(batch = BATCH)
    public static void restoreDefinitions(ServerLevel level) {
        if (savedDefinitions != null) {
            UpgradeCatalogService.replaceDefinitions(savedDefinitions);
            savedDefinitions = null;
        }
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void blocked_scalar_tick_outputs_preserve_all_fees_then_commit_exactly_once(GameTestHelper helper) {
        var scenario = new Scenario(helper);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::start)
                .thenExecuteAfter(8, scenario::blockedMana).thenExecute(scenario::blockLifeEssenceInstead)
                .thenExecuteAfter(8, scenario::blockedLifeEssence).thenExecute(scenario::releaseLifeEssence)
                .thenWaitUntil(scenario::firstPaidTick).thenExecuteAfter(4, scenario::firstPaidTick)
                .thenExecute(scenario::replenishSecondTick).thenWaitUntil(scenario::finished)
                .thenExecuteAfter(8, scenario::finished).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final MachineControllerBlockEntity owner;
        private final MachineHatchBlockEntity itemsIn;
        private final MachineHatchBlockEntity itemsOut;
        private final MachineHatchBlockEntity energy;
        private final UpgradeBusBlockEntity upgrade;
        private final RecipeBufferComponent.Host manaIn;
        private final RecipeBufferComponent.Host manaOut;
        private final RecipeBufferComponent.Host lpIn;
        private final RecipeBufferComponent.Host lpOut;
        private final Anima lpInputNetwork;
        private final Anima lpOutputNetwork;
        private final long lpOutputLimit;
        private UUID runId;

        private Scenario(GameTestHelper helper) {
            this.helper = helper;
            helper
                    .assertTrue(Mods.BOTANIA.isLoaded() && Mods.NEO_VITAE.isLoaded(), "Use actual Botania and NeoVitae hatches");
            savedDefinitions = UpgradeCatalogService.snapshot().definitions();
            var definition = new UpgradeDefinition(
                    ResourceLocation.parse("minecraft:paper"),
                    new UpgradeEntry(ResourceLocation.parse("mmcece_test:scalar_tick_fee"), 0, 1, 1, 1, 1, 1, 1),
                    UpgradeCompatibility.unrestricted(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    UpgradeRestrictions.NONE,
                    new UpgradeStartCost(0, 1),
                    null,
                    null);
            UpgradeCatalogService.replaceDefinitions(List.of(definition));
            var level = helper.getLevel();
            var origin = helper.absolutePos(new BlockPos(7, 5, 7));
            level.setBlockAndUpdate(
                    origin,
                    MachineControllerBlock
                            .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
            place(origin.offset(-1, 0, 1), "item_input_bus_normal");
            place(origin.offset(1, 0, 1), "item_output_bus_normal");
            place(origin.offset(-1, 1, 1), "energy_input_hatch_normal");
            level.setBlockAndUpdate(
                    origin.south(),
                    MachineRegistries.UPGRADE_BUSES.get("upgrade_bus_normal").get().defaultBlockState());
            level.setBlockAndUpdate(origin.offset(-2, 1, 1), MachineRegistries.SPARK_MANA_INPUT.get().defaultBlockState());
            level.setBlockAndUpdate(origin.offset(2, 1, 1), MachineRegistries.SPARK_MANA_OUTPUT.get().defaultBlockState());
            level.setBlockAndUpdate(origin.offset(-2, -1, 1), MachineRegistries.LIFE_ESSENCE_INPUT.get().defaultBlockState());
            level.setBlockAndUpdate(origin.offset(2, -1, 1), MachineRegistries.LIFE_ESSENCE_OUTPUT.get().defaultBlockState());
            owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
            owner.bindMachine(MACHINE);
            itemsIn = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
            itemsOut = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 1));
            energy = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 1, 1));
            upgrade = (UpgradeBusBlockEntity) level.getBlockEntity(origin.south());
            manaIn = (RecipeBufferComponent.Host) level.getBlockEntity(origin.offset(-2, 1, 1));
            manaOut = (RecipeBufferComponent.Host) level.getBlockEntity(origin.offset(2, 1, 1));
            lpIn = (RecipeBufferComponent.Host) level.getBlockEntity(origin.offset(-2, -1, 1));
            lpOut = (RecipeBufferComponent.Host) level.getBlockEntity(origin.offset(2, -1, 1));
            var inputOrb = boundOrb();
            var outputOrb = boundOrb();
            lpInputNetwork = AnimaHelper.getAnima(((BloodOrbItem) inputOrb.getItem()).getBinding(inputOrb));
            lpOutputNetwork = AnimaHelper.getAnima(((BloodOrbItem) outputOrb.getItem()).getBinding(outputOrb));
            helper.assertTrue(
                    lpInputNetwork != null && lpOutputNetwork != null && lpInputNetwork != lpOutputNetwork,
                    "Use two distinct real LP networks");
            lpOutputLimit = ((BloodOrbItem) outputOrb.getItem()).getAnimaCapacity(outputOrb);
            helper.assertTrue(
                    lpOutputNetwork.add(AnimaTicket.create((int) lpOutputLimit), (int) lpOutputLimit) == lpOutputLimit,
                    "Fill the separate external output account to keep recipe credits in the local buffer");
            installOrb(lpIn, inputOrb);
            installOrb(lpOut, outputOrb);
            upgrade.inventory().setStackInSlot(0, new ItemStack(Items.PAPER, 2));
        }

        private void ready() {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            owner.refreshUpgradeSources();
            helper.assertTrue(
                    owner.canCommitProduction() && MachineRecipeService.catalogFor(owner).filter(catalog -> catalog.definition(RECIPE.toString()) != null)
                            .isPresent(),
                    "Wait for both structure and recipe publication");
        }

        private void start() {
            helper.assertValueEqual(manaIn.recipeBuffer().receive(5, false), 5L, "Seed start plus one Mana tick");
            helper.assertValueEqual(lpIn.recipeBuffer().receive(11, false), 11L, "Seed start plus one LP tick");
            helper.assertValueEqual(energy.resources().energy().receiveEnergy(8, false), 8, "Seed two FE ticks");
            itemsIn.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            try (var search = RecipeSearch.begin(owner).orElseThrow()) {
                RecipeStartPlan plan = null;
                for (int visit = 0; visit < 100 && plan == null; visit++) {
                    var result = search.advance(65_536);
                    helper.assertTrue(
                            result.status() != RecipePlanner.Status.NO_MATCH,
                            "Exact Mana and LP selectors must admit this native recipe");
                    plan = result.plan().orElse(null);
                }
                helper.assertTrue(
                        plan != null && plan.recipe().id().equals(RECIPE.toString()) && AtomicRecipeStarter.start(plan, 65_536).committed(),
                        "Start through the real unified starter");
            }
            runId = owner.runningRecipe().orElseThrow().runId();
            helper.assertTrue(
                    manaIn.recipeBuffer().stored() == 3 && lpIn.recipeBuffer().stored() == 7 && itemsIn.resources().inventory().getStackInSlot(0).isEmpty(),
                    "Keep one-shot start debit separate from tick fees");
            try (var lease = manaOut.recipeBuffer().acquire()) {
                helper.assertTrue(
                        lease.insertExact(manaOut.recipeBuffer().capacity()),
                        "Block only the actual Mana output after admission");
                lease.resolve(true);
            }
        }

        private void blockedMana() {
            assertBlocked(manaOut.recipeBuffer().capacity(), 0);
        }

        private void blockLifeEssenceInstead() {
            try (var lease = lpOut.recipeBuffer().acquire()) {
                helper.assertTrue(lease.insertExact(lpOutputLimit), "Block only the actual LP output");
                lease.resolve(true);
            }
            try (var lease = manaOut.recipeBuffer().acquire()) {
                helper.assertTrue(
                        lease.extractExternalExact(manaOut.recipeBuffer().capacity()),
                        "Release the previously blocked Mana output");
                lease.resolve(true);
            }
        }

        private void blockedLifeEssence() {
            assertBlocked(0, lpOutputLimit);
        }

        private void assertBlocked(long manaOutput, long lpOutput) {
            var run = owner.runningRecipe().orElseThrow();
            helper.assertTrue(
                    run.runId().equals(runId) && run.progress() == 0 && manaIn.recipeBuffer().stored() == 3 && lpIn.recipeBuffer().stored() == 7 && manaOut.recipeBuffer().stored() == manaOutput && lpOut.recipeBuffer().stored() == lpOutput && energy.resources().energy().stored() == 8 && upgrade.inventory().getStackInSlot(0).getCount() == 2 && diamonds() == 0,
                    "Blocked scalar output must preserve both inputs, other outputs, FE, upgrade fee and progress");
            externalAccountsUnchanged();
        }

        private void releaseLifeEssence() {
            try (var lease = lpOut.recipeBuffer().acquire()) {
                helper.assertTrue(lease.extractExternalExact(lpOutputLimit), "Release the actual LP output space");
                lease.resolve(true);
            }
        }

        private void firstPaidTick() {
            var run = owner.runningRecipe().orElseThrow();
            helper.assertTrue(
                    run.runId().equals(runId) && run.progress() == 1 && manaIn.recipeBuffer().stored() == 0 && lpIn.recipeBuffer().stored() == 0 && manaOut.recipeBuffer().stored() == 5 && lpOut.recipeBuffer().stored() == 11 && energy.resources().energy().stored() == 4 && upgrade.inventory().getStackInSlot(0).getCount() == 1 && diamonds() == 0,
                    "One successful tick must debit all fees and credit both outputs exactly once; following shortage cannot partially pay");
            externalAccountsUnchanged();
        }

        private void replenishSecondTick() {
            helper.assertValueEqual(manaIn.recipeBuffer().receive(3, false), 3L, "Replenish only the second Mana tick");
            helper.assertValueEqual(lpIn.recipeBuffer().receive(7, false), 7L, "Replenish only the second LP tick");
        }

        private void finished() {
            owner.serverTick();
            helper.assertTrue(
                    owner.runningRecipe().isEmpty() && manaIn.recipeBuffer().stored() == 0 && lpIn.recipeBuffer().stored() == 0 && manaOut.recipeBuffer().stored() == 13 && lpOut.recipeBuffer().stored() == 28 && energy.resources().energy().stored() == 0 && upgrade.inventory().getStackInSlot(0).isEmpty() && diamonds() == 1,
                    "Two paid ticks plus one-shot finish outputs must commit once and stay unchanged on later ticks");
            externalAccountsUnchanged();
        }

        private void externalAccountsUnchanged() {
            helper.assertTrue(
                    lpInputNetwork.getCurrentEV() == 0 && lpOutputNetwork.getCurrentEV() == lpOutputLimit,
                    "Recipe-local LP transactions must not modify either external network");
        }

        private int diamonds() {
            int count = 0;
            for (int slot = 0; slot < itemsOut.resources().inventory().getSlots(); slot++) {
                var stack = itemsOut.resources().inventory().getStackInSlot(slot);
                if (stack.is(Items.DIAMOND)) {
                    count += stack.getCount();
                }
            }
            return count;
        }

        private ItemStack boundOrb() {
            var orb = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("neovitae:blood_orb_weak")));
            helper.assertTrue(orb.getItem() instanceof BloodOrbItem, "Use a registered NeoVitae orb");
            orb.set(NVDataComponents.BINDING.get(), new Binding(UUID.randomUUID(), "MMCE tick test"));
            return orb;
        }

        private void installOrb(RecipeBufferComponent.Host hatch, ItemStack orb) {
            var registries = helper.getLevel().registryAccess();
            var saved = hatch.recipeBuffer().owner().saveWithoutMetadata(registries);
            saved.put("blood_orb", orb.save(registries));
            hatch.recipeBuffer().owner().loadWithComponents(saved, registries);
        }

        private void place(BlockPos position, String hatch) {
            helper.getLevel().setBlockAndUpdate(position, MachineRegistries.HATCHES.get(hatch).get().defaultBlockState());
        }
    }
}

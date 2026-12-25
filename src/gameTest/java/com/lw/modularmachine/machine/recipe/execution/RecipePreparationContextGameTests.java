package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;
import static com.lw.modularmachine.machine.component.HatchMenuFixtures.resizeFluidTank;

/**
 * Context retention never substitutes for a fresh resource witness or commit
 * proof.
 */
@GameTestHolder("mmcece_preparation_context")
@PrefixGameTestTemplate(false)
public final class RecipePreparationContextGameTests {

    private static final int[][] OFFSETS = { { -1, 0, 1 }, { 1, 0, 1 }, { 0, 1, 1 }, { 0, -1, 1 }, { -1, 1, 1 }, { 1, -1, 1 } };
    private static final String[] HATCHES = { "item_input_bus_normal", "item_output_bus_normal", "fluid_input_hatch_normal",
            "fluid_output_hatch_normal", "energy_input_hatch_normal", "energy_output_hatch_normal" };

    @GameTest(templateNamespace = "mmcece", template = "empty16", timeoutTicks = 80)
    public static void resource_keys_amounts_and_capacity_keep_context_but_require_fresh_scoped_authority(GameTestHelper helper) {
        var controller = build(helper);
        var input = hatch(helper, controller, "item_in");
        var output = hatch(helper, controller, "item_out");
        var fluidInput = hatch(helper, controller, "fluid_in");
        var fluidOutput = hatch(helper, controller, "fluid_out");
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
        setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 100));
        var original = RecipeExecutionTicket.capture(controller).orElseThrow();
        var scoped = original.forRecipeHatches(roles(original));
        var changed = new ItemStack(Items.GOLD_INGOT, 7);
        changed.set(DataComponents.CUSTOM_NAME, Component.literal("fresh key"));
        input.resources().inventory().setStackInSlot(0, changed);
        output.resources().inventory().setStackInSlot(0, new ItemStack(Items.STONE, 64));
        setFluid(fluidInput.resources(), new FluidStack(Fluids.LAVA, 37));
        resizeFluidTank(fluidOutput.resources(), fluidOutput.resources().fluidTank().getCapacity() - 1);
        hatch(helper, controller, "energy_in").resources().energy().receiveEnergy(128, false);

        helper.assertTrue(
                original.searchContextCurrent() && scoped.preparationContextCurrent(),
                "Resource keys, amounts or output capacity invalidated detached context");
        helper.assertTrue(
                !RecipeCommitGuard.validate(original) && !scoped.preparationDependenciesCurrent(),
                "Context retention weakened the original strict resource proof");
        helper.assertTrue(
                original.refreshForResourcePreparation().isEmpty() && scoped.refreshForPreparation().isEmpty(),
                "The unscoped extension or old preparation API gained resource rebinding");
        var fresh = scoped.refreshForResourcePreparation().orElseThrow();
        helper.assertTrue(
                RecipeCommitGuard.validate(fresh) && scoped.canRebindPreparation(fresh),
                "Scoped detached context could not bind a fresh complete resource proof");
        helper.assertTrue(
                !scoped.canBindPreparation(fresh) && !original.canRebindPreparation(fresh),
                "The old strict binding or unscoped extension accepted changed resources");
        helper.assertTrue(
                input.resources().inventory().getStackInSlot(0).getCount() == 7 && output.resources().inventory().getStackInSlot(0).getCount() == 64 && fluidInput.resources().fluidTank().getFluidAmount() == 37,
                "Refreshing detached authority wrote to physical storage");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece", template = "empty16", timeoutTicks = 80)
    public static void group_generation_and_same_position_hatch_replacement_revoke_context(GameTestHelper helper) {
        var controller = build(helper);
        var input = hatch(helper, controller, "item_in");
        var original = RecipeExecutionTicket.capture(controller).orElseThrow();
        var scoped = original.forRecipeHatches(roles(original));
        int originalGroup = input.resources().configuration().inputGroup();
        helper.assertTrue(
                input.resources().configuration().configureInputGroup(4, input.resources().configuration().groupRevision()),
                "Cannot change input group");
        helper.assertTrue(
                !original.searchContextCurrent() && !scoped.preparationContextCurrent() && scoped.refreshForResourcePreparation().isEmpty(),
                "An input-group generation change retained the old context");
        helper.assertTrue(
                input.resources().configuration()
                        .configureInputGroup(originalGroup, input.resources().configuration().groupRevision()),
                "Cannot restore input group");
        var replacementProof = RecipeExecutionTicket.capture(controller).orElseThrow();
        var output = hatch(helper, controller, "item_out");
        var position = output.getBlockPos();
        helper.getLevel().removeBlockEntity(position);
        helper.getLevel().setBlockEntity(MachineRegistries.HATCH_ENTITY.get().create(position, output.getBlockState()));
        helper.assertTrue(
                !replacementProof.preparationContextCurrent(),
                "A new port instance inherited the old physical address context");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece", template = "empty16", timeoutTicks = 80)
    public static void pattern_stock_refresh_recaptures_share_and_independent_storage_without_changing_scope(GameTestHelper helper) {
        if (!Mods.AE2.isLoaded()) {
            helper.succeed();
            return;
        }
        var controller = build(helper);
        var level = helper.getLevel();
        var position = helper.absolutePos(new BlockPos(3, 5, 3));
        level.setBlockAndUpdate(position, MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        var provider = (PatternProviderBlockEntity) level.getBlockEntity(position);
        var registries = level.registryAccess();
        var pattern = PatternDefinition.capture(new ItemStack(Items.PAPER), registries);
        var key = PatternResourceKey.capture(new NetworkHatchResource.Item(new ItemStack(Items.DIRT)), registries);
        var decoded = new PatternRecipeDefinition(pattern, Map.of(key, 1L), Map.of(key, 1L));
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.setPattern(0, 0, pattern), "Cannot install pattern generation");
            lease.resolve(true);
        }
        var address = provider.state().current(0).orElseThrow().address();
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.receive(address, null, Map.of(key, 2L)), "Cannot receive initial share");
            lease.resolve(true);
        }
        var source = new PatternInputSource(
                provider,
                provider,
                "",
                address,
                null,
                null,
                provider.state().container(address).orElseThrow(),
                decoded);
        var original = RecipeExecutionTicket.capture(controller).orElseThrow().withPatternSource(source)
                .forRecipeHatches(Set.of(new RequiredHatch(HatchKind.ITEM_INPUT, "")));
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.receive(address, null, Map.of(key, 3L)), "Cannot update share stock");
            lease.resolve(true);
        }
        provider.independentItems().setStackInSlot(0, new ItemStack(Items.GOLD_INGOT, 3));
        provider.independentFluid().setFluid(new FluidStack(Fluids.WATER, 80));
        helper.assertTrue(
                source.contextCurrent() && original.searchContextCurrent() && !source.current(),
                "Pattern stock changes either revoked context or retained the old strict source image");
        var fresh = original.refreshForResourcePreparation().orElseThrow();
        helper.assertTrue(
                fresh.patternSource() != source && fresh.patternSource().resources().get(key) == 5L && source.samePaymentScope(fresh.patternSource()) && original.canRebindPreparation(fresh) && RecipeCommitGuard.validate(fresh),
                "Pattern refresh reused the old source instead of recapturing the same receipt scope");
        var run = UUID.randomUUID();
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.bindRun(address, null, run), "Cannot claim source startability");
            lease.resolve(true);
        }
        helper.assertTrue(
                !source.contextCurrent() && !original.preparationContextCurrent(),
                "A new run claim failed to revoke the old pattern startability context");
        helper.succeed();
    }

    private static MachineControllerBlockEntity build(GameTestHelper helper) {
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        helper.getLevel().setBlockAndUpdate(
                origin,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        for (int index = 0; index < OFFSETS.length; index++) {
            var offset = OFFSETS[index];
            helper.getLevel().setBlockAndUpdate(
                    origin.offset(offset[0], offset[1], offset[2]),
                    MachineRegistries.HATCHES.get(HATCHES[index]).get().defaultBlockState());
        }
        var controller = (MachineControllerBlockEntity) helper.getLevel().getBlockEntity(origin);
        controller.bindMachine(ResourceLocation.fromNamespaceAndPath("mmcece", "test_recipe_resources"));
        for (int attempt = 0; attempt < 200 && !controller.canCommitProduction(); attempt++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
        helper.assertTrue(controller.canCommitProduction(), "Cannot confirm resource contract fixture");
        return controller;
    }

    private static Set<RequiredHatch> roles(RecipeExecutionTicket ticket) {
        return ticket.hatches().stream().map(hatch -> new RequiredHatch(hatch.kind(), hatch.selector()))
                .collect(Collectors.toSet());
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, MachineControllerBlockEntity controller, String part) {
        var pattern = controller.registration().pattern;
        for (int index = 0; index < pattern.definition.parts().size(); index++) {
            if (pattern.definition.parts().get(index).id().equals(part)) {
                return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(pattern.position(index));
            }
        }
        throw new IllegalArgumentException(part);
    }

    private RecipePreparationContextGameTests() {}
}

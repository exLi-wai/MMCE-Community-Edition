package com.lw.modularmachine.machine.recipe.resource.pneumatic;

import com.lw.modularmachine.api.recipe.CompressedAirRecipeData.Amount;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.blockentity.pneumaticcraft.CompressedAirHatchBlockEntity;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import me.desht.pneumaticcraft.api.PNCCapabilities;
import me.desht.pneumaticcraft.common.upgrades.ModUpgrades;

import java.util.List;

@GameTestHolder("mmcece_i5_pneumatic_proof")
@PrefixGameTestTemplate(false)
public final class CompressedAirPressureGameTests {

    private CompressedAirPressureGameTests() {}

    @GameTest(template = "empty16")
    public static void actualVolumeUpgradeRejectsOldPressureAndFreshDebitPaysOnce(GameTestHelper helper) {
        if (Mods.PNEUMATIC_CRAFT.isLoaded()) {
            Scenario.volumeUpgrade(helper);
        } else {
            helper.succeed();
        }
    }

    @GameTest(template = "empty16")
    public static void nativeVolumeFenceFailureRollsBackEarlierActualAirDebit(GameTestHelper helper) {
        if (Mods.PNEUMATIC_CRAFT.isLoaded()) {
            Scenario.partialAcquisition(helper);
        } else {
            helper.succeed();
        }
    }

    @GameTest(template = "empty16")
    public static void actualZeroStockReplenishmentResumesAnEarlierPendingSlice(GameTestHelper helper) {
        if (Mods.PNEUMATIC_CRAFT.isLoaded()) {
            Scenario.replenishAfterSlice(helper);
        } else {
            helper.succeed();
        }
    }

    @GameTest(template = "empty16")
    public static void actualFullOutputSpaceRecoveryResumesAnEarlierPendingSlice(GameTestHelper helper) {
        if (Mods.PNEUMATIC_CRAFT.isLoaded()) {
            Scenario.outputSpaceAfterSlice(helper);
        } else {
            helper.succeed();
        }
    }

    private static final class Scenario {

        private Scenario() {}

        private static void volumeUpgrade(GameTestHelper helper) {
            var input = input(helper, new BlockPos(3, 2, 3));
            int originalVolume = input.volume();
            var hatches = List.<CompressedAirHatch>of(input);
            var old = prepared(hatches, List.of(new Amount(2, 4_000)));
            helper.assertTrue(old != null && old.current(), "The original actual pressure was not prepared");

            upgrade(helper, input);
            helper.assertTrue(input.air() == 32_000 && input.volume() > originalVolume,
                    "The actual volume upgrade did not preserve air while lowering pressure");
            helper.assertTrue(!old.current(), "An old pressure witness survived an actual volume upgrade");
            boolean denied = false;
            try {
                old.acquire();
            } catch (IllegalStateException stale) {
                denied = true;
            } finally {
                old.resolve(false);
            }
            helper.assertTrue(denied && input.air() == 32_000, "Stale pressure preparation debited actual air");
            helper.assertTrue(
                    prepared(hatches, List.of(new Amount(2, 4_000))) == null,
                    "A fresh input check ignored the actual lower pressure");

            var fresh = prepared(hatches, List.of(new Amount(0, 4_000)));
            helper.assertTrue(fresh != null && fresh.current(), "Fresh pressure preparation was unavailable");
            fresh.acquire();
            fresh.resolve(true);
            fresh.publish();
            helper.assertTrue(input.air() == 28_000 && !fresh.current(), "Fresh input did not pay exactly once");
            helper.succeed();
        }

        private static void partialAcquisition(GameTestHelper helper) {
            var first = input(helper, new BlockPos(3, 2, 3));
            var second = input(helper, new BlockPos(8, 2, 3));
            int secondAir = second.air();
            int secondVolume = second.volume();
            upgrade(helper, second);
            helper.assertTrue(second.air() == secondAir && second.volume() != secondVolume,
                    "The second actual source did not change volume independently of air");

            var transaction = new RecipeResourceTransaction();
            var phase = transaction.phase();
            boolean denied = false;
            try {
                phase.enlist(first.acquireAirChange(first.air(), first.volume(), -4_000));
                phase.enlist(second.acquireAirChange(secondAir, secondVolume, -4_000));
            } catch (IllegalStateException stale) {
                denied = true;
            } finally {
                transaction.resolve(false);
            }
            helper.assertTrue(denied, "The native handler accepted an obsolete pressure volume");
            helper.assertTrue(first.air() == 32_000 && second.air() == 32_000,
                    "A late native pressure failure left an earlier actual debit or changed the rejected source");
            helper.succeed();
        }

        private static void replenishAfterSlice(GameTestHelper helper) {
            var hatch = input(helper, new BlockPos(3, 2, 3));
            var nativeHandler = helper.getLevel().getCapability(
                    PNCCapabilities.AIR_HANDLER_MACHINE, hatch.getBlockPos(), Direction.NORTH);
            nativeHandler.addAir(-32_000);
            var plan = CompressedAirRecipeExecution.inputs(List.of(hatch), List.of(new Amount(2, 4_000)));
            helper.assertTrue(plan.advance(3).status() == RecipeResourcePlanning.Status.PENDING && hatch.air() == 0,
                    "The actual empty endpoint did not remain read-only after its capture slice");
            helper.runAfterDelay(1, () -> {
                nativeHandler.addAir(32_000);
                var payment = finish(plan);
                helper.assertTrue(payment != null && payment.current(),
                        "Replenishing an earlier actual zero-stock slice ended in a stale rejection");
                plan.close();
                payment.acquire();
                payment.resolve(true);
                payment.publish();
                helper.assertTrue(hatch.air() == 28_000, "The replenished actual input was not paid once");
                helper.succeed();
            });
        }

        private static void outputSpaceAfterSlice(GameTestHelper helper) {
            var position = new BlockPos(3, 2, 3);
            helper.setBlock(position, MachineRegistries.COMPRESSED_AIR_OUTPUT.get());
            var hatch = (CompressedAirHatchBlockEntity) helper.getBlockEntity(position);
            var nativeHandler = helper.getLevel().getCapability(
                    PNCCapabilities.AIR_HANDLER_MACHINE, hatch.getBlockPos(), Direction.NORTH);
            helper.assertTrue(nativeHandler != null, "The actual output capability was unavailable");
            nativeHandler.addAir(hatch.outputSpace());
            int full = hatch.air();
            helper.assertTrue(hatch.outputSpace() == 0, "The actual output fixture was not full");
            var plan = CompressedAirRecipeExecution.outputs(List.of(hatch), List.of(new Amount(0, 4_000)));
            helper.assertTrue(plan.advance(3).status() == RecipeResourcePlanning.Status.PENDING && hatch.air() == full,
                    "The actual full output did not remain read-only after its capture slice");
            helper.runAfterDelay(1, () -> {
                nativeHandler.addAir(-4_000);
                var output = finish(plan);
                helper.assertTrue(output != null && output.current(),
                        "Restoring capacity to an earlier actual output slice ended in a stale rejection");
                plan.close();
                output.acquire();
                output.resolve(true);
                output.publish();
                helper.assertTrue(hatch.air() == full, "The actual recovered output did not receive its exact amount");
                helper.succeed();
            });
        }

        private static CompressedAirHatchBlockEntity input(GameTestHelper helper, BlockPos position) {
            helper.setBlock(position, MachineRegistries.COMPRESSED_AIR_INPUT.get());
            var hatch = (CompressedAirHatchBlockEntity) helper.getBlockEntity(position);
            var handler = helper.getLevel().getCapability(
                    PNCCapabilities.AIR_HANDLER_MACHINE, hatch.getBlockPos(), Direction.NORTH);
            helper.assertTrue(handler != null, "The actual PneumaticCraft capability was not registered");
            handler.addAir(32_000);
            helper.assertTrue(hatch.air() == 32_000 && hatch.volume() == 16_000, "Actual pressure fixture differed");

            return hatch;
        }

        private static void upgrade(GameTestHelper helper, CompressedAirHatchBlockEntity hatch) {
            var registries = helper.getLevel().registryAccess();
            var data = hatch.saveWithoutMetadata(registries);
            var upgrades = new CompoundTag();
            upgrades.put("0", ModUpgrades.VOLUME.get().getItemStack().save(registries));
            data.put("pressure_upgrades", upgrades);
            hatch.loadWithComponents(data, registries);
        }

        private static PreparedRecipeResource prepared(List<CompressedAirHatch> hatches, List<Amount> claims) {
            var plan = CompressedAirRecipeExecution.inputs(hatches, claims);
            var selected = finish(plan);
            plan.close();
            return selected;
        }

        private static PreparedRecipeResource finish(CompressedAirRecipeExecution.AirPlan plan) {
            for (int visit = 0; plan.status() == RecipeResourcePlanning.Status.PENDING && visit < 4096; visit++) {
                var progress = plan.advance(1);
                if (progress.workUsed() != 1) {
                    throw new IllegalStateException("Actual pressure selection exceeded one owner work unit");
                }
            }
            if (plan.status() == RecipeResourcePlanning.Status.PENDING) {
                throw new IllegalStateException("Actual pressure selection did not resume");
            }

            return plan.selection();
        }
    }
}

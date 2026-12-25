package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightComponent;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightInputHatch;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightOutputHatch;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import hellfirepvp.astralsorcery.common.linking.Linkable;
import hellfirepvp.astralsorcery.common.starlight.api.TransmissionSourceNode;
import hellfirepvp.astralsorcery.common.starlight.transmission.StarlightTransmissionChain;
import hellfirepvp.astralsorcery.common.starlight.transmission.StarlightTransmissionPacket;
import hellfirepvp.astralsorcery.common.tile.network.SimpleTransmissionNode;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Actual Astral links, forwarding receiver, constellation keys and native
 * production share ordinary/factory production commits.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_starlight_linked_native")
@PrefixGameTestTemplate(false)
public final class StarlightLinkedNativeGameTests {

    private static final String BATCH = "starlight_linked_native";
    private static final String THREAD = "starlight_linked";
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:starlight_linked_native");
    private static final Map<BlockPos, Scenario> SCENARIOS = new HashMap<>();

    private StarlightLinkedNativeGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void cleanFixtures(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        for (var scenario : SCENARIOS.values()) {
            scenario.cleanup();
        }
        SCENARIOS.clear();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void observeNativeReceiver(LevelTickEvent.Post event) {
        for (var scenario : SCENARIOS.values()) {
            if (scenario.receiver.getLevel() == event.getLevel() && !scenario.receiver.isRemoved()) {
                long now = scenario.receiver.keyedHatch().available(scenario.key);
                if (now > scenario.observed) {
                    scenario.received += now - scenario.observed;
                    scenario.deliveries++;
                }
                scenario.observed = now;
            }
        }
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_unattuned_uses_actual_link_and_native_transmission(GameTestHelper helper) {
        verify(helper, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_unattuned_uses_actual_link_and_native_transmission(GameTestHelper helper) {
        verify(helper, true, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_discidia_preserves_key_through_native_half_loss_transmission(GameTestHelper helper) {
        verify(helper, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_discidia_preserves_key_through_native_half_loss_transmission(GameTestHelper helper) {
        verify(helper, true, true);
    }

    private static void verify(GameTestHelper helper, boolean factory, boolean constellation) {
        var scenario = new Scenario(helper, factory, constellation);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::rejectStaleAndStart)
                .thenWaitUntil(scenario::pending).thenExecuteAfter(8, scenario::blocked).thenExecute(scenario::release)
                .thenWaitUntil(scenario::finished).thenExecuteAfter(24, scenario::finished).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final boolean blockedPool = false;
        private final ResourceLocation machine;
        private final ResourceLocation recipe;
        private final ResourceLocation key;
        private final StarlightInputHatch receiver;
        private final long expected;
        private long observed;
        private long received;
        private int deliveries;
        private boolean linked;
        private final BlockPos origin;
        private final List<BlockPos> placed = new ArrayList<>();
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;
        private final MachineHatchBlockEntity energy;
        private final RealPool poolInput;
        private final RealPool poolOutput;
        private int starts;
        private int ticks;
        private int finishes;
        private UUID runId;
        private CompoundTag pendingRun;

        private Scenario(GameTestHelper helper, boolean factory, boolean constellation) {
            this.helper = helper;
            var fixture = constellation ? "test_starlight_discidia_native_atomic" : "test_starlight_native_atomic";
            machine = ResourceLocation.fromNamespaceAndPath("mmcece", fixture);
            recipe = ResourceLocation.fromNamespaceAndPath("mmcece", "mmcece/" + fixture);
            key = constellation ? ResourceLocation.parse("astralsorcery:discidia") : StarlightComponent.UNATTUNED;
            expected = constellation ? 4_500 : 9_000;
            helper.assertTrue(Mods.ASTRAL_SORCERY.isLoaded(), "This fixture requires the actual upstream Starlight mod");
            int index = (factory ? 2 : 0) + (constellation ? 1 : 0);
            origin = new BlockPos(22008 + index * 128, 80, 22008);
            var level = helper.getLevel();
            var in = origin.offset(-2, 1, 1);
            var out = origin.offset(18, 1, 1);
            level.setChunkForced(in.getX() >> 4, in.getZ() >> 4, true);
            level.setChunkForced(out.getX() >> 4, out.getZ() >> 4, true);
            level.setBlockAndUpdate(
                    origin,
                    factory ? FactoryControllerBlock.withOrientation(
                            MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                            MachineOrientation.IDENTITY) :
                            MachineControllerBlock.withOrientation(
                                    MachineRegistries.CONTROLLER.get().defaultBlockState(),
                                    MachineOrientation.IDENTITY));
            placed.add(origin);
            input = hatch(origin.offset(-1, 0, 1), "item_input_bus_normal");
            output = hatch(origin.offset(1, 0, 1), "item_output_bus_normal");
            fluidInput = hatch(origin.offset(0, 1, 1), "fluid_input_hatch_normal");
            fluidOutput = hatch(origin.offset(0, -1, 1), "fluid_output_hatch_normal");
            energy = hatch(origin.offset(-1, 1, 1), "energy_input_hatch_normal");
            place(in, "starlight_input_hatch");
            place(out, "starlight_output_hatch");
            poolInput = new RealPool((StarlightInputHatch) level.getBlockEntity(in), key);
            poolOutput = new RealPool((StarlightOutputHatch) level.getBlockEntity(out), key);
            place(out.south(4), "starlight_input_hatch_brilliant");
            receiver = (StarlightInputHatch) level.getBlockEntity(out.south(4));
            level.setBlockAndUpdate(receiver.getBlockPos().above(), Blocks.STONE.defaultBlockState());
            placed.add(receiver.getBlockPos().above());
            level.setBlockAndUpdate(in.above(), Blocks.STONE.defaultBlockState());
            placed.add(in.above());
            owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
            SCENARIOS.put(origin, this);
            if (owner instanceof FactoryControllerBlockEntity controller) {
                controller.bindMachine(machine);
                controller.threadConfiguration().replaceThreads(
                        List.of(
                                new FactoryThreadState(
                                        THREAD,
                                        machine,
                                        recipe,
                                        true,
                                        0,
                                        1,
                                        0,
                                        FactoryThreadState.State.IDLE,
                                        FactoryThreadState.Reason.NONE,
                                        0,
                                        UpgradeSnapshot.identity(0))));
            } else {
                ((MachineControllerBlockEntity) owner).bindMachine(machine);
            }
            RecipeLifecycleEvents.register(
                    OBSERVER,
                    EnumSet.of(
                            RecipeLifecycleEvents.Type.STARTED,
                            RecipeLifecycleEvents.Type.TICK,
                            RecipeLifecycleEvents.Type.FINISHED),
                    context -> {
                        var scenario = SCENARIOS.get(context.controllerPosition());
                        if (scenario != null && context.machine().equals(scenario.machine)) {
                            switch (context.type()) {
                                case STARTED -> scenario.starts += context.after().size();
                                case TICK -> scenario.ticks += context.after().size();
                                case FINISHED -> scenario.finishes += context.before().size();
                                default -> throw new IllegalStateException("Unexpected subscribed lifecycle event");
                            }
                        }
                    });
        }

        private void ready() {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            boolean ready = owner instanceof FactoryControllerBlockEntity factory ? factory
                    .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
            helper.assertTrue(
                    ready && MachineRecipeService.catalogFor(owner).filter(catalog -> catalog.definition(recipe.toString()) != null)
                            .isPresent(),
                    "Wait across actual ticks for the real structure and published Starlight recipe");
            helper.assertTrue(
                    poolOutput.hatch.keyedHatch().owner().getNetworkNode().isPresent() && receiver.getNetworkNode().isPresent(),
                    "Wait for actual Astral source and forwarding receiver node registration");
            helper.assertTrue(
                    helper.getLevel().isPositionEntityTicking(poolOutput.hatch.keyedHatch().owner().getBlockPos()) && helper.getLevel().isPositionEntityTicking(receiver.getBlockPos()),
                    "Wait for actual entity-ticking chunks required by Astral native transmission");
            if (!linked) {
                var source = (SimpleTransmissionNode) poolOutput.hatch.keyedHatch().owner().getNetworkNode().orElseThrow();
                source.setLossMultiplier(expected == 4_500 ? 0.5F : 1F);
                var result = source.tryLinkTo(helper.getLevel(), receiver.getBlockPos(), Linkable.LinkAction.EXECUTE);
                helper.assertTrue(
                        result.isSuccess(),
                        "Use the actual native line-of-sight linking operation: " + result.getErrorMessage());
                source.updateLinkStateChange(helper.getLevel(), receiver.getBlockPos(), true);
                var chain = StarlightTransmissionChain.makeChain(helper.getLevel(), (TransmissionSourceNode) source);
                helper.assertTrue(
                        chain.getReceiverEndpoints().contains(receiver.getNetworkNode().orElseThrow()) && chain.getInvolvedStepLossMap().get(receiver.getBlockPos()) == (expected == 4_500 ? 0.5F : 1F),
                        "Native transmission chain must contain the real receiver and expected loss multiplier");
                linked = true;
            }
        }

        private void rejectStaleAndStart() {
            poolInput.set(7_000);
            poolOutput.set(0);
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(12, false),
                    12,
                    "Seed exactly three paid FE ticks");
            try (var search = search()) {
                var stale = selected(search);
                poolInput.set(6_000);
                helper.assertTrue(!start(stale), "The starter accepted a Starlight balance changed after its real search");
            }
            helper.assertTrue(
                    run() == null && input.resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && input.resources().inventory().getStackInSlot(0).getCount() == 1 && fluidInput.resources().fluidTank().getFluidAmount() == 5 && energy.resources().energy().stored() == 12 && starts == 0 && ticks == 0 && finishes == 0,
                    "Stale world stock must reject without native payment, run installation or lifecycle events");
            poolInput.assertAmount(helper, 6_000);
            poolOutput.assertAmount(helper, 0);
            poolInput.set(poolInput.amount() + 1_000);
            try (var search = search()) {
                helper.assertTrue(
                        start(selected(search)),
                        "A fresh actual Starlight/native search must start through the production starter");
            }
            var run = run();
            helper.assertTrue(
                    run != null && run.progress() == 0 && starts == 1 && ticks == 0 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 12,
                    "Startup must install one paid run and pay Item/Fluid/world input exactly once");
            runId = run.runId();
            poolInput.assertAmount(helper, 0);
            poolOutput.assertAmount(helper, 0);
            if (blockedPool) {
                poolOutput.set(2_000_000);
            } else {
                for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                    output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
                }
            }
        }

        private RecipeSearch search() {
            return owner instanceof FactoryControllerBlockEntity factory ? RecipeSearch.beginFactory(factory, THREAD)
                    .orElseThrow() : RecipeSearch.begin((MachineControllerBlockEntity) owner).orElseThrow();
        }

        private RecipeStartPlan selected(RecipeSearch search) {
            for (int visit = 0; visit < 128; visit++) {
                var result = search.advance(65_536);
                helper.assertTrue(
                        result.status() != RecipePlanner.Status.NO_MATCH,
                        "Complete native and actual upstream world stock must match");
                if (result.plan().isPresent()) {
                    var plan = result.plan().orElseThrow();
                    helper.assertTrue(
                            plan.recipe().id().equals(recipe.toString()),
                            "Select this exact published Starlight declaration");
                    return plan;
                }
            }
            throw new IllegalStateException("World-pool search did not finish its supplied work budget");
        }

        private boolean start(RecipeStartPlan plan) {
            if (owner instanceof FactoryControllerBlockEntity factory) {
                var result = FactoryRecipeStarter.start(factory, THREAD, plan, 65_536);
                helper.assertTrue(
                        result != FactoryRecipeStarter.Result.BUSY && result != FactoryRecipeStarter.Result.CHECK_PENDING,
                        "The supplied start slice must reach a definitive result: " + result);
                return result == FactoryRecipeStarter.Result.STARTED;
            }
            var result = AtomicRecipeStarter.start(plan, 65_536);
            helper.assertTrue(
                    result != AtomicRecipeStarter.Result.BUSY,
                    "The supplied start slice cannot count pending as rejection");
            return result.committed();
        }

        private void pending() {
            var run = run();
            helper.assertTrue(
                    run != null && run.runId().equals(runId) && run.pendingOutput() && run.progress() == 3,
                    "Normal world tickers must advance this paid run to its full-output boundary");
            pendingRun = run.save();
            blocked();
        }

        private void blocked() {
            helper.assertTrue(
                    run() != null && run().save().equals(pendingRun) && starts == 1 && ticks == 3 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && fluidOutput.resources().fluidTank().getFluidAmount() == 0,
                    "Blocked native/world output must retain the full run without extra fees, partial Fluid or FINISHED");
            poolInput.assertAmount(helper, 0);
            poolOutput.assertAmount(helper, 0);
            helper.assertTrue(
                    received == 0 && deliveries == 0,
                    "A blocked native completion must not send an early Starlight packet");
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = output.resources().inventory().getStackInSlot(slot);
                helper.assertTrue(
                        blockedPool ? stack.isEmpty() : stack.is(Items.STONE) && stack.getCount() == 64,
                        "A blocked output transaction changed the actual native inventory");
            }
        }

        private void release() {
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
            }
        }

        private void finished() {
            helper.assertTrue(
                    run() == null && starts == 1 && ticks == 3 && finishes == 1 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && FluidStack.matches(fluidOutput.resources().fluidTank().getFluid(), new FluidStack(Fluids.LAVA, 3)) && output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && output.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "World/native outputs, paid run release and events must commit the entire output set once");
            poolInput.assertAmount(helper, 0);
            poolOutput.assertAmount(helper, 0);
            helper.assertTrue(
                    received == expected && deliveries == 1,
                    "The actual native handler must deliver exactly one complete packet with its constellation key/loss: received=" + received + ", expected=" + expected + ", deliveries=" + deliveries);
            helper.assertTrue(
                    receiver.keyedHatch().available(
                            key.equals(StarlightComponent.UNATTUNED) ? ResourceLocation
                                    .parse("astralsorcery:discidia") : StarlightComponent.UNATTUNED) ==
                            0,
                    "Actual transmission must not turn constellation Starlight into unattuned stock or vice versa");
            for (int slot = 1; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        output.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "No second slot may receive replayed output");
            }
        }

        private FrozenRecipeRun run() {
            return owner instanceof FactoryControllerBlockEntity factory ? factory.run(THREAD)
                    .orElse(null) : ((MachineControllerBlockEntity) owner).runningRecipe().orElse(null);
        }

        private MachineHatchBlockEntity hatch(BlockPos position, String id) {
            helper.getLevel().setBlockAndUpdate(position, MachineRegistries.HATCHES.get(id).get().defaultBlockState());
            placed.add(position);
            return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
        }

        private void place(BlockPos position, String id) {
            helper.getLevel().setBlockAndUpdate(
                    position,
                    BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("mmcece", id)).defaultBlockState());
            placed.add(position);
        }

        private void cleanup() {
            var level = helper.getLevel();
            for (var position : placed) {
                if (level.getBlockEntity(position) instanceof MachineHatchBlockEntity hatch) {
                    for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                        hatch.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                    }
                }
                level.removeBlock(position, false);
            }
            var in = origin.offset(-2, 1, 1);
            var out = origin.offset(18, 1, 1);
            level.setChunkForced(in.getX() >> 4, in.getZ() >> 4, false);
            level.setChunkForced(out.getX() >> 4, out.getZ() >> 4, false);
        }
    }

    private static final class RealPool {

        private final StarlightComponent.Host hatch;
        private final ResourceLocation key;

        private RealPool(StarlightComponent.Host hatch, ResourceLocation key) {
            this.hatch = hatch;
            this.key = key;
        }

        private long amount() {
            return hatch instanceof StarlightInputHatch ? hatch.keyedHatch().available(key) : hatch.keyedHatch()
                    .storedStarlight();
        }

        private void set(long desired) {
            long difference = desired - amount();
            if (difference == 0) {
                return;
            }
            if (hatch instanceof StarlightInputHatch input && difference > 0) {
                input.receiveStarlight(
                        (ServerLevel) hatch.keyedHatch().owner().getLevel(),
                        new StarlightTransmissionPacket(StarlightComponent.constellation(key), difference / 1_000F));
            } else {
                hatch.keyedHatch().acquire(key, difference).resolve(true);
            }
            if (amount() != desired) {
                throw new IllegalStateException("Actual starlight packet/payment did not preserve exact milliunits");
            }
        }

        private void assertAmount(GameTestHelper helper, long expected) {
            helper.assertTrue(
                    hatch.keyedHatch().owner().getLevel().getBlockEntity(hatch.keyedHatch().owner().getBlockPos()) == hatch && amount() == expected && hatch.keyedHatch().storedStarlight() == expected,
                    "Actual Starlight hatch identity and unattenuated milliunits must remain exact: expected=" + expected + ", actual=" + amount() + ", total=" + hatch
                            .keyedHatch().storedStarlight());
        }
    }
}

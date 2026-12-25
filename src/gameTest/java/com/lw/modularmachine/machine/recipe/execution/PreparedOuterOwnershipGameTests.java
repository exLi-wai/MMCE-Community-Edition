package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.run.FactoryRunSetCodec;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedResourceHatch;
import com.lw.modularmachine.machine.recipe.resource.keyed.KeyedStock;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/**
 * Real outer finish engines with a test keyed adapter. These are lifecycle
 * fault injection checks, not validation of the installed Thaumaturge adapter.
 */
@GameTestHolder("mmcece_prepared_outer_ownership")
@PrefixGameTestTemplate(false)
public final class PreparedOuterOwnershipGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_prepared_outer_ownership");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_prepared_outer_ownership");
    private static final ResourceLocation AIR = ResourceLocation.parse("thaumaturge:aer");
    private static final String THREAD = "prepared_owner";

    private PreparedOuterOwnershipGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void ordinary_finish_rejection_releases_transferred_keyed_observations(GameTestHelper helper) {
        checkFinish(helper, false, Fault.REJECT);
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void ordinary_finish_exception_releases_transferred_keyed_observations(GameTestHelper helper) {
        checkFinish(helper, false, Fault.THROW);
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void factory_finish_rejection_releases_transferred_keyed_observations(GameTestHelper helper) {
        checkFinish(helper, true, Fault.REJECT);
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void factory_finish_exception_releases_transferred_keyed_observations(GameTestHelper helper) {
        checkFinish(helper, true, Fault.THROW);
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void ordinary_finish_acquire_update_failure_releases_transferred_keyed_observations(GameTestHelper helper) {
        checkFinish(helper, false, Fault.ACQUIRE_UPDATE);
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void factory_finish_additional_resource_acquire_failure_releases_transferred_keyed_observations(GameTestHelper helper) {
        checkFinish(helper, true, Fault.ADDITIONAL_RESOURCE_ACQUIRE);
    }

    private static void checkFinish(GameTestHelper helper, boolean factory, Fault fault) {
        if (!Mods.THAUMATURGE.isLoaded()) {
            helper.succeed();
            return;
        }
        var fixture = build(helper, factory);
        helper.runAfterDelay(2, () -> {
            try {
                var ticket = capture(helper, fixture.owner());
                var run = completedRun(helper, ticket);
                FactoryRunSet set = null;
                if (fixture.owner() instanceof FactoryControllerBlockEntity controller) {
                    controller.threadConfiguration().replaceThreads(
                            List.of(
                                    new FactoryThreadState(
                                            THREAD,
                                            MACHINE,
                                            RECIPE,
                                            true,
                                            0,
                                            1,
                                            0,
                                            FactoryThreadState.State.IDLE,
                                            FactoryThreadState.Reason.NONE,
                                            0,
                                            UpgradeSnapshot.identity(0))));
                    var saved = new CompoundTag();
                    var entry = new CompoundTag();
                    entry.putString("thread", THREAD);
                    entry.put("set", FactoryRunSetCodec.write(FactoryRunSet.ofRuns(List.of(run))));
                    var runs = new ListTag();
                    runs.add(entry);
                    saved.put("runs", runs);
                    controller.runState().load(saved, helper.getLevel().registryAccess());
                    set = controller.runSet(THREAD);
                    run = set.runs().getFirst();
                } else {
                    var controller = (MachineControllerBlockEntity) fixture.owner();
                    try (var lease = controller.runState().acquireStart()) {
                        lease.install(run);
                        lease.resolve(true);
                    }
                }
                var expectedRun = run;
                var expectedSet = set;
                var output = fixture.output();
                output.arm(fault, factory, fixture.owner(), expectedRun, helper.getLevel().registryAccess());
                long itemRevision = fixture.items().resources().resourceRevision();
                long energyRevision = fixture.energy().resources().resourceRevision();
                long energy = fixture.energy().resources().energy().stored();
                if (fixture.owner() instanceof FactoryControllerBlockEntity controller) {
                    var result = new FactoryOutputEngine().advance(controller, THREAD, set);
                    helper.assertTrue(
                            result == FactoryOutputEngine.Result.STALE,
                            "Factory finish did not reject the injected transferred participant");
                    helper.assertTrue(
                            controller.runSet(THREAD) == expectedSet,
                            "Rejected factory finish replaced or cleared its paid batch");
                } else {
                    var controller = (MachineControllerBlockEntity) fixture.owner();
                    var result = new RecipeRunEngine().tick(controller, helper.getLevel());
                    helper.assertTrue(
                            result == (fault == Fault.THROW || fault == Fault.ACQUIRE_UPDATE ? RecipeRunStatus.ERROR : RecipeRunStatus.STALE),
                            "Ordinary finish did not reject the injected transferred participant");
                    var retainedRun = controller.runningRecipe().orElse(null);
                    boolean sameRun = fault == Fault.ACQUIRE_UPDATE ? retainedRun != expectedRun && retainedRun != null && retainedRun.save().equals(expectedRun.save()) : retainedRun == expectedRun;
                    helper.assertTrue(
                            sameRun && !controller.runState().busy(),
                            "Rejected ordinary finish replaced its paid run or retained an owner lease");
                }
                helper.assertTrue(
                        output.faultHits == 1 && output.outerCurrentChecks > 0 && output.detachedAtFault > 0 && output.liveAtFault,
                        "The fault did not occur after the outer current check with detached observations still live");
                helper.assertTrue(
                        output.proofs.size() >= 2 && output.proofs.stream().noneMatch(ReplenishmentProof::current) && output.invalidated == output.proofs.size(),
                        "Outer finish leaked a planning or independently detached keyed observation");
                helper.assertTrue(
                        fixture.input().available(AIR) == 8 && output.available(AIR) == 0 && fixture.input().acquireCalls == 0 && output.acquireCalls == (fault == Fault.ADDITIONAL_RESOURCE_ACQUIRE ? 1 : 0) && fixture.input().published == 0 && output.published == 0,
                        "Rejected finish acquired, wrote or published keyed stock");
                helper.assertTrue(
                        fixture.items().resources().resourceRevision() == itemRevision && fixture.energy().resources().resourceRevision() == energyRevision && fixture.energy().resources().energy().stored() == energy,
                        "Rejected finish changed the item output or FE source");
                for (int slot = 0; slot < fixture.items().resources().inventory().getSlots(); slot++) {
                    helper.assertTrue(
                            fixture.items().resources().inventory().getStackInSlot(slot).isEmpty(),
                            "Rejected finish partially emitted its native item output");
                }
                helper.succeed();
            } finally {
                // The proxy borrows the installed hatch type only inside this fixture.
                helper.getLevel().setBlockAndUpdate(fixture.input().getBlockPos(), Blocks.AIR.defaultBlockState());
                helper.getLevel().setBlockAndUpdate(fixture.output().getBlockPos(), Blocks.AIR.defaultBlockState());
            }
        });
    }

    private static FrozenRecipeRun completedRun(GameTestHelper helper, RecipeExecutionTicket ticket) {
        // The absent native input prevents automatic startup before the injected paid
        // state. Freezing removes that already-paid startup demand from execution data.
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_prepared_outer_ownership","duration":1,"energy_per_tick":3,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                 "essentia_input":{"thaumaturge:aer":5},"essentia_output":{"thaumaturge:aer":3}}
                """).getAsJsonObject();
        var recipe = RecipeTestDefinitions.compile(json, helper.getLevel().registryAccess());
        long tick = helper.getLevel().getGameTime();
        return FrozenRecipeFactory.freeze(RECIPE, recipe, 0, helper.getLevel().registryAccess(), ticket.hatches(), tick - 2)
                .advanced(tick - 1).finished();
    }

    private static Fixture build(GameTestHelper helper, boolean factory) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                factory ? FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY) :
                        MachineControllerBlock
                                .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        var input = proxy(helper, origin.offset(-1, 0, 1), MachineRegistries.ESSENTIA_INPUT.get().defaultBlockState());
        var output = proxy(helper, origin.offset(1, 0, 1), MachineRegistries.ESSENTIA_OUTPUT.get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(0, -1, 1),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(0, 1, 1),
                MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
        var items = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, -1, 1));
        var energy = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 1, 1));
        helper.assertTrue(energy.resources().energy().receiveEnergy(64, false) == 64, "FE fixture could not receive stock");
        input.stock.move(AIR, 8, false);
        var owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
        if (owner instanceof FactoryControllerBlockEntity controller) {
            controller.bindMachine(MACHINE);
        } else {
            ((MachineControllerBlockEntity) owner).bindMachine(MACHINE);
        }

        return new Fixture(owner, input, output, items, energy);
    }

    private static RecordingKeyedHatch proxy(GameTestHelper helper, BlockPos position, BlockState state) {
        var level = helper.getLevel();
        level.setBlockAndUpdate(position, state);
        level.removeBlockEntity(position);
        var hatch = new RecordingKeyedHatch(position, state);
        level.setBlockEntity(hatch);

        return hatch;
    }

    private static RecipeExecutionTicket capture(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int attempt = 0; attempt < 200; attempt++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            var ticket = RecipeExecutionTicket.capture(owner);
            if (ticket.isPresent()) {
                return ticket.orElseThrow();
            }
        }
        throw new IllegalStateException("Outer Prepared ownership fixture did not form");
    }

    private enum Fault {
        REJECT,
        THROW,
        ACQUIRE_UPDATE,
        ADDITIONAL_RESOURCE_ACQUIRE
    }

    private record Fixture(
                           StructureService.StructureSubject owner,
                           RecordingKeyedHatch input,
                           RecordingKeyedHatch output,
                           MachineHatchBlockEntity items,
                           MachineHatchBlockEntity energy) {}

    private static final class RecordingKeyedHatch extends MMBaseBlockEntity implements MachineColorable, KeyedResourceHatch {

        private final MachineColorState colorState = addComponent(new MachineColorState(this));
        private final KeyedStock stock = new KeyedStock(64);
        private final List<ReplenishmentProof> proofs = new ArrayList<>();
        private final List<ReplenishmentProof> detached = new ArrayList<>();
        private Fault fault;
        private boolean observing;
        private String outerClass;
        private MachineControllerBlockEntity ordinaryController;
        private FrozenRecipeRun expectedRun;
        private HolderLookup.Provider registries;
        private int faultHits;
        private int outerCurrentChecks;
        private int detachedAtFault;
        private boolean liveAtFault;
        private int invalidated;
        private int acquireCalls;
        private int published;

        private RecordingKeyedHatch(BlockPos position, BlockState state) {
            super(MachineRegistries.PIPE_ESSENTIA_ENTITY.get(), position, state, ClientSync.FULL);
        }

        @Override
        public MachineColorable.Tint machineTint() {
            return colorState.tint();
        }

        private void arm(Fault fault, boolean factory, StructureService.StructureSubject owner, FrozenRecipeRun run, HolderLookup.Provider registries) {
            this.fault = fault;
            observing = true;
            outerClass = factory ? FactoryOutputEngine.class.getName() : RecipeRunEngine.class.getName();
            ordinaryController = owner instanceof MachineControllerBlockEntity controller ? controller : null;
            expectedRun = run;
            this.registries = registries;
        }

        @Override
        public Object resourceAddress() {
            boolean inOuterCurrent = inOuterPrepared("current");
            if (inOuterCurrent) {
                outerCurrentChecks++;
            }
            if (fault != null && inOuterCurrent && (fault == Fault.REJECT || fault == Fault.THROW || fault == Fault.ACQUIRE_UPDATE)) {
                var action = fault;
                fault = null;
                faultHits++;
                detachedAtFault = detached.size();
                liveAtFault = !detached.isEmpty() && detached.stream().allMatch(ReplenishmentProof::current);
                if (action == Fault.THROW) {
                    throw new IllegalStateException("Injected outer Prepared.current keyed address failure");
                }
                if (action == Fault.ACQUIRE_UPDATE) {
                    var payload = new CompoundTag();
                    payload.put("run", expectedRun.save());
                    ordinaryController.runState().load(payload, registries);
                    return this;
                }
                if (action == Fault.REJECT) {
                    return null;
                }
            }

            return this;
        }

        private boolean inOuterPrepared(String method) {
            return StackWalker.getInstance().walk(frames -> {
                var stack = frames.toList();
                return stack.stream().anyMatch(
                        frame -> frame.getClassName().equals(RecipeResourceExecutionRegistry.Prepared.class.getName()) && frame.getMethodName().equals(method)) && stack.stream().anyMatch(frame -> frame.getClassName().equals(outerClass));
            });
        }

        @Override
        public long available(ResourceLocation key) {
            return stock.amount(key);
        }

        @Override
        public long totalAvailable() {
            return stock.total();
        }

        @Override
        public long space(ResourceLocation key) {
            return stock.space();
        }

        @Override
        public long totalSpace() {
            return stock.space();
        }

        private void record(ReplenishmentProof proof) {
            if (observing && !proofs.contains(proof)) {
                proofs.add(proof);
                proof.onInvalidation(this, () -> invalidated++);
                if (StackWalker.getInstance().walk(
                        frames -> frames.anyMatch(
                                frame -> frame.getClassName().endsWith("KeyedRecipeExecution$Observation") && frame.getMethodName().equals("detached")))) {
                    detached.add(proof);
                }
            }
        }

        @Override
        public boolean watchInput(ReplenishmentProof proof) {
            record(proof);
            stock.watchInput(proof);

            return true;
        }

        @Override
        public void watchOutput(ReplenishmentProof proof) {
            record(proof);
            stock.watchOutput(proof);
        }

        @Override
        public RecipeResourceParticipant acquire(ResourceLocation key, long delta) {
            acquireCalls++;
            if (fault == Fault.ADDITIONAL_RESOURCE_ACQUIRE && inOuterPrepared("acquire")) {
                fault = null;
                faultHits++;
                detachedAtFault = detached.size();
                liveAtFault = !detached.isEmpty() && detached.stream().allMatch(ReplenishmentProof::current);
                throw new IllegalStateException("Injected factory Prepared.acquire participant failure");
            }

            return stock.acquire(key, delta);
        }

        @Override
        public void publish() {
            published++;
        }
    }
}

package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternProviderReference;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.features.IPlayerRegistry;
import appeng.api.networking.GridHelper;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.networking.CreativeEnergyCellBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.parts.automation.ImportBusPart;
import com.mojang.authlib.GameProfile;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Disk/JVM restoration of an unowned pattern share; this deliberately makes no
 * CPU-order claim.
 */
@GameTestHolder("mmcece_pattern_binding_restart")
@PrefixGameTestTemplate(false)
public final class PatternBindingRestartGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_cpu_mirror_production");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_cpu_mirror_production");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:pattern_binding_restart");
    private static final BlockPos ORIGIN = new BlockPos(120_008, 80, 120_008);
    private static final String MARKER = "mmcece_pattern_binding_restart_1207";
    private static final int DURATION = 40;
    private static final SavedData.Factory<Marker> MARKERS = new SavedData.Factory<>(Marker::new, Marker::load);
    private static Counters counters;

    private PatternBindingRestartGameTests() {}

    @GameTest(template = "empty16", batch = "pattern_binding_restart", timeoutTicks = 700)
    public static void paidMirrorSourceRestoresFromAnotherJvmAndIgnoresNewBinding(GameTestHelper helper) {
        helper.assertTrue(Mods.AE2.isLoaded(), "This restart test requires actual AE2 adapters");
        helper.assertTrue(
                phase().equals("save") || phase().equals("restore"),
                "Set mmcece.patternRestart.phase=save or restore in two separate JVM processes");
        counters = new Counters();
        RecipeLifecycleEvents.register(
                OBSERVER,
                EnumSet.of(
                        RecipeLifecycleEvents.Type.STARTED,
                        RecipeLifecycleEvents.Type.TICK,
                        RecipeLifecycleEvents.Type.FINISHED),
                context -> {
                    if (!context.controllerPosition().equals(ORIGIN) || !context.machine().equals(MACHINE)) {
                        return;
                    }
                    switch (context.type()) {
                        case STARTED -> counters.started += context.after().size();
                        case TICK -> counters.ticks += context.after().size();
                        case FINISHED -> counters.finished += context.before().size();
                        default -> throw new IllegalStateException("Unexpected subscribed event");
                    }
                });
        force(helper.getLevel());
        if (phase().equals("save")) {
            save(helper);
        } else {
            restore(helper);
        }
    }

    private static String phase() {
        return System.getProperty("mmcece.patternRestart.phase", "");
    }

    private static void save(GameTestHelper helper) {
        var level = helper.getLevel();
        for (int x = -3; x <= 7; x++) {
            for (int y = -1; y <= 2; y++) {
                for (int z = -1; z <= 4; z++) {
                    level.setBlockAndUpdate(ORIGIN.offset(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        level.setBlockAndUpdate(
                ORIGIN,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(ORIGIN.offset(-2, 0, 1), MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        level.setBlockAndUpdate(ORIGIN.offset(5, 0, 1), MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        level.setBlockAndUpdate(ORIGIN.offset(-1, 0, 1), MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
        level.setBlockAndUpdate(ORIGIN.offset(1, 0, 1), MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
        level.setBlockAndUpdate(
                ORIGIN.offset(0, 0, 2),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        var fixture = existing(helper);
        bind(helper, fixture.first(), fixture.a());
        bind(helper, fixture.second(), fixture.a());
        fixture.controller().bindMachine(MACHINE);
        helper.startSequence().thenExecuteAfter(3, () -> {
            confirm(helper, fixture);
            var pattern = PatternDetailsHelper.encodeProcessingPattern(
                    List.of(
                            new GenericStack(AEItemKey.of(Items.IRON_INGOT), 2),
                            new GenericStack(AEItemKey.of(Items.GOLD_INGOT), 2),
                            new GenericStack(AEFluidKey.of(Fluids.WATER), DURATION)),
                    List.of(new GenericStack(AEItemKey.of(Items.DIAMOND), 1)));
            fixture.a().patternInventory().setStackInSlot(0, pattern.copy());
            fixture.b().patternInventory().setStackInSlot(0, pattern.copy());
            receive(helper, fixture.a(), fixture.a().connection().pattern(pattern).orElseThrow().inputs());
            receive(helper, fixture.b(), Map.of(water(helper), (long) DURATION));
            try (var search = RecipeSearch.begin(
                    fixture.controller(),
                    MachineRecipeService.catalogFor(fixture.controller()).orElseThrow(),
                    Set.of(RECIPE.toString())).orElseThrow()) {
                var selected = search.advance(0);
                for (int visit = 0; selected.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 65_536; visit++) {
                    selected = search.advance(64);
                }
                helper.assertValueEqual(
                        selected.status(),
                        RecipePlanner.Status.SELECTED,
                        "Select the actual mirrored unowned container");
                var plan = selected.plan().orElseThrow();
                helper.assertTrue(
                        plan.source().patternSource().provider() == fixture.a(),
                        "The run must start against provider A");
                var result = AtomicRecipeStarter.Result.BUSY;
                for (int visit = 0; result == AtomicRecipeStarter.Result.BUSY && visit < 1024; visit++) {
                    result = AtomicRecipeStarter.start(plan, 64);
                }
                helper
                        .assertValueEqual(result, AtomicRecipeStarter.Result.STARTED, "Pay once through the actual native starter");
            }
        }).thenWaitUntil(
                () -> helper.assertTrue(
                        fixture.controller().runningRecipe().filter(run -> run.progress() >= 4).isPresent(),
                        "The real controller ticker has not paid four fluid ticks"))
                .thenExecute(() -> pause(helper)).thenExecuteAfter(8, () -> {
                    var run = fixture.controller().runningRecipe().orElseThrow();
                    helper.assertTrue(
                            run.progress() >= 4 && run.progress() < DURATION && counters.started == 1 && counters.ticks == run.progress() && counters.finished == 0,
                            "Save one paused paid run with actual committed tick events");
                    assertLedger(helper, fixture, run.runId(), DURATION - run.progress());
                    var data = new CompoundTag();
                    data.putInt("schema", 1);
                    data.putString("phase", "saved");
                    data.putLong("pid", ProcessHandle.current().pid());
                    data.putLong("saved_tick", level.getGameTime());
                    data.put("run", run.save());
                    data.put("source", fixture.controller().patternRunSources().save());
                    data.put("provider_a", fixture.a().state().save());
                    data.put("provider_b", fixture.b().state().save());
                    data.put(
                            "first",
                            fixture.first().saveWithoutMetadata(level.registryAccess())
                                    .getCompound(PatternMirrorBlockEntity.DATA_TAG));
                    data.put(
                            "second",
                            fixture.second().saveWithoutMetadata(level.registryAccess())
                                    .getCompound(PatternMirrorBlockEntity.DATA_TAG));
                    marker(level).replace(data);
                    fixture.controller().setChanged();
                    fixture.a().setChanged();
                    fixture.b().setChanged();
                    fixture.first().setChanged();
                    fixture.second().setChanged();
                    ModularMachine.LOGGER.info(
                            "MMCE_PATTERN_RESTART phase=save pid={} run={} progress={} provider={} slot={} binding={}",
                            ProcessHandle.current().pid(),
                            run.runId(),
                            run.progress(),
                            fixture.a().providerId(),
                            fixture.a().state().current(0).orElseThrow().address(),
                            fixture.first().bindingRevision());
                }).thenSucceed();
    }

    private static void restore(GameTestHelper helper) {
        var level = helper.getLevel();
        var data = marker(level).data;
        helper.assertTrue(
                data.getInt("schema") == 1 && data.getString("phase").equals("saved") && data.getLong("pid") != ProcessHandle.current().pid(),
                "Restore must read a saved world marker from another JVM");
        // GameTestServer supplies new PrimaryLevelData. This is explicitly a controlled
        // test clock, separate from the normal DedicatedServer restart acceptance.
        long initialTick = level.getGameTime();
        level.getServer().getWorldData().overworldData()
                .setGameTime(Math.max(initialTick, Math.addExact(data.getLong("saved_tick"), 1)));
        var fixture = existing(helper);
        helper.assertTrue(
                level.getDirectSignalTo(ORIGIN) > 0,
                "The restored powered ceiling lever must directly pause the original controller before any ticks run");
        var importer = new Importer(helper, fixture);
        helper.startSequence().thenExecuteAfter(8, () -> {
            confirm(helper, fixture);
            var run = fixture.controller().runningRecipe().orElseThrow();
            helper.assertTrue(
                    run.save().equals(data.getCompound("run")) && fixture.controller().patternRunSources().save().equals(data.get("source")),
                    "World loading changed the complete paid run or its frozen provider source sidecar");
            helper.assertTrue(
                    fixture.a().state().save().equals(data.get("provider_a")) && fixture.b().state().save().equals(data.get("provider_b")),
                    "World loading changed stable provider identity, slot generation, physical stock or run holds");
            helper.assertTrue(
                    fixture.first().saveWithoutMetadata(level.registryAccess()).getCompound(PatternMirrorBlockEntity.DATA_TAG)
                            .equals(data.getCompound("first")) &&
                            fixture.second().saveWithoutMetadata(level.registryAccess())
                                    .getCompound(PatternMirrorBlockEntity.DATA_TAG).equals(data.getCompound("second")) &&
                            fixture.first().resolveProvider().orElseThrow() == fixture.a() && fixture.second().resolveProvider().orElseThrow() == fixture.a(),
                    "Both saved mirror references and revisions must resolve the original stable provider");
            helper.assertTrue(
                    counters.started == 0 && counters.ticks == 0 && counters.finished == 0 && diamonds(fixture) == 0,
                    "Restoring a paused run must not replay startup, payment, events or output");
            bind(helper, fixture.first(), fixture.b());
            bind(helper, fixture.second(), fixture.b());
            confirm(helper, fixture);
            var source = PatternRunSources.source(fixture.controller(), run);
            helper.assertTrue(
                    source != null && source.provider() == fixture.a() && source.current(),
                    "The restored paid run must retain provider A after all live mirrors bind B");
            level.setBlockAndUpdate(ORIGIN.below(), Blocks.AIR.defaultBlockState());
            helper.assertValueEqual(
                    level.getDirectSignalTo(ORIGIN),
                    0,
                    "Removing the saved direct-signal lever must release the restored paid run");
        }).thenWaitUntil(
                () -> helper
                        .assertTrue(fixture.controller().runningRecipe().isEmpty(), "The restored real paid run has not finished"))
                .thenExecute(() -> {
                    assertFinished(helper, fixture, data, false);
                    importer.install();
                }).thenWaitUntil(importer::nodesReady).thenExecute(importer::connect).thenWaitUntil(importer::received)
                .thenExecuteAfter(80, () -> {
                    importer.received();
                    assertFinished(helper, fixture, data, true);
                    var complete = data.copy();
                    complete.putString("phase", "restored");
                    complete.putLong("restored_pid", ProcessHandle.current().pid());
                    marker(level).replace(complete);
                    ModularMachine.LOGGER.info(
                            "MMCE_PATTERN_RESTART phase=restore pid={} savedPid={} run={} remainingTicks={} imported=1 provider={} reboundProvider={} noReplay=true controlledClockInitial={}",
                            ProcessHandle.current().pid(),
                            data.getLong("pid"),
                            data.getCompound("run").getUUID("run_id"),
                            DURATION - data.getCompound("run").getInt("progress"),
                            fixture.a().providerId(),
                            fixture.b().providerId(),
                            initialTick);
                    level.setChunkForced(ORIGIN.getX() >> 4, ORIGIN.getZ() >> 4, false);
                }).thenSucceed();
    }

    private static void assertFinished(GameTestHelper helper, Fixture fixture, CompoundTag data, boolean imported) {
        helper.assertTrue(
                fixture.controller().runningRecipe().isEmpty() && counters.started == 0 && counters.finished == 1 && counters.ticks == DURATION - data.getCompound("run").getInt("progress"),
                "The restored run must pay only remaining ticks and finish once without restarting");
        helper.assertValueEqual(
                diamonds(fixture),
                imported ? 0 : 1,
                "Exactly one native diamond must move through the real output bus");
        helper.assertTrue(
                fixture.a().state().current(0).orElseThrow().resources().physical().isEmpty() && fixture.a().state().current(0).orElseThrow().resources().unowned().isEmpty() && fixture.a().state().current(0).orElseThrow().resources().unownedRuns().isEmpty() && fixture.b().state().save().equals(data.get("provider_b")) && fixture.b().state().current(0).orElseThrow().resources().unowned()
                        .equals(Map.of(water(helper), (long) DURATION)) && ((CompoundTag) fixture.controller().patternRunSources().save()).getList("sources", 10).isEmpty(),
                "Only original A may fund the restored ticks; completion releases its hold and source, leaving B untouched");
    }

    private static void assertLedger(GameTestHelper helper, Fixture fixture, UUID run, int remaining) {
        var scope = fixture.a().state().current(0).orElseThrow().resources();
        helper.assertTrue(
                scope.physical().equals(Map.of(water(helper), (long) remaining)) && scope.unowned().equals(scope.physical()) && scope.unownedRuns().equals(Set.of(run)) && scope.receipts().isEmpty(),
                "Exactly one explicit unowned delivery must fund the paid run, with no fabricated CPU receipt");
        helper.assertTrue(
                fixture.b().state().current(0).orElseThrow().resources().unowned()
                        .equals(Map.of(water(helper), (long) DURATION)),
                "The independent provider B reserve must remain untouched");
    }

    private static Fixture existing(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(
                level.getBlockEntity(ORIGIN) instanceof MachineControllerBlockEntity,
                "The original controller must exist in world files");
        return new Fixture(
                (MachineControllerBlockEntity) level.getBlockEntity(ORIGIN),
                (PatternProviderBlockEntity) level.getBlockEntity(ORIGIN.offset(-2, 0, 1)),
                (PatternProviderBlockEntity) level.getBlockEntity(ORIGIN.offset(5, 0, 1)),
                (PatternMirrorBlockEntity) level.getBlockEntity(ORIGIN.offset(-1, 0, 1)),
                (PatternMirrorBlockEntity) level.getBlockEntity(ORIGIN.offset(1, 0, 1)),
                (MachineHatchBlockEntity) level.getBlockEntity(ORIGIN.offset(0, 0, 2)));
    }

    private static void force(ServerLevel level) {
        level.setChunkForced(ORIGIN.getX() >> 4, ORIGIN.getZ() >> 4, true);
        level.getChunkAt(ORIGIN);
    }

    private static void confirm(GameTestHelper helper, Fixture fixture) {
        for (int visit = 0; visit < 400 && !fixture.controller().canCommitStructure(); visit++) {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
        }
        helper.assertTrue(
                fixture.controller().canCommitStructure(),
                "Restore the real machine's current structural proof even while redstone-paused");
    }

    private static void pause(GameTestHelper helper) {
        var level = helper.getLevel();
        level.setBlockAndUpdate(
                ORIGIN.below(),
                Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                        .setValue(LeverBlock.POWERED, true));
        helper.assertTrue(
                level.getDirectSignalTo(ORIGIN) > 0,
                "A powered ceiling lever must directly pause the controller while saving its paid run");
    }

    private static FakePlayer player(GameTestHelper helper, BlockPos position) {
        var player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(new UUID(0, 0xAE712L), "pattern_restart"));
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(position.getCenter());
        return player;
    }

    private static void bind(GameTestHelper helper, PatternMirrorBlockEntity mirror, PatternProviderBlockEntity provider) {
        helper.assertTrue(
                mirror.bind(
                        player(helper, mirror.getBlockPos()),
                        mirror.bindingRevision(),
                        new PatternProviderReference(
                                helper.getLevel().dimension().location(),
                                provider.getBlockPos(),
                                provider.providerId())),
                "Bind a real mirror with normal nearby-player permission and revision checks");
    }

    private static PatternResourceKey water(GameTestHelper helper) {
        return PatternResourceKey
                .capture(new NetworkHatchResource.Fluid(new FluidStack(Fluids.WATER, 1)), helper.getLevel().registryAccess());
    }

    private static void receive(GameTestHelper helper, PatternProviderBlockEntity provider, Map<PatternResourceKey, Long> resources) {
        var address = provider.state().current(0).orElseThrow().address();
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(
                    lease.receive(address, null, resources),
                    "Receive explicitly unowned stock without asserting CPU authority");
            lease.resolve(true);
        }
        provider.publishResourceChange();
    }

    private static int diamonds(Fixture fixture) {
        int amount = 0;
        for (int slot = 0; slot < fixture.output().resources().inventory().getSlots(); slot++) {
            var stack = fixture.output().resources().inventory().getStackInSlot(slot);
            if (stack.is(Items.DIAMOND)) {
                amount += stack.getCount();
            }
        }
        return amount;
    }

    private static Marker marker(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(MARKERS, MARKER);
    }

    private static final class Importer {

        private final GameTestHelper helper;
        private final Fixture fixture;
        private DriveBlockEntity drive;
        private CreativeEnergyCellBlockEntity power;
        private ImportBusPart bus;

        private Importer(GameTestHelper helper, Fixture fixture) {
            this.helper = helper;
            this.fixture = fixture;
        }

        private void install() {
            var level = helper.getLevel();
            var drivePosition = ORIGIN.offset(4, 0, 3);
            var powerPosition = ORIGIN.offset(6, 0, 3);
            level.setBlockAndUpdate(drivePosition, AEBlocks.DRIVE.block().defaultBlockState());
            level.setBlockAndUpdate(powerPosition, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            drive = (DriveBlockEntity) level.getBlockEntity(drivePosition);
            power = (CreativeEnergyCellBlockEntity) level.getBlockEntity(powerPosition);
            var player = player(helper, fixture.output().getBlockPos().east());
            int owner = IPlayerRegistry.getPlayerId(player);
            drive.getMainNode().setOwningPlayerId(owner);
            power.getMainNode().setOwningPlayerId(owner);
            helper.assertTrue(
                    drive.getInternalInventory().insertItem(0, AEItems.ITEM_CELL_1K.stack(), false).isEmpty(),
                    "Install an actual empty storage cell for automatic import");
            bus = PartHelper
                    .setPart(level, fixture.output().getBlockPos().east(), Direction.WEST, player, AEParts.IMPORT_BUS.get());
            helper.assertTrue(bus != null, "Install a real Import Bus facing the actual machine output");
            bus.getMainNode().setOwningPlayerId(owner);
        }

        private void nodesReady() {
            helper.assertTrue(
                    drive.getMainNode().getNode() != null && power.getMainNode().getNode() != null && bus.getGridNode() != null,
                    "The actual AE storage/import nodes must initialize");
        }

        private void connect() {
            GridHelper.createConnection(drive.getMainNode().getNode(), power.getMainNode().getNode());
            GridHelper.createConnection(drive.getMainNode().getNode(), bus.getGridNode());
        }

        private void received() {
            var grid = drive.getMainNode().getNode().getGrid();
            helper.assertTrue(
                    bus.getGridNode().getGrid() == grid && bus.getMainNode().isActive() && bus.isPowered() && grid.getStorageService().getInventory().getAvailableStacks().get(AEItemKey.of(Items.DIAMOND)) == 1 && diamonds(fixture) == 0,
                    "The powered actual Import Bus must transfer exactly one produced diamond into the real cell");
        }
    }

    private static final class Counters {

        int started;
        int ticks;
        int finished;
    }

    private static final class Marker extends SavedData {

        private CompoundTag data = new CompoundTag();

        private void replace(CompoundTag replacement) {
            data = replacement.copy();
            setDirty();
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.put("restart", data.copy());
            return tag;
        }

        private static Marker load(CompoundTag tag, HolderLookup.Provider registries) {
            var marker = new Marker();
            marker.data = tag.getCompound("restart").copy();
            return marker;
        }
    }

    private record Fixture(
                           MachineControllerBlockEntity controller,
                           PatternProviderBlockEntity a,
                           PatternProviderBlockEntity b,
                           PatternMirrorBlockEntity first,
                           PatternMirrorBlockEntity second,
                           MachineHatchBlockEntity output) {}
}

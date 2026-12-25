package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.WorldPoolRecipeData;
import com.lw.modularmachine.api.recipe.WorldPoolRecipeData.Claim;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.breakinblocks.neovitae.common.dataattachment.NVDataAttachments;
import com.breakinblocks.neovitae.common.datacomponent.SpiritusType;
import com.breakinblocks.neovitae.spiritus.SpiritusChunk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Rejects an inaccessible external source while its owner stays valid, then
 * evicts the native dependency halo and verifies actual unload/load recovery.
 */
@GameTestHolder("mmcece_world_pool_chunk_unload")
@PrefixGameTestTemplate(false)
public final class WorldPoolChunkUnloadGameTests {

    private static final String BATCH = "world_pool_chunk_unload";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_world_pool_unload");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_world_pool_unload");
    private static Scenario active;

    private WorldPoolChunkUnloadGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        if (active != null) {
            active.close();
            active = null;
        }
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 1600)
    public static void unloaded_external_will_chunk_revokes_ready_payment_and_fresh_reload_recovers(GameTestHelper helper) {
        helper.assertTrue(active == null, "Run the real chunk-unload fixture once in its isolated namespace");
        active = new Scenario(helper);
        var scenario = active;
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::prepareAndReleaseSource)
                .thenWaitUntil(scenario::sourceInaccessible).thenExecute(scenario::rejectOldWitness)
                .thenExecuteAfter(12, scenario::stillUnloadedAndUnpaid).thenExecute(scenario::releaseOwnerDependencyHalo)
                .thenWaitUntil(scenario::sourceActuallyUnloaded).thenExecute(scenario::reloadChunks)
                .thenWaitUntil(scenario::ready).thenExecute(scenario::startFresh).thenWaitUntil(scenario::completed)
                .thenExecuteAfter(16, scenario::completed).thenExecute(scenario::report).thenExecute(scenario::close)
                .thenSucceed();
    }

    private static final class Scenario implements AutoCloseable {

        private final GameTestHelper helper;
        private final ServerLevel level;
        private final BlockPos origin = new BlockPos(280_008, 80, 280_008);
        private final ChunkPos ownerPosition = new ChunkPos(origin);
        private final ChunkPos sourcePosition = new ChunkPos(ownerPosition.x + 4, ownerPosition.z);
        private final Map<ChunkPos, PreviousPool> previous = new LinkedHashMap<>();
        private final List<BlockPos> placed = new ArrayList<>();
        private MachineControllerBlockEntity owner;
        private MachineHatchBlockEntity input;
        private MachineHatchBlockEntity output;
        private final LevelChunk originalOwnerChunk;
        private final LevelChunk originalSourceChunk;
        private LevelChunk currentOwnerChunk;
        private SpiritusChunk sourceData;
        private RecipeExecutionTicket originalTicket;
        private RecipeResourceExecution.Preparation planning;
        private PreparedRecipeResource stale;
        private long releasedTick;
        private long unloadedTick;
        private final Consumer<ChunkEvent.Unload> unloadListener = this::sourceUnloaded;
        private boolean sourceUnloadObserved;
        private long lastUnloadFlush;
        private boolean nativeSaveFlushed;
        private boolean closed;

        private Scenario(GameTestHelper helper) {
            this.helper = helper;
            level = helper.getLevel();
            helper
                    .assertTrue(Mods.NEO_VITAE.isLoaded(), "Use the real NeoVitae attachment and its native world-pool adapter");
            helper.assertTrue(
                    !level.getForcedChunks().contains(ownerPosition.toLong()) && !level.getForcedChunks().contains(sourcePosition.toLong()),
                    "The isolated remote chunks must not already have unrelated force tickets");
            level.setChunkForced(ownerPosition.x, ownerPosition.z, true);
            level.setChunkForced(sourcePosition.x, sourcePosition.z, true);
            originalOwnerChunk = level.getChunk(ownerPosition.x, ownerPosition.z);
            currentOwnerChunk = originalOwnerChunk;
            originalSourceChunk = level.getChunk(sourcePosition.x, sourcePosition.z);
            NeoForge.EVENT_BUS.addListener(unloadListener);
            level.setBlockAndUpdate(
                    origin,
                    MachineControllerBlock
                            .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
            placed.add(origin);
            input = hatch(origin.offset(-1, 0, 1), "item_input_bus_normal");
            output = hatch(origin.offset(1, 0, 1), "item_output_bus_normal");
            var hatch = origin.offset(-2, 1, 1);
            level.setBlockAndUpdate(hatch, MachineRegistries.MULTI_WILL_INPUT.get().defaultBlockState());
            placed.add(hatch);
            owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
            helper.assertTrue(
                    owner != null && placed.stream().allMatch(position -> new ChunkPos(position).equals(ownerPosition)),
                    "The controller, hatch and every real structure part must stay entirely inside the independently forced owner chunk");
            owner.bindMachine(MACHINE);
            StructureService.register(owner);
        }

        private MachineHatchBlockEntity hatch(BlockPos position, String id) {
            level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(id).get().defaultBlockState());
            placed.add(position);
            return (MachineHatchBlockEntity) level.getBlockEntity(position);
        }

        private void ready() {
            StructureService.advance(level, 2048, 128, 50_000_000L);
            helper.assertTrue(
                    owner.canCommitProduction(),
                    "The compact real machine must form before preparing its external world pool");
            helper.assertTrue(
                    level.getChunkSource().getChunkNow(sourcePosition.x, sourcePosition.z) != null,
                    "The external coverage source must really be loaded at preparation time");
        }

        private void prepareAndReleaseSource() {
            // Use only chunks already loaded by explicit force/support tickets. The
            // sole nonzero RAW pool sits four chunks outside the real structure.
            for (int x = ownerPosition.x - 4; x <= ownerPosition.x + 4; x++) {
                for (int z = ownerPosition.z - 4; z <= ownerPosition.z + 4; z++) {
                    var chunk = level.getChunkSource().getChunkNow(x, z);
                    if (chunk == null) {
                        continue;
                    }
                    var position = chunk.getPos();
                    var attachment = chunk.getExistingData(NVDataAttachments.SPIRITUS_CHUNK.get()).orElse(null);
                    previous.put(position, new PreviousPool(attachment));
                    var actual = new SpiritusChunk();
                    for (var type : SpiritusType.values()) {
                        actual.setSpiritus(type, type == SpiritusType.RAW ? 0 : 2);
                    }
                    chunk.setData(NVDataAttachments.SPIRITUS_CHUNK.get(), actual);
                    chunk.setUnsaved(true);
                    if (position.equals(sourcePosition)) {
                        sourceData = actual;
                    }
                }
            }
            helper.assertTrue(sourceData != null, "The only seven-unit input must reside in the true external source chunk");
            sourceData.setSpiritus(SpiritusType.RAW, 7);
            originalSourceChunk.setUnsaved(true);
            originalTicket = RecipeExecutionTicket.capture(owner).orElseThrow().forRecipeHatches(Set.of());
            planning = WorldPoolResources.WILL.start(
                    originalTicket,
                    List.of(new WorldPoolRecipeData(Optional.of(new Claim("raw", 7000, true, 4, 0)), Optional.empty())));
            finishPlanning(planning);
            stale = planning.prepared(originalTicket);
            helper.assertTrue(
                    stale != null && stale.current() && sourceData.getSpiritus(SpiritusType.RAW) == 7,
                    "Bind a real READY world-pool participant without acquiring or paying its source");
            releasedTick = level.getGameTime();
            level.setChunkForced(sourcePosition.x, sourcePosition.z, false);
            helper.assertTrue(
                    !level.getForcedChunks().contains(sourcePosition.toLong()),
                    "Actually release the external source force ticket");
        }

        private void sourceInaccessible() {
            assertOwnerStillLoaded();
            helper.assertTrue(
                    level.getChunkSource().getChunkNow(sourcePosition.x, sourcePosition.z) == null,
                    "The selected source must leave native FULL access while its actual owner remains loaded and authorized");
        }

        private void releaseOwnerDependencyHalo() {
            stillUnloadedAndUnpaid();
            level.setChunkForced(ownerPosition.x, ownerPosition.z, false);
            lastUnloadFlush = level.getGameTime();
        }

        private void sourceActuallyUnloaded() {
            if (level.getGameTime() - lastUnloadFlush >= 40) {
                // FULL chunks retain a native dependency halo wider than this resource's
                // four-chunk coverage. Release that owner ticket too for physical eviction.
                // GameTest's fast loop has little idle time, so drain the actual native
                // save/unload queue instead of forging an unload callback.
                level.getChunkSource().save(true);
                nativeSaveFlushed = true;
                lastUnloadFlush = level.getGameTime();
            }
            helper.assertTrue(
                    sourceUnloadObserved && level.getChunkSource().getChunkNow(sourcePosition.x, sourcePosition.z) == null,
                    "Wait for the real vanilla unload event and absent chunk after removing force; a pending unload holder is not yet a completed unload");
            helper.assertTrue(unloadedTick > releasedTick, "The source must unload during subsequent actual server ticks");
            helper.assertTrue(
                    sourceData.getSpiritus(SpiritusType.RAW) == 7 && !stale.current(),
                    "Real physical source eviction must keep its unpaid balance and cannot restore the old witness");
        }

        private void sourceUnloaded(ChunkEvent.Unload event) {
            if (event.getLevel() == level && event.getChunk() == originalSourceChunk) {
                sourceUnloadObserved = true;
                unloadedTick = level.getGameTime();
            }
        }

        private void rejectOldWitness() {
            assertOwnerStillLoaded();
            var freshNative = RecipeExecutionTicket.capture(owner).orElseThrow().forRecipeHatches(Set.of());
            helper.assertTrue(
                    freshNative.sameTickStampCurrent() && freshNative.dependenciesCurrent() && owner.canCommitProduction(),
                    "The owner structure and fresh native current-tick authority must remain valid independently of the external unload");
            helper.assertTrue(
                    planning.status() == RecipeResourcePlanning.Status.READY && planning.prepared(freshNative) == null,
                    "An old READY allocation cannot bind even to fresh valid native authority after its real selected source chunk unloads");
            helper.assertTrue(!stale.current(), "The old prepared world-pool witness must lose authority");
            boolean rejected = false;
            try {
                stale.acquire();
            } catch (IllegalStateException expected) {
                rejected = true;
            }
            helper.assertTrue(rejected, "The old prepared world-pool participant cannot acquire through a real chunk unload");
            stale.resolve(false);
            planning.close();
            stillUnloadedAndUnpaid();
        }

        private void stillUnloadedAndUnpaid() {
            assertOwnerStillLoaded();
            helper.assertTrue(
                    level.getChunkSource().getChunkNow(sourcePosition.x, sourcePosition.z) == null && !level.getForcedChunks().contains(sourcePosition.toLong()),
                    "Rejecting and inspecting the old witness must never force-load its missing external source");
            helper.assertTrue(
                    sourceData.getSpiritus(SpiritusType.RAW) == 7 && owner.runningRecipe().isEmpty() && input.resources().inventory().getStackInSlot(0).isEmpty() && output.resources().inventory().getStackInSlot(0).isEmpty(),
                    "An unloaded-source rejection must preserve its entire seven-unit pool and install no native run/output");
        }

        private void reloadChunks() {
            level.setChunkForced(ownerPosition.x, ownerPosition.z, true);
            level.setChunkForced(sourcePosition.x, sourcePosition.z, true);
            currentOwnerChunk = level.getChunk(ownerPosition.x, ownerPosition.z);
            var reloaded = level.getChunk(sourcePosition.x, sourcePosition.z);
            helper.assertTrue(
                    reloaded != originalSourceChunk,
                    "Explicit reload must return a newly loaded physical LevelChunk instance");
            sourceData = reloaded.getExistingData(NVDataAttachments.SPIRITUS_CHUNK.get()).orElseThrow();
            helper.assertTrue(
                    sourceData.getSpiritus(SpiritusType.RAW) == 7,
                    "The actual unload/save/load cycle must preserve the unpaid upstream attachment balance");
            var previousOwner = owner;
            owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
            input = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
            output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 1));
            helper.assertTrue(
                    currentOwnerChunk != originalOwnerChunk && owner != null && owner != previousOwner,
                    "The owner dependency halo was genuinely evicted and must restore a new physical owner instance");
            StructureService.register(owner);
        }

        private void startFresh() {
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            try (var search = RecipeSearch.begin(owner).orElseThrow()) {
                RecipeSearch.Result result = search.advance(65_536);
                for (int visit = 0; visit < 32 && result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED; visit++) {
                    result = search.advance(65_536);
                }
                helper.assertTrue(
                        result.status() == RecipePlanner.Status.SELECTED && result.plan().orElseThrow().recipe().id().equals(RECIPE.toString()),
                        "A new real search must explicitly select the reloaded seven-unit external source");
                helper.assertTrue(
                        result.plan().orElseThrow().start(65_536).committed(),
                        "The fresh complete native plus world-pool startup must commit");
            }
            helper.assertTrue(
                    sourceData.getSpiritus(SpiritusType.RAW) == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && owner.runningRecipe().isPresent(),
                    "The fresh paid run consumes exactly seven Will and one native item once");
        }

        private void completed() {
            assertOwnerStillLoaded();
            helper.assertTrue(
                    owner.runningRecipe().isEmpty() && sourceData.getSpiritus(SpiritusType.RAW) == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && output.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "The fresh run must finish once, preserve its complete payment and never replay output after reload");
            for (int slot = 1; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        output.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "A repeated output cannot hide in another real output slot");
            }
            for (var type : SpiritusType.values()) {
                if (type != SpiritusType.RAW) {
                    helper.assertTrue(sourceData.getSpiritus(type) == 2, "The transaction must not debit another Will type");
                }
            }
        }

        private void assertOwnerStillLoaded() {
            helper.assertTrue(
                    level.getChunkSource().getChunkNow(ownerPosition.x, ownerPosition.z) == currentOwnerChunk && level.getBlockEntity(origin) == owner && !owner.isRemoved() && owner.canCommitProduction(),
                    "The controller's own chunk, BE identity, loaded structure and production authority must survive the external-source unload");
        }

        private void finishPlanning(RecipeResourceExecution.Preparation preparation) {
            for (int visit = 0; visit < 32 && preparation.status() == RecipeResourcePlanning.Status.PENDING; visit++) {
                preparation.advance(4096);
            }
            helper.assertTrue(
                    preparation.status() == RecipeResourcePlanning.Status.READY,
                    "The real single-source Will plan must become READY before unloading");
        }

        private void report() {
            ModularMachine.LOGGER.info(
                    "MMCE_WORLD_POOL_UNLOAD_RESULT passed=true source={} owner={} releaseTick={} unloadedTick={} nativeSaveFlush={} realUnloadEvent=true realGetChunkNowNull=true ownerStayedLoadedDuringIndependentSourceRejection=true ownerHaloReleasedForPhysicalEviction=true newOwnerInstance=true oldPreparedAcquireRejected=true oldReadyPlanFreshBindRejected=true noForcedReloadDuringRejection=true freshReloadPaid=7000 otherWillTypesPreserved=true nativeInput=1 nativeOutput=1 laterReplay=false",
                    sourcePosition,
                    ownerPosition,
                    releasedTick,
                    unloadedTick,
                    nativeSaveFlushed);
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            NeoForge.EVENT_BUS.unregister(unloadListener);
            if (planning != null) {
                planning.close();
            }
            owner.onChunkUnloaded();
            owner.setRemoved();
            for (var position : placed) {
                if (level.getBlockEntity(position) instanceof MachineHatchBlockEntity hatch) {
                    for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                        hatch.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                    }
                }
                level.removeBlock(position, false);
            }
            previous.forEach((position, saved) -> {
                var chunk = level.getChunk(position.x, position.z);
                if (saved.data() == null) {
                    chunk.removeData(NVDataAttachments.SPIRITUS_CHUNK.get());
                } else {
                    chunk.setData(NVDataAttachments.SPIRITUS_CHUNK.get(), saved.data());
                }
                chunk.setUnsaved(true);
            });
            level.setChunkForced(ownerPosition.x, ownerPosition.z, false);
            level.setChunkForced(sourcePosition.x, sourcePosition.z, false);
        }
    }

    private record PreviousPool(SpiritusChunk data) {}
}

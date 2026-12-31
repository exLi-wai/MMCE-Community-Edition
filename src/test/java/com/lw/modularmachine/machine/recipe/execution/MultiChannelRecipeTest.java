package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchChannel;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchInputGroup;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.controller.ControllerEventSource;
import com.lw.modularmachine.machine.controller.ControllerRunState;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.controller.script.ControllerScriptState;
import com.lw.modularmachine.machine.factory.FactorySearchCoordinator;
import com.lw.modularmachine.machine.factory.run.FactoryRunState;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipePreparationHandlers;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchInvalidation;
import com.lw.modularmachine.machine.structure.RecipeHatchStructure;
import com.lw.modularmachine.machine.structure.StructureChangeRouter;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeStartState;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Isolated
class MultiChannelRecipeTest {

    private static final HatchDefinition MIXED = HatchBuilder.create("mixed")
            .channel("items", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
            .channel("fluids", HatchKind.FLUID_INPUT, HatchTier.FLUIDS.getFirst()).build();
    private static final HatchDefinition DUPLEX = HatchBuilder.create("duplex")
            .channel("items", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
            .channel("output", HatchKind.ITEM_OUTPUT, HatchTier.ITEMS.getFirst()).build();
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:test_recipe");
    private static RegistryAccess.Frozen registries;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    private static final class Host extends MMBaseBlockEntity implements ResourceHatchHost {

        private final HatchInputGroup inputGroup = addComponent(new HatchInputGroup(this));

        @Override
        public HatchInputGroup inputGroup() {
            return inputGroup;
        }

        private final List<HatchChannel> channels = new ArrayList<>();

        Host(HatchDefinition definition, BlockPos position, ServerLevel server) {
            super(BlockEntityType.CHEST, position, Blocks.CHEST.defaultBlockState(), ClientSync.VISUAL);
            for (var spec : definition.channels()) {
                var hatch = addComponent(new ResourceHatchComponent(this, spec));
                addComponent(hatch.storage());
                channels.add(hatch);
            }
            setLevel(server);
        }

        @Override
        public ResourceHatchComponent resources() {
            return channels.getFirst().resources();
        }

        @Override
        public List<HatchChannel> hatchChannels() {
            return channels;
        }
    }

    private final RecipeExecutionTicket.TickCache cache = new RecipeExecutionTicket.TickCache();
    private ServerLevel level;
    private FactoryControllerBlockEntity factory;
    private StructureService.Registration registration;
    private Host host;
    private ResourceHatchComponent items;
    private ResourceHatchComponent second;

    private void install(HatchDefinition definition) throws ReflectiveOperationException {
        level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        when(level.getServer()).thenReturn(server);
        when(server.isSameThread()).thenReturn(true);
        when(server.registryAccess()).thenReturn(registries);
        when(level.registryAccess()).thenReturn(registries);
        factory = mock(FactoryControllerBlockEntity.class, RETURNS_DEEP_STUBS);
        registration = RecipeHatchStructure.create(factory, definition, "");
        when(factory.structureLevel()).thenReturn(level);
        when(factory.getLevel()).thenReturn(level);
        when(factory.structureRegistration()).thenReturn(registration);
        when(factory.revalidateStructure(registration)).thenReturn(true);
        when(factory.canCommitProduction()).thenReturn(true);
        when(factory.upgradeRestrictionsCurrent()).thenReturn(true);
        when(factory.tickResourceTickets()).thenReturn(cache);
        when(factory.scriptState().stamp(anyBoolean())).thenReturn(null);
        when(factory.upgradeCallbackBuses()).thenReturn(List.of());
        var position = registration.pattern.position(0);
        host = new Host(definition, position, level);
        when(level.hasChunkAt(position)).thenReturn(true);
        when(level.getBlockEntity(position)).thenReturn(host);
        items = host.resources();
        second = host.channels.getLast().resources();
        items.inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 6));
    }

    @Test
    void planningHostsKeepOrdinaryAggregationAndDeferFactoryThreadSelection() throws Exception {
        install(DUPLEX);
        var ordinary = mock(RecipePlanningHost.Ordinary.class, CALLS_REAL_METHODS);
        var proof = RecipeHatchStructure.create(ordinary, DUPLEX, "");
        var upgrades = UpgradeSnapshot.identity(7);
        when(ordinary.structureLevel()).thenReturn(level);
        when(ordinary.structureRegistration()).thenReturn(proof);
        when(ordinary.canCommitProduction()).thenReturn(true);
        when(ordinary.upgradeSnapshot()).thenReturn(upgrades);
        when(ordinary.upgradeSnapshotCurrent(upgrades)).thenReturn(true);
        when(ordinary.controllerRole()).thenReturn(ControllerEventSource.Role.ORDINARY);
        var single = RecipeExecutionTicket.capture(ordinary).orElseThrow();
        verify(ordinary).refreshUpgradeSources();
        assertTrue(single.aggregateRuns());
        assertEquals("main", single.defaultRecipeThread());
        assertTrue(single.threadAllows("main", RECIPE, RecipeExecutionOptions.NONE, true));
        assertFalse(single.threadAllows("main", RECIPE, new RecipeExecutionOptions("main", 1), false));
        assertEquals(single.parallelLimit(), single.planningParallelLimit("main"));
        assertTrue(single.callbackThread("main").isEmpty());
        assertSame(upgrades, single.planningUpgrades("main"));
        assertTrue(single.dependenciesCurrent());
        when(ordinary.upgradeSnapshotCurrent(upgrades)).thenReturn(false);
        assertFalse(single.dependenciesCurrent());

        var alternate = mock(RecipePlanningHost.Factory.class, CALLS_REAL_METHODS);
        var factoryProof = RecipeHatchStructure.create(alternate, DUPLEX, "");
        when(alternate.structureLevel()).thenReturn(level);
        when(alternate.structureRegistration()).thenReturn(factoryProof);
        when(alternate.canCommitProduction()).thenReturn(true);
        when(alternate.revalidateStructure(factoryProof)).thenReturn(true);
        when(alternate.upgradeRestrictionsCurrent()).thenReturn(true);
        when(alternate.upgradeStartState("press")).thenReturn(new UpgradeStartState("press", RECIPE, true, null, upgrades));
        when(alternate.effectiveParallelLimit("press")).thenReturn(3);
        when(alternate.controllerRole()).thenReturn(ControllerEventSource.Role.FACTORY);
        var independent = RecipeExecutionTicket.capture(alternate).orElseThrow();
        assertFalse(independent.aggregateRuns());
        assertNull(independent.defaultRecipeThread());
        assertTrue(independent.threadAllows(null, RECIPE, RecipeExecutionOptions.NONE, false));
        assertFalse(independent.threadAllows(null, RECIPE, RecipeExecutionOptions.NONE, true));
        assertEquals(Integer.MAX_VALUE, independent.planningParallelLimit(null));
        verify(alternate, never()).effectiveParallelLimit(null);
        assertNull(independent.planningUpgrades(null));
        assertTrue(independent.callbackThread(null).isEmpty());
        assertEquals("press", independent.callbackThread("press").orElseThrow());
        assertEquals(3, RecipePreparationHandlers.parallelLimit(independent, "press", recipe(false, true)));
        assertEquals(3, independent.ingredientParallelLimit(3));
        assertSame(upgrades, independent.planningUpgrades("press"));
        assertTrue(independent.dependenciesCurrent());
        when(alternate.upgradeStartState("press")).thenReturn(null);
        assertFalse(independent.upgradesCurrent("press", upgrades));
        when(alternate.upgradeRestrictionsCurrent()).thenReturn(false);
        assertFalse(independent.dependenciesCurrent());
        when(alternate.upgradeRestrictionsCurrent()).thenReturn(true);
        when(alternate.structureRegistration()).thenReturn(proof);
        assertFalse(independent.dependenciesCurrent());
        assertEquals(6, items.inventory().getStackInSlot(0).getCount());
    }

    private <T extends MMBaseBlockEntity & ControllerServices.Host> void bindForStart(T controller, StructureService.Registration structure, ResourceLocation machine) {
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        var proof = spy(structure);
        doReturn(1L).when(proof).epoch();
        doReturn(true).when(proof).canCommit(level);
        doReturn(List.of()).when(proof).activeRecipeModifiers(level);
        when(controller.structureRegistration()).thenReturn(proof);
        when(controller.revalidateStructure(proof)).thenReturn(true);
        when(controller.canCommitStructure()).thenReturn(true);
        when(controller.getBlockPos()).thenReturn(BlockPos.ZERO);
        when(controller.structurePosition()).thenReturn(BlockPos.ZERO);
        when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(controller);
        when(controller.structureMachineId()).thenReturn(machine);
        when(controller.machineId()).thenReturn(machine);
        when(controller.scriptState().modifiers()).thenReturn(List.of());
        when(controller.upgradeRunIdle(anyString())).thenReturn(true);
    }

    @Test
    void ordinaryControllerCommitsTwoInstancesAsOnePaidRun() throws Exception {
        install(DUPLEX);
        var definition = recipe(false, true);
        var machine = definition.machineId();
        var controller = mock(MachineControllerBlockEntity.class, RETURNS_DEEP_STUBS);
        bindForStart(controller, RecipeHatchStructure.create(controller, DUPLEX, ""), machine);
        when(controller.structureLevel()).thenReturn(level);
        when(controller.getLevel()).thenReturn(level);
        when(controller.structureSchemaSupported()).thenReturn(true);
        when(controller.canCommitProduction()).thenReturn(true);
        when(controller.controllerRole()).thenCallRealMethod();
        when(controller.scriptState().stamp(anyBoolean())).thenReturn(null);
        when(controller.upgradeCallbackBuses()).thenReturn(List.of());
        when(controller.defaultRecipeThread()).thenCallRealMethod();
        when(controller.recipeThreadAllowed(anyString(), any(), any())).thenCallRealMethod();
        when(controller.planningParallelLimit(anyString(), anyInt())).thenCallRealMethod();
        when(controller.ingredientParallelLimit(anyInt())).thenCallRealMethod();
        var upgrades = new UpgradeSnapshot(0, 2, 1, 1, 1, 1, 1, 1);
        when(controller.upgradeSnapshot()).thenReturn(upgrades);
        when(controller.upgradeSnapshotCurrent(upgrades)).thenReturn(true);
        when(controller.upgradeStartState("main")).thenReturn(new UpgradeStartState("main", machine, true, null, upgrades));
        var runHost = mock(ControllerRunState.Host.class);
        when(runHost.machineId()).thenReturn(machine);
        when(runHost.current()).thenReturn(true);
        when(runHost.onServerThread()).thenReturn(true);
        var runs = new ControllerRunState(runHost);
        when(controller.runState()).thenReturn(runs);
        when(controller.runningRecipe()).thenAnswer(call -> Optional.ofNullable(runs.current()));

        var catalog = catalog(definition);
        var server = level.getServer();
        try (var hooks = mockStatic(ServerLifecycleHooks.class);
                var recipes = mockStatic(MachineRecipeService.class)) {
            hooks.when(ServerLifecycleHooks::getCurrentServer).thenReturn(server);
            try (var search = RecipeSearch.begin(controller, catalog).orElseThrow()) {
                var plan = search.advance(10_000).plan().orElseThrow();
                recipes.when(() -> MachineRecipeService.definitionForStart(controller, plan)).thenReturn(Optional.of(definition));
                assertEquals(AtomicRecipeStarter.Result.STARTED, AtomicRecipeStarter.start(plan, 10_000));
                assertEquals(RECIPE, runs.current().recipeId());
                assertEquals(2, runs.current().parallelInstances());
                assertEquals(2, items.inventory().getStackInSlot(0).getCount());
                assertFalse(runs.busy());
                assertFalse(items.resourceTransactionInProgress());
            }
        } finally {
            PatternProductionService.invalidate(controller);
        }
    }

    private FactoryThreadConfiguration installFactoryThreads(ResourceLocation machine, FactoryThreadPreset.Thread... presets) {
        var owner = mock(FactoryThreadConfiguration.Host.class);
        when(owner.machineId()).thenReturn(machine);
        when(owner.current()).thenReturn(true);
        when(owner.persistentStateValid()).thenReturn(true);
        when(owner.maximumThreads()).thenReturn(presets.length);
        var threads = new FactoryThreadConfiguration(owner);
        threads.replaceThreads(Arrays.stream(presets).map(preset -> preset.instantiate(machine)).toList());

        bindForStart(factory, registration, machine);
        when(factory.controllerRole()).thenCallRealMethod();
        when(factory.threadConfigurationRevision(nullable(String.class)))
                .thenAnswer(call -> threads.searchRevision(call.getArgument(0)));
        when(factory.upgradeStartState(anyString())).thenAnswer(call -> {
            var thread = threads.scheduler().channel(call.getArgument(0));
            return thread == null ? null : new UpgradeStartState(thread.threadId(), machine, thread.enabled(), thread.lockedRecipe(), thread.upgradeSnapshot());
        });
        when(factory.effectiveParallelLimit(anyString()))
                .thenAnswer(call -> threads.scheduler().requireChannel(call.getArgument(0)).parallelIntent());
        when(factory.planningParallelLimit(anyString(), anyInt())).thenCallRealMethod();
        when(factory.ingredientParallelLimit(anyInt())).thenCallRealMethod();

        return threads;
    }

    @Test
    void namedFactoryThreadCommitsTwoIndependentRunsWithTheirPreparedOutputs() throws Exception {
        install(HatchBuilder.create("press")
                .channel("items", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
                .channel("output", HatchKind.ITEM_OUTPUT, HatchTier.ITEMS.get(1)).build());
        var options = new RecipeExecutionOptions("press", 1);
        var original = recipe(false, true, options);
        var threads = installFactoryThreads(original.machineId(), new FactoryThreadPreset.Thread("press", null, true, 0, 4));
        var runHost = mock(FactoryRunState.Host.class);
        when(runHost.validSources()).thenReturn(true);
        when(runHost.startAllowed("press")).thenReturn(true);
        when(runHost.upgradesMatch(threads.scheduler().requireChannel("press"))).thenReturn(true);
        when(runHost.parallelLimit("press")).thenReturn(4);
        when(runHost.recipeAllowed("press", RECIPE, options)).thenReturn(true);
        var runs = new FactoryRunState(threads, runHost);
        when(factory.runState()).thenReturn(runs);
        when(factory.runSet("press")).thenAnswer(call -> runs.runSet("press"));
        when(factory.defaultRecipeThread()).thenReturn("press");
        doReturn(2).when(factory).ingredientParallelLimit(4);

        var ticket = capture().withInputGroup(7);
        assertFalse(ticket.aggregateRuns());
        assertFalse(ticket.threadAllows(null, RECIPE, options, true));
        assertFalse(ticket.threadAllows("cut", RECIPE, options, true));
        assertEquals("press", ticket.callbackThread("press").orElseThrow());
        assertEquals(4, RecipePreparationHandlers.parallelLimit(ticket, "press", original));
        assertEquals(2, ticket.ingredientParallelLimit(4));
        assertSame(threads.scheduler().requireChannel("press").upgradeSnapshot(), ticket.planningUpgrades("press"));
        assertTrue(ticket.dependenciesCurrent());

        var modifier = ResourceLocation.parse("test:factory_press");
        var output = new RecipeScriptOptions.ItemCallbacks(RecipeModifier.Io.OUTPUT, 0, Optional.empty(), List.of(modifier));
        var definition = original.withPreparedInputs(original.inputs(), List.of(), List.of(), List.of(output));
        var contexts = new ArrayList<RecipeItemCallbacks.Context>();
        var server = level.getServer();
        try (var hooks = mockStatic(ServerLifecycleHooks.class);
                var recipes = mockStatic(MachineRecipeService.class)) {
            hooks.when(ServerLifecycleHooks::getCurrentServer).thenReturn(server);
            RecipeItemCallbackService.registerModifier(modifier, (context, stack) -> {
                contexts.add(context);
                return new ItemStack(contexts.size() == 1 ? Items.GOLD_INGOT : Items.EMERALD);
            });
            try {
                var catalog = catalog(definition);
                try (var rejected = RecipeSearch.begin(factory, catalog, Set.of(RECIPE.toString())).orElseThrow()) {
                    assertEquals(RecipePlanner.Status.NO_MATCH, rejected.advance(10_000).status());
                    assertTrue(contexts.isEmpty());
                }
                when(factory.recipeThreadAllowed("press", RECIPE, options)).thenReturn(true);
                try (var search = RecipeSearch.begin(factory, catalog, Set.of(RECIPE.toString())).orElseThrow()) {
                    var result = search.advance(10_000);
                    assertEquals(RecipePlanner.Status.SELECTED, result.status());
                    verify(factory, times(2)).defaultRecipeThread();
                    var plan = result.plan().orElseThrow();
                    recipes.when(() -> MachineRecipeService.definitionForStart(factory, plan)).thenReturn(Optional.of(definition));
                    assertEquals(2, plan.prepareParallel(definition, 2, 10_000));
                    assertEquals(2, contexts.size());
                    assertEquals(6, items.inventory().getStackInSlot(0).getCount());

                    assertEquals(FactoryParallelStarter.Result.STARTED, FactoryParallelStarter.commit(factory, "press", plan, 2, 10_000));
                    var installed = runs.runSet("press").runs();
                    assertEquals(2, installed.size());
                    assertNotEquals(installed.getFirst().runId(), installed.getLast().runId());
                    var expected = List.of(Items.GOLD_INGOT, Items.EMERALD);
                    for (int index = 0; index < installed.size(); index++) {
                        var run = installed.get(index);
                        assertEquals(RECIPE, run.recipeId());
                        assertEquals(1, run.parallelInstances());
                        var key = ItemResourceKey.of(new ItemStack(expected.get(index)), registries);
                        assertEquals(List.of(new RecipeCandidate.Output<>(key, 3)), run.startOutputClaims(registries));
                    }
                    assertEquals(2, contexts.size());
                    for (var context : contexts) {
                        assertEquals("press", context.threadId().orElseThrow());
                        assertEquals(1, context.parallelInstances());
                    }
                    assertEquals(2, items.inventory().getStackInSlot(0).getCount());
                    assertTrue(runs.startingThreads().isEmpty());
                    assertFalse(items.resourceTransactionInProgress());
                }
            } finally {
                PatternProductionService.invalidate(factory);
                RecipeItemCallbackService.removeModifier(modifier);
            }
        }
    }

    @Test
    void serviceOnlyHostCanVetoCaptureAndRevokeAnExistingTicket() throws Exception {
        install(DUPLEX);
        var controller = mock(ControllerServices.Host.class);
        var proof = spy(RecipeHatchStructure.create(controller, DUPLEX, ""));
        doReturn(true).when(proof).canCommit(level);
        when(controller.structureLevel()).thenReturn(level);
        when(controller.structureRegistration()).thenReturn(proof);
        when(controller.revalidateStructure(proof)).thenReturn(true);
        when(controller.scriptState()).thenReturn(mock(ControllerScriptState.class));
        when(controller.canCommitProduction()).thenReturn(false);

        assertTrue(RecipeExecutionTicket.capture(controller).isEmpty());
        assertTrue(RecipeExecutionTicket.captureOutputs(controller).isEmpty());
        when(controller.canCommitProduction()).thenReturn(true);
        var ticket = RecipeExecutionTicket.capture(controller).orElseThrow();
        assertTrue(ticket.currentForCommit().isPresent());
        when(controller.canCommitProduction()).thenReturn(false);
        assertFalse(ticket.dependenciesCurrent());
        assertTrue(ticket.currentForCommit().isEmpty());
        verify(proof, never()).canCommit(level);
        assertEquals(6, items.inventory().getStackInSlot(0).getCount());
    }

    @Test
    void lowBudgetFactorySearchResumesOnlyOnTheUnchangedThreadNextTick() throws Exception {
        install(DUPLEX);
        var definition = recipe(false, true);
        var machine = definition.machineId();
        var catalog = catalog(definition);
        var threads = installFactoryThreads(machine,
                new FactoryThreadPreset.Thread("a", null, true, 0, 1),
                new FactoryThreadPreset.Thread("b", null, true, 0, 1));
        when(factory.recipeThreadAllowed(anyString(), eq(RECIPE), any())).thenReturn(true);

        var server = level.getServer();
        try (var hooks = mockStatic(ServerLifecycleHooks.class);
                var recipes = mockStatic(MachineRecipeService.class)) {
            hooks.when(ServerLifecycleHooks::getCurrentServer).thenReturn(server);
            recipes.when(() -> MachineRecipeService.catalogForFactory(eq(factory), anyString(), eq(catalog), isNull()))
                    .thenReturn(Optional.of(catalog));
            when(level.getGameTime()).thenReturn(1L);
            try (var a = RecipeSearch.beginFactory(factory, "a", catalog, null).orElseThrow();
                    var b = RecipeSearch.beginFactory(factory, "b", catalog, null).orElseThrow()) {
                for (var search : List.of(a, b)) {
                    var partial = search.advance(1);
                    assertEquals(RecipePlanner.Status.BUDGET_EXHAUSTED, partial.status());
                    assertEquals(1, partial.workUsed());
                    assertEquals(1, search.totalWork());
                    assertTrue(partial.plan().isEmpty());
                    assertTrue(search.dependenciesCurrent());
                }
                // A parallel limit edit changes the search revision without changing the upgrade snapshot.
                var row = threads.scheduler().channel("b");
                assertTrue(threads.update("b", row.revision(), FactoryThreadConfiguration.Change.parallelLimit(2, row.upgradeRevision())));
                when(level.getGameTime()).thenReturn(2L);
                cache.beginTick(2L);

                assertTrue(a.dependenciesCurrent());
                var resumed = a.advance(10_000);
                assertEquals(RecipePlanner.Status.SELECTED, resumed.status());
                assertEquals(RECIPE.toString(), resumed.plan().orElseThrow().recipe().id());
                assertEquals(1L + resumed.workUsed(), a.totalWork());
                assertFalse(b.dependenciesCurrent());
                var stale = assertThrows(RecipeSearchInvalidation.class, () -> b.advance(10_000));
                assertEquals(RecipeExecutionTicket.Fence.THREAD_CONFIGURATION, stale.firstFence().fence());
                try (var refreshed = RecipeSearch.beginFactory(factory, "b", catalog, null).orElseThrow()) {
                    assertEquals(RecipePlanner.Status.SELECTED, refreshed.advance(10_000).status());
                }
                assertEquals(6, items.inventory().getStackInSlot(0).getCount());
            }
        } finally {
            PatternProductionService.invalidate(factory);
        }
    }

    @Test
    void changingFactoryConfigurationInvalidatesCapturedGroupsAndPhysicalMiss() throws Exception {
        install(MIXED);
        when(factory.structurePosition()).thenReturn(BlockPos.ZERO);
        when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(factory);
        when(factory.scriptState().stamp(anyBoolean())).thenReturn(new ControllerScriptState.Stamp(5, true));
        when(factory.threadConfigurationRevision(null)).thenReturn(12L);
        PatternProductionService.discover(factory, level);
        var catalog = mock(RecipeCatalog.class);
        when(catalog.root()).thenReturn(catalog);
        when(catalog.isCurrent()).thenReturn(true);
        var ticket = capture().withInputGroup(7);
        var pending = ticket.beginMissingFactoryInputs("main", catalog);
        assertNotNull(pending);
        pending.advance(100, Long.MAX_VALUE);
        var miss = pending.result();
        assertNotNull(miss);
        assertEquals(RecipeInputMiss.Status.PENDING, miss.advance(catalog, 1, 0, Long.MAX_VALUE));
        assertTrue(ticket.currentForCommit().isPresent());
        when(factory.threadConfigurationRevision(null)).thenReturn(13L);
        assertEquals(RecipeExecutionTicket.Fence.THREAD_CONFIGURATION, ticket.searchContextInvalidation().orElseThrow().fence());
        assertTrue(ticket.currentForCommit().isEmpty());
        assertNull(ticket.beginMissingFactoryInputs("main", catalog));
        assertEquals(RecipeInputMiss.Status.STALE, miss.advance(catalog, 1, 0, Long.MAX_VALUE));
        var fresh = capture();
        assertTrue(fresh.currentForCommit().isPresent());
        assertTrue(fresh.sameTickStampCurrent());
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(mock(FactoryControllerBlockEntity.class));
        assertFalse(fresh.sameTickStampCurrent());
    }

    private RecipeExecutionTicket capture() {
        return RecipeExecutionTicket.capture(factory).orElseThrow();
    }

    private RecipeCatalog catalog(MachineRecipe definition) {
        return RecipeCatalog.fromDefinitions(
                definition.machineId(),
                List.of(definition.compile(RECIPE, registries)),
                Map.of(RECIPE.toString(), definition),
                () -> true,
                null,
                List.of(),
                registries);
    }

    private MachineRecipe recipe(boolean water, boolean output) {
        return recipe(water, output, RecipeExecutionOptions.NONE);
    }

    private MachineRecipe recipe(boolean water, boolean output, RecipeExecutionOptions options) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test","duration":1,"failure_action":"still","parallelized":true,
                 "inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":2}],
                 "fluid_inputs":%s,
                 "outputs":[{"stack":{"id":"minecraft:diamond"},"amount":3,"ignore_output_check":%s}]}
                """.formatted(water ? "[{\"id\":\"minecraft:water\",\"amount\":50}]" : "[]", !output));
        json.getAsJsonObject().addProperty("thread_name", options.threadName());
        json.getAsJsonObject().addProperty("max_threads", options.maxThreads());
        return MachineRecipe.CODEC.codec().parse(registries.createSerializationContext(JsonOps.INSTANCE), json).getOrThrow();
    }

    private PreparedRecipeStart prepare(RecipeExecutionTicket ticket, MachineRecipe recipe) {
        return FrozenRecipeFactory.prepare(RECIPE, recipe, 1, registries, ticket.allHatches(), 1,
                UpgradeSnapshot.identity(0), ticket.inputGroup(), 1, Map.of(), null);
    }

    private boolean pay(RecipeExecutionTicket ticket, List<StartupFluidAllocation.Debit> debits) {
        var key = ItemResourceKey.of(new ItemStack(Items.IRON_INGOT), registries);
        var candidate = new RecipeCandidate<>(RECIPE.toString(), 0, List.of(new RecipeCandidate.Input<>(key, 2)), List.of());
        try (var allocation = RecipeItemInputAllocation.begin(candidate, ticket, 1, true)) {
            allocation.advance(Integer.MAX_VALUE);
            var deductions = allocation.allocation().orElseThrow().deductions(new long[] { 2 });
            var plan = new RecipeStartPlan(ticket, null, candidate, deductions, List.of(), 0, null);
            var transaction = new RecipeResourceTransaction();
            var inputs = new RecipeStartupInputs(transaction);
            var replacements = inputs.prepareItemDeductions(plan, ticket);
            assertNotNull(replacements);
            assertTrue(ticket.matchesLive());
            boolean committed = false;
            try {
                inputs.reserve(ticket, debits);
                assertTrue(items.resourceTransactionInProgress());
                assertTrue(debits.isEmpty() || second.resourceTransactionInProgress());
                committed = inputs.pay(replacements, debits);
            } finally {
                transaction.resolve(committed);
                plan.close();
            }
            if (committed) {
                assertFalse(inputs.publishHatches());
            }
            return committed;
        }
    }

    @Test
    void mixedInputsRollbackAfterItemWriteAndPublishOnlyAfterBothStoresResolve() throws Exception {
        install(MIXED);
        assertEquals(100, second.fluids().fill(new FluidStack(Fluids.WATER, 100), FluidAction.EXECUTE));
        var ticket = capture();
        var definition = recipe(true, false);
        var start = prepare(ticket, definition);
        try (var planning = new StartupFluidAllocation.Planning(ticket, definition, List.of(start), true);
                var routing = mockStatic(StructureChangeRouter.class)) {
            var progress = planning.advance(ticket, 1000);
            assertEquals(StartupFluidAllocation.Status.READY, progress.status());
            var debit = progress.debits().getFirst();
            assertSame(second, debit.hatch().resources());
            assertEquals(50, debit.amount().getAmount());
            var failing = new StartupFluidAllocation.Debit(debit.hatch(), new FluidStack(Fluids.WATER, 101));
            assertFalse(pay(ticket, List.of(failing)));
            assertEquals(6, items.inventory().getStackInSlot(0).getCount());
            assertEquals(100, second.fluidTank().getFluidAmount());
            assertTrue(ticket.matchesLive());
            routing.verifyNoInteractions();
            var notifications = new ArrayList<ResourceHatchComponent>();
            routing.when(() -> StructureChangeRouter.resourceChanged(eq(level), any(ResourceHatchComponent.class))).thenAnswer(call -> {
                assertFalse(items.resourceTransactionInProgress());
                assertFalse(second.resourceTransactionInProgress());
                assertEquals(4, items.inventory().getStackInSlot(0).getCount());
                assertEquals(50, second.fluidTank().getFluidAmount());
                notifications.add(call.getArgument(1));
                return null;
            });
            assertTrue(pay(ticket, progress.debits()));
            assertEquals(List.of(items, second), notifications);
            assertFalse(ticket.matchesLive());
        }
    }

    @Test
    void candidateOnlyPlanCannotRebindChangedInputEvenIfTheNewStackStillCoversIt() throws Exception {
        install(DUPLEX);
        var ticket = capture().forRecipeHatches(Set.of(new RequiredHatch(HatchKind.ITEM_INPUT, "")));
        var key = ItemResourceKey.of(new ItemStack(Items.IRON_INGOT), registries);
        var candidate = new RecipeCandidate<>(RECIPE.toString(), 0, List.of(new RecipeCandidate.Input<>(key, 2)), List.of());
        var catalog = new RecipeCatalog(RECIPE, List.of(candidate));
        try (var allocation = RecipeItemInputAllocation.begin(candidate, ticket, 1, true)) {
            allocation.advance(1000);
            var deductions = allocation.allocation().orElseThrow().deductions(new long[] { 2 });
            var plan = new RecipeStartPlan(ticket, catalog, candidate, deductions, List.of(), 0, null);
            try {
                assertTrue(plan.validateForStart());
                second.inventory().setStackInSlot(0, new ItemStack(Items.STONE));
                assertTrue(plan.validateForStart());
                items.inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 5));
                assertTrue(ticket.refreshForResourcePreparation().isPresent());
                assertFalse(plan.validateForStart());
                assertEquals(5, items.inventory().getStackInSlot(0).getCount());
            } finally {
                plan.close();
            }
        }
    }

    @Test
    void selectedCandidatesWithoutNativeDefinitionsStillReserveEachOrdinaryInput() throws Exception {
        install(DUPLEX);
        var ticket = capture();
        var key = ItemResourceKey.of(new ItemStack(Items.IRON_INGOT), registries);
        for (int extra : List.of(4, 5)) {
            var candidate = new RecipeCandidate<>(
                    RECIPE.toString(),
                    0,
                    List.of(new RecipeCandidate.Input<>(key, 2), new RecipeCandidate.Input<>(key, extra)),
                    List.of());
            var cursor = RecipeItemPayments.beginSelectedAllocation(ticket, candidate, null, null);
            try {
                assertEquals(0, cursor.advance(0));
                assertFalse(cursor.complete());
                for (int i = 0; i < 1000 && !cursor.complete(); i++) {
                    assertEquals(1, cursor.advance(1));
                }
                assertTrue(cursor.complete());
                if (extra == 4) {
                    var deductions = cursor.allocation().orElseThrow().deductions(new long[] { 2, extra });
                    assertEquals(6, deductions.stream().mapToLong(RecipeStartPlan.Deduction::count).sum());
                } else {
                    assertTrue(cursor.allocation().isEmpty());
                }
                assertEquals(6, items.inventory().getStackInSlot(0).getCount());
            } finally {
                cursor.close();
            }
        }
    }

    @Test
    void duplexItemImagesPaymentAndBlockedOutputRetryUseDifferentStores() throws Exception {
        install(DUPLEX);
        var ticket = capture();
        var input = ticket.hatches().getFirst();
        var output = ticket.hatches().getLast();
        assertSame(input.identity(), output.identity());
        assertNotEquals(input.physicalIdentity(), output.physicalIdentity());
        assertNotEquals(input.detachedItemStorage(0), output.detachedItemStorage(0));
        var image = cache.itemImages(registration, items);
        assertNotSame(image, cache.itemImages(registration, second));
        assertSame(image, cache.itemImages(registration, items));
        assertEquals(6, image[0].getCount());
        assertTrue(output.copyItem(0).isEmpty());
        var paid = prepare(ticket, recipe(false, true)).run();
        assertTrue(pay(ticket, List.of()));
        assertEquals(4, items.inventory().getStackInSlot(0).getCount());
        assertTrue(second.inventory().getStackInSlot(0).isEmpty());
        for (int slot = 0; slot < second.inventory().getSlots(); slot++) {
            second.inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
        }
        var pending = paid.advanced(2);
        pending.advanceCompletionOutputs(1000);
        var claims = pending.finished().outputClaims(registries);
        var candidate = RecipeCandidate.outputOnly(RECIPE.toString(), claims);
        var keys = Set.of(claims.getFirst().key());
        var blocked = new ItemOutputLayout(capture(), keys).plan(candidate);
        assertEquals(RecipePlanner.Status.NO_MATCH, blocked.advance(1000).status());
        second.inventory().setStackInSlot(0, ItemStack.EMPTY);
        var fresh = capture();
        var retry = new ItemOutputLayout(fresh, keys).plan(candidate);
        assertEquals(RecipePlanner.Status.SELECTED, retry.advance(1000).status());
        var transaction = new RecipeResourceTransaction();
        var writes = new RecipeOutputWrites(transaction, RecipeOutputWrites.Scope.PLANNED_TARGETS);
        var server = level.getServer();
        try (var lifecycle = mockStatic(ServerLifecycleHooks.class)) {
            lifecycle.when(ServerLifecycleHooks::getCurrentServer).thenReturn(server);
            var replacements = retry.prepare(fresh);
            writes.reserve(fresh, replacements, Map.of());
            assertTrue(writes.apply(fresh, replacements, Map.of()));
        }
        transaction.resolve(true);
        writes.publish();
        assertFalse(fresh.matchesLive());
        assertTrue(fresh.currentForCommit().isEmpty());
        assertThrows(IllegalStateException.class, () -> second.items().acquire(fresh.hatches().getLast().revision()));
        assertTrue(second.inventory().getStackInSlot(0).is(Items.DIAMOND));
        assertEquals(3, second.inventory().getStackInSlot(0).getCount());
        assertEquals(4, items.inventory().getStackInSlot(0).getCount());
    }

    @Test
    void twoItemInputsShareDemandOnlyInTheSelectedGroup() throws Exception {
        install(HatchBuilder.create("dual").channel("first", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
                .channel("second", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst()).build());
        items.inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 1));
        second.inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 1));
        assertTrue(host.inputGroup().configureInputGroup(3, 0));
        var shared = capture();
        assertTrue(shared.hatches().isEmpty());
        assertTrue(shared.withInputGroup(2).hatches().isEmpty());
        PatternProductionService.discover(factory, level);
        var capture = shared.beginMissingFactoryInputs("main", mock(RecipeCatalog.class));
        assertNotNull(capture);
        capture.advance(100, Long.MAX_VALUE);
        var miss = capture.result();
        assertNotNull(miss);
        assertFalse(miss.hatchChanged(second));
        var grouped = shared.withInputGroup(3);
        assertEquals(List.of("line/feed/first", "line/feed/second"), grouped.hatches().stream().map(RecipeHatchSnapshot::logicalPartId).toList());
        try (var held = second.items().acquire(second.resourceRevision())) {
            var transaction = new RecipeResourceTransaction();
            var inputs = new RecipeStartupInputs(transaction);
            try {
                assertThrows(IllegalStateException.class, () -> inputs.reserve(grouped, List.of()));
            } finally {
                transaction.resolve(false);
            }
        }
        assertEquals(1, items.inventory().getStackInSlot(0).getCount());
        assertEquals(1, second.inventory().getStackInSlot(0).getCount());
        assertTrue(grouped.matchesLive());
        assertTrue(pay(grouped, List.of()));
        assertTrue(miss.hatchChanged(second));
        assertTrue(items.inventory().getStackInSlot(0).isEmpty());
        assertTrue(second.inventory().getStackInSlot(0).isEmpty());
    }

    @Test
    void replacingChannelOrHostAtEqualRevisionInvalidatesOldProofs() throws Exception {
        install(DUPLEX);
        var original = capture();
        var replacement = new ResourceHatchComponent(host, DUPLEX.channels().getLast());
        assertEquals(second.resourceRevision(), replacement.resourceRevision());
        host.channels.set(1, replacement);
        assertFalse(original.matchesLive());
        assertTrue(original.currentForCommit().isEmpty());
        var next = capture();
        assertSame(replacement, next.hatches().getLast().resources());
        var otherHost = new Host(DUPLEX, host.getBlockPos(), level);
        when(level.getBlockEntity(host.getBlockPos())).thenReturn(otherHost);
        otherHost.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 6));
        assertFalse(next.matchesLive());
        assertTrue(next.currentForCommit().isEmpty());
        assertSame(otherHost, capture().hatches().getLast().identity());
    }

    @Test
    void waitingForOtherResourcesDoesNotRebillCompletedEnergyWork() throws Exception {
        install(HatchBuilder.create("powered").channel("items", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
                .channel("power", HatchKind.ENERGY_INPUT, HatchTier.ENERGY.getFirst()).build());
        var run = mock(FrozenRecipeRun.class, RETURNS_DEEP_STUBS);
        when(run.runId()).thenReturn(UUID.randomUUID());
        when(run.energyPerTick()).thenReturn(7L);
        when(run.selectors().energyInput()).thenReturn("");
        var work = TickOutputWork.forOwner(factory);
        var ids = List.of(run.runId());
        try {
            var initial = EnergyTickPlanning.prepare(factory, run, List.of(run));
            assertEquals(EnergyTickPlanning.InputStatus.INSUFFICIENT, initial.inputStatus());
            work.deferResourceOrder(0, ids, List.of(1));
            when(level.getGameTime()).thenReturn(1L);
            work.begin(1);
            int available = work.remainingWork();
            var resumed = EnergyTickPlanning.prepare(factory, run, List.of(run));
            assertEquals(EnergyTickPlanning.InputStatus.INSUFFICIENT, resumed.inputStatus());
            assertNotSame(initial.ticket(), resumed.ticket());
            assertEquals(available, work.remainingWork(), "A large FE plan must leave the next slice to pending resources");
            assertEquals(7, host.channels.get(1).resources().energy().receiveEnergy(7, false));
            work.deferResourceOrder(1, ids, List.of(1));
            when(level.getGameTime()).thenReturn(2L);
            var changed = EnergyTickPlanning.prepare(factory, run, List.of(run));
            assertNotEquals(EnergyTickPlanning.InputStatus.INSUFFICIENT, changed.inputStatus());
            when(level.getGameTime()).thenReturn(3L);
            assertEquals(EnergyTickPlanning.InputStatus.READY, EnergyTickPlanning.prepare(factory, run, List.of(run)).inputStatus());
        } finally {
            TickOutputWork.forget(factory);
        }
    }

    @Test
    void tickEnergyUsesEachChannelDespiteReversedLogicalOrder() throws Exception {
        install(HatchBuilder.create("powered").channel("items", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
                .channel("z_in", HatchKind.ENERGY_INPUT, HatchTier.ENERGY.getFirst())
                .channel("a_out", HatchKind.ENERGY_OUTPUT, HatchTier.ENERGY.getFirst()).build());
        var input = host.channels.get(1).resources();
        assertEquals(20, input.energy().receiveEnergy(20, false));
        var run = mock(FrozenRecipeRun.class, RETURNS_DEEP_STUBS);
        when(run.runId()).thenReturn(UUID.randomUUID());
        when(run.energyPerTick()).thenReturn(7L);
        when(run.nextEnergyOutput()).thenReturn(3L);
        when(run.selectors().energyInput()).thenReturn("");
        when(run.selectors().energyOutput()).thenReturn("");
        try {
            var result = EnergyTickPlanning.prepare(factory, run, List.of(run));
            assertFalse(result.pending());
            assertEquals(EnergyTickPlanning.InputStatus.READY, result.inputStatus());
            assertEquals(EnergyOutputTransactions.Status.READY, result.outputs().status());
            assertSame(input, result.debits().getFirst().hatch().resources());
            assertTrue(result.outputs().current(result.ticket()));
            var transaction = new RecipeResourceTransaction();
            var inputs = new RecipeTickResources.EnergyInputs(transaction.phase());
            var outputs = transaction.phase().enlist(result.outputs());
            boolean commit = false;
            try {
                inputs.reserve(result.debits());
                outputs.reserve();
                assertTrue(input.resourceTransactionInProgress());
                assertTrue(second.resourceTransactionInProgress());
                assertTrue(inputs.pay(result.debits()));
                outputs.apply();
                commit = true;
            } finally {
                transaction.resolve(commit);
            }
            inputs.publish();
            outputs.publish();
            assertEquals(13, input.energy().committedAmount());
            assertEquals(3, second.energy().committedAmount());
        } finally {
            TickOutputWork.forget(factory);
        }
    }

    @Test
    void aliasesCannotDoubleCountOrAcquireOnePhysicalStoreTwice() throws Exception {
        install(DUPLEX);
        var input = capture().hatches().getFirst();
        var alias = new RecipeHatchSnapshot("alias", host.getBlockPos(), items, level, "", 0, 1, null);
        assertEquals(input.physicalIdentity(), alias.physicalIdentity());
        assertEquals(input.detachedPhysicalIdentity(), alias.detachedPhysicalIdentity());
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeFactory.freeze(RECIPE, recipe(false, false), 1, registries, List.of(input, alias), 1));
        try (var lease = items.items().acquire(input.revision())) {
            assertThrows(IllegalStateException.class, () -> alias.resources().items().acquire(alias.revision()));
        }
        assertEquals(6, items.inventory().getStackInSlot(0).getCount());
        host.channels.set(1, items);
        assertTrue(RecipeExecutionTicket.capture(factory).isEmpty());
    }

    @Test
    void secondInputInvalidatesOnlyItsOwnMissAndWakesFactory() throws Exception {
        install(MIXED);
        PatternProductionService.discover(factory, level);
        var ticket = capture();
        var missCapture = ticket.beginMissingFactoryInputs("main", mock(RecipeCatalog.class));
        assertNotNull(missCapture);
        missCapture.advance(100, Long.MAX_VALUE);
        var miss = missCapture.result();
        assertNotNull(miss);
        assertFalse(miss.hatchChanged(second));
        var threads = factory.threadConfiguration();
        when(threads.scheduler().channels().size()).thenReturn(1);
        var coordinator = new FactorySearchCoordinator(threads, mock(FactorySearchCoordinator.Host.class));
        var field = FactorySearchCoordinator.class.getDeclaredField("missingInputs");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var waiting = (Map<String, RecipeInputMiss>) field.get(coordinator);
        waiting.put("main", miss);
        var retries = FactorySearchCoordinator.class.getDeclaredField("retries");
        retries.setAccessible(true);
        var waits = retries.get(coordinator);
        var defer = waits.getClass().getDeclaredMethod("deferVerified", String.class, long.class);
        defer.setAccessible(true);
        defer.invoke(waits, "main", 80L);
        assertEquals(80L, coordinator.nextSearchTick(1));
        var wakes = new AtomicInteger();
        coordinator.onScheduleChanged(wakes::incrementAndGet);
        try (var router = mockStatic(StructureChangeRouter.class)) {
            router.when(() -> StructureChangeRouter.resourceChanged(eq(level), any(ResourceHatchComponent.class))).thenAnswer(call -> {
                coordinator.wakeRetries(call.getArgument(1));
                return null;
            });
            assertEquals(50, second.fluids().fill(new FluidStack(Fluids.WATER, 50), FluidAction.EXECUTE));
            router.verify(() -> StructureChangeRouter.resourceChanged(level, second));
        }
        assertFalse(miss.hatchChanged(items));
        assertTrue(miss.hatchChanged(second));
        assertTrue(waiting.isEmpty());
        assertEquals(1L, coordinator.nextSearchTick(1));
        assertEquals(1, wakes.get());
    }

    @Test
    void run5KeepsLogicalGroupsAndRejectsRoleOrChannelReplacement() throws Exception {
        install(MIXED);
        assertTrue(host.inputGroup().configureInputGroup(7, 0));
        var ticket = capture().withInputGroup(7);
        var run = prepare(ticket, recipe(true, false)).run();
        var tag = run.save();
        assertEquals(5, tag.getInt("schema"));
        var ports = tag.getList("ports", Tag.TAG_COMPOUND);
        assertEquals(2, ports.size());
        assertEquals(7, ports.getCompound(0).getInt("input_group"));
        assertEquals(7, ports.getCompound(1).getInt("input_group"));
        var restored = FrozenRecipeRun.read(tag, registries);
        assertEquals(Map.of("line/feed/items", HatchKind.ITEM_INPUT, "line/feed/fluids", HatchKind.FLUID_INPUT), restored.logicalHatches());
        assertTrue(restored.matchesBindings(registration));
        assertTrue(restored.matchesBindings(registration.pattern));
        assertTrue(restored.matchesBindings(registration.pattern.definition));
        assertTrue(restored.matchesInputGroups(ticket));
        var changed = HatchBuilder.create("changed").channel("items", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
                .channel("fluids", HatchKind.FLUID_OUTPUT, HatchTier.FLUIDS.getFirst()).build();
        assertFalse(restored.matchesBindings(RecipeHatchStructure.create(factory, changed, "")));
        assertFalse(restored.matchesBindings(RecipeHatchStructure.create(factory, DUPLEX, "")));
        assertFalse(restored.matchesBindings(RecipeHatchStructure.create(factory, MIXED, "other")));
        assertTrue(host.inputGroup().configureInputGroup(8, 1));
        assertFalse(ticket.matchesLive());
        assertFalse(restored.matchesInputGroups(capture().withInputGroup(8)));
    }

    @Test
    void restoredRunRechecksLiveChannelsEvenWhenTheStructureRolesAreCached() throws Exception {
        install(MIXED);
        var run = FrozenRecipeRun.read(prepare(capture(), recipe(true, false)).run().save(), registries);
        assertTrue(run.matchesBindings(registration));
        assertThrows(IllegalArgumentException.class, () -> new RecipeHatchSnapshot("line/feed", host.getBlockPos(), host, level, "", 0, 1, null));
        host.channels.removeLast();
        assertFalse(run.matchesBindings(registration));
        assertTrue(RecipeExecutionTicket.capture(factory).isEmpty());
        var wrong = HatchBuilder.create("wrong").channel("items", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
                .channel("fluids", HatchKind.FLUID_OUTPUT, HatchTier.FLUIDS.getFirst()).build();
        host.channels.add(new ResourceHatchComponent(host, wrong.channels().getLast()));
        assertFalse(run.matchesBindings(registration));
        host.channels.set(1, second);
        assertTrue(run.matchesBindings(registration));
        assertTrue(run.matchesInputGroups(capture()));
    }

    @Test
    void singleRunKeepsLiteralPartIdAndOriginalNbtFields() throws Exception {
        install(HatchDefinition.single("single", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst()));
        var tag = prepare(capture(), recipe(false, false)).run().save();
        var entry = tag.getList("ports", Tag.TAG_COMPOUND).getCompound(0);
        assertEquals(Set.of("id", "kind", "input_group"), entry.getAllKeys());
        assertEquals("line/feed", entry.getString("id"));
        assertTrue(FrozenRecipeRun.read(tag, registries).matchesBindings(registration));
    }
}

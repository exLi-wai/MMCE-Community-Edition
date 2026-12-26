package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchChannel;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.factory.FactorySearchCoordinator;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.structure.RecipeHatchStructure;
import com.lw.modularmachine.machine.structure.StructureChangeRouter;
import com.lw.modularmachine.machine.structure.StructureService;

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
import java.util.List;
import java.util.Map;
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

    private RecipeExecutionTicket capture() {
        return RecipeExecutionTicket.capture(factory).orElseThrow();
    }

    private MachineRecipe recipe(boolean water, boolean output) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test","duration":1,"failure_action":"still","parallelized":true,
                 "inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":2}],
                 "fluid_inputs":%s,
                 "outputs":[{"stack":{"id":"minecraft:diamond"},"amount":3,"ignore_output_check":%s}]}
                """.formatted(water ? "[{\"id\":\"minecraft:water\",\"amount\":50}]" : "[]", !output));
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
        assertTrue(second.configuration().configureInputGroup(3, 0));
        var shared = capture();
        assertEquals(List.of("line/feed/first"), shared.hatches().stream().map(RecipeHatchSnapshot::logicalPartId).toList());
        PatternProductionService.discover(factory, level);
        var capture = shared.beginMissingFactoryInputs("main", mock(RecipeCatalog.class));
        assertNotNull(capture);
        capture.advance(100, Long.MAX_VALUE);
        var miss = capture.result();
        assertNotNull(miss);
        assertFalse(miss.hatchChanged(second));
        var grouped = shared.withInputGroup(3);
        assertEquals(2, grouped.hatches().size());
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
        assertTrue(second.configuration().configureInputGroup(7, 0));
        var ticket = capture().withInputGroup(7);
        var run = prepare(ticket, recipe(true, false)).run();
        var tag = run.save();
        assertEquals(5, tag.getInt("schema"));
        assertEquals(2, tag.getList("ports", Tag.TAG_COMPOUND).size());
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
        assertTrue(second.configuration().configureInputGroup(8, 1));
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

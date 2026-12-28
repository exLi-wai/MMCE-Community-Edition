package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.configuration.ConfigurationCardService;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.Change;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.ConfigurationResult;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfigurationData;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState.Reason;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.network.machine.FactoryStatusSync;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryAction;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadActionPayload;
import com.lw.modularmachine.registry.MachineDataComponents;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_factory_locks")
@PrefixGameTestTemplate(false)
public final class FactoryRecipeLockGameTests {

    private static final String BATCH = "factory_recipe_locks";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_factory_recipe_lock");
    private static final ResourceLocation OTHER = ResourceLocation.parse("mmcece:test_factory_parallel_paid");
    private static final ResourceLocation A = MACHINE.withSuffix("/a");
    private static final ResourceLocation B = MACHINE.withSuffix("/b");
    private static final ResourceLocation C = MACHINE.withSuffix("/c");
    private static final ResourceLocation FOREIGN = MACHINE.withSuffix("/foreign");
    private static final ResourceLocation MISSING = MACHINE.withSuffix("/missing");
    private static final RecipeExecutionOptions SINGLE = new RecipeExecutionOptions("", 1);

    private FactoryRecipeLockGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (!List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(","))
                .contains("mmcece_factory_locks")) {
            return;
        }
        event.add(recipe(A, MACHINE, Items.IRON_INGOT).executionOptions(SINGLE));
        event.add(recipe(B, MACHINE, Items.GOLD_INGOT));
        event.add(recipe(C, MACHINE, Items.COPPER_INGOT).executionOptions(new RecipeExecutionOptions("aux", 0)));
        event.add(recipe(FOREIGN, OTHER, Items.COAL));
        event.add(recipe(longId(256), MACHINE, Items.QUARTZ));
        event.add(recipe(longId(257), MACHINE, Items.AMETHYST_SHARD));
    }

    private static MachineRecipeBuilder recipe(ResourceLocation id, ResourceLocation machine, Item item) {
        return MachineRecipeBuilder.create(id, machine, 30).parallelized(false).itemInput(new ItemStack(item), 2L)
                .itemOutput(new ItemStack(Items.DIAMOND), 3L);
    }

    private static ResourceLocation longId(int length) {
        return MACHINE.withSuffix("/" + "x".repeat(length - MACHINE.toString().length() - 1));
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void manualEditsAndPastesShareStaticEligibility(GameTestHelper helper) {
        var rig = new Fixture(helper, 7);
        helper.startSequence().thenWaitUntil(rig::ready).thenExecute(() -> {
            rig.supply(Items.STICK);
            rig.edit("main", A);
            rig.edit("aux", B);
            rig.reject("main", B, ConfigurationResult.LOCKED_RECIPE_CORE_DISALLOWED);
            rig.reject("main", C, ConfigurationResult.LOCKED_RECIPE_CORE_DISALLOWED);
            rig.reject("main", FOREIGN, ConfigurationResult.LOCKED_RECIPE_WRONG_MACHINE);
            rig.reject("main", MISSING, ConfigurationResult.LOCKED_RECIPE_MISSING);
            var config = rig.factory().threadConfiguration();
            helper.assertValueEqual(config.addThread("spare", 0), ConfigurationResult.SUCCESS, "Add ordinary row");
            // This ordinary row has no allowlist, so only the recipe's thread_name can
            // reject it.
            rig.reject("spare", C, ConfigurationResult.LOCKED_RECIPE_WRONG_THREAD);
            rig.edit("aux", C);
            rig.edit("main", null);
            var valid = preset("main", A);
            helper.assertValueEqual(
                    config.pastePreset(OTHER, config.revision(), valid),
                    ConfigurationResult.INVALID,
                    "Wrong compatibility machine");
            helper.assertValueEqual(
                    config.pastePreset(MACHINE, config.revision(), valid),
                    ConfigurationResult.SUCCESS,
                    "Valid whole preset");
            helper.assertValueEqual(
                    config.pastePreset(MACHINE, config.revision(), valid),
                    ConfigurationResult.NO_CHANGE,
                    "Idempotent paste");
            rig.assertPreset(valid);
            rig.checkInput(Items.STICK, 3);
        }).thenSucceed();
    }

    private static FactoryThreadPreset preset(String last, ResourceLocation lock) {
        // An accepted first row would change every setting of aux. Preserve main for
        // the spare-row case.
        var first = new FactoryThreadPreset.Thread("aux", C, false, 7, 3);
        var invalidOrLast = new FactoryThreadPreset.Thread(last, lock, true, 1, 1);
        return new FactoryThreadPreset(
                last.equals("main") ? List.of(first, invalidOrLast) : List
                        .of(first, new FactoryThreadPreset.Thread("main", A, true, 0, 1), invalidOrLast));
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void playerCardValidatesEveryTargetRow(GameTestHelper helper) {
        var source = new Fixture(helper, 4);
        var target = new Fixture(helper, 11);
        helper.startSequence().thenWaitUntil(source::ready).thenWaitUntil(target::ready).thenExecute(() -> {
            source.edit("main", A);
            source.edit("aux", C);
            target.edit("aux", B);
            target.supply(Items.STICK);
            var original = target.saved();
            var player = source.player();
            try {
                for (var bad : List.of(B, C, FOREIGN, MISSING)) {
                    var card = new ItemStack(MachineRegistries.CONFIGURATION_CARD.get());
                    var data = ConfigurationSnapshot.of(new FactoryThreadConfigurationData(MACHINE, preset("main", bad)));
                    card.set(MachineDataComponents.CONFIGURATION_CARD.get(), data);
                    player.setItemInHand(InteractionHand.MAIN_HAND, card);
                    target.click(player, false);
                    helper.assertValueEqual(target.saved(), original, "Invalid card changed the target for " + bad);
                    helper.assertValueEqual(card.get(MachineDataComponents.CONFIGURATION_CARD.get()), data, "Card overwritten");
                }
                source.copyAndPaste(player, target);
                target.checkInput(Items.STICK, 3);
            } finally {
                source.release(player);
            }
        }).thenSucceed();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void occupiedRecipeMayBeLockedWithoutStartingAnotherRun(GameTestHelper helper) {
        var rig = new Fixture(helper, 7);
        helper.startSequence().thenWaitUntil(rig::ready).thenExecute(() -> {
            rig.edit("main", A);
            rig.enable("aux", false);
            rig.supply(Items.IRON_INGOT);
        }).thenWaitUntil(() -> rig.running("main", A)).thenExecute(() -> {
            var factory = rig.factory();
            var paid = factory.run("main").orElseThrow();
            rig.edit("aux", A);
            rig.enable("aux", true);
            helper.assertFalse(factory.recipeThreadAllowed("aux", A, SINGLE), "max_threads ignored for a new start");
            helper.assertTrue(factory.run("aux").isEmpty(), "Lock started a second run");
            helper.assertTrue(factory.run("main").orElseThrow() == paid, "Lock rewrote the paid run");
            var config = factory.threadConfiguration();
            helper.assertValueEqual(
                    config.updateResult("main", rig.row("main").revision(), Change.lockedRecipe(null)),
                    ConfigurationResult.BUSY,
                    "Paid row accepted an edit");
            helper.assertValueEqual(
                    config.pastePreset(MACHINE, config.revision(), preset("main", A)),
                    ConfigurationResult.BUSY,
                    "Busy factory accepted a card");
            rig.checkInput(Items.IRON_INGOT, 1);
        }).thenWaitUntil(rig::finished).thenExecute(() -> {
            helper.assertTrue(rig.factory().recipeThreadAllowed("aux", A, SINGLE), "Occupancy outlived the paid run");
            helper.assertValueEqual(rig.row("aux").lockedRecipe(), A, "Waiting lock lost");
            rig.checkInput(Items.IRON_INGOT, 1);
        }).thenSucceed();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void restoredInvalidLocksRemainVisibleAndUnlockable(GameTestHelper helper) {
        var rig = new Fixture(helper, 7);
        helper.startSequence().thenWaitUntil(rig::ready).thenExecute(() -> {
            var config = rig.factory().threadConfiguration();
            helper.assertValueEqual(config.addThread("spare", 0), ConfigurationResult.SUCCESS, "Add ordinary row");
            // Model saved intent whose recipes have since changed. Only the detached BE tag
            // is modified.
            var saved = rig.saved();
            var rows = saved.getList("threads", Tag.TAG_COMPOUND);
            for (int i = 0; i < rows.size(); i++) {
                var tag = rows.getCompound(i);
                var lock = switch (tag.getString("id")) {
                    case "main" -> B;
                    case "spare" -> C;
                    default -> MISSING;
                };
                tag.putString("locked_recipe", lock.toString());
            }
            rig.restore(saved);
            rig.supply(Items.IRON_INGOT);
        }).thenWaitUntil(() -> {
            rig.invalid("main", B, Reason.LOCKED_RECIPE_CORE_DISALLOWED);
            rig.invalid("spare", C, Reason.LOCKED_RECIPE_WRONG_THREAD);
            rig.invalid("aux", MISSING, Reason.LOCKED_RECIPE_MISSING);
        }).thenExecute(() -> {
            var level = helper.getLevel();
            var packet = new FactoryStatusSync.Sender().poll(rig.factory(), level.getGameTime(), level.registryAccess());
            var received = new FactoryStatusSync.Receiver();
            received.accept(packet, rig.pos, level.registryAccess());
            for (var id : List.of("main", "spare", "aux")) {
                var status = received.thread(id);
                helper.assertValueEqual(status.lockedRecipe(), rig.row(id).lockedRecipe(), "Unreported lock on " + id);
                helper.assertValueEqual(status.reason(), rig.row(id).reason().name(), "Unreported lock failure on " + id);
            }
            rig.checkInput(Items.IRON_INGOT, 3);
            helper.assertTrue(rig.factory().runState().view().isEmpty(), "Invalid lock fell back to a different recipe");
            rig.edit("main", null);
        }).thenWaitUntil(() -> rig.running("main", A)).thenWaitUntil(rig::finished).thenExecute(() -> {
            rig.checkInput(Items.IRON_INGOT, 1);
            for (var id : List.of("spare", "aux")) {
                rig.edit(id, null);
                helper.assertFalse(rig.row(id).reason().lockFailure(), "Unlock retained the diagnostic");
            }
        }).thenSucceed();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void recipeId256SurvivesCardAndProduction(GameTestHelper helper) {
        longLock(helper, 256, Items.QUARTZ);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void recipeId257SurvivesCardAndProduction(GameTestHelper helper) {
        longLock(helper, 257, Items.AMETHYST_SHARD);
    }

    private static void longLock(GameTestHelper helper, int length, Item ingredient) {
        var source = new Fixture(helper, 4);
        var target = new Fixture(helper, 11);
        var recipe = longId(length);
        helper.assertValueEqual(recipe.toString().length(), length, "Recipe ID length");
        helper.startSequence().thenWaitUntil(source::ready).thenWaitUntil(target::ready).thenExecute(() -> {
            source.edit("aux", recipe);
            source.restore(source.saved());
        }).thenWaitUntil(source::ready).thenExecute(() -> {
            helper.assertValueEqual(source.row("aux").lockedRecipe(), recipe, "Save lost long lock");
            var player = source.player();
            try {
                source.copyAndPaste(player, target);
            } finally {
                source.release(player);
            }
            helper.assertValueEqual(target.row("aux").lockedRecipe(), recipe, "Paste lost long lock");
            target.supply(ingredient);
        }).thenWaitUntil(() -> target.running("aux", recipe)).thenWaitUntil(target::finished).thenExecute(() -> {
            target.checkInput(ingredient, 1);
            helper.assertValueEqual(target.row("aux").lockedRecipe(), recipe, "Completion lost long lock");
        }).thenSucceed();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void menuReceiptsAreScopedToPlayerAndOpenSession(GameTestHelper helper) {
        var rig = new Fixture(helper, 7);
        helper.startSequence().thenWaitUntil(rig::ready).thenExecute(() -> {
            FactoryThreadActionPayload delayed;
            try (var first = new Viewer(rig, 1); var second = new Viewer(rig, 2)) {
                var lock = first.action(1, "main", FactoryAction.SET_LOCKED_RECIPE, A);
                var stale = second.action(1, "main", FactoryAction.SET_ENABLED, null);
                second.ignore(lock);
                first.expect(lock, ConfigurationResult.SUCCESS);
                helper.assertValueEqual(rig.row("main").lockedRecipe(), A, "Lock not installed");
                first.ignore(lock);
                second.expect(stale, ConfigurationResult.STALE);
                first.expect(first.action(2, "main", FactoryAction.SET_LOCKED_RECIPE, A), ConfigurationResult.NO_CHANGE);
                first.expect(
                        first.action(3, "main", FactoryAction.SET_LOCKED_RECIPE, B),
                        ConfigurationResult.LOCKED_RECIPE_CORE_DISALLOWED);
                first.expect(first.action(4, "missing", FactoryAction.SET_ENABLED, null), ConfigurationResult.THREAD_NOT_FOUND);
                second.expect(second.action(2, "main", FactoryAction.SET_ENABLED, null), ConfigurationResult.SUCCESS);
                helper.assertFalse(rig.row("main").enabled(), "Second player's disable not applied");
                first.expect(first.action(5, "aux", FactoryAction.SET_PARALLEL_LIMIT, null), ConfigurationResult.SUCCESS);
                helper.assertValueEqual(rig.row("aux").parallelIntent(), 3, "Parallel intent not applied");
                // Even a still-current expected revision cannot make an older sequence valid.
                first.ignore(first.action(2, "aux", FactoryAction.SET_ENABLED, null));
                delayed = first.action(6, "aux", FactoryAction.SET_ENABLED, null);
            }
            try (var reopened = new Viewer(rig, 1)) {
                helper.assertFalse(reopened.session.equals(delayed.request().session()), "Reopened menu reused session");
                reopened.ignore(delayed);
                reopened.expect(reopened.action(1, "aux", FactoryAction.SET_ENABLED, null), ConfigurationResult.SUCCESS);
                helper.assertFalse(rig.row("aux").enabled(), "Reopened menu rejected its own first edit");
            }
        }).thenSucceed();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void replacedThreadDoesNotAnswerWithNewIdentity(GameTestHelper helper) {
        var rig = new Fixture(helper, 7);
        helper.startSequence().thenWaitUntil(rig::ready).thenExecute(() -> {
            var config = rig.factory().threadConfiguration();
            helper.assertValueEqual(config.addThread("spare", 0), ConfigurationResult.SUCCESS, "Add old row");
            try (var viewer = new Viewer(rig, 1)) {
                var edit = viewer.action(1, "spare", FactoryAction.SET_ENABLED, null);
                helper.assertValueEqual(config.removeThread("spare"), ConfigurationResult.SUCCESS, "Remove old row");
                helper.assertValueEqual(config.addThread("spare", 0), ConfigurationResult.SUCCESS, "Add new row");
                var response = viewer.menu.handleAction(viewer.player, edit);
                helper.assertTrue(
                        response != null && response.result() == ConfigurationResult.STALE && response.thread() == null && response.request().equals(edit.request()),
                        "Retired request leaked a new row");
                helper.assertTrue(rig.row("spare").enabled(), "Retired request applied to replacement");
            }
        }).thenSucceed();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void busyMenuReceiptsPreserveThePaidRun(GameTestHelper helper) {
        var rig = new Fixture(helper, 7);
        helper.startSequence().thenWaitUntil(rig::ready).thenExecute(() -> {
            rig.edit("main", A);
            rig.enable("aux", false);
            rig.supply(Items.IRON_INGOT);
        }).thenWaitUntil(() -> rig.running("main", A)).thenExecute(() -> {
            var paid = rig.factory().run("main").orElseThrow();
            try (var viewer = new Viewer(rig, 1)) {
                viewer.expect(viewer.action(1, "main", FactoryAction.SET_LOCKED_RECIPE, null), ConfigurationResult.BUSY);
                viewer.expect(viewer.action(2, "main", FactoryAction.SET_PARALLEL_LIMIT, null), ConfigurationResult.BUSY);
                helper.assertTrue(rig.factory().run("main").orElseThrow() == paid, "Busy edit replaced the paid batch");
                var request = viewer.action(3, "main", FactoryAction.SET_ENABLED, null);
                viewer.player.setPos(rig.pos.getX() + 20, rig.pos.getY(), rig.pos.getZ());
                viewer.ignore(request);
            }
        }).thenWaitUntil(rig::finished).thenExecute(() -> rig.checkInput(Items.IRON_INGOT, 1)).thenSucceed();
    }

    private static final class Viewer implements AutoCloseable {

        private final Fixture rig;
        private final FakePlayer player;
        private final FactoryControllerMenu menu;
        private final UUID session;

        private Viewer(Fixture rig, int index) {
            this.rig = rig;
            player = FakePlayerFactory
                    .get(rig.level, new GameProfile(new UUID(0xFA06 + index, rig.pos.asLong()), "lock_menu_" + index));
            player.setGameMode(GameType.SURVIVAL);
            player.setPos(rig.pos.getX() + 0.5, rig.pos.getY() - 1, rig.pos.getZ() - 2);
            // FakePlayer.openMenu is a no-op. Use the same container id for both viewers
            // and after reopening.
            menu = (FactoryControllerMenu) rig.factory().createMenu(9, player.getInventory(), player);
            player.containerMenu = menu;
            var data = new RegistryFriendlyByteBuf(Unpooled.buffer(), rig.level.registryAccess());
            try {
                rig.factory().writeClientSideData(menu, data);
                data.writeBlockPos(rig.pos);
                rig.helper.assertValueEqual(data.readVarInt(), 1, "Factory opening version");
                session = data.readUUID();
                rig.helper.assertValueEqual(data.readBlockPos(), rig.pos, "Factory opening position");
                rig.helper.assertFalse(data.isReadable(), "Trailing factory opening data");
            } finally {
                data.release();
            }
            menu.broadcastChanges();
        }

        private FactoryThreadActionPayload action(long sequence, String id, FactoryAction action, ResourceLocation lock) {
            var row = rig.row(id);
            var request = new MachinePayloads.FactoryActionRequest(
                    menu.containerId,
                    session,
                    1,
                    rig.pos,
                    MACHINE,
                    id,
                    sequence,
                    row == null ? 0 : row.revision(),
                    action);
            return new FactoryThreadActionPayload(
                    MachinePayloads.FACTORY_STATUS_VERSION,
                    request,
                    lock,
                    false,
                    3,
                    row == null ? 0 : row.upgradeRevision());
        }

        private void expect(FactoryThreadActionPayload payload, ConfigurationResult expected) {
            var before = rig.saved();
            var result = menu.handleAction(player, payload);
            rig.helper.assertTrue(
                    result != null && result.request().equals(payload.request()) && result.throughSequence() == 1,
                    "Receipt missing or unrelated to the initial page and request");
            rig.helper.assertValueEqual(result.result(), expected, "Unexpected menu receipt");
            if (expected != ConfigurationResult.SUCCESS) {
                rig.helper.assertValueEqual(rig.saved(), before, "Unapplied edit changed factory state");
            }
            var current = rig.row(payload.request().threadId());
            var row = result.thread();
            rig.helper.assertTrue(
                    current == null ? row == null : row != null && row.revision() == current.revision() && Objects.equals(row.lockedRecipe(), current.lockedRecipe()) && row.enabled() == current.enabled() && row.parallelIntent() == current.parallelIntent(),
                    "Receipt diverged from live server row");
        }

        private void ignore(FactoryThreadActionPayload payload) {
            var before = rig.saved();
            rig.helper.assertTrue(menu.handleAction(player, payload) == null, "Inactive session or old sequence replied");
            rig.helper.assertValueEqual(rig.saved(), before, "Inactive session or old sequence applied");
        }

        @Override
        public void close() {
            player.closeContainer();
        }
    }

    private static final class Fixture {

        private final GameTestHelper helper;
        private final ServerLevel level;
        private final BlockPos pos;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;

        private Fixture(GameTestHelper helper, int x) {
            this.helper = helper;
            level = helper.getLevel();
            pos = helper.absolutePos(new BlockPos(x, 5, 7));
            input = hatch(pos.south().west(), "item_input_bus_normal");
            output = hatch(pos.south().east(), "item_output_bus_normal");
            level.setBlockAndUpdate(pos.south().above(), Blocks.CHISELED_DEEPSLATE.defaultBlockState());
            level.setBlockAndUpdate(pos, MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState());
            factory().bindMachine(MACHINE);
        }

        private MachineHatchBlockEntity hatch(BlockPos position, String type) {
            level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(type).get().defaultBlockState());
            return (MachineHatchBlockEntity) level.getBlockEntity(position);
        }

        private FactoryControllerBlockEntity factory() {
            return (FactoryControllerBlockEntity) level.getBlockEntity(pos);
        }

        private FactoryThreadState row(String id) {
            return factory().scheduler().channel(id);
        }

        private void ready() {
            helper.assertTrue(
                    factory().canCommitStructure() && factory().machineId().equals(MACHINE) && row("main") != null && row("aux") != null && factory().upgrades().valid(),
                    "Await factory at " + pos);
        }

        private CompoundTag saved() {
            return factory().saveWithoutMetadata(level.registryAccess());
        }

        private void restore(CompoundTag saved) {
            var before = factory();
            var state = before.getBlockState();
            level.removeBlock(pos, false);
            level.setBlockAndUpdate(pos, state);
            helper.assertTrue(before != factory(), "Expected fresh factory");
            factory().loadWithComponents(saved, level.registryAccess());
            helper.assertTrue(factory().persistentStateValid(), "Rejected saved factory");
        }

        private void edit(String id, ResourceLocation lock) {
            var config = factory().threadConfiguration();
            var before = row(id);
            long revision = config.revision();
            helper.assertValueEqual(
                    config.updateResult(id, before.revision(), Change.lockedRecipe(lock)),
                    ConfigurationResult.SUCCESS,
                    "Lock edit on " + id);
            helper.assertTrue(
                    Objects.equals(row(id).lockedRecipe(), lock) && row(id).revision() > before.revision() && config.revision() > revision,
                    "Lock intent or revision did not change on " + id);
        }

        private void reject(String id, ResourceLocation lock, ConfigurationResult expected) {
            var config = factory().threadConfiguration();
            var original = saved();
            var scheduler = factory().scheduler();
            long generation = config.directoryGeneration();
            helper.assertValueEqual(
                    config.updateResult(id, row(id).revision(), Change.lockedRecipe(lock)),
                    expected,
                    "Manual lock " + lock + " on " + id);
            helper.assertValueEqual(saved(), original, "Rejected manual change altered saved state");
            helper.assertValueEqual(
                    config.pastePreset(MACHINE, config.revision(), preset(id, lock)),
                    expected,
                    "Card lock " + lock + " on " + id);
            helper.assertValueEqual(saved(), original, "Partial paste for " + lock);
            helper.assertTrue(
                    factory().scheduler() == scheduler && config.directoryGeneration() == generation,
                    "Rejected lock replaced the scheduler or menu generation");
            checkInput(Items.STICK, 3);
        }

        private void enable(String id, boolean value) {
            helper.assertTrue(
                    factory().threadConfiguration().update(id, row(id).revision(), Change.enabled(value)),
                    "Change enabled on " + id);
        }

        private void invalid(String id, ResourceLocation lock, Reason expected) {
            var row = row(id);
            helper.assertTrue(
                    row != null && row.state() == FactoryThreadState.State.INVALID && row.reason() == expected && lock.equals(row.lockedRecipe()),
                    "Await " + expected + " on " + id);
        }

        private void assertPreset(FactoryThreadPreset expected) {
            helper.assertValueEqual(factory().threadConfiguration().copyPreset().orElseThrow(), expected, "Pasted intent");
        }

        private FakePlayer player() {
            var player = FakePlayerFactory.get(level, new GameProfile(new UUID(0xFA04, pos.asLong()), "factory_locks"));
            player.setGameMode(GameType.SURVIVAL);
            return player;
        }

        private void release(FakePlayer player) {
            ConfigurationCardService.clear(player, InteractionHand.MAIN_HAND);
            player.setShiftKeyDown(false);
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }

        private void click(FakePlayer player, boolean copy) {
            player.setPos(pos.getX() + 0.5, pos.getY() - 1, pos.getZ() - 2);
            player.setShiftKeyDown(copy);
            var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0, -0.5), Direction.NORTH, pos, false);
            var result = player.gameMode.useItemOn(player, level, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
            helper.assertTrue(result.consumesAction(), "Card interaction not handled at " + pos);
        }

        private void copyAndPaste(FakePlayer player, Fixture target) {
            var expected = factory().threadConfiguration().copyPreset().orElseThrow();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(MachineRegistries.CONFIGURATION_CARD.get()));
            click(player, true);
            var registries = level.registryAccess();
            var stack = ItemStack.parse(registries, player.getMainHandItem().save(registries)).orElseThrow();
            var copied = stack.get(MachineDataComponents.CONFIGURATION_CARD.get());
            helper.assertTrue(copied.find(FactoryThreadConfigurationData.TYPE).orElseThrow().preset().equals(expected), "Card lost saved intent");
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            target.click(player, false);
            target.assertPreset(expected);
        }

        private void supply(Item item) {
            input.resources().inventory().setStackInSlot(0, new ItemStack(item, 3));
        }

        private void checkInput(Item item, int count) {
            var stack = input.resources().inventory().getStackInSlot(0);
            helper.assertTrue(stack.is(item) && stack.getCount() == count, "Unexpected input balance for " + item);
        }

        private void running(String id, ResourceLocation recipe) {
            helper.assertTrue(
                    factory().run(id).filter(run -> run.recipeId().equals(recipe)).isPresent(),
                    "Await paid " + recipe + " on " + id);
        }

        private void finished() {
            var result = output.resources().inventory().getStackInSlot(0);
            helper.assertTrue(
                    factory().runState().view().isEmpty() && result.is(Items.DIAMOND) && result.getCount() == 3,
                    "Await one completed batch");
        }
    }
}

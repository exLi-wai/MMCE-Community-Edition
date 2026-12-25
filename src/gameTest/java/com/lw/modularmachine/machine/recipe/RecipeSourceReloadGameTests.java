package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterContext;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.adapter.builtin.SmeltingRecipeAdapter;
import com.lw.modularmachine.machine.recipe.execution.AtomicRecipeStarter;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import org.apache.commons.io.FileUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Real four-source reloads run in their own batch, away from other publication
 * tests.
 */
@GameTestHolder("mmcece_i1_source_reload")
@PrefixGameTestTemplate(false)
public final class RecipeSourceReloadGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_source_roundtrip");
    private static final ResourceLocation TAG = ResourceLocation.parse("mmcece_test:source_roundtrip_members");

    private RecipeSourceReloadGameTests() {}

    @GameTest(template = "empty16", batch = "four_source_real_reload", timeoutTicks = 1600)
    public static void fourSourcesReloadTogetherWithoutReauthorizingOldPlansOrRepayingPaidRuns(GameTestHelper helper) {
        helper.assertTrue(
                Boolean.getBoolean("mmcece.test.sourceRoundtrip"),
                "Use the dedicated source-roundtrip init and its actual KubeJS script");
        var check = new ReloadCheck(helper);
        try {
            check.prepare();
            check.successfulReload();
        } catch (IOException | RuntimeException | AssertionError failure) {
            ModularMachine.LOGGER.error("Four-source reload setup failed during {}", check.phase, failure);
            check.restore("Four-source reload setup failed during " + check.phase + ": " + failure);
        }
    }

    private static final class ReloadCheck {

        private final GameTestHelper helper;
        private final List<String> originalPacks;
        private final List<ResourceLocation> sources;
        private final List<MachineControllerBlockEntity> controllers = new ArrayList<>();
        private final List<FrozenRecipeRun> paid = new ArrayList<>();
        private final List<CompoundTag> frozenDefinitions = new ArrayList<>();
        private final List<RecipeSearch> searches = new ArrayList<>();
        private final List<RecipeStartPlan> oldPlans = new ArrayList<>();
        private final List<Path> temporaryPacks = new ArrayList<>();
        private RecipeCatalog oldCatalog;
        private boolean restoring;
        private String phase = "initial setup";

        private ReloadCheck(GameTestHelper helper) {
            this.helper = helper;
            var server = helper.getLevel().getServer();
            originalPacks = List.copyOf(server.getPackRepository().getSelectedIds());
            var adapter = new RecipeAdapterImport(
                    "source_roundtrip",
                    SmeltingRecipeAdapter.ID,
                    List.of(ResourceLocation.parse("mmcece:i1_source_smelting")),
                    false,
                    100,
                    0,
                    0);
            var imported = new RecipeAdapterContext(MACHINE, adapter, helper.getLevel().registryAccess(), List.of())
                    .importedId(ResourceLocation.parse("mmcece:i1_source_smelting"), "");
            sources = List.of(
                    ResourceLocation.parse("mmcece:mmcece/test_source_roundtrip_native"),
                    ResourceLocation.parse("mmcece_test:source_roundtrip_java"),
                    ResourceLocation.parse("kubejs:source_roundtrip"),
                    imported);
        }

        private void prepare() {
            for (int index = 0; index < 8; index++) {
                phase = "building controller " + index + " for " + sources.get(index % 4);
                var controller = build(helper, index);
                controllers.add(controller);
                phase = "capturing controller " + index + " at " + controller.getBlockPos() + " for " + sources.get(index % 4);
                var catalog = catalog(controller);
                if (oldCatalog == null) {
                    oldCatalog = catalog;
                }
                helper.assertTrue(
                        catalog == oldCatalog && catalog.recipes().size() == 4,
                        "The old publication must contain all four sources in one shared catalog");
                int source = index % 4;
                phase = "selecting controller " + index + " at " + controller.getBlockPos() + " for " + sources.get(source);
                fillInput(controller, source, false);
                var plan = select(controller, catalog, sources.get(source));
                helper.assertTrue(plan.validateForStart(), "Old four-source plan was never valid");
                if (index < 4) {
                    phase = "paying controller " + index + " at " + controller.getBlockPos() + " for " + sources.get(source);
                    start(controller, plan);
                } else {
                    oldPlans.add(plan);
                    // Prevent the normal controller ticker from starting this unpaid plan
                    // while the asynchronous reload runs. Catalog authority is asserted
                    // independently below, so inventory revision is not its substitute.
                    clearInput(controller);
                }
            }
        }

        private void successfulReload() throws IOException {
            phase = "creating successful tag pack";
            var pack = createPack("mmcece-four-source-success-", "minecraft:copper_ingot");
            var selected = new ArrayList<>(originalPacks);
            selected.add("file/" + pack.getFileName());
            reload(selected, failure -> {
                if (failure != null) {
                    restore("Valid four-source tag reload failed: " + failure);
                    return;
                }
                try {
                    phase = "checking successful tag publication";
                    helper.assertTrue(!oldCatalog.isCurrent(), "A successful tag generation kept the old catalog authorized");
                    for (var plan : oldPlans) {
                        helper.assertTrue(
                                !plan.catalog().isCurrent() && !plan.validateForStart() && plan.start(32) == AtomicRecipeStarter.Result.STALE,
                                "A successful generation reauthorized an old unpaid plan");
                    }
                    assertPaid();
                    RecipeCatalog fresh = null;
                    for (int index = 4; index < 8; index++) {
                        phase = "paying reloaded source " + sources.get(index % 4) + " on controller " + index;
                        var controller = controllers.get(index);
                        var current = catalog(controller);
                        if (fresh == null) {
                            fresh = current;
                        }
                        helper.assertTrue(
                                current == fresh && current != oldCatalog && current.isCurrent(),
                                "The successful reload split or reused four-source publication authority");
                        assertPublished(current, sources.get(index % 4), List.of(ResourceLocation.parse("minecraft:copper_ingot")));
                        fillInput(controller, index % 4, true);
                        start(controller, select(controller, current, sources.get(index % 4)));
                    }
                    reloadWithRejectedRecipe(selected, fresh);
                } catch (IOException | RuntimeException | AssertionError error) {
                    ModularMachine.LOGGER.error("Four-source successful reload failed during {}", phase, error);
                    restore("Successful four-source reload assertion failed: " + error);
                }
            });
        }

        private void reloadWithRejectedRecipe(List<String> goodPacks, RecipeCatalog previousCatalog) throws IOException {
            phase = "creating a tag pack with one invalid Java declaration";
            var server = helper.getLevel().getServer();
            var manager = server.getRecipeManager();
            var rejected = ResourceLocation.parse("mmcece:mmcece/test_rejected_generation");
            var pack = createPack("mmcece-four-source-partial-", "minecraft:quartz");
            MachineRecipeFixtures.rejectMachine = "missing_four_source_reload_machine";
            var selected = new ArrayList<>(goodPacks);
            selected.add("file/" + pack.getFileName());
            reload(selected, failure -> {
                try {
                    MachineRecipeFixtures.rejectMachine = null;
                    phase = "checking partial four-source publication";
                    helper.assertTrue(failure == null, "One bad Java declaration failed the whole reload: " + failure);
                    var fresh = catalog(controllers.getFirst());
                    helper.assertTrue(
                            server.getRecipeManager() != manager && fresh.isCurrent() && !previousCatalog.isCurrent(),
                            "The usable subset did not replace the previous generation");
                    helper.assertTrue(
                            server.getRecipeManager().byKey(rejected).isEmpty() && MachineRecipeService.definition(server, rejected).isEmpty(),
                            "Unknown machine recipe survived");
                    for (var id : sources) {
                        assertPublished(fresh, id, List.of(ResourceLocation.parse("minecraft:quartz")));
                    }
                    for (var controller : controllers) {
                        helper.assertTrue(catalog(controller) == fresh, "Partial reload split the shared four-source catalog");
                    }
                    assertPaid();
                    restore(null);
                } catch (RuntimeException | AssertionError error) {
                    ModularMachine.LOGGER.error("Four-source partial reload failed during {}", phase, error);
                    restore("Four-source partial reload assertion failed: " + error);
                }
            });
        }

        private Path createPack(String prefix, String member) throws IOException {
            var server = helper.getLevel().getServer();
            var pack = Files.createTempDirectory(server.getWorldPath(LevelResource.DATAPACK_DIR), prefix);
            temporaryPacks.add(pack);
            int format = SharedConstants.getCurrentVersion().getPackVersion(PackType.SERVER_DATA);
            Files.writeString(
                    pack.resolve("pack.mcmeta"),
                    "{\"pack\":{\"pack_format\":" + format + ",\"description\":\"Four-source real reload fixture\"}}");
            var tags = Files.createDirectories(pack.resolve("data/mmcece_test/tags/item"));
            Files.writeString(
                    tags.resolve("source_roundtrip_members.json"),
                    "{\"replace\":true,\"values\":[\"" + member + "\"]}");
            return pack;
        }

        private void reload(List<String> selected, Consumer<Throwable> completion) {
            var server = helper.getLevel().getServer();
            server.getPackRepository().reload();
            var future = server.reloadResources(selected);
            Runnable[] poll = new Runnable[1];
            int[] visits = { 0 };
            poll[0] = () -> {
                if (!future.isDone()) {
                    if (++visits[0] >= 250) {
                        completion.accept(
                                new IllegalStateException("Four-source reload did not complete within 250 test ticks during " + phase));
                    } else {
                        helper.runAfterDelay(1, poll[0]);
                    }
                    return;
                }
                Throwable failure = null;
                try {
                    future.join();
                } catch (RuntimeException rejected) {
                    failure = rejected;
                }
                completion.accept(failure);
            };
            helper.runAfterDelay(1, poll[0]);
        }

        private void assertPublished(RecipeCatalog catalog, ResourceLocation id, List<ResourceLocation> members) {
            var server = helper.getLevel().getServer();
            var published = MachineRecipeService.definition(server, id)
                    .orElseThrow(() -> new IllegalStateException("Missing published reload source: " + id));
            helper.assertTrue(
                    catalog.definition(id.toString()).sameDefinition(published) && server.getRecipeManager().byKey(id)
                            .orElseThrow(() -> new IllegalStateException("Missing installed reload source: " + id))
                            .value() == published,
                    "Four-source catalog and actual installed manager differ for " + id);
            var matcher = published.inputs().isEmpty() ? published.ingredientArrays().inputs().getFirst().alternatives()
                    .getFirst().itemMatcher() :
                    published.inputs().getFirst().matcher()
                            .orElseThrow(() -> new IllegalStateException("Reload source input lost matcher: " + id));
            helper.assertTrue(
                    matcher instanceof ItemInputMatcher.Tag tag && tag.id().equals(TAG) && tag.members().equals(members),
                    "Source " + id + " did not publish precisely this reload's tag members");
        }

        private RecipeStartPlan select(MachineControllerBlockEntity controller, RecipeCatalog catalog, ResourceLocation id) {
            var search = RecipeSearch.begin(controller, catalog, Set.of(id.toString())).orElseThrow(
                    () -> new IllegalStateException("Cannot capture reload source " + id + " at " + controller.getBlockPos()));
            searches.add(search);
            var result = search.advance(0);
            helper.assertTrue(
                    result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED,
                    "Zero budget completed a four-source reload search");
            for (int visit = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 8192; visit++) {
                result = search.advance(1);
                helper.assertTrue(result.workUsed() <= 1, "Four-source reload search exceeded its owner work slice");
            }
            helper.assertTrue(
                    result.status() == RecipePlanner.Status.SELECTED,
                    "Four-source reload search failed for " + id + ": " + result.status());
            return result.plan().orElseThrow(() -> new IllegalStateException("Selected source has no plan: " + id));
        }

        private void start(MachineControllerBlockEntity controller, RecipeStartPlan plan) {
            var result = AtomicRecipeStarter.Result.BUSY;
            for (int visit = 0; result == AtomicRecipeStarter.Result.BUSY && visit < 1024; visit++) {
                result = plan.start(32);
            }
            helper.assertTrue(
                    result == AtomicRecipeStarter.Result.STARTED,
                    "A real source failed payment before the reload: " + result);
            helper.assertTrue(
                    input(controller).resources().inventory().getStackInSlot(0).isEmpty() && input(controller).resources().inventory().getStackInSlot(1).isEmpty() && plan.start(32) == AtomicRecipeStarter.Result.ALREADY_RUNNING,
                    "A source did not pay exactly once");
            var run = controller.runningRecipe()
                    .orElseThrow(() -> new IllegalStateException("Committed reload source lost run: " + plan.recipe().id()));
            paid.add(run);
            frozenDefinitions.add(run.definition());
            var output = hatch(controller, 1);
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.COBBLESTONE, 64));
            }
        }

        private void assertPaid() {
            for (int index = 0; index < paid.size(); index++) {
                var controller = controllers.get(index);
                var before = paid.get(index);
                var current = controller.runningRecipe().orElseThrow(
                        () -> new IllegalStateException(
                                "Reload lost frozen paid run " + before.recipeId() + " at " + controller.getBlockPos()));
                helper.assertTrue(
                        current.runId().equals(before.runId()) && current.recipeId().equals(before.recipeId()) && current.randomSeed() == before.randomSeed() && current.definition().equals(frozenDefinitions.get(index)) && input(controller).resources().inventory().getStackInSlot(0).isEmpty() && input(controller).resources().inventory().getStackInSlot(1).isEmpty(),
                        "Reload changed or repaid a frozen four-source run " + index);
            }
        }

        private RecipeCatalog catalog(MachineControllerBlockEntity controller) {
            for (int visit = 0; visit < 200; visit++) {
                StructureService.advance(helper.getLevel(), 512, 32, 50_000_000L);
                if (RecipeExecutionTicket.capture(controller).isPresent()) {
                    var catalog = MachineRecipeService.catalogFor(controller);
                    if (catalog.isPresent()) {
                        return catalog.orElseThrow();
                    }
                }
            }
            throw new IllegalStateException("The reload integration structure/catalog did not become ready");
        }

        private void fillInput(MachineControllerBlockEntity controller, int source, boolean copper) {
            var input = input(controller).resources().inventory();
            input.setStackInSlot(0, new ItemStack(copper ? Items.COPPER_INGOT : Items.GOLD_INGOT));
            if (source != 3) {
                input.setStackInSlot(1, new ItemStack(copper ? Items.COPPER_INGOT : Items.IRON_INGOT));
            }
        }

        private void clearInput(MachineControllerBlockEntity controller) {
            var input = input(controller).resources().inventory();
            for (int slot = 0; slot < input.getSlots(); slot++) {
                input.setStackInSlot(slot, ItemStack.EMPTY);
            }
        }

        private void restore(String result) {
            if (restoring) {
                return;
            }
            restoring = true;
            searches.forEach(RecipeSearch::close);
            if (temporaryPacks.isEmpty()) {
                helper.fail(result == null ? "Four-source setup ended without installing a temporary pack" : result);
                return;
            }
            try {
                for (var pack : temporaryPacks) {
                    FileUtils.deleteDirectory(pack.toFile());
                }
                reload(originalPacks, failure -> {
                    if (failure != null) {
                        helper.fail("Four-source cleanup reload failed: " + failure + "; original assertion=" + result);
                    } else if (result != null) {
                        helper.fail(result);
                    } else {
                        try {
                            assertPaid();
                            helper.succeed();
                        } catch (RuntimeException | AssertionError error) {
                            ModularMachine.LOGGER.error("Four-source cleanup paid-run assertion failed", error);
                            helper.fail("Restoring original packs changed a paid run: " + error);
                        }
                    }
                });
            } catch (IOException | RuntimeException error) {
                ModularMachine.LOGGER.error("Four-source cleanup failed; original assertion={}", result, error);
                helper.fail("Four-source cleanup failed: " + error + "; original assertion=" + result);
            }
        }
    }

    private static MachineControllerBlockEntity build(GameTestHelper helper, int index) {
        var level = helper.getLevel();
        var position = helper
                .absolutePos(new BlockPos(index % 2 == 0 ? 4 : 11, index < 4 ? 4 : 10, index % 4 < 2 ? 4 : 11));
        level.setBlockAndUpdate(
                position,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(
                position.offset(-1, 0, 1),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                position.offset(1, 0, 1),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        var controller = (MachineControllerBlockEntity) level.getBlockEntity(position);
        controller.bindMachine(MACHINE);
        return controller;
    }

    private static MachineHatchBlockEntity input(MachineControllerBlockEntity controller) {
        return hatch(controller, -1);
    }

    private static MachineHatchBlockEntity hatch(MachineControllerBlockEntity controller, int x) {
        return (MachineHatchBlockEntity) controller.getLevel().getBlockEntity(controller.getBlockPos().offset(x, 0, 1));
    }
}

package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterContext;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.adapter.builtin.SmeltingRecipeAdapter;
import com.lw.modularmachine.machine.recipe.execution.AtomicRecipeStarter;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import io.netty.buffer.Unpooled;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * One real published generation carries fixture, Java, KubeJS and imported
 * sources.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_i1_source_roundtrip")
@PrefixGameTestTemplate(false)
public final class RecipeSourceRoundTripGameTests {

    private static final String NAMESPACE = "mmcece_i1_source_roundtrip";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_source_roundtrip");
    private static final ResourceLocation TAG_ID = ResourceLocation.parse("mmcece_test:source_roundtrip_members");
    private static final ResourceLocation JAVA_RECIPE = ResourceLocation.parse("mmcece_test:source_roundtrip_java");

    private RecipeSourceRoundTripGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).stream()
                .anyMatch(namespace -> namespace.equals(NAMESPACE) || namespace.equals("mmcece_i1_source_reload"))) {
            event.add(
                    MachineRecipeBuilder.create(JAVA_RECIPE, MACHINE, 100).parallelized(false)
                            .itemInput(new ItemInputMatcher.Tag(TAG_ID), 2).setInputAllocation(ItemAllocationMode.MIXED)
                            .itemOutput(new ItemStack(Items.DIAMOND), 1));
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void allFourPublishedSourcesReachPhysicalPaymentAndPaidRunRoundTrip(GameTestHelper helper) {
        helper.assertTrue(
                Boolean.getBoolean("mmcece.test.sourceRoundtrip"),
                "Run this source integration with its dedicated real KubeJS script");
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
        var sources = List.of(
                ResourceLocation.parse("mmcece:mmcece/test_source_roundtrip_native"),
                JAVA_RECIPE,
                ResourceLocation.parse("kubejs:source_roundtrip"),
                imported);
        RecipeCatalog shared = null;
        for (int index = 0; index < sources.size(); index++) {
            var controller = build(helper, index);
            var catalog = MachineRecipeService.catalogFor(controller).orElseThrow();
            if (shared == null) {
                shared = catalog;
                helper.assertTrue(
                        catalog.recipes().size() == 4,
                        "The same published catalog must include exactly all four source declarations");
            } else {
                helper.assertTrue(
                        catalog == shared && shared.isCurrent(),
                        "Reading another source rebuilt or revoked an unchanged publication");
            }
            try {
                payAndRestore(helper, controller, catalog, sources.get(index), index == 3 ? 1 : 2);
            } catch (RuntimeException failed) {
                throw new IllegalStateException(
                        "Source " + sources.get(index) + ": " + failed.getMessage() + " at " + Arrays.stream(failed.getStackTrace())
                                .filter(frame -> frame.getClassName().startsWith("com.lw.modularmachine")).findFirst()
                                .orElse(failed.getStackTrace()[0]),
                        failed);
            }
        }
        helper.succeed();
    }

    private static void payAndRestore(GameTestHelper helper, MachineControllerBlockEntity controller, RecipeCatalog catalog, ResourceLocation id, int amount) {
        var registries = helper.getLevel().registryAccess();
        var definition = catalog.definition(id.toString());
        var published = MachineRecipeService.definition(helper.getLevel().getServer(), id)
                .orElseThrow(() -> new IllegalStateException("Missing published source definition"));
        // Unchanged compiled candidates and their immutable catalog definitions may
        // be reused across publications; the installed manager uses this Prepared.
        helper.assertTrue(
                definition != null && published.sameDefinition(definition),
                "Source " + id + " differs from its actual published definition");
        helper.assertTrue(
                helper.getLevel().getRecipeManager().byKey(id)
                        .orElseThrow(() -> new IllegalStateException("Missing installed source holder")).value() == published,
                "Source " + id + " was indexed without installing its real manager holder");
        var matcher = definition.inputs().isEmpty() ? definition.ingredientArrays().inputs().getFirst().alternatives()
                .getFirst().itemMatcher() :
                definition.inputs().getFirst().matcher()
                        .orElseThrow(() -> new IllegalStateException("Published input lost its symbolic matcher"));
        helper.assertTrue(
                matcher instanceof ItemInputMatcher.Tag tag && tag.id().equals(TAG_ID) && tag.members().equals(
                        List.of(
                                ResourceLocation.parse("minecraft:gold_ingot"),
                                ResourceLocation.parse("minecraft:iron_ingot"))),
                "Source " + id + " did not retain this generation's complete authoritative tag members");
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            MachineRecipe.STREAM_CODEC.encode(buffer, definition);
            helper.assertTrue(
                    definition.sameDefinition(MachineRecipe.STREAM_CODEC.decode(buffer)) && buffer.readableBytes() == 0,
                    "Source " + id + " changed its matcher during the wire22 round trip");
        } finally {
            buffer.release();
        }
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(controller.getBlockPos().offset(-1, 0, 1));
        var namedGold = new ItemStack(Items.GOLD_INGOT);
        namedGold.set(DataComponents.CUSTOM_NAME, Component.literal("actual source component " + id));
        input.resources().inventory().setStackInSlot(0, namedGold);
        if (amount == 2) {
            input.resources().inventory().setStackInSlot(1, new ItemStack(Items.IRON_INGOT));
        }
        var search = RecipeSearch.begin(controller, catalog, Set.of(id.toString()))
                .orElseThrow(() -> new IllegalStateException("Published source search could not capture a current ticket"));
        var found = search.advance(0);
        helper.assertTrue(
                found.status() == RecipePlanner.Status.BUDGET_EXHAUSTED,
                "Zero work completed the published source search");
        for (int visit = 0; found.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 8192; visit++) {
            found = search.advance(1);
            helper.assertTrue(
                    found.workUsed() <= 1 && input.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "Source search exceeded its budget or paid stock before commit");
        }
        helper.assertTrue(
                found.status() == RecipePlanner.Status.SELECTED,
                "Published source " + id + " failed its actual tag search: " + found.status());
        var plan = found.plan().orElseThrow();
        var started = AtomicRecipeStarter.Result.BUSY;
        for (int visit = 0; started == AtomicRecipeStarter.Result.BUSY && visit < 1024; visit++) {
            started = plan.start(32);
        }
        helper.assertTrue(
                started == AtomicRecipeStarter.Result.STARTED && input.resources().inventory().getStackInSlot(0).isEmpty() && input.resources().inventory().getStackInSlot(1).isEmpty(),
                "Published source " + id + " did not commit its exact physical slices once: " + started);
        helper.assertTrue(
                plan.start(32) == AtomicRecipeStarter.Result.ALREADY_RUNNING,
                "Source " + id + " reused a consumed plan to pay twice");
        var paid = controller.runningRecipe()
                .orElseThrow(() -> new IllegalStateException("Successful source start did not retain its paid run"));
        helper.assertTrue(
                paid.recipeId().equals(id) && paid.save().getInt("schema") == 5 && paid.definition().getList("inputs", Tag.TAG_COMPOUND).isEmpty(),
                "Source " + id + " lost its identity or retained paid startup item demands");
        var decoded = FrozenRecipeRun.read(paid.save(), registries);
        helper.assertTrue(
                decoded.runId().equals(paid.runId()) && decoded.randomSeed() == paid.randomSeed(),
                "Source " + id + " changed paid identity/seed on its actual codec round trip");
        var saved = controller.saveWithoutMetadata(registries);
        controller.loadWithComponents(saved, registries);
        var restored = controller.runningRecipe().orElseThrow(
                () -> new IllegalStateException(
                        "Same-BE NBT recovery rejected the paid source run: " + controller.saveWithoutMetadata(registries)));
        helper.assertTrue(
                restored.runId().equals(paid.runId()) && restored.recipeId().equals(id) && restored.definition().getList("inputs", Tag.TAG_COMPOUND).isEmpty() && input.resources().inventory().getStackInSlot(0).isEmpty() && input.resources().inventory().getStackInSlot(1).isEmpty(),
                "Source " + id + " NBT recovery recreated or repaid startup inputs");
    }

    private static MachineControllerBlockEntity build(GameTestHelper helper, int index) {
        var level = helper.getLevel();
        var position = helper.absolutePos(new BlockPos(index % 2 == 0 ? 4 : 11, 5, index < 2 ? 4 : 11));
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
        for (int visit = 0; visit < 200; visit++) {
            StructureService.advance(level, 512, 32, 50_000_000L);
            if (RecipeExecutionTicket.capture(controller).isPresent()) {
                return controller;
            }
        }
        throw new IllegalStateException("The source integration structure did not become ready");
    }
}

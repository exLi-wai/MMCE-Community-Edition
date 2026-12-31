package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.machine.network.NetworkHatchRecipePlan;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.menu.network.NetworkHatchMenu;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;

import java.util.List;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

@GameTestHolder("mmcece_placement")
@PrefixGameTestTemplate(false)
public final class NetworkHatchRecipeTransferGameTest {

    @GameTest(template = "empty16")
    public static void smelting_input_with_any_components_configures_its_declared_sword(GameTestHelper helper) {
        var sword = new ItemStack(Items.IRON_SWORD);
        var oxygen = ResourceLocation.parse("mekanism:oxygen");
        var source = MachineRecipeCompiler.compile(
                MachineRecipeBuilder
                        .create(ResourceLocation.parse("mmcece:mmcece/test_sword"), ResourceLocation.parse("mmcece:ae"), 20)
                        .itemInputIgnoringComponents(sword, 1).chemicalInput(oxygen, 1000)
                        .itemOutput(new ItemStack(Items.IRON_NUGGET), 1).build(helper.getLevel().registryAccess()));
        var items = NetworkHatchRecipePlan.forRecipe(source, ResourceType.ITEM);
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        var level = helper.getLevel();
        level.setBlockAndUpdate(pos, MachineRegistries.NETWORK_HATCHES.get("me_item_input_bus").get().defaultBlockState());
        var hatch = (NetworkHatchBlockEntity) level.getBlockEntity(pos);
        helper.assertTrue(hatch.configureRecipe(items, hatch.configRevision()), "ME bus rejected the smelting input");
        var row = hatch.snapshot().rows().getFirst();
        helper.assertTrue(
                row.target() == 1 && new NetworkHatchResource.Item(sword).equals(row.configured()),
                "ME bus must request exactly one declared sword");
        var chemicals = NetworkHatchRecipePlan.forRecipe(source, ResourceType.CHEMICAL);
        helper.assertTrue(
                chemicals.targets()
                        .equals(List.of(new NetworkHatchRecipePlan.Target(new NetworkHatchResource.Chemical(oxygen), 1000))),
                "Chemical transfer must still request only the declared oxygen");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void published_recipe_transfers_only_through_the_current_hatch_menu(GameTestHelper helper) {
        var level = helper.getLevel();
        var position = helper.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(
                position,
                MachineRegistries.NETWORK_HATCHES.get("me_item_input_bus").get().defaultBlockState());
        var hatch = (NetworkHatchBlockEntity) level.getBlockEntity(position);
        var player = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 0xAECE1), "port_transfer"));
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(position.getX() + .5, position.getY() + .5, position.getZ() + 1.5);
        var menu = (NetworkHatchMenu) hatch.createMenu(7, player.getInventory(), player);
        player.containerMenu = menu;
        try {
            var dirtRecipe = ResourceLocation.parse("mmcece:mmcece/test_native_a");
            var gravelRecipe = ResourceLocation.parse("mmcece:mmcece/test_energy_paid_gravel");
            helper.assertTrue(
                    MachineRecipeService.definition(level.getServer(), dirtRecipe).isPresent() && MachineRecipeService.definition(level.getServer(), gravelRecipe).isPresent(),
                    "Missing native recipe fixtures");
            menu.broadcastChanges();
            var status = menu.status();
            helper.assertTrue(status != null && status.editable(), "Server never published the editable port menu");
            var initial = status.snapshot().configRevision();
            var dirt = new NetworkHatchResource.Item(new ItemStack(Items.DIRT));
            var gravel = new NetworkHatchResource.Item(new ItemStack(Items.GRAVEL));
            var dirtTargets = List.of(new NetworkHatchRecipePlan.Target(dirt, 2));
            var gravelTargets = List.of(new NetworkHatchRecipePlan.Target(gravel, 1));
            boolean applied = menu.apply(
                    player,
                    new NetworkHatchPayloads.RecipeAction(
                            menu.containerId,
                            position,
                            status.session(),
                            initial,
                            dirtRecipe,
                            1,
                            dirtTargets));
            var updated = hatch.snapshot();
            helper.assertTrue(
                    applied && updated.configRevision() == initial + 1 && updated.rows().getFirst().target() == 2 && dirt.equals(updated.rows().getFirst().configured()),
                    "Server did not resolve the native recipe into its declared filter");
            boolean staleRevision = menu.apply(
                    player,
                    new NetworkHatchPayloads.RecipeAction(
                            menu.containerId,
                            position,
                            status.session(),
                            initial,
                            gravelRecipe,
                            2,
                            gravelTargets));
            helper.assertTrue(
                    !staleRevision && updated.equals(hatch.snapshot()),
                    "A stale revision replaced the dirt configuration");
            menu.apply(player, new NetworkHatchPayloads.GhostAction(
                    menu.containerId, position, UUID.randomUUID(), updated.configRevision(), 0, gravel));
            helper.assertTrue(updated.equals(hatch.snapshot()), "A ghost filter crossed menu sessions");
            menu.apply(player, new NetworkHatchPayloads.Action(
                    menu.containerId, position, status.session(), initial, NetworkHatchPayloads.Operation.CLEAR, 0, 0));
            helper.assertTrue(updated.equals(hatch.snapshot()), "A stale clear action removed the current filter");
            var abilities = player.getAbilities();
            boolean mayBuild = abilities.mayBuild;
            try {
                abilities.mayBuild = false;
                menu.apply(player, new NetworkHatchPayloads.Action(
                        menu.containerId, position, status.session(), updated.configRevision(), NetworkHatchPayloads.Operation.CLEAR, 0, 0));
                helper.assertTrue(!menu.status().editable() && updated.equals(hatch.snapshot()),
                        "A revoked editing permission did not block a current action");
            } finally {
                abilities.mayBuild = mayBuild;
            }
            menu.broadcastChanges();
            helper.assertTrue(menu.status().editable(), "Restoring permission did not refresh the menu");
            var namedGravel = new ItemStack(Items.GRAVEL);
            namedGravel.set(DataComponents.CUSTOM_NAME, Component.literal("Old recipe input"));
            var oldQuantity = List.of(new NetworkHatchRecipePlan.Target(gravel, 8));
            var oldComponents = List.of(new NetworkHatchRecipePlan.Target(new NetworkHatchResource.Item(namedGravel), 1));
            for (var oldTargets : List.of(dirtTargets, oldQuantity, oldComponents)) {
                var stalePreview = new NetworkHatchPayloads.RecipeAction(
                        menu.containerId,
                        position,
                        status.session(),
                        updated.configRevision(),
                        gravelRecipe,
                        3,
                        oldTargets);
                helper.assertTrue(
                        !menu.apply(player, stalePreview) && updated.equals(hatch.snapshot()),
                        "A current revision with an obsolete recipe preview replaced the port configuration");
            }
            var delayed = new NetworkHatchPayloads.RecipeAction(
                    menu.containerId,
                    position,
                    status.session(),
                    updated.configRevision(),
                    gravelRecipe,
                    4,
                    gravelTargets);
            player.closeContainer();
            helper.assertTrue(
                    !menu.apply(player, delayed) && updated.equals(hatch.snapshot()),
                    "A closed menu remained authorized to configure the port");
        } finally {
            if (player.containerMenu == menu) {
                player.closeContainer();
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void recipe_configuration_replaces_all_targets_once_and_preserves_buffers(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        level.setBlockAndUpdate(pos, MachineRegistries.NETWORK_HATCHES.get("me_item_input_bus").get().defaultBlockState());
        var hatch = (NetworkHatchBlockEntity) level.getBlockEntity(pos);
        var stone = new NetworkHatchResource.Item(new ItemStack(Items.STONE));
        var dirt = new NetworkHatchResource.Item(new ItemStack(Items.DIRT));
        hatch.configure(0, stone, 12, hatch.configRevision());
        hatch.resources().inventory().setStackInSlot(0, new ItemStack(Items.STONE, 7));
        var source = source();
        var inputs = source.getAsJsonArray("inputs");
        inputs.add(inputs.get(0).deepCopy());
        var plan = plan(helper, source, ResourceType.ITEM);
        long revision = hatch.configRevision();
        helper.assertTrue(hatch.configureRecipe(plan, revision), "Valid bulk configuration was rejected");
        var snapshot = hatch.snapshot();
        helper.assertTrue(snapshot.configRevision() == revision + 1, "Bulk edit did not publish exactly once");
        helper.assertTrue(
                dirt.equals(snapshot.rows().get(1).configured()) && snapshot.rows().get(1).target() == 4,
                "Coalesced inputs must use the first empty slot");
        helper.assertTrue(
                snapshot.rows().getFirst().configured() == null && snapshot.rows().getFirst().stored() == 7 && stone.equals(snapshot.rows().getFirst().buffered()),
                "Replacing filters discarded buffered items");
        inputs.get(0).getAsJsonObject().addProperty("amount", 11);
        helper.assertTrue(
                !hatch.configureRecipe(plan(helper, source, ResourceType.ITEM), revision),
                "Stale edit was accepted");
        inputs.get(0).getAsJsonObject().addProperty("amount", Integer.MAX_VALUE);
        var excessive = plan(helper, source, ResourceType.ITEM);
        helper.assertTrue(
                excessive.error() == NetworkHatchRecipePlan.Error.AMOUNT_OVERFLOW && !hatch.configureRecipe(excessive, hatch.configRevision()) && snapshot.equals(hatch.snapshot()),
                "Rejected edit changed filter or buffer state");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void fluid_targets_reuse_matching_buffers_before_empty_and_occupied_tanks(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(2, 2, 2));
        level.setBlockAndUpdate(pos, MachineRegistries.NETWORK_HATCHES.get("me_fluid_input_bus").get().defaultBlockState());
        var hatch = (NetworkHatchBlockEntity) level.getBlockEntity(pos);
        var lava = new FluidStack(Fluids.LAVA, 40);
        var lavaKey = new NetworkHatchResource.Fluid(lava);
        var waterKey = new NetworkHatchResource.Fluid(new FluidStack(Fluids.WATER, 1));
        for (int slot = 0; slot < 8; slot++) {
            setFluid(hatch.resources(), slot, lava);
        }
        var source = source();
        source.add("fluid_inputs", JsonParser.parseString("""
                [{"id":"minecraft:water","amount":10},{"id":"minecraft:lava","amount":20}]
                """));
        var plan = plan(helper, source, ResourceType.FLUID);
        helper.assertTrue(hatch.configureRecipe(plan, hatch.configRevision()), "Fluid configuration was rejected");
        var rows = hatch.snapshot().rows();
        helper.assertTrue(
                lavaKey.equals(rows.getFirst().configured()) && rows.getFirst().target() == 20 && waterKey.equals(rows.get(8).configured()) && rows.get(8).target() == 10,
                "Lava must keep a matching tank and water must use the empty tank");
        setFluid(hatch.resources(), 8, lava);
        helper.assertTrue(hatch.configureRecipe(plan, hatch.configRevision()), "Full tank configuration was rejected");
        rows = hatch.snapshot().rows();
        helper.assertTrue(
                lavaKey.equals(rows.getFirst().configured()) && waterKey.equals(rows.get(1).configured()) && rows.get(8).configured() == null && rows.stream().allMatch(row -> lavaKey.equals(row.buffered()) && row.stored() == 40),
                "An earlier unmatched target displaced a match or changed the stored fluid");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void recipe_targets_include_tick_fees_and_reject_unrepresentable_inputs(GameTestHelper helper) {
        var source = source();
        source.add("fluid_inputs", JsonParser.parseString("[{\"id\":\"minecraft:water\",\"amount\":10}]"));
        source.add("fluid_per_tick_inputs", JsonParser.parseString("[{\"id\":\"minecraft:water\",\"amount\":3}]"));
        var fluids = plan(helper, source, ResourceType.FLUID);
        helper.assertTrue(
                fluids.error() == NetworkHatchRecipePlan.Error.NONE && fluids.targets().size() == 1 && fluids.targets().getFirst().amount() == 70,
                "Missing total duration or initial fluid demand");
        var tick = source.getAsJsonArray("fluid_per_tick_inputs").get(0).getAsJsonObject();
        tick.addProperty("selector", "second");
        helper.assertTrue(
                plan(helper, source, ResourceType.FLUID).error() == NetworkHatchRecipePlan.Error.UNSUPPORTED,
                "Combined different physical routes into one port");
        tick.addProperty("selector", "");
        tick.addProperty("amount", Integer.MAX_VALUE);
        helper.assertTrue(
                plan(helper, source, ResourceType.FLUID).error() == NetworkHatchRecipePlan.Error.AMOUNT_OVERFLOW,
                "Tick quantity overflow was not rejected");
        source.getAsJsonArray("inputs").get(0).getAsJsonObject().addProperty("chance", 0.5);
        helper.assertTrue(
                plan(helper, source, ResourceType.ITEM).error() == NetworkHatchRecipePlan.Error.UNSUPPORTED,
                "Converted probabilistic inputs into fixed quantities");
        helper.assertTrue(
                plan(helper, source, ResourceType.CHEMICAL).error() == NetworkHatchRecipePlan.Error.NO_INPUT,
                "Other input domains prevented handling an empty chemical input");
        var rows = new JsonArray();
        for (var id : List
                .of("dirt", "stone", "sand", "gravel", "clay", "iron_ingot", "flint", "cobblestone", "coal", "stick")) {
            var row = new JsonObject();
            var stack = new JsonObject();
            stack.addProperty("id", "minecraft:" + id);
            row.add("stack", stack);
            row.addProperty("amount", 1);
            rows.add(row);
        }
        source.add("inputs", rows);
        helper.assertTrue(
                plan(helper, source, ResourceType.ITEM).error() == NetworkHatchRecipePlan.Error.TOO_MANY,
                "Truncated excess distinct inputs");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void chemical_targets_merge_full_tick_cost_and_reject_excess_quantity(GameTestHelper helper) {
        var source = source();
        var chemicals = JsonParser.parseString("""
                {"inputs":[{"chemical":"mekanism:oxygen","amount":7,"selector":"gas"}],
                 "per_tick":[{"chemical":"mekanism:oxygen","amount":3,"selector":"gas"}],
                 "outputs":[{"chemical":"mekanism:hydrogen","amount":2}]}
                """).getAsJsonObject();
        source.add("chemicals", chemicals);
        var result = plan(helper, source, ResourceType.CHEMICAL);
        var oxygen = new NetworkHatchResource.Chemical(ResourceLocation.parse("mekanism:oxygen"));
        helper.assertTrue(
                result.error() == NetworkHatchRecipePlan.Error.NONE && result.targets().equals(List.of(new NetworkHatchRecipePlan.Target(oxygen, 67))),
                "Chemical targets must include initial and all tick inputs without counting outputs");
        var tick = chemicals.getAsJsonArray("per_tick").get(0).getAsJsonObject();
        tick.addProperty("amount", Long.MAX_VALUE);
        var excessive = plan(helper, source, ResourceType.CHEMICAL);
        helper.assertTrue(
                excessive.error() == NetworkHatchRecipePlan.Error.AMOUNT_OVERFLOW && excessive.targets().isEmpty(),
                "Unrepresentable chemical quantity produced partial or wrapped targets");
        helper.succeed();
    }

    private static JsonObject source() {
        return JsonParser.parseString("""
                {"machine":"mmcece:test_transfer","duration":20,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":2}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
    }

    private static NetworkHatchRecipePlan plan(GameTestHelper helper, JsonObject source, ResourceType kind) {
        return NetworkHatchRecipePlan
                .forRecipe(RecipeTestDefinitions.compile(source, helper.getLevel().registryAccess()), kind);
    }
}

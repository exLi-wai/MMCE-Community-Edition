package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.client.recipe.MachineRecipeItemChoices;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Presentation data can be checked without initializing either recipe viewer. */
@GameTestHolder("mmcece_i6_display_items")
@PrefixGameTestTemplate(false)
public final class RecipeItemDisplayGameTests {

    @GameTest(template = "empty16")
    public static void ordinaryUnionUsesEveryCapturedTagMemberAndPreservesLongExactEntries(GameTestHelper helper) {
        var captured = BuiltInRegistries.ITEM.stream().filter(item -> item != Items.AIR).limit(350)
                .map(BuiltInRegistries.ITEM::getKey).toList();
        var tag = new ItemInputMatcher.Tag(ResourceLocation.parse("test:server_display_snapshot"), captured);
        var named = new ItemStack(Items.IRON_INGOT);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("exact display member"));
        long amount = (long) Integer.MAX_VALUE + 17;
        var row = new ItemAmount(new ItemInputMatcher.AnyOf(List.of(tag, new ItemInputMatcher.Exact(named))), amount, 1, "");
        var choices = MachineRecipeItemChoices.ordinary(row);
        helper.assertValueEqual(choices.size(), 351, "The captured tag and non-display Exact branch both survive");
        helper.assertTrue(choices.stream().allMatch(choice -> choice.amount() == amount && choice.stack().getCount() == 1),
                "Long quantities are never encoded in an int stack count");
        helper.assertTrue(choices.stream().filter(choice -> !choice.exact())
                .map(choice -> BuiltInRegistries.ITEM.getKey(choice.stack().getItem())).collect(Collectors.toSet())
                .equals(Set.copyOf(captured)), "All server-captured members are displayed without live tag lookup");
        var exact = choices.getLast();
        helper.assertTrue(exact.exact() && ItemStack.isSameItemSameComponents(exact.stack(), named),
                "An Exact alternative keeps its component comparison and payload");
        var exported = exact.stack();
        exported.remove(DataComponents.CUSTOM_NAME);
        exported.setCount(64);
        helper.assertTrue(ItemStack.isSameItemSameComponents(exact.stack(), named) && exact.stack().getCount() == 1,
                "Viewer-owned stack edits cannot change the retained display entry");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void groupedMatchersKeepEachBranchQuantityAndAnEmptyTagHasNoPlaceholder(GameTestHelper helper) {
        var first = choice(new ItemStack(Items.IRON_INGOT), (long) Integer.MAX_VALUE + 1)
                .withMatcher(new ItemInputMatcher.AnyOf(List.of(
                        new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:iron_ingot")),
                        new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:gold_ingot")))));
        var named = new ItemStack(Items.IRON_INGOT);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("separate quantity"));
        var second = choice(named, (long) Integer.MAX_VALUE + 2);
        var group = new IngredientArrayData.Group(List.of(first, second), 1, false, "");
        var choices = MachineRecipeItemChoices.group(group);
        helper.assertValueEqual(choices.size(), 3, "A grouped union exposes every member");
        helper.assertTrue(choices.get(0).amount() == first.amount() && choices.get(1).amount() == first.amount() && choices.get(2).amount() == second.amount() && choices.get(2).exact(),
                "Original branch quantities remain distinct beyond the int count range");
        var empty = new ItemInputMatcher.Tag(ResourceLocation.parse("test:empty_server_snapshot"));
        helper.assertTrue(MachineRecipeItemChoices.ordinary(new ItemAmount(empty, 2, 1, "")).isEmpty(),
                "An empty ordinary tag never manufactures a payment or display item");
        helper.assertTrue(MachineRecipeItemChoices.group(new IngredientArrayData.Group(
                List.of(choice(new ItemStack(Items.PAPER), 2).withMatcher(empty)), 1, false, "")).isEmpty(),
                "An empty grouped tag also produces no first-candidate placeholder");
        helper.succeed();
    }

    private static IngredientArrayData.Choice choice(ItemStack stack, long amount) {
        return new IngredientArrayData.Choice("item", Optional.of(stack), Optional.empty(), Optional.empty(), amount, 1,
                Optional.empty(), List.of());
    }

    private RecipeItemDisplayGameTests() {}
}

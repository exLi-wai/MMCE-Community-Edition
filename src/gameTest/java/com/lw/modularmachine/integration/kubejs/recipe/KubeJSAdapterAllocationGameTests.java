package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.ItemAllocationMode;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import dev.latvian.mods.rhino.ContextFactory;

@GameTestHolder("mmcece_kubejs_adapter_resources")
@PrefixGameTestTemplate(false)
public final class KubeJSAdapterAllocationGameTests {

    private KubeJSAdapterAllocationGameTests() {}

    @GameTest(template = "empty16")
    public static void rhinoAdapterFreezesOrdinaryAndGroupAllocation(GameTestHelper helper) {
        var registration = new KubeJSRecipeAdapterRegistration(helper.getLevel().registryAccess());
        var choices = KubeJSIngredientArrayBuilder.newBuilder().addIngredient(new ItemStack(Items.GOLD_INGOT))
                .addIngredient(new ItemStack(Items.COPPER_INGOT));
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        context.addToScope(scope, "event", registration);
        context.addToScope(scope, "iron", new ItemStack(Items.IRON_INGOT));
        context.addToScope(scope, "choices", choices);
        context.evaluateString(scope, """
                event.create('mmcece:ae', 'minecraft:furnace')
                  .addItemInput(iron, 2).setInputAllocation('single_key')
                  .addIngredientArrayInput(choices).setInputAllocation('mixed')
                  .build()
                """, "adapter-input-allocation", 1, null);
        choices.setAllocation("single_key");
        registration.seal();
        var additions = registration.snapshot().get(ResourceLocation.parse("mmcece:ae")).getFirst().customization()
                .resourceAdditions();
        helper.assertValueEqual(additions.inputs().getFirst().allocation(), ItemAllocationMode.SINGLE_KEY,
                "Ordinary appended allocation reaches immutable customization");
        helper.assertTrue(additions.groups().inputs().getFirst().alternatives().stream()
                .allMatch(choice -> choice.allocation() == ItemAllocationMode.MIXED),
                "The group policy is captured for each business choice and detached from its primer");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void allocationCannotBeSilentlyLostToTriggerOrClosedBuilder(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var registration = new KubeJSRecipeAdapterRegistration(registries);
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        context.addToScope(scope, "event", registration);
        context.addToScope(scope, "iron", new ItemStack(Items.IRON_INGOT));
        var rejected = context.evaluateString(scope, """
                try {
                  event.create('mmcece:ae', 'minecraft:furnace').addItemInput(iron)
                    .setInputAllocation('single_key').setTriggerTime(2).build();
                  false
                } catch (error) { String(error).includes('Triggered items cannot use ordinary input allocation') }
                """, "adapter-trigger-allocation", 1, null);
        helper.assertValueEqual(rejected, true, "Trigger conversion explicitly rejects an ordinary input allocation policy");
        var sealedRegistration = new KubeJSRecipeAdapterRegistration(registries);
        var builder = sealedRegistration.create("mmcece:ae", "minecraft:furnace").addItemInput(new ItemStack(Items.IRON_INGOT));
        sealedRegistration.seal();
        context.addToScope(scope, "closed", builder);
        var sealed = context.evaluateString(scope, """
                try { closed.setInputAllocation('mixed'); false }
                catch (error) { String(error).includes('Recipe adapter registration is closed') }
                """, "adapter-closed-allocation", 1, null);
        helper.assertValueEqual(sealed, true, "Allocation edits obey registration lifetime");
        helper.succeed();
    }
}

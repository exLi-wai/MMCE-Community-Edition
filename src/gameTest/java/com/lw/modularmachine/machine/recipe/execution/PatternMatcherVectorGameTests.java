package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.gametest.PatternRecipeLockGameTest;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Isolated namespace wrappers for the AE matcher declaration proof scenarios.
 */
@GameTestHolder("mmcece_i6_pattern_matcher")
@PrefixGameTestTemplate(false)
public final class PatternMatcherVectorGameTests {

    @GameTest(template = "empty16")
    public static void ordinaryTagAndAnyOfMatchersUseTheDeclaredExactMember(GameTestHelper helper) {
        PatternIngredientCompatibilityGameTests.ordinaryTagAndAnyOfMatchersUseTheDeclaredExactMember(helper);
    }

    @GameTest(template = "empty16")
    public static void ordinaryMixedMatcherSplitsAcrossExactPatternKeysButSingleKeyDoesNot(GameTestHelper helper) {
        PatternIngredientCompatibilityGameTests.ordinaryMixedMatcherSplitsAcrossExactPatternKeysButSingleKeyDoesNot(helper);
    }

    @GameTest(template = "empty16")
    public static void ordinaryMatchersAndIngredientGroupsShareOnePatternVector(GameTestHelper helper) {
        PatternIngredientCompatibilityGameTests.ordinaryMatchersAndIngredientGroupsShareOnePatternVector(helper);
    }

    @GameTest(template = "empty16")
    public static void exactAnyOfOverlapCannotUseAnInventedUnlistedBranch(GameTestHelper helper) {
        PatternIngredientCompatibilityGameTests.exactAnyOfOverlapCannotUseAnInventedUnlistedBranch(helper);
    }

    @GameTest(template = "empty16")
    public static void exactMatcherComponentsAndSingleExecutionTotalsStayExact(GameTestHelper helper) {
        PatternIngredientCompatibilityGameTests.exactMatcherComponentsAndSingleExecutionTotalsStayExact(helper);
    }

    @GameTest(template = "empty16")
    public static void declarationProofRetainsOneWorkSlicesAndDistinguishesUnsupported(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,
                 "inputs":[{"ingredient":{"kind":"item","id":"minecraft:iron_ingot"},"amount":4}],
                 "outputs":[{"stack":{"id":"minecraft:diamond"},"amount":1}]}
                """).getAsJsonObject(), registries));
        var iron = PatternResourceKey.capture(new NetworkHatchResource.Item(new ItemStack(Items.IRON_INGOT)), registries);
        var diamond = PatternResourceKey.capture(new NetworkHatchResource.Item(new ItemStack(Items.DIAMOND)), registries);
        var pattern = new PatternRecipeDefinition(
                PatternDefinition.capture(new ItemStack(Items.PAPER), registries),
                Map.of(iron, 2L),
                Map.of(diamond, 1L));
        var proof = PatternRecipeChecks.prepareMatch(pattern, "", recipe, UpgradeSnapshot.identity(0), registries);
        try {
            helper.assertTrue(proof.status() == PatternCompatibilityProof.Status.PENDING, "No synchronous declaration scan");
            helper.assertValueEqual(proof.advance(0), 0, "A zero budget does not advance");
            int visits = 0;
            while (proof.status() == PatternCompatibilityProof.Status.PENDING) {
                helper.assertTrue(++visits < 10_000, "The one-work declaration cursor must finish");
                helper.assertTrue(proof.advance(1) <= 1, "Nested proofs share the same one-work slice");
            }
            helper.assertTrue(
                    visits > 16 && proof.status() == PatternCompatibilityProof.Status.MATCH,
                    "The retained proof eventually accepts a partial exact vector with a real symbolic remainder");
        } finally {
            proof.close();
        }
        var unsupported = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,
                 "inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":2,"chance":0.5}],
                 "outputs":[{"stack":{"id":"minecraft:diamond"},"amount":1}]}
                """).getAsJsonObject(), registries));
        var rejected = PatternRecipeChecks.prepareMatch(pattern, "", unsupported, UpgradeSnapshot.identity(0), registries);
        try {
            rejected.advance(64);
            helper.assertTrue(
                    rejected.status() == PatternCompatibilityProof.Status.UNSUPPORTED,
                    "A random fixed-order declaration is explicitly unsupported, not an exhausted no-match");
        } finally {
            rejected.close();
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void symbolicRemainderRequiresARealNonemptyTagMember(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var copper = PatternResourceKey
                .capture(new NetworkHatchResource.Item(new ItemStack(Items.COPPER_INGOT)), registries);
        var diamond = PatternResourceKey.capture(new NetworkHatchResource.Item(new ItemStack(Items.DIAMOND)), registries);
        var pattern = new PatternRecipeDefinition(
                PatternDefinition.capture(new ItemStack(Items.PAPER), registries),
                Map.of(copper, 1L),
                Map.of(diamond, 1L));
        for (String members : List.of("[]", "[\"minecraft:air\"]", "[\"minecraft:air\",\"minecraft:iron_ingot\"]")) {
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_recipe_resources","duration":5,
                     "inputs":[{"stack":{"id":"minecraft:copper_ingot"},"amount":1},
                               {"ingredient":{"kind":"tag","id":"test:remainder","members":%s},"amount":2}],
                     "outputs":[{"stack":{"id":"minecraft:diamond"},"amount":1}]}
                    """.formatted(members)).getAsJsonObject(), registries));
            var proof = PatternRecipeChecks.prepareMatch(pattern, "", recipe, UpgradeSnapshot.identity(0), registries);
            try {
                int visits = 0;
                while (proof.status() == PatternCompatibilityProof.Status.PENDING) {
                    helper.assertTrue(++visits < 10_000, "Empty and captured tag domains must finish");
                    helper.assertTrue(proof.advance(1) <= 1, "Each captured tag member shares the same work slice");
                }
                var expected = members.contains(
                        "iron_ingot") ? PatternCompatibilityProof.Status.MATCH : PatternCompatibilityProof.Status.NO_MATCH;
                helper.assertTrue(
                        proof.status() == expected,
                        "An unlisted remainder requires a real non-air item, including when air sorts first");
            } finally {
                proof.close();
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 280)
    public static void providerPublicationIgnoresRecipeMismatchAndLockButRequiresOwner(GameTestHelper helper) {
        PatternRecipeLockGameTest.providerPublishesMismatchedPatternsWhileRuntimeRejectsWrongAmounts(helper);
    }

    @GameTest(template = "empty16")
    public static void longPatternBalanceAndPhysicalToolReuseTheirJointWitnessWithoutWriting(GameTestHelper helper) {
        var initial = RecipeResourceRegressionGameTests.build(helper, false);
        var level = helper.getLevel();
        var registries = level.registryAccess();
        var ordinary = (MachineHatchBlockEntity) level.getBlockEntity(initial.owner().structurePosition().offset(-1, 0, 1));
        ordinary.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_PICKAXE));
        var providerPosition = initial.owner().structurePosition().offset(5, 0, 0);
        level.setBlockAndUpdate(providerPosition, MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        var provider = (PatternProviderBlockEntity) level.getBlockEntity(providerPosition);
        var iron = PatternResourceKey.capture(new NetworkHatchResource.Item(new ItemStack(Items.IRON_INGOT)), registries);
        var gold = PatternResourceKey.capture(new NetworkHatchResource.Item(new ItemStack(Items.GOLD_INGOT)), registries);
        var output = PatternResourceKey.capture(new NetworkHatchResource.Item(new ItemStack(Items.DIAMOND)), registries);
        var pattern = PatternDefinition.capture(new ItemStack(Items.PAPER), registries);
        var declaration = new PatternRecipeDefinition(pattern, Map.of(iron, 2L), Map.of(output, 1L));
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.setPattern(0, 0, pattern), "Install the real provider pattern generation");
            lease.resolve(true);
        }
        var container = provider.state().current(0).orElseThrow().address();
        long supplied = (long) Integer.MAX_VALUE + 17;
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.receive(container, null, Map.of(iron, supplied)), "Receive a real long unowned balance");
            lease.resolve(true);
        }
        provider.publishResourceChange();
        var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,
                 "inputs":[{"ingredient":{"kind":"item","id":"minecraft:iron_ingot"},"amount":2},
                   {"stack":{"id":"minecraft:iron_pickaxe"},"amount":1}],
                 "item_payments":{"tools":[{"row":1,"durability":1}]},
                 "outputs":[{"stack":{"id":"minecraft:diamond"},"amount":1}]}
                """).getAsJsonObject(), registries));
        var original = patternTicket(RecipeExecutionTicket.capture(initial.owner()).orElseThrow(), provider, declaration);
        var cursor = RecipeItemPayments.beginAllocation(original, recipe, 1, true);
        RecipeItemInputAllocation allocation;
        try {
            helper.assertValueEqual(cursor.advance(0), 0, "A joint pattern proof still observes the empty budget");
            cursor.advance(8192);
            helper.assertTrue(cursor.complete(), "Joint long pattern and physical tool proof completes");
            allocation = cursor.allocation().orElseThrow();
            helper.assertTrue(allocation.paymentWitness() != null, "The joint allocation carries its tool witness");
            var selected = allocation.reservedSlices();
            helper.assertTrue(
                    selected.size() == 1 && selected.getFirst().hatch().patternInput() && selected.getFirst().count() == 2,
                    "The ordinary row reserves two real pattern items");
            helper.assertTrue(
                    selected.getFirst().hatch().itemAmount(selected.getFirst().slot()) == supplied,
                    "The selected pattern slot retains the long ledger rather than its count-one prototype");
        } finally {
            cursor.close();
        }

        var fresh = patternTicket(RecipeExecutionTicket.capture(initial.owner()).orElseThrow(), provider, declaration);
        var changes = new HashMap<String, NonNullList<ItemStack>>();
        helper.assertTrue(
                RecipeItemPayments.apply(fresh, recipe, 1, true, 42, changes, allocation),
                "A fresh equivalent pattern scope and physical tool accept the complete selected witness");
        helper.assertValueEqual(
                changes.values().iterator().next().getFirst().getDamageValue(),
                1,
                "Only a detached one-durability tool payment is prepared");
        helper.assertValueEqual(
                ordinary.resources().inventory().getStackInSlot(0).getDamageValue(),
                0,
                "Joint preparation does not mutate physical tool inventory");
        helper.assertValueEqual(
                provider.state().current(0).orElseThrow().resources().unowned().get(iron),
                supplied,
                "Joint preparation does not mutate the long pattern balance");

        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.setPattern(1, 0, pattern), "Install an identical declaration in a different real slot");
            lease.resolve(true);
        }
        var otherContainer = provider.state().current(1).orElseThrow().address();
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper
                    .assertTrue(lease.receive(otherContainer, null, Map.of(iron, supplied)), "Fund the other slot independently");
            lease.resolve(true);
        }
        provider.publishResourceChange();
        var otherView = provider.state().current(1).orElseThrow();
        var otherScope = RecipeExecutionTicket.capture(initial.owner()).orElseThrow().withPatternSource(
                new PatternInputSource(provider, provider, "", otherView.address(), null, null, otherView, declaration));
        changes.clear();
        helper.assertFalse(
                RecipeItemPayments.apply(otherScope, recipe, 1, true, 42, changes, allocation),
                "An equally funded identical declaration in another provider slot cannot reuse selected addresses");
        helper.assertTrue(changes.isEmpty(), "A different receipt container prepares no physical tool payment");
        var unchangedScope = patternTicket(
                RecipeExecutionTicket.capture(initial.owner()).orElseThrow(),
                provider,
                declaration);
        helper.assertTrue(
                RecipeItemPayments.apply(unchangedScope, recipe, 1, true, 42, changes, allocation),
                "An unrelated provider slot update does not change the original selected receipt scope");

        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.consume(container, null, Map.of(iron, supplied - 1)), "Reduce the real share to one");
            lease.resolve(true);
        }
        provider.publishResourceChange();
        changes.clear();
        var reduced = patternTicket(RecipeExecutionTicket.capture(initial.owner()).orElseThrow(), provider, declaration);
        helper.assertFalse(
                RecipeItemPayments.apply(reduced, recipe, 1, true, 42, changes, allocation),
                "A fresh share below the reserved two-item quantity rejects the old witness");
        helper.assertTrue(changes.isEmpty(), "Rejected reduced stock prepares no physical tool replacement");
        helper.assertValueEqual(
                provider.state().current(0).orElseThrow().resources().unowned().get(iron),
                1L,
                "Rejected preparation leaves the reduced share unchanged");

        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.consume(container, null, Map.of(iron, 1L)), "Remove the selected exact key");
            helper.assertTrue(lease.receive(container, null, Map.of(gold, supplied)), "Receive a different exact key");
            lease.resolve(true);
        }
        provider.publishResourceChange();
        var changed = patternTicket(RecipeExecutionTicket.capture(initial.owner()).orElseThrow(), provider, declaration);
        helper.assertFalse(
                RecipeItemPayments.apply(changed, recipe, 1, true, 42, changes, allocation),
                "A different fresh exact pattern key cannot pay the selected ordinary row");
        helper.assertTrue(changes.isEmpty(), "Rejected exact key prepares no physical tool replacement");
        helper.assertValueEqual(
                ordinary.resources().inventory().getStackInSlot(0).getDamageValue(),
                0,
                "All rejected preparations preserve the original physical tool");
        helper.assertValueEqual(
                provider.state().current(0).orElseThrow().resources().unowned().get(gold),
                supplied,
                "Rejected exact key preparation preserves the replacement long share");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void mixedPaymentUsesExactlyOneReceiptVectorAndOnlyUnlistedOrdinaryKeys(GameTestHelper helper) {
        var initial = RecipeResourceRegressionGameTests.build(helper, false);
        var level = helper.getLevel();
        var registries = level.registryAccess();
        var ordinary = (MachineHatchBlockEntity) level.getBlockEntity(initial.owner().structurePosition().offset(-1, 0, 1));
        ordinary.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 64));
        var providerPosition = initial.owner().structurePosition().offset(5, 0, 0);
        level.setBlockAndUpdate(providerPosition, MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        var provider = (PatternProviderBlockEntity) level.getBlockEntity(providerPosition);
        var plain = PatternResourceKey.capture(new NetworkHatchResource.Item(new ItemStack(Items.IRON_INGOT)), registries);
        var output = PatternResourceKey.capture(new NetworkHatchResource.Item(new ItemStack(Items.DIAMOND)), registries);
        var pattern = PatternDefinition.capture(new ItemStack(Items.PAPER), registries);
        var declaration = new PatternRecipeDefinition(pattern, Map.of(plain, 2L), Map.of(output, 1L));
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.setPattern(0, 0, pattern), "Install pattern generation");
            lease.resolve(true);
        }
        var container = provider.state().current(0).orElseThrow().address();
        var unrelatedJob = UUID.randomUUID();
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.receive(container, null, Map.of(plain, 4L)), "Receive two unowned deliveries");
            helper.assertTrue(lease.receive(container, unrelatedJob, Map.of(plain, 64L)), "Keep another order separate");
            lease.resolve(true);
        }
        provider.independentItems().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 64));
        var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,
                 "inputs":[{"ingredient":{"kind":"item","id":"minecraft:iron_ingot"},"amount":4,"allocation":"mixed"}],
                 "outputs":[{"stack":{"id":"minecraft:diamond"},"amount":1}]}
                """).getAsJsonObject(), registries));
        var base = RecipeExecutionTicket.capture(initial.owner()).orElseThrow();
        var ticket = patternTicket(base, provider, declaration);
        helper.assertTrue(
                PatternIngredientCompatibilityGameTests.matches(helper, recipe, "", declaration),
                "The symbolic vector is compatible");
        helper.assertTrue(
                RecipeItemInputAllocation.capture(recipe, ticket, 1, true).isEmpty(),
                "Neither later delivery nor same exact ordinary/independent keys may supplement the declared two");
        var named = new ItemStack(Items.IRON_INGOT, 2);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("unlisted exact key"));
        provider.independentItems().setStackInSlot(1, named);
        ticket = patternTicket(base, provider, declaration);
        var allocation = RecipeItemInputAllocation.capture(recipe, ticket, 1, true).orElseThrow();
        var deductions = allocation.deductions(new long[] { 4 });
        var run = FrozenRecipeFactory.freeze(
                ResourceLocation.parse("typed_test:pattern_mixed_payment"),
                recipe,
                ticket.definitionEpoch(),
                registries,
                ticket.hatches(),
                level.getGameTime());
        var rollback = payment(ticket, deductions, run);
        rollback.acquire();
        rollback.resolve(false);
        helper.assertValueEqual(
                provider.state().current(0).orElseThrow().resources().unowned().get(plain),
                4L,
                "Rollback retains both deliveries");
        helper.assertValueEqual(
                provider.independentItems().getStackInSlot(1).getCount(),
                2,
                "Rollback retains the ordinary component variant");
        var transaction = payment(ticket, deductions, run);
        transaction.acquire();
        transaction.resolve(true);
        transaction.publish();
        var remaining = provider.state().current(0).orElseThrow().resources();
        helper.assertValueEqual(remaining.unowned().get(plain), 2L, "Exactly one declared vector was consumed");
        helper.assertValueEqual(
                remaining.receipts().get(unrelatedJob).remaining().get(plain),
                64L,
                "Another order cannot supply or lose any share");
        helper.assertTrue(remaining.unownedRuns().contains(run.runId()), "The receipt is held by the paid run");
        helper.assertTrue(
                provider.independentItems().getStackInSlot(1).isEmpty(),
                "The unlisted exact key pays the remainder");
        helper.assertValueEqual(
                provider.independentItems().getStackInSlot(0).getCount(),
                64,
                "Declared independent key remains");
        helper.assertValueEqual(
                ordinary.resources().inventory().getStackInSlot(0).getCount(),
                64,
                "Declared ordinary key remains");
        helper.succeed();
    }

    private static RecipeExecutionTicket patternTicket(RecipeExecutionTicket base, PatternProviderBlockEntity provider, PatternRecipeDefinition definition) {
        var view = provider.state().current(0).orElseThrow();
        return base.withPatternSource(
                new PatternInputSource(provider, provider, "", view.address(), null, null, view, definition));
    }

    private static PatternInputTransaction payment(RecipeExecutionTicket ticket, List<RecipeStartPlan.Deduction> deductions, FrozenRecipeRun run) {
        var transaction = new PatternInputTransaction();
        transaction.bindStart(ticket, List.of(run));
        for (var deduction : deductions) {
            var hatch = ticket.hatches().stream()
                    .filter(value -> value.kind() == HatchKind.ITEM_INPUT && value.partId().equals(deduction.slot().partId()))
                    .findFirst().orElseThrow();
            if (!hatch.patternInput()) {
                throw new IllegalStateException("The exact vector selected forbidden ordinary supply");
            }
            transaction.consumeItem(hatch, deduction.slot().slot(), deduction.count());
        }

        return transaction;
    }

    private PatternMatcherVectorGameTests() {}
}

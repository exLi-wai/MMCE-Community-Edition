package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.api.upgrade.UpgradeType;
import com.lw.modularmachine.machine.upgrade.UpgradeBusContext;
import com.lw.modularmachine.machine.upgrade.UpgradeBusDataHandlers;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;
import com.lw.modularmachine.machine.upgrade.UpgradeEntryResolver;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeCompatibility;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeScriptType;
import com.lw.modularmachine.network.upgrade.UpgradeBusPayloads;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class UpgradeComponentMatchGameTests {

    private static final ResourceLocation PAPER = ResourceLocation.fromNamespaceAndPath("minecraft", "paper");
    private static final ResourceLocation MACHINE = id("test_upgrade_bus_binding");
    private static UpgradeCatalogService.Snapshot savedCatalog;

    @AfterBatch(batch = "upgrade_component_matching")
    public static void cleanup(ServerLevel level) {
        if (savedCatalog != null) {
            UpgradeCatalogService
                    .replaceDefinitions(savedCatalog.definitions(), savedCatalog.types(), savedCatalog.supportedItems());
            savedCatalog = null;
        }
    }

    @GameTest(template = "empty16", batch = "upgrade_component_matching", timeoutTicks = 600)
    public static void exact_upgrade_components_precede_generic_rules_without_machine_fallback(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        server.reloadResources(server.getPackRepository().getSelectedIds())
                .whenComplete((ignored, failure) -> server.execute(() -> helper.runAfterDelay(1, () -> {
                    if (failure != null) {
                        helper.fail("Exact upgrade reload failed: " + failure);
                        return;
                    }
                    savedCatalog = UpgradeCatalogService.snapshot();
                    try {
                        GameTestUpgradeFixtures.install();
                        verify(helper);
                        helper.succeed();
                    } finally {
                        cleanup(helper.getLevel());
                    }
                })));
    }

    private static void verify(GameTestHelper helper) {
        var snapshot = UpgradeCatalogService.snapshot();
        var named = paper("Exact Upgrade", 2);
        var different = paper("Other Upgrade", 2);
        var data = new ItemStack(Items.PAPER, 2);
        var custom = new CompoundTag();
        custom.putInt("variant", 1);
        data.set(DataComponents.CUSTOM_DATA, CustomData.of(custom));
        var plain = new ItemStack(Items.PAPER, 2);
        var before = named.copy();
        helper.assertTrue(snapshot.byItem().get(PAPER).size() == 4, "Same-item component variants were not indexed");
        assertEffect(helper, named, "test_component_named", 8);
        assertEffect(helper, different, "test_component_fallback", 2);
        assertEffect(helper, data, "test_component_data", 4);
        assertEffect(helper, plain, "test_component_default", 6);
        helper.assertTrue(
                snapshot.match(named).orElseThrow() == snapshot.match(named.copyWithCount(64)).orElseThrow() && ItemStack.matches(before, named),
                "Exact component identity depends on count or modifies the input");
        var extra = named.copy();
        extra.set(DataComponents.CUSTOM_DATA, CustomData.of(custom));
        assertEffect(helper, extra, "test_component_fallback", 2);
        var damaged = new ItemStack(Items.IRON_PICKAXE);
        damaged.setDamageValue(4);
        assertEffect(helper, damaged, "test_component_damage", 6);
        damaged.setDamageValue(5);
        helper.assertTrue(
                !UpgradeEntryResolver.isUpgrade(damaged) && UpgradeEntryResolver.resolve(damaged).isEmpty(),
                "An unmatched damage variant became an upgrade without a fallback");

        try {
            snapshot.byItem().get(PAPER).clear();
            helper.fail("Published component groups were mutable");
        } catch (UnsupportedOperationException expected) {
            helper.assertTrue(snapshot.byItem().get(PAPER).size() == 4, "Published component group was altered");
        }
        var namedDefinition = snapshot.match(named).orElseThrow();
        try {
            namedDefinition.components().clear();
            helper.fail("Published components were mutable");
        } catch (UnsupportedOperationException expected) {}
        assertEffect(helper, named, "test_component_named", 8);
        verifyRejectedCandidates(helper, snapshot);

        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        var factory = UpgradeBusGameTests.buildUpgradeFactory(helper, origin, MACHINE);
        var bus = UpgradeBusGameTests.placeBus(helper, origin.south(), "normal");
        helper.getLevel().setBlockAndUpdate(origin.south().east(), Blocks.STONE_BRICKS.defaultBlockState());
        bus.inventory().setStackInSlot(0, named.copy());
        UpgradeBusGameTests.confirm(helper, factory);
        factory.serverTick();
        helper.assertTrue(
                factory.scheduler().channels().getFirst().parallelLimit() == 9,
                "Exact named effect was not applied");
        bus.inventory().setStackInSlot(0, data.copy());
        factory.serverTick();
        helper.assertTrue(
                factory.scheduler().channels().getFirst().parallelLimit() == 5,
                "Changing components retained the previous effect");
        bus.inventory().setStackInSlot(0, named.copy());
        var restricted = new ArrayList<>(snapshot.definitions());
        restricted.replaceAll(
                definition -> definition.effect().id().equals(namedDefinition.effect().id()) ? new UpgradeDefinition(
                        definition.item(),
                        definition.effect(),
                        new UpgradeCompatibility(Set.of(id("different_machine")), Set.of()),
                        definition.components()) : definition);
        UpgradeCatalogService.replaceDefinitions(restricted);
        bus.serverTick();
        factory.serverTick();
        var denied = UpgradeBusPayloads.capture(7, bus);
        helper.assertTrue(
                denied.valid() && denied.entries().isEmpty() && denied.incompatible().equals(List.of(namedDefinition.effect().id())) && factory.scheduler().channels().getFirst().parallelLimit() == 1 && UpgradeEntryResolver.resolve(named, MACHINE).isEmpty(),
                "A machine-incompatible exact match fell back to the generic upgrade");

        var withoutNamed = snapshot.definitions().stream()
                .filter(definition -> !definition.effect().id().equals(namedDefinition.effect().id())).toList();
        UpgradeCatalogService.replaceDefinitions(withoutNamed);
        bus.serverTick();
        factory.serverTick();
        var fallback = UpgradeBusPayloads.capture(7, bus);
        helper.assertTrue(
                factory.scheduler().channels().getFirst().parallelLimit() == 3 && fallback.incompatible().isEmpty() && fallback.entries().getFirst().id().equals(id("test_component_fallback")) && ItemStack.matches(before, bus.inventory().getStackInSlot(0)),
                "Removing an exact definition did not expose the generic rule without rewriting the item");

        var exactOnly = withoutNamed.stream()
                .filter(definition -> !definition.item().equals(PAPER) || definition.exactComponents()).toList();
        UpgradeCatalogService.replaceDefinitions(exactOnly);
        bus.serverTick();
        factory.serverTick();
        helper.assertTrue(
                bus.upgradeCatalogValid() && bus.upgradeCatalog().entries().isEmpty() && factory.scheduler().channels().getFirst().parallelLimit() == 1,
                "Unmatched ordinary component variants invalidated the bus or retained a stale effect");
    }

    private static void verifyRejectedCandidates(GameTestHelper helper, UpgradeCatalogService.Snapshot snapshot) {
        var effect = new UpgradeEntry(id("component_conflict"), 1, 1, 1, 1, 1, 1, 1);
        var unknown = new HashMap<String, Object>();
        unknown.put("mmcece:absent_component", new HashMap<String, Object>());
        var invalid = new UpgradeDefinition(PAPER, effect, UpgradeCompatibility.unrestricted(), unknown);
        var duplicate = snapshot.byItem().get(PAPER).getFirst();
        for (var definition : List.of(invalid, duplicate)) {
            var definitions = new ArrayList<>(snapshot.definitions());
            definitions.add(definition);
            try {
                UpgradeCatalogService.replaceDefinitions(definitions);
                helper.fail("Unknown component or duplicate upgrade matcher was published");
            } catch (IllegalArgumentException expected) {
                helper.assertTrue(
                        UpgradeCatalogService.snapshot() == snapshot,
                        "Rejected matcher partially replaced the catalog");
            }
        }
        verifyMultipleTypes(helper, snapshot, effect);
    }

    private static void verifyMultipleTypes(GameTestHelper helper, UpgradeCatalogService.Snapshot snapshot, UpgradeEntry extra) {
        var fixed = snapshot.byItem().get(PAPER).stream().filter(definition -> !definition.exactComponents()).findFirst()
                .orElseThrow();
        var additional = new UpgradeDefinition(PAPER, extra);
        var explicit = new UpgradeEntry(id("explicit"), 4, 1, 1, 1, 1, 1, 1);
        var explicitType = scriptType(new UpgradeDefinition(PAPER, explicit));
        try {
            UpgradeCatalogService.replaceDefinitions(
                    List.of(fixed, additional),
                    Map.of(extra.id(), scriptType(additional), explicit.id(), explicitType),
                    Set.of(PAPER));
            var source = new ItemStack(Items.PAPER, 5);
            var withExtra = UpgradeEntryResolver.withType(source, extra.id());
            var withBoth = UpgradeEntryResolver.withType(withExtra, explicit.id());
            var reversed = UpgradeEntryResolver.withType(UpgradeEntryResolver.withType(source, explicit.id()), extra.id());
            helper.assertTrue(
                    ItemStack.isSameItemSameComponents(withBoth, reversed) && withBoth.isStackable() && ItemStack.matches(source, new ItemStack(Items.PAPER, 5)),
                    "Appending the same upgrades in reverse order changed stacking identity or modified the original stack");
            var catalog = UpgradeCatalogService.snapshot();
            helper.assertTrue(
                    catalog.matches(source).size() == 2 && catalog.matches(withExtra).size() == 2 && catalog.matches(withBoth).size() == 3 && catalog.matches(UpgradeEntryResolver.withType(withBoth, explicit.id())).size() == 3,
                    "Fixed and explicit types were lost or counted twice");
            var context = UpgradeBusContext
                    .compile(catalog, List.of(withBoth), MACHINE, BlockPos.ZERO, 1, UpgradeBusDataHandlers.State.empty());
            helper.assertTrue(
                    context.valid() && context.catalog().entries().size() == 3 && context.restrictions().stream().allMatch(installed -> installed.count() == 5),
                    "One physical stack did not apply all installed types and their counts");
            var charge = new UpgradeStartCost.Total(0, 1).plus(new UpgradeStartCost(0, 1));
            helper.assertTrue(
                    charge.maxRuns(source) == 2 && charge.apply(source, 2).getCount() == 1 && source.getCount() == 5,
                    "Two types spent the same physical items twice");
            var tool = new ItemStack(Items.IRON_PICKAXE);
            tool.setDamageValue(tool.getMaxDamage() - 3);
            var wear = new UpgradeStartCost.Total(1, 0).plus(new UpgradeStartCost(1, 0));
            helper.assertTrue(
                    wear.maxRuns(tool) == 2 && wear.apply(tool, 2).isEmpty(),
                    "Combined durability cost counted final breakage twice");
            verifyAppendedExactCosts(helper, snapshot, fixed, explicitType);
            verifyEmptyCustomDataCosts(helper, snapshot, explicitType, scriptType(additional));
        } finally {
            UpgradeCatalogService.replaceDefinitions(snapshot.definitions(), snapshot.types(), snapshot.supportedItems());
        }
    }

    private static void verifyAppendedExactCosts(GameTestHelper helper, UpgradeCatalogService.Snapshot snapshot, UpgradeDefinition fallback, UpgradeScriptType explicit) {
        var named = paper("Exact Upgrade", 5);
        var tagged = new ItemStack(Items.PAPER, 5);
        var data = new CompoundTag();
        data.putInt("variant", 1);
        tagged.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        var namedDefinition = withConsumeCost(snapshot.match(named).orElseThrow(), 2);
        var taggedDefinition = withConsumeCost(snapshot.match(tagged).orElseThrow(), 3);
        UpgradeCatalogService.replaceDefinitions(
                List.of(fallback, namedDefinition, taggedDefinition),
                Map.of(explicit.type().id(), explicit),
                Set.of(PAPER));
        assertAppendedDefinition(helper, named, explicit.type().id(), namedDefinition);
        assertAppendedDefinition(helper, tagged, explicit.type().id(), taggedDefinition);
        var different = tagged.copy();
        data.putInt("variant", 2);
        different.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        assertAppendedDefinition(helper, different, explicit.type().id(), fallback);
    }

    private static UpgradeDefinition withConsumeCost(UpgradeDefinition definition, int consume) {
        return new UpgradeDefinition(
                definition.item(),
                definition.effect(),
                definition.compatibility(),
                definition.components(),
                null,
                null,
                null,
                new UpgradeStartCost(0, consume));
    }

    private static void verifyEmptyCustomDataCosts(GameTestHelper helper, UpgradeCatalogService.Snapshot snapshot, UpgradeScriptType first, UpgradeScriptType second) {
        var absent = new ItemStack(Items.PAPER, 5);
        var empty = absent.copy();
        empty.set(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        var absentRule = withConsumeCost(snapshot.match(absent).orElseThrow(), 2);
        var components = new HashMap<String, Object>();
        components.put("minecraft:custom_data", "{}");
        var emptyRule = withConsumeCost(
                new UpgradeDefinition(
                        PAPER,
                        new UpgradeEntry(id("explicit_empty_data"), 1, 1, 1, 1, 1, 1, 1),
                        UpgradeCompatibility.unrestricted(),
                        components),
                3);
        UpgradeCatalogService.replaceDefinitions(
                List.of(absentRule, emptyRule),
                Map.of(first.type().id(), first, second.type().id(), second),
                Set.of(PAPER));
        verifyCustomDataAfterReload(helper, absent, absentRule, first.type().id(), second.type().id());
        verifyCustomDataAfterReload(helper, empty, emptyRule, first.type().id(), second.type().id());
    }

    private static void verifyCustomDataAfterReload(GameTestHelper helper, ItemStack source, UpgradeDefinition expected, ResourceLocation first, ResourceLocation second) {
        var registries = helper.getLevel().registryAccess();
        var original = source.copy();
        assertInstalledDefinition(helper, source, expected);
        var once = UpgradeEntryResolver.withType(source, first);
        assertInstalledDefinition(helper, once, expected, first);
        var repeated = UpgradeEntryResolver.withType(once, first);
        helper.assertTrue(ItemStack.matches(once, repeated), "Repeating a type changed the encoded stack");
        var restored = ItemStack.parse(registries, repeated.save(registries)).orElseThrow();
        assertInstalledDefinition(helper, restored, expected, first);
        var both = UpgradeEntryResolver.withType(restored, second);
        assertInstalledDefinition(helper, both, expected, first, second);
        var restoredBoth = ItemStack.parse(registries, both.save(registries)).orElseThrow();
        assertInstalledDefinition(helper, restoredBoth, expected, first, second);
        helper.assertTrue(ItemStack.matches(source, original), "Appending upgrades modified the original stack");
    }

    private static void assertAppendedDefinition(GameTestHelper helper, ItemStack source, ResourceLocation explicit, UpgradeDefinition expected) {
        var original = source.copy();
        var upgraded = UpgradeEntryResolver.withType(source, explicit);
        assertInstalledDefinition(helper, upgraded, expected, explicit);
        helper.assertTrue(ItemStack.matches(source, original), "Appending an upgrade modified the original stack");
    }

    private static void assertInstalledDefinition(GameTestHelper helper, ItemStack stack, UpgradeDefinition expected, ResourceLocation... explicit) {
        var catalog = UpgradeCatalogService.snapshot();
        var context = UpgradeBusContext
                .compile(catalog, List.of(stack), MACHINE, BlockPos.ZERO, 1, UpgradeBusDataHandlers.State.empty());
        var ids = context.catalog().entries().stream().map(UpgradeEntry::id).sorted().toList();
        var expectedIds = new ArrayList<>(List.of(explicit));
        expectedIds.add(expected.effect().id());
        helper.assertTrue(
                context.valid() && ids.equals(expectedIds.stream().sorted().toList()),
                "Expected " + expectedIds + " but the upgrade bus applied " + ids);
        int consume = expected.startCost().consume();
        if (consume == 0) {
            helper.assertTrue(context.costs().isEmpty(), "Unmatched custom data activated an exact upgrade cost");
        } else {
            helper.assertTrue(
                    context.costs().size() == 1 && context.costs().getFirst().stackSlot() == 0 && context.costs().getFirst().cost().consume() == consume && context.costs().getFirst().cost().apply(stack, 1).getCount() == stack.getCount() - consume,
                    "Appending an upgrade dropped the exact source cost for " + expected.effect().id());
        }
    }

    private static UpgradeScriptType scriptType(UpgradeDefinition definition) {
        var id = definition.effect().id();
        return new UpgradeScriptType(new UpgradeType(id, id.toString(), 1, 64, false, List.of()), definition, null, null);
    }

    private static void assertEffect(GameTestHelper helper, ItemStack stack, String definition, int parallel) {
        var selected = UpgradeEntryResolver.resolve(stack).orElseThrow();
        helper.assertTrue(
                selected.id().equals(id(definition)) && selected.parallelAdd() == parallel,
                "Wrong component upgrade: " + stack + " -> " + selected);
    }

    private static ItemStack paper(String name, int count) {
        var stack = new ItemStack(Items.PAPER, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));

        return stack;
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("mmcece", path);
    }
}

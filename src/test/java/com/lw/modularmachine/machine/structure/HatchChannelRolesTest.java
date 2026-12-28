package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.assembly.AssemblyPattern;
import com.lw.modularmachine.machine.assembly.ProjectionRules;
import com.lw.modularmachine.machine.component.HatchBlockVariants;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchChannel;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchInputGroup;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.controller.ControllerEnergyTransfer;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.selection.RangedSelectionService;
import com.lw.modularmachine.machine.structure.definition.LogicalHatchIds;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.registries.RegistryManager;
import net.neoforged.neoforge.registries.RegistrySnapshot;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Isolated
class HatchChannelRolesTest {

    private static RegistrySnapshot originalBlocks;

    private static final HatchDefinition SINGLE = HatchDefinition.single("single", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst());
    private static final HatchDefinition DUAL = HatchBuilder.create("dual")
            .channel("items", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
            .channel("fluids", HatchKind.FLUID_INPUT, HatchTier.FLUIDS.getFirst())
            .build();
    private static final HatchDefinition POWER = HatchBuilder.create("power")
            .channel("items", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
            .channel("left", HatchKind.ENERGY_INPUT, HatchTier.ENERGY.getFirst())
            .channel("right", HatchKind.ENERGY_INPUT, HatchTier.ENERGY.getFirst())
            .build();
    private static final HatchDefinition GENERATOR = HatchBuilder.create("generator")
            .channel("fluids", HatchKind.FLUID_INPUT, HatchTier.FLUIDS.getFirst())
            .channel("power", HatchKind.ENERGY_OUTPUT, HatchTier.ENERGY.getFirst())
            .build();
    private static FixtureBlock generator;
    private static FixtureBlock cell;
    private static FixtureBlock power;
    private static FixtureBlock dual;
    private static FixtureBlock single;
    private static StateOrientationAdapters.RegistrySnapshot snapshot;

    @BeforeAll
    static void setup() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Minecraft constructs intrusive holders, even for temporary blocks. Restore the registry after this class.
        var registry = (MappedRegistry<Block>) BuiltInRegistries.BLOCK;
        originalBlocks = new RegistrySnapshot(registry, true);
        registry.unfreeze();
        power = Registry.register(registry, ResourceLocation.parse("test:power"), new FixtureBlock(POWER));
        dual = Registry.register(registry, ResourceLocation.parse("test:dual"), new FixtureBlock(DUAL));
        generator = Registry.register(registry, ResourceLocation.parse("test:generator"), new FixtureBlock(GENERATOR));
        cell = Registry.register(registry, ResourceLocation.parse("test:cell"),
                new FixtureBlock(HatchDefinition.single("cell", HatchKind.ENERGY_INPUT, HatchTier.ENERGY.getFirst())));
        for (var entry : HatchBlockVariants.forKind(HatchKind.ITEM_INPUT).tiers().entrySet()) {
            var definition = HatchDefinition.single(entry.getValue().getPath(), HatchKind.ITEM_INPUT, entry.getKey());
            var block = Registry.register(registry, entry.getValue(), new FixtureBlock(definition));
            if (entry.getKey().equals(HatchTier.ITEMS.getFirst())) {
                single = block;
            }
        }
        HatchBlockVariants.forKind(HatchKind.ITEM_INPUT).network().ifPresent(id -> Registry.register(registry, id,
                new FixtureBlock(HatchDefinition.single(id.getPath(), HatchSpec.network(HatchKind.ITEM_INPUT)))));
        registry.freeze();
        HatchBlockVariants.installRegistered(Map.of(ResourceLocation.parse("test:power"), power, ResourceLocation.parse("test:dual"), dual));
        var blocks = new HashMap<ResourceLocation, StateOrientationAdapters.BlockSnapshot>();
        for (var entry : Map.of("test:power", power, "test:dual", dual, "test:generator", generator, "test:single", single, "test:shell", Blocks.STONE,
                "mmcece:item_input_bus_tiny", single, "test:cell", cell).entrySet()) {
            var id = ResourceLocation.parse(entry.getKey());
            blocks.put(id, new StateOrientationAdapters.BlockSnapshot(id, entry.getValue(), Map.of()));
        }
        snapshot = new StateOrientationAdapters.RegistrySnapshot(blocks);
    }

    @AfterAll
    static void restoreBlocks() {
        HatchBlockVariants.installRegistered(Map.of());
        if (originalBlocks != null) {
            RegistryManager.applySnapshot(Map.of(BuiltInRegistries.BLOCK.key().location(), originalBlocks), false);
            assertFalse(BuiltInRegistries.BLOCK.containsKey(ResourceLocation.parse("test:dual")));
        }
    }

    private static MachineDefinition parse(String source) {
        return MachineDefinitionParser.parse(ResourceLocation.parse("test:channels"), JsonParser.parseString(source).getAsJsonObject(), snapshot);
    }

    private static CompiledStructure compile(MachineDefinition definition) {
        var builder = CompiledStructure.prepare(definition, new BlockPos(2, 8, 4), MachineOrientation.IDENTITY);
        while (!builder.complete()) {
            builder.advance(1);
        }

        return builder.result();
    }

    private static StructureRoles match(CompiledStructure pattern, StructureRoles previous, Block block) {
        var state = block.defaultBlockState();
        var reference = pattern.modifierPlan().referenceSnapshot(pattern, previous, index -> state, ignored -> false);
        assertEquals(VerificationFailure.NONE, reference.failure());
        assertTrue(pattern.matchSnapshot(0, state, CheckResult.MATCH) == CheckResult.MATCH || pattern.modifierPlan().allows(0, reference));

        return reference.roles;
    }

    @Test
    void logicalIdsPreserveExistingNamesAndDoNotDependOnOrder() {
        var original = "line/main";
        assertEquals(original, LogicalHatchIds.of(original, SINGLE, "main"));
        var custom = HatchBuilder.create("custom").channel("named", SINGLE.singleChannel().spec()).build();
        assertEquals(original, LogicalHatchIds.of(original, custom, "named"));
        assertEquals("line/main/items", LogicalHatchIds.of(original, DUAL, "items"));
        assertEquals("line/main/items", LogicalHatchIds.of(original, new HatchDefinition("dual", DUAL.channels().reversed()), "items"));
        assertEquals(128, LogicalHatchIds.of("s".repeat(128), SINGLE, "main").length());
        assertEquals(128, LogicalHatchIds.of("m".repeat(121), DUAL, "fluids").length());
        assertThrows(IllegalArgumentException.class, () -> LogicalHatchIds.of("m".repeat(122), DUAL, "fluids"));
        assertThrows(IllegalArgumentException.class, () -> LogicalHatchIds.of(original, DUAL, "unknown"));
    }

    @Test
    void oneCheckedBlockGivesTwoChannelsAndOneBuildMaterial() {
        var definition = parse("""
                {"parts":[{"part_id":"feed","offset":[1,0,0],"block":"test:dual","selector":"north"}]}
                """);
        var pattern = compile(definition);
        var part = definition.parts().getFirst();
        assertEquals(List.of(0), pattern.recipePartIndices());
        assertEquals(1, pattern.groups()[0].length);
        assertTrue(part.acceptsHatch(HatchKind.ITEM_INPUT));
        assertTrue(part.acceptsHatch(HatchKind.FLUID_INPUT));
        var host = new FixtureHost(DUAL);
        assertEquals(CheckResult.MATCH, CompiledStructure.checkDetails(dual.defaultBlockState(), part, () -> host));
        assertEquals(CheckResult.UNSUPPORTED, CompiledStructure.checkDetails(dual.defaultBlockState(), part, () -> new FixtureHost(SINGLE)));
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var saved = host.saveWithoutMetadata(registries);
        saved.getCompound("mmcece_fluids").putInt("schema", 99);
        host.loadWithComponents(saved, registries);
        assertTrue(host.resources().schemaSupported());
        assertEquals(CheckResult.UNSUPPORTED, CompiledStructure.checkDetails(dual.defaultBlockState(), part, () -> host));
        assertEquals(CheckResult.UNAVAILABLE, CompiledStructure.checkDetails(dual.defaultBlockState(), part, () -> null));
        var roles = match(pattern, null, dual);
        var position = new BlockPos(3, 8, 4);
        assertEquals(List.of(
                new StructureRoles.ChannelBinding(0, position, "feed", "feed/items", "items", HatchKind.ITEM_INPUT, "north"),
                new StructureRoles.ChannelBinding(0, position, "feed", "feed/fluids", "fluids", HatchKind.FLUID_INPUT, "north")), roles.channels().toList());
        assertTrue(roles.bindings().isEmpty());
        assertEquals("north", roles.selector(position));
        assertThrows(UnsupportedOperationException.class, () -> roles.channels(0).clear());
        assertNull(roles.part(0).rule().hatch());
        assertEquals(1, ProjectionRules.compile(definition, MachineOrientation.IDENTITY, List.of()).size());
        var plan = AssemblyPattern.compile(definition, 1, BlockPos.ZERO, MachineOrientation.IDENTITY);
        assertEquals(1, plan.parts().size());
        assertEquals(List.of(dual.defaultBlockState()), plan.parts().getFirst().states());
        assertTrue(plan.parts().getFirst().matches(dual.defaultBlockState()));
    }

    @Test
    void sameKindChannelsHaveDistinctLogicalIdsAndOneEnergyIndex() {
        var pattern = compile(parse("""
                {"parts":[{"part_id":"slot","offset":[1,0,0],"block":["test:power","test:single"]}]}
                """));
        var powered = match(pattern, null, power);
        var items = match(pattern, powered, single);
        assertEquals(List.of(0), powered.energyPartIndices());
        assertTrue(items.energyPartIndices().isEmpty());
        assertEquals(List.of("slot/left", "slot/right"), powered.channels()
                .filter(channel -> channel.kind() == HatchKind.ENERGY_INPUT)
                .map(StructureRoles.ChannelBinding::logicalId).toList());
    }

    @Test
    void mixedListUsesOnlyMatchedChannelsAndRetainsEarlierProof() {
        var pattern = compile(parse("""
                {"parts":[{"part_id":"slot","offset":[1,0,0],"block":["item_input","test:dual","test:shell"]}]}
                """));
        var first = match(pattern, null, single);
        var second = match(pattern, first, dual);
        var last = match(pattern, second, Blocks.STONE);
        assertTrue(last.channels(0).isEmpty());
        assertEquals(2, second.channels(0).size());
        assertEquals("slot", first.channels(0).getFirst().logicalId());
        assertEquals(HatchKind.ITEM_INPUT, first.part(0).rule().hatch());
        assertEquals(List.of(single, dual, power, Blocks.STONE), AssemblyPattern.compile(pattern.definition, 1, BlockPos.ZERO, MachineOrientation.IDENTITY)
                .parts().getFirst().states().stream().map(state -> state.getBlock()).toList());
    }

    @Test
    void aliasAndProjectionIntersectionIncludeCombinedBlocks() {
        var definition = parse("""
                {"parts":[{"part_id":"slot","offset":[1,0,0],"block":"item_input"}],
                 "structure_modifiers":[{"id":"restrict","allow_replacement":false,
                   "parts":[{"part_id":"slot","block":["test:dual","test:single"]}],"modifiers":[]}]}
                """);
        var rule = definition.parts().getFirst().rule();
        assertTrue(rule.matches(single.defaultBlockState()));
        assertTrue(rule.matches(dual.defaultBlockState()));
        var roles = new StructureRoles(compile(definition));
        assertEquals("slot", roles.channels(0).getFirst().logicalId());
        assertEquals("main", roles.channels(0).getFirst().channelId());
        var projection = ProjectionRules.compile(definition, MachineOrientation.IDENTITY, List.of("restrict")).getFirst();
        assertEquals(List.of(dual, single), projection.alternatives().stream().map(MachineDefinition.Alternative::block).toList());
    }

    @Test
    void typedAliasTracksAllChannelsOfTheActualBlockAcrossReplacements() {
        var source = """
                {"parts":[{"part_id":"feed","offset":[1,0,0],"block":"item_input","selector":"north"}]}
                """;
        var pattern = compile(parse(source));
        var combined = match(pattern, null, dual);
        var powered = match(pattern, combined, power);
        var ordinary = match(pattern, powered, single);
        assertEquals(List.of(0), pattern.recipePartIndices());
        assertEquals(List.of("feed/items", "feed/fluids"), combined.channels().map(StructureRoles.ChannelBinding::logicalId).toList());
        assertTrue(combined.channels().allMatch(channel -> channel.selector().equals("north")));
        assertEquals(List.of(0), powered.energyPartIndices());
        assertEquals(3, powered.channels(0).size());
        assertTrue(ordinary.energyPartIndices().isEmpty());
        assertEquals(List.of("feed"), ordinary.channels().map(StructureRoles.ChannelBinding::logicalId).toList());
        var fluid = compile(parse(source.replace("item_input", "fluid_input")));
        assertEquals(combined.channels(0), match(fluid, null, dual).channels(0));
        assertFalse(fluid.definition.parts().getFirst().rule().matches(single.defaultBlockState()));
    }

    @Test
    void projectionOfTwoDifferentAliasesRequiresBothChannelsAtOnePosition() {
        var source = """
                {"parts":[{"part_id":"slot","offset":[1,0,0],"block":"item_input"}],
                 "structure_modifiers":[{"id":"restrict","allow_replacement":false,
                   "parts":[{"part_id":"slot","block":"fluid_input"}],"modifiers":[]}]}
                """;
        var projection = ProjectionRules.compile(parse(source), MachineOrientation.IDENTITY, List.of("restrict")).getFirst();
        assertEquals(List.of(dual), projection.alternatives().stream().map(MachineDefinition.Alternative::block).toList());
        assertThrows(ProjectionRules.SelectionException.class,
                () -> ProjectionRules.compile(parse(source.replace("fluid_input", "fluid_output")), MachineOrientation.IDENTITY, List.of("restrict")));
    }

    @Test
    void fieldCountsOnlyChannelsOfTheRequestedDirection() {
        var duplex = HatchBuilder.create("duplex")
                .channel("in", HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst())
                .channel("out", HatchKind.ITEM_OUTPUT, HatchTier.ITEMS.getFirst())
                .build();
        var host = new FixtureHost(duplex);
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        when(level.getServer()).thenReturn(server);
        when(server.isSameThread()).thenReturn(true);
        when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(host);
        when(level.getBlockState(BlockPos.ZERO)).thenReturn(Blocks.CHEST.defaultBlockState());
        host.setLevel(level);
        host.hatchChannels().getLast().resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 3));
        var field = new MachineDefinition.FieldCondition("item_count", 3, 3);
        assertFalse(field.matches(host, HatchKind.ITEM_INPUT));
        assertTrue(field.matches(host, HatchKind.ITEM_OUTPUT));
        host.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 3));
        assertTrue(field.matches(host, HatchKind.ITEM_INPUT));
    }

    @Test
    void twoReplacementAliasesAgreeOnTheSamePhysicalHatch() {
        var pattern = compile(parse("""
                {"parts":[{"part_id":"slot","offset":[1,0,0],"block":"test:shell"}],
                 "structure_modifiers":[
                    {"id":"item","parts":[{"part_id":"slot","block":"item_input"}],"modifiers":[]},
                    {"id":"fluid","parts":[{"part_id":"slot","block":"fluid_input"}],"modifiers":[]}]}
                """));
        var roles = match(pattern, null, dual);
        assertEquals(List.of("slot/items", "slot/fluids"), roles.channels().map(StructureRoles.ChannelBinding::logicalId).toList());
    }

    @Test
    void replacementBindsTheActualChannelsAndSelector() {
        var pattern = compile(parse("""
                {"parts":[{"part_id":"slot","offset":[1,0,0],"block":"test:shell"}],
                 "structure_modifiers":[{"id":"upgrade","parts":[{"part_id":"slot","block":"test:dual","selector":"feed"}],"modifiers":[]}]}
                """));
        var active = match(pattern, null, dual);
        assertEquals(List.of("slot/items", "slot/fluids"), active.channels().map(StructureRoles.ChannelBinding::logicalId).toList());
        assertTrue(active.channels().allMatch(channel -> channel.selector().equals("feed")));
        assertTrue(match(pattern, active, Blocks.STONE).channels(0).isEmpty());
    }

    @Test
    void aliasCatalogAppendsCombinedBlocksAfterTiersAndOptionalNetwork() {
        var expected = new ArrayList<ResourceLocation>();
        for (var tier : List.of("tiny", "small", "normal", "reinforced", "big", "huge", "ludicrous")) {
            expected.add(ResourceLocation.parse("mmcece:item_input_bus_" + tier));
        }
        var variants = HatchBlockVariants.forKind(HatchKind.ITEM_INPUT);
        if (variants.network().isPresent()) {
            expected.add(ResourceLocation.parse("mmcece:me_item_input_bus"));
        }
        expected.add(ResourceLocation.parse("test:dual"));
        expected.add(ResourceLocation.parse("test:power"));
        var candidates = new LinkedHashSet<ResourceLocation>();
        assertTrue(HatchBlockVariants.collectCandidate("item_input", candidates));
        assertTrue(HatchBlockVariants.collectCandidate("ITEM_INPUT_BUS", candidates));
        assertEquals(expected, List.copyOf(candidates));
        assertEquals(expected, variants.ids());
        var definition = parse("""
                {"parts":[{"offset":[1,0,0],"block":"item_input"}]}
                """);
        var plan = AssemblyPattern.compile(definition, 1, BlockPos.ZERO, MachineOrientation.IDENTITY);
        assertEquals(expected, plan.parts().getFirst().states().stream().map(state -> BuiltInRegistries.BLOCK.getKey(state.getBlock())).toList());
        assertThrows(UnsupportedOperationException.class, variants.ids()::clear);
        for (var kind : HatchKind.values()) {
            assertEquals(kind == HatchKind.ITEM_INPUT || kind == HatchKind.FLUID_INPUT, dual.matchesAlias(kind));
        }
    }

    @Test
    void selectionUsesExactCombinedIdentityAndLegacySingleAlias() {
        assertEquals("test:dual", dual.selectionId(ResourceLocation.parse("test:dual")));
        assertEquals("item_input", RangedSelectionService.exportPart(single.defaultBlockState(), MachineOrientation.IDENTITY, BlockPos.ZERO).get("block").getAsString());
        assertEquals("test:dual", RangedSelectionService.exportPart(dual.defaultBlockState(), MachineOrientation.IDENTITY, BlockPos.ZERO).get("block").getAsString());
    }

    @Test
    void collisionsWithPhysicalPartsAndReplacementCandidatesFailDuringCompilation() {
        var mixed = """
                {"parts":[{"part_id":"slot/items","offset":[1,0,0],"block":"test:shell"},
                          {"part_id":"slot","offset":[2,0,0],"block":["test:single","test:dual"]}]}
                """;
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(mixed)).getMessage().contains("slot/items"));
        var alias = mixed.replace("[\"test:single\",\"test:dual\"]", "\"item_input\"");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(alias)).getMessage().contains("slot/items"));
        var replacement = """
                {"parts":[{"part_id":"slot","offset":[1,0,0],"block":"test:shell"},
                          {"part_id":"slot/fluids","offset":[2,0,0],"block":"fluid_input"}],
                 "structure_modifiers":[{"id":"upgrade","parts":[{"part_id":"slot","block":"test:dual"}],"modifiers":[]}]}
                """;
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(replacement)).getMessage().contains("slot/fluids"));
        assertThrows(IllegalArgumentException.class, () -> parse(mixed.replace("slot/items", "other").replace("slot", "a".repeat(122))));
    }

    @Test
    void fixedTransferRechecksIdentityAndRevisionAfterRevalidation() throws ReflectiveOperationException {
        var pattern = compile(parse("""
                {"operation":{"type":"energy_transfer","energy_per_tick":10},
                 "parts":[{"offset":[1,0,0],"block":"test:cell"},{"offset":[2,0,0],"block":"test:generator"}]}
                """));
        var owner = mock(ControllerServices.Host.class);
        var constructor = StructureService.Registration.class.getDeclaredConstructor(StructureAnchor.class, PreparedStructure.class);
        constructor.setAccessible(true);
        var ticket = constructor.newInstance(new StructureAnchor(owner), new PreparedStructure(pattern, 0));
        var reference = pattern.modifierPlan().referenceSnapshot(pattern, null,
                index -> (index == 0 ? cell : generator).defaultBlockState(), ignored -> false);
        ticket.publishRoles(reference.roles);
        assertEquals("power", ticket.roles().energyOutputChannel().channelId());
        when(owner.structureRegistration()).thenReturn(ticket);
        when(owner.canCommitProduction()).thenReturn(true);
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        when(level.getServer()).thenReturn(server);
        when(server.isSameThread()).thenReturn(true);
        var input = new FixtureHost(cell.hatchDefinition(), pattern.position(0));
        var oldOutput = new FixtureHost(GENERATOR, pattern.position(1));
        var replacement = new FixtureHost(GENERATOR, pattern.position(1));
        for (var host : List.of(input, oldOutput, replacement)) {
            host.setLevel(level);
            when(level.hasChunkAt(host.getBlockPos())).thenReturn(true);
            when(level.getBlockState(host.getBlockPos())).thenReturn(Blocks.CHEST.defaultBlockState());
        }
        var currentOutput = new AtomicReference<>(oldOutput);
        when(level.getBlockEntity(pattern.position(0))).thenReturn(input);
        when(level.getBlockEntity(pattern.position(1))).thenAnswer(call -> currentOutput.get());
        var source = input.resources("main").energy();
        var target = replacement.resources("power").energy();
        var transfer = new ControllerEnergyTransfer(owner);
        assertEquals(20, source.receiveEnergy(20, false));
        when(owner.revalidateStructure(ticket)).thenAnswer(call -> {
            assertFalse(transfer.advance(level, ticket));
            currentOutput.set(replacement);
            return true;
        }).thenAnswer(call -> {
            assertEquals(1, source.receiveEnergy(1, false));
            return true;
        }).thenReturn(true);
        assertFalse(transfer.advance(level, ticket));
        assertEquals(20, source.stored());
        assertEquals(0, oldOutput.resources("power").energy().committedAmount());
        assertEquals(0, target.stored());
        assertFalse(transfer.advance(level, ticket));
        assertEquals(21, source.stored());
        assertEquals(0, target.stored());
        assertTrue(transfer.advance(level, ticket));
        assertFalse(transfer.advance(level, ticket));
        assertEquals(11, source.stored());
        assertEquals(10, target.stored());
        assertEquals(1, transfer.successfulTransfers());
    }

    @Test
    void registeringAFluidHatchWithEnergyOutputDoesNotChangeTransferDeclarations() {
        var source = """
                {"operation":{"type":"energy_transfer","energy_per_tick":10},
                 "parts":[{"offset":[0,1,0],"block":"energy_input"},{"offset":[0,2,0],"block":"energy_output"}],
                 "dynamic_patterns":[{"id":"row","minimum":1,"maximum":2,"start_offset":[1,0,0],"step":[1,0,0],
                    "parts":[{"part_id":"feed","offset":[0,0,0],"block":"fluid_input"}]}]}
                """;
        var mixed = source.replace("\"fluid_input\"", "[\"fluid_input\",\"test:shell\"]");
        var original = Map.<ResourceLocation, Block>of(ResourceLocation.parse("test:power"), power, ResourceLocation.parse("test:dual"), dual);
        var registered = new HashMap<>(original);
        registered.put(ResourceLocation.parse("test:generator"), generator);
        assertEquals(10, parse(source).energyPerTick());
        assertEquals(10, parse(mixed).energyPerTick());
        try {
            HatchBlockVariants.installRegistered(registered);
            for (var declaration : List.of(source, mixed)) {
                var expanded = parse(declaration).resolveDynamic(Map.of("row", 1));
                var feed = expanded.parts().getLast();
                assertTrue(feed.acceptsHatch(HatchKind.FLUID_INPUT));
                assertFalse(feed.acceptsHatch(HatchKind.ENERGY_OUTPUT));
                assertTrue(feed.rule().matches(generator.defaultBlockState()));
                assertTrue(feed.resolveHatch(generator).acceptsHatch(HatchKind.ENERGY_OUTPUT));
            }
            for (var declaration : List.of("\"energy_output\"", "\"test:generator\"", "[\"fluid_input\",\"energy_output\"]",
                    "[\"fluid_input\",\"test:generator\"]", "[\"test:generator\",\"fluid_input\"]")) {
                var invalid = source.replace("\"fluid_input\"", declaration);
                assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(invalid)).getMessage().contains("fixed parts"));
            }
        } finally {
            HatchBlockVariants.installRegistered(original);
        }
    }

    @Test
    void transferCannotRelyOnIncidentalInputFromBaseOrReplacementAlias() {
        var source = """
                {"operation":{"type":"energy_transfer","energy_per_tick":10},
                 "parts":[{"part_id":"feed","offset":[1,0,0],"block":"item_input"},{"offset":[2,0,0],"block":"energy_output"}]}
                """;
        var replacement = """
                {"operation":{"type":"energy_transfer","energy_per_tick":10},
                 "parts":[{"part_id":"feed","offset":[1,0,0],"block":"test:shell"},{"offset":[2,0,0],"block":"energy_output"}],
                 "structure_modifiers":[{"id":"upgrade","parts":[{"part_id":"feed","block":"item_input"}],"modifiers":[]}]}
                """;
        for (var machine : List.of(source, replacement)) {
            for (var declaration : List.of("\"item_input\"", "[\"test:shell\",\"item_input\"]")) {
                var invalid = machine.replace("\"item_input\"", declaration);
                assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(invalid)).getMessage().contains("ENERGY_INPUT"));
            }
            assertEquals(10, parse(machine.replace("item_input", "energy_input")).energyPerTick());
            assertEquals(10, parse(machine.replace("\"item_input\"", "[\"item_input\",\"test:power\"]")).energyPerTick());
        }
        var pair = source.replace("item_input", "energy_input");
        var extra = pair.replace("\"parts\":[", "\"parts\":[{\"offset\":[3,0,0],\"block\":[\"item_input\",\"test:power\"]},");
        assertEquals(10, parse(extra).energyPerTick());
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(extra.replace("item_input", "energy_input")))
                .getMessage().contains("only one base port"));
    }

    @Test
    void dynamicExpansionChecksAllRepetitionWidthsAndPreservesSingleIds() {
        var dynamic = """
                {"parts":[{"part_id":"fixed","offset":[0,1,0],"block":"test:single"}],
                 "dynamic_patterns":[{"id":"row","minimum":1,"maximum":11,"start_offset":[1,0,0],"step":[1,0,0],
                    "parts":[{"part_id":"feed","offset":[0,0,0],"block":"test:dual"}]}]}
                """;
        var expanded = parse(dynamic).resolveDynamic(Map.of("row", 2));
        var pattern = compile(expanded);
        var reference = pattern.modifierPlan().referenceSnapshot(pattern, null, index -> (index == 0 ? single : dual).defaultBlockState(), ignored -> false);
        assertEquals(List.of("fixed", "dynamic:row:body:0:feed/items", "dynamic:row:body:0:feed/fluids",
                "dynamic:row:body:1:feed/items", "dynamic:row:body:1:feed/fluids"), reference.roles.channels().map(StructureRoles.ChannelBinding::logicalId).toList());
        var collision = dynamic.replace("fixed", "dynamic:row:body:7:feed/items");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(collision)).getMessage().contains("feed/items"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(collision.replace("test:dual", "fluid_input"))).getMessage().contains("feed/items"));
        String limit = "x".repeat(128 - "dynamic:row:body:0:/fluids".length());
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(dynamic.replace("feed", limit))).getMessage().contains("128"));
        var valid = parse(dynamic.replace("feed", limit).replace(":11,", ":10,"));
        assertEquals(11, valid.resolveDynamic(Map.of("row", 10)).parts().size());
    }

    @Test
    void fixedChannelCanOnlyConflictWithAnEndAtAPermittedLength() {
        var source = """
                {"parts":[{"part_id":"dynamic:row:end:7:feed","offset":[0,1,0],"block":"test:dual"}],
                 "dynamic_patterns":[{"id":"row","minimum":3,"maximum":8,"start_offset":[1,0,0],"step":[1,0,0],
                    "parts":[{"part_id":"body","offset":[0,0,0],"block":"test:shell"}],
                    "parts_end":[{"part_id":"feed/items","offset":[0,0,0],"block":"test:single"}]}]}
                """;
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(source)).getMessage().contains("row:end:7:feed/items"));
        assertDoesNotThrow(() -> parse(source.replace("end:7", "end:2")).resolveDynamic(Map.of("row", 3)));
        assertDoesNotThrow(() -> parse(source.replace("end:7", "end:9")).resolveDynamic(Map.of("row", 8)));
    }

    private static final class FixtureBlock extends Block implements HatchBlock {

        private final HatchDefinition definition;

        FixtureBlock(HatchDefinition definition) {
            super(BlockBehaviour.Properties.of());
            this.definition = definition;
        }

        @Override
        public HatchDefinition hatchDefinition() {
            return definition;
        }
    }

    private static final class FixtureHost extends MMBaseBlockEntity implements ResourceHatchHost {

        private final HatchInputGroup inputGroup = addComponent(new HatchInputGroup(this));

        @Override
        public HatchInputGroup inputGroup() {
            return inputGroup;
        }

        private final List<HatchChannel> channels;

        FixtureHost(HatchDefinition definition) {
            this(definition, BlockPos.ZERO);
        }

        FixtureHost(HatchDefinition definition, BlockPos position) {
            super(BlockEntityType.CHEST, position, Blocks.CHEST.defaultBlockState(), ClientSync.VISUAL);
            var hatches = new ArrayList<HatchChannel>();
            for (var channel : definition.channels()) {
                var hatch = addComponent(new ResourceHatchComponent(this, channel));
                addComponent(hatch.storage());
                hatches.add(hatch);
            }
            channels = List.copyOf(hatches);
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
}

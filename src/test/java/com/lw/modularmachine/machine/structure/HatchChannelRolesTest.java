package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.assembly.AssemblyPattern;
import com.lw.modularmachine.machine.assembly.ProjectionRules;
import com.lw.modularmachine.machine.component.HatchBlockVariants;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.HatchChannel;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.machine.component.HatchTier;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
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

import static org.junit.jupiter.api.Assertions.*;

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
        var blocks = new HashMap<ResourceLocation, StateOrientationAdapters.BlockSnapshot>();
        for (var entry : Map.of("test:power", power, "test:dual", dual, "test:single", single, "test:shell", Blocks.STONE,
                "mmcece:item_input_bus_tiny", single).entrySet()) {
            var id = ResourceLocation.parse(entry.getKey());
            blocks.put(id, new StateOrientationAdapters.BlockSnapshot(id, entry.getValue(), Map.of()));
        }
        snapshot = new StateOrientationAdapters.RegistrySnapshot(blocks);
    }

    @AfterAll
    static void restoreBlocks() {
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
        var saved = new CompoundTag();
        var unsupported = new CompoundTag();
        unsupported.putInt("schema", 99);
        saved.put("mmcece_fluids", unsupported);
        host.loadWithComponents(saved, RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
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
        assertEquals(List.of(single, dual, Blocks.STONE), AssemblyPattern.compile(pattern.definition, 1, BlockPos.ZERO, MachineOrientation.IDENTITY)
                .parts().getFirst().states().stream().map(state -> state.getBlock()).toList());
    }

    @Test
    void aliasAndProjectionIntersectionExcludeCombinedBlocks() {
        var definition = parse("""
                {"parts":[{"part_id":"slot","offset":[1,0,0],"block":"item_input"}],
                 "structure_modifiers":[{"id":"restrict","allow_replacement":false,
                   "parts":[{"part_id":"slot","block":["test:dual","test:single"]}],"modifiers":[]}]}
                """);
        var rule = definition.parts().getFirst().rule();
        assertTrue(rule.matches(single.defaultBlockState()));
        assertFalse(rule.matches(dual.defaultBlockState()));
        var roles = new StructureRoles(compile(definition));
        assertEquals("slot", roles.channels(0).getFirst().logicalId());
        assertEquals("main", roles.channels(0).getFirst().channelId());
        var projection = ProjectionRules.compile(definition, MachineOrientation.IDENTITY, List.of("restrict")).getFirst();
        assertEquals(List.of(single), projection.alternatives().stream().map(MachineDefinition.Alternative::block).toList());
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
    void legacyAliasCatalogKeepsTierOrderAndOptionalNetworkLast() {
        var expected = new ArrayList<ResourceLocation>();
        for (var tier : List.of("tiny", "small", "normal", "reinforced", "big", "huge", "ludicrous")) {
            expected.add(ResourceLocation.parse("mmcece:item_input_bus_" + tier));
        }
        var variants = HatchBlockVariants.forKind(HatchKind.ITEM_INPUT);
        if (variants.network().isPresent()) {
            expected.add(ResourceLocation.parse("mmcece:me_item_input_bus"));
        }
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
            assertFalse(dual.matchesAlias(kind));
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
        var replacement = """
                {"parts":[{"part_id":"slot","offset":[1,0,0],"block":"test:shell"},
                          {"part_id":"slot/fluids","offset":[2,0,0],"block":"fluid_input"}],
                 "structure_modifiers":[{"id":"upgrade","parts":[{"part_id":"slot","block":"test:dual"}],"modifiers":[]}]}
                """;
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse(replacement)).getMessage().contains("slot/fluids"));
        assertThrows(IllegalArgumentException.class, () -> parse(mixed.replace("slot/items", "other").replace("slot", "a".repeat(122))));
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

        private final List<HatchChannel> channels;

        FixtureHost(HatchDefinition definition) {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), ClientSync.VISUAL);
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

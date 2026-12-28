package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.orientation.OrientationPolicy;
import com.lw.modularmachine.machine.orientation.PropertySpace;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.InactiveProfiler;
import net.neoforged.fml.loading.LoadingModList;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Machine definition format and reload tests. */
class MachineDefinitionSchemaTest {

    @TempDir
    Path temporaryDirectory;

    private static final ResourceLocation ID = id("schema_unit");
    private static final StateOrientationAdapters.RegistrySnapshot EMPTY = new StateOrientationAdapters.RegistrySnapshot(
            Map.of());
    private static final String HATCHES = """
            {"parts":[
              {"offset":[1,0,0],"block":"energy_input"},
              {"offset":[-1,0,0],"block":"energy_output"}
            ]}
            """;

    @Test
    void translationKeysAreValidatedBeforePublicationAndNeverShortened() {
        var root = json(HATCHES);
        assertEquals("machine.mmcece.schema_unit", parse(root).translationKey());
        for (int length : new int[] { 511, 512 }) {
            String key = "字".repeat(length);
            root.addProperty("translation_key", key);
            assertEquals(key, parse(root).translationKey());
        }
        root.addProperty("translation_key", "b".repeat(513));
        var failure = assertThrows(JsonParseException.class, () -> parse(root));
        for (String expected : List.of(ID.toString(), "$.translation_key", "513", "512")) {
            assertTrue(failure.getMessage().contains(expected), failure.getMessage());
        }
        var generated = id("x".repeat(513 - "machine.mmcece.".length()));
        var invalid = assertThrows(
                JsonParseException.class,
                () -> MachineDefinitionParser.parse(generated, json(HATCHES), EMPTY));
        assertTrue(invalid.getMessage().contains("513"), invalid.getMessage());
        var valid = parse(json(HATCHES));
        assertThrows(
                IllegalArgumentException.class,
                () -> new MachineDefinition(
                        ID,
                        "a".repeat(513),
                        valid.parts(),
                        valid.energyPerTick(),
                        valid.orientationPolicy(),
                        valid.orientationCompilation()));
    }

    @Test
    void invalidTranslationDropsOnlyTheBrokenMachineAndRepairRestoresIt() throws Exception {
        var config = Files.createDirectory(temporaryDirectory.resolve("configuration"));
        var pack = Files.createDirectory(temporaryDirectory.resolve("pack"));
        var previous = StructureService.definitionsSnapshot();
        try {
            Files.writeString(config.resolve("valid.json"), HATCHES);
            Files.writeString(config.resolve("broken.json"), HATCHES);
            reloadFixturePack(config, pack).join();
            StructureService.commitStagedDefinitions(null, null);
            var accepted = StructureService.definitionsSnapshot();
            assertEquals(Set.of(id("valid"), id("broken")), accepted.keySet());
            long epoch = StructureService.definitionEpoch();
            var invalid = json(HATCHES);
            invalid.addProperty("translation_key", "a".repeat(513));
            Files.writeString(config.resolve("broken.json"), invalid.toString());
            reloadFixturePack(config, pack).join();
            assertSame(accepted, StructureService.definitionsSnapshot());
            assertEquals(Set.of(id("valid")), StructureService.definitionsSnapshot(null).keySet());
            StructureService.commitStagedDefinitions(null, null);
            assertEquals(epoch + 1, StructureService.definitionEpoch());
            assertNull(StructureService.definition(id("broken")));

            Files.writeString(config.resolve("broken.json"), HATCHES);
            reloadFixturePack(config, pack).join();
            StructureService.commitStagedDefinitions(null, null);
            assertEquals(accepted.keySet(), StructureService.definitionsSnapshot().keySet());
        } finally {
            StructureService.discardStagedDefinitions(null);
            StructureService.replaceDefinitions(previous);
        }
    }

    @Test
    void parallelColorFixturePassesReloadReferenceCollection() throws Exception {
        var fixtureId = id("test_parallel_color");
        JsonObject root;
        try (var reader = Files.newBufferedReader(
                Path.of("src/gameTest/resources/data/mmcece/mmcece/machines/test_parallel_color.json"),
                StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(reader).getAsJsonObject();
        }
        var references = MachineDefinitionParser.blockReferences(Map.of(fixtureId, root));
        assertEquals(
                List.of(
                        id("parallel_controller_infinite"),
                        id("parallel_controller_transcend"),
                        id("parallel_controller_dark_extreme"),
                        id("parallel_controller_photon"),
                        id("parallel_controller_daydream"),
                        id("parallel_controller_pig")),
                references.stream().map(reference -> reference.id()).toList());
    }

    @Test
    void schemaTwoKeepsHorizontalDefaultsAndResourceContracts() {
        JsonObject root = json(HATCHES);
        root.getAsJsonArray("parts").get(0).getAsJsonObject()
                .add("field", json("{\"name\":\"energy_stored\",\"min\":9,\"max\":20}"));
        root.add("operation", json("{\"type\":\"energy_transfer\",\"energy_per_tick\":128}"));
        var definition = parse(root);
        assertSame(OrientationPolicy.HORIZONTAL, definition.orientationPolicy());
        assertEquals(0x1111, definition.allowedOrientationMask());
        assertEquals("offset:1,0,0", definition.parts().getFirst().id());
        assertEquals(128, definition.energyPerTick());
        assertEquals(9, definition.parts().getFirst().field().min());
        assertEquals(20, definition.parts().getFirst().field().max());
        assertSame(PropertySpace.LOCAL, definition.parts().getFirst().propertiesSpace());
    }

    @Test
    void machineColorIsOptionalSixDigitRgb() {
        var defaultColor = parse(json(HATCHES));
        assertEquals(0xFFFFFF, defaultColor.color());

        JsonObject root = json(HATCHES);
        root.addProperty("color", "#12aBef");
        assertEquals(0x12ABEF, parse(root).color());

        root.addProperty("color", "FFF");
        assertPath(root, "$.color");

        root.remove("color");
        root.addProperty("machine_color", "#0A1b2C");
        assertEquals(0x0A1B2C, parse(root).color());

        root.addProperty("color", "#FFFFFF");
        assertPath(root, "Use only one of color or machine_color");
    }

    @Test
    void largeThreadLimitsStillRespectCoreCountsAndIntRange() {
        var root = json(HATCHES);
        root.add("factory", json("""
                {"maximum_extra_threads":512,"threads":[{"id":"core","core":true}]}
                """));
        assertEquals(513, parse(root).maximumFactoryThreads());
        root.getAsJsonObject("factory").addProperty("maximum_extra_threads", Integer.MAX_VALUE);
        assertPath(root, "$.factory.maximum_threads");
        root.add("factory", json("""
                {"maximum_threads":257,"threads":[]}
                """));
        assertEquals(257, parse(root).maximumFactoryThreads());
    }

    @Test
    void explicitNonCoreThreadDoesNotAddACoreSlotToTheExtraQuota() {
        var root = json(HATCHES);
        root.add("factory", json("""
                {"maximum_extra_threads":1,"threads":[
                  {"id":"extra","core":false,"allowed_recipes":["mmcece:extra_recipe"]},
                  {"id":"core","core":true,"allowed_recipes":["mmcece:core_recipe"]}
                ]}
                """));
        assertPath(root, "$.factory.threads[0].allowed_recipes");
        var extra = root.getAsJsonObject("factory").getAsJsonArray("threads").get(0).getAsJsonObject();
        extra.getAsJsonArray("allowed_recipes").remove(0);
        var definition = parse(root);

        assertEquals(2, definition.maximumFactoryThreads());
        assertEquals(1, definition.factoryPreset().maximumExtraThreads());
        assertFalse(definition.factoryPreset().isCore("extra"));
        assertTrue(definition.factoryPreset().isCore("core"));
    }

    @Test
    void omittedThreadCeilingDoesNotForceSingleRun() {
        var root = json(HATCHES);
        assertEquals(Integer.MAX_VALUE, parse(root).factoryPreset().threads().getFirst().parallelLimit());
        root.add("factory", json("""
                {"threads":[{"id":"auto"},{"id":"single","parallel_limit":1},{"id":"pair","parallel_limit":2}]}
                """));
        var threads = parse(root).factoryPreset().threads();
        assertEquals(Integer.MAX_VALUE, threads.get(0).parallelLimit());
        assertEquals(1, threads.get(1).parallelLimit());
        assertEquals(2, threads.get(2).parallelLimit());
    }

    @Test
    void machineSettingsUseFileValuesAndOnlyExplicitScriptOverrides() {
        var root = json(HATCHES);
        root.addProperty("has_factory", true);
        root.addProperty("parallelizable", false);
        root.addProperty("requires_blueprint", true);
        root.addProperty("prefix", "demo");
        root.add("parallel", json("{\"internal\":2,\"maximum\":9}"));
        root.add("factory", json("""
                {"maximum_extra_threads":1,"threads":[{"id":"core","allowed_recipes":["mmcece:one"]}]}
                """));
        root.add("operation", json("{\"type\":\"energy_transfer\",\"energy_per_tick\":128}"));
        var loaded = parse(root);
        assertTrue(loaded.hasFactory());
        assertFalse(loaded.parallelizable());
        assertTrue(loaded.requiresBlueprint());
        assertEquals(9, loaded.maxParallelism());
        assertEquals(2, loaded.maximumFactoryThreads());
        assertEquals(128, loaded.energyPerTick());
        var overrides = new MachineSettings.Overrides(
                null,
                0,
                15,
                null,
                -1,
                false,
                List.of(),
                List.of(),
                false,
                null,
                null,
                null);
        var declaration = new MachineDefinitionScripts.Declaration(new JsonObject(), Set.of(), overrides, List.of());
        var scripts = new MachineDefinitionScripts.Snapshot(1, Map.of(ID, declaration), Map.of());
        var updated = MachineDefinitionScripts.compile(scripts, () -> parse(root));
        assertFalse(updated.parallelizable());
        assertFalse(updated.requiresBlueprint());
        assertEquals(15, updated.maxParallelism());
        assertEquals(0, updated.internalParallelism());
        assertEquals("demo", updated.prefix());
        assertTrue(updated.factoryPreset().isCore("core"));
        assertEquals(9, parse(root).maxParallelism());
    }

    @Test
    void machineRolesAcceptLegacyNamesAndRejectAmbiguousOrInvalidSettings() {
        var root = json(HATCHES);
        root.addProperty("has-factory", true);
        root.addProperty("factory-only", true);
        assertTrue(parse(root).factoryOnly());
        assertTrue(parse(root).hasFactory());
        root.addProperty("has_factory", true);
        assertPath(root, "Use only one");
        root.remove("has-factory");
        root.addProperty("has_factory", "true");
        assertPath(root, "$.has_factory");
        root.remove("has_factory");
        root.addProperty("parallelizable", 0);
        assertPath(root, "$.parallelizable");
    }

    @Test
    void structuresRejectRecipeDeclarations() {
        for (var key : List.of("recipe_modifiers", "recipe_adapters")) {
            var root = json(HATCHES);
            root.add(key, new JsonObject());
            assertPath(root, "$." + key);
        }
    }

    @Test
    void structureBonusesCaptureVariablesAtNamedAndCoordinatePositions() {
        var root = json("""
                {"parts":[{"part_id":"shell","offset":[0,1,0],"block":"minecraft:stone"}],
                 "structure_modifiers":[{"id":"fast","parts":[{"part_id":"shell","block":"fast_blocks"}],
                   "modifiers":[{"target":"duration","io":"input","operation":"multiply","value":0.75}]}],
                 "modifiers":[{"x":0,"y":1,"z":0,"elements":["rich_blocks","minecraft:gold_block"],
                   "modifier":{"target":"modularmachinery:item","io":"output","operation":1,"multiplier":2}}]}
                """);
        var variables = MachineDefinitionVariables.parse(json("""
                {"fast_blocks":"minecraft:iron_block","rich_blocks":["minecraft:gold_block","minecraft:diamond_block"]}
                """), "bonuses.var.json");
        var expanded = variables.expandParts(root, "machine.json");
        var references = MachineDefinitionParser.blockReferences(Map.of(ID, expanded));
        assertEquals(
                List.of("minecraft:stone", "minecraft:iron_block", "minecraft:gold_block", "minecraft:diamond_block"),
                references.stream().map(reference -> reference.id().toString()).toList());
        var groups = StructureModifierJson.read(expanded, "$");
        assertEquals(2, groups.size());
        assertEquals(0.75, groups.getFirst().rules().getFirst().value());
        var bonus = groups.getLast().rules().getFirst();
        assertEquals("item", bonus.target().serialized());
        assertEquals("output", bonus.io().serialized());
        assertEquals("multiply", bonus.operation().serialized());
        assertEquals(2.0, bonus.value());
    }

    @Test
    void mixedHatchAliasesExpandAfterVariablesInCoordinatesAndDynamicTemplates() {
        var root = json("""
                {"parts":[{"offset":[1,0,0],"block":"minecraft:stone"}],
                 "modifiers":[{"x":1,"y":0,"z":0,"elements":"inputs","modifiers":[]}],
                 "dynamic-patterns":[{"id":"line","maximum":1,"step":[1,0,0],"parts-start":[
                   {"offset":[2,0,0],"block":"inputs"}],"parts":[{"offset":[3,0,0],"block":"minecraft:stone"}]}]}
                """);
        var variables = MachineDefinitionVariables
                .from(Map.of("inputs", List.of("mmcece:laser_input_hatch", "item_input")));
        var expanded = variables.expandParts(root, "machine.json");
        var captured = MachineDefinitionParser.collectReferences(Map.of(ID, expanded));
        var ids = captured.references().stream().map(reference -> reference.id().toString()).toList();
        var inputs = List.of(
                "mmcece:laser_input_hatch",
                "mmcece:item_input_bus_tiny",
                "mmcece:item_input_bus_small",
                "mmcece:item_input_bus_normal",
                "mmcece:item_input_bus_reinforced",
                "mmcece:item_input_bus_big",
                "mmcece:item_input_bus_huge",
                "mmcece:item_input_bus_ludicrous");
        var expected = new ArrayList<>(List.of("minecraft:stone"));
        expected.addAll(inputs);
        expected.addAll(inputs);
        expected.add("minecraft:stone");
        assertEquals(expected, ids);
        assertEquals(ids.size(), captured.cost().alternatives());

        var invalid = MachineDefinitionVariables.from(Map.of("inputs", List.of("item_input", "bad@id")))
                .expandParts(root, "machine.json");
        var filtered = MachineDefinitionParser.collectReferences(Map.of(ID, invalid));
        expected.removeIf("mmcece:laser_input_hatch"::equals);
        assertEquals(expected, filtered.references().stream().map(reference -> reference.id().toString()).toList());
        assertEquals(expected.size(), filtered.cost().alternatives());

        var coordinate = assertThrows(
                JsonParseException.class,
                () -> MachineDefinitionParser.blockReferencesForWrite(Map.of(ID, invalid)));
        assertTrue(coordinate.getMessage().contains("$.modifiers[0].elements[1]"), coordinate.getMessage());
        invalid.remove("modifiers");
        var dynamic = assertThrows(
                JsonParseException.class,
                () -> MachineDefinitionParser.blockReferencesForWrite(Map.of(ID, invalid)));
        assertTrue(dynamic.getMessage().contains("$.dynamic-patterns[0].parts-start[0].block[1]"), dynamic.getMessage());
    }

    @Test
    void mergedHatchCandidatesUseFirstOccurrenceAndCountOnlyDistinctBlocks() {
        var root = json("""
                {"parts":[{"offset":[1,0,0],"block":["mmcece:item_input_bus_normal","ITEM_INPUT_BUS",
                  "item_input","mmcece:item_input_bus_tiny","minecraft:item_input","item_output","ITEM_OUTPUT_BUS"],
                  "properties":{"facing":["north","south"]}}]}
                """);
        var captured = MachineDefinitionParser.collectReferences(Map.of(ID, root));
        var ids = captured.references().stream().map(reference -> reference.id().toString()).toList();
        assertEquals(15, ids.size());
        assertEquals(ids.size(), Set.copyOf(ids).size());
        assertEquals("mmcece:item_input_bus_normal", ids.getFirst());
        assertEquals("mmcece:item_input_bus_tiny", ids.get(1));
        assertEquals("minecraft:item_input", ids.get(7));
        assertEquals("mmcece:item_output_bus_tiny", ids.get(8));
        assertEquals(30, captured.cost().alternatives());
        assertTrue(captured.references().stream().allMatch(reference -> reference.properties().size() == 2));
    }

    @Test
    void coordinateBonusRejectsInvalidRulesAndMissingBlocks() {
        var root = json(HATCHES);
        root.add("modifiers", JsonParser.parseString("""
                [{"x":1,"y":0,"z":0,"elements":"minecraft:gold_block",
                  "modifier":{"target":"modularmachinery:item","io":"output","operation":2,"multiplier":2}}]
                """));
        assertPath(root, "$.modifiers[0].modifier.operation");
        var group = root.getAsJsonArray("modifiers").get(0).getAsJsonObject();
        group.getAsJsonObject("modifier").addProperty("operation", 1);
        group.getAsJsonObject("modifier").add("multiplier", JsonParser.parseString("0.1234567890123456789"));
        assertPath(root, "loses decimal precision");
        group.remove("elements");
        assertPath(root, "$.modifiers[0].elements");
    }

    @Test
    void formedDisplayAndControllerBoundingBoxAreValidated() {
        JsonObject root = json(HATCHES);
        root.addProperty("hide_components_when_formed", true);
        root.add("controller_bounding_box", JsonParser.parseString("[0.1,0.2,0.0,0.9,1.0,0.8]"));
        var definition = parse(root);
        assertTrue(definition.hideComponentsWhenFormed());
        assertEquals(0.1, definition.controllerBoundingBox().minX);
        assertEquals(0.8, definition.controllerBoundingBox().maxZ);

        root.add("controller_bounding_box", JsonParser.parseString("[-0.1,0,0,1,1,1]"));
        assertPath(root, "controller_bounding_box");
    }

    @Test
    void orientationAloneSelectsThePoseSpace() {
        var definition = parse(
                json(
                        "{\"parts\":[{\"offset\":[1,0,0],\"block\":\"energy_input\"},{\"offset\":[-1,0,0],\"block\":\"energy_output\"}]}"));
        assertSame(OrientationPolicy.HORIZONTAL, definition.orientationPolicy());
        assertEquals(0x1111, definition.allowedOrientationMask());
        var posed = parse(
                json(
                        "{\"orientation\":{\"policy\":\"all_24\"},\"parts\":[{\"offset\":[1,0,0],\"block\":\"energy_input\"},{\"offset\":[-1,0,0],\"block\":\"energy_output\"}]}"));
        assertEquals(MachineOrientation.ALL_MASK, posed.allowedOrientationMask());
    }

    @Test
    void schemaTwoDefaultsHorizontalAndExplicitAll24HasABoundedLazyCache() {
        assertEquals(0x1111, parse(json(HATCHES)).allowedOrientationMask());
        JsonObject root = all24();
        var definition = parse(root);
        assertEquals(MachineOrientation.ALL_MASK, definition.allowedOrientationMask());
        assertEquals(0, definition.orientationCompilation().cachedOrientationCount());
        var orientation = MachineOrientation.of(Direction.UP, 3);
        assertSame(definition.rulesFor(orientation), definition.rulesFor(orientation));
        assertEquals(1, definition.orientationCompilation().cachedOrientationCount());
        for (var value : MachineOrientation.all()) {
            definition.rulesFor(value);
        }
        assertEquals(24, definition.orientationCompilation().cachedOrientationCount());
        assertThrows(UnsupportedOperationException.class, () -> definition.rulesFor(orientation).clear());
        root.getAsJsonArray("parts").get(0).getAsJsonObject().addProperty("block", "item_input");
        assertEquals("energy_input", definition.parts().getFirst().rule().hatch().name().toLowerCase());
    }

    @Test
    void partIdsUseOriginalCoordinatesAndExplicitIdsSurviveReordering() {
        JsonObject root = json(HATCHES);
        root.getAsJsonArray("parts").get(0).getAsJsonObject().addProperty("part_id", "input");
        root.getAsJsonArray("parts").get(1).getAsJsonObject().addProperty("part_id", "output");
        var first = parse(root);
        var parts = root.getAsJsonArray("parts");
        JsonElement firstPart = parts.get(0);
        parts.set(0, parts.get(1));
        parts.set(1, firstPart);
        var second = parse(root);
        var firstIds = first.parts().stream()
                .collect(Collectors.toMap(MachineDefinition.Part::id, MachineDefinition.Part::offset));
        var secondIds = second.parts().stream()
                .collect(Collectors.toMap(MachineDefinition.Part::id, MachineDefinition.Part::offset));
        assertEquals(firstIds, secondIds);
        assertEquals("output", second.parts().getFirst().id());
    }

    @Test
    void duplicateBlankAndImplicitlyCollidingPartIdsAreRejectedWithPaths() {
        for (String bad : List.of("", " ", "x".repeat(129), "offset:-1,0,0")) {
            JsonObject root = json(HATCHES);
            root.getAsJsonArray("parts").get(0).getAsJsonObject().addProperty("part_id", bad);
            assertPath(root, ".part_id");
        }
        JsonObject root = json(HATCHES);
        for (var part : root.getAsJsonArray("parts")) {
            part.getAsJsonObject().addProperty("part_id", "same");
        }
        assertPath(root, "$.parts[1].part_id");
    }

    @Test
    void leftoverSchemaVersionIsRejectedAsUnknownField() {
        JsonObject root = json(HATCHES);
        root.addProperty("schema_version", 1);
        assertPath(root, "$.schema_version");
    }

    @Test
    void orientationAndUnknownKeysHavePrecisePaths() {
        for (String orientation : List
                .of("{}", "{\"policy\":\"ALL_24\"}", "{\"policy\":24}", "{\"policy\":\"all_24\",\"mirror\":true}", "null")) {
            JsonObject root = json(HATCHES);
            root.add("orientation", JsonParser.parseString(orientation));
            assertPath(root, "$.orientation");
        }
        JsonObject unknown = json(HATCHES);
        unknown.addProperty("unrecognized", true);
        assertPath(unknown, "$.unrecognized");
    }

    @Test
    void offsetsRejectFractionsDuplicatesAndControllerOrigin() {
        for (String offset : List.of("[0,0,0]", "[1.5,0,0]", "[1,0]", "[\"1\",0,0]")) {
            JsonObject root = json(HATCHES);
            root.getAsJsonArray("parts").get(0).getAsJsonObject().add("offset", JsonParser.parseString(offset));
            assertPath(root, "$.parts[0].offset");
        }
        JsonObject far = json(HATCHES);
        far.getAsJsonArray("parts").get(0).getAsJsonObject().add("offset", JsonParser.parseString("[500,0,0]"));
        assertDoesNotThrow(() -> parse(far));
        JsonObject root = json(HATCHES);
        root.getAsJsonArray("parts").get(0).getAsJsonObject().add("offset", JsonParser.parseString("[-1,0,0]"));
        assertPath(root, "$.parts[1].offset");
        root.getAsJsonArray("parts").remove(0);
        root.getAsJsonArray("parts").remove(0);
        assertPath(root, "$.parts");
    }

    @Test
    void propertySpaceCoreHatchesAndEnergyOperationsAreValidated() {
        JsonObject root = json(HATCHES);
        var part = root.getAsJsonArray("parts").get(0).getAsJsonObject();
        part.addProperty("properties_space", "relative");
        assertPath(root, "$.parts[0].properties_space");
        part.addProperty("properties_space", "world");
        assertPath(root, "$.parts[0]");
        part.remove("properties_space");
        part.add("field", json("{\"name\":\"fluid_amount\"}"));
        assertPath(root, "$.parts[0].field");
        part.remove("field");
        root.add("operation", json("{\"type\":\"energy_transfer\",\"energy_per_tick\":0}"));
        assertPath(root, "$.operation");
    }

    @Test
    void referenceCollectionFreezesLiteralsAndIdentifiesTheirJsonPaths() {
        JsonObject root = json(
                "{\"parts\":[{\"offset\":[1,0,0],\"block\":[\"minecraft:furnace\",\"minecraft:dispenser\"],\"properties\":{\"facing\":\"north\"}}]}");
        var references = MachineDefinitionParser.blockReferences(Map.of(ID, root));
        assertEquals(2, references.size());
        assertEquals("north", references.getFirst().properties().getFirst().literal());
        assertTrue(references.getFirst().properties().getFirst().path().endsWith("$.parts[0].properties.facing"));
        root.getAsJsonArray("parts").get(0).getAsJsonObject().getAsJsonObject("properties").addProperty("facing", "south");
        assertEquals("north", references.getFirst().properties().getFirst().literal());
        assertThrows(UnsupportedOperationException.class, references::clear);
        assertThrows(UnsupportedOperationException.class, references.getFirst().properties()::clear);
    }

    @Test
    void propertyArraysCaptureLiteralsWithoutMaterializingTheirProduct() {
        JsonObject root = json(
                "{\"parts\":[{\"offset\":[1,0,0],\"block\":\"minecraft:oak_stairs\",\"properties\":{\"half\":[\"bottom\",\"top\"],\"shape\":[\"straight\",\"outer_left\"]}}]}");
        var references = MachineDefinitionParser.blockReferences(Map.of(ID, root));
        assertEquals(1, references.size());
        assertEquals(
                List.of("bottom", "top", "straight", "outer_left"),
                references.getFirst().properties().stream().map(StateOrientationAdapters.PropertyReference::literal).toList());
        assertEquals(
                List.of("half", "half", "shape", "shape"),
                references.getFirst().properties().stream().map(StateOrientationAdapters.PropertyReference::name).toList());
    }

    @Test
    void referenceCollectionAcceptsLargeChoicesAndKeepsOnlyTheirFirstOccurrence() {
        var root = json(HATCHES);
        var part = root.getAsJsonArray("parts").get(0).getAsJsonObject();
        var blocks = new JsonArray();
        var values = new JsonArray();
        for (int i = 0; i < 300; i++) {
            blocks.add("example:block_" + i);
            values.add(i);
        }
        blocks.add("example:block_0");
        values.add(0);
        part.add("block", blocks);
        var properties = new JsonObject();
        properties.add("variant", values);
        part.add("properties", properties);
        var references = MachineDefinitionParser.blockReferences(Map.of(ID, root));
        assertEquals(300, references.size());
        assertEquals(ResourceLocation.parse("example:block_0"), references.getFirst().id());
        assertEquals(ResourceLocation.parse("example:block_299"), references.getLast().id());
        assertEquals(300, references.getFirst().properties().size());
        assertEquals("0", references.getFirst().properties().getFirst().literal());
        assertEquals("299", references.getFirst().properties().getLast().literal());
    }

    @Test
    void directSnapshotParsingCannotBypassTheSharedAlternativeResourceBudget() {
        var root = oversizedAlternatives(4097, 1024);
        var references = assertThrows(
                JsonParseException.class,
                () -> MachineDefinitionParser.blockReferences(Map.of(ID, root)));
        var direct = assertThrows(JsonParseException.class, () -> MachineDefinitionParser.parse(ID, root, EMPTY));
        assertTrue(references.getMessage().contains("4194304 block alternatives"));
        assertTrue(direct.getMessage().contains("4194304 block alternatives"));
    }

    @Test
    void alternativeResourceBudgetIsSharedAcrossTheReloadGeneration() {
        var root = oversizedAlternatives(4096, 512);
        var failure = assertThrows(
                JsonParseException.class,
                () -> MachineDefinitionParser.blockReferences(Map.of(id("a"), root, id("b"), root, id("c"), root)));
        assertTrue(failure.getMessage().contains("4194304 block alternatives"));
    }

    private static JsonObject oversizedAlternatives(int first, int second) {
        var root = json(HATCHES);
        var part = root.getAsJsonArray("parts").get(0).getAsJsonObject();
        part.addProperty("block", "example:unregistered");
        var properties = new JsonObject();
        var a = new JsonArray();
        var b = new JsonArray();
        for (int i = 0; i < first; i++) {
            a.add(i);
        }
        for (int i = 0; i < second; i++) {
            b.add(i);
        }
        properties.add("a", a);
        properties.add("b", b);
        part.add("properties", properties);
        return root;
    }

    @Test
    void candidateCompilationDoesNotPublishAndReturnsAnImmutableMap() {
        var before = StructureService.definitionsSnapshot();
        long epoch = StructureService.definitionEpoch();
        var candidate = MachineDefinitionReloadListener.compileCandidate(Map.of(ID, all24()), EMPTY);
        assertEquals(1, candidate.size());
        assertSame(before, StructureService.definitionsSnapshot());
        assertEquals(epoch, StructureService.definitionEpoch());
        assertThrows(UnsupportedOperationException.class, candidate::clear);
    }

    @Test
    void startupAndReloadAcceptTheSameLargeDirectory() throws Exception {
        for (int index = 0; index < 1025; index++) {
            Files.writeString(temporaryDirectory.resolve("machine_" + index + ".json"), "{}");
        }
        assertEquals(1025, MachineDefinitionFiles.readDefinitions(temporaryDirectory, null).roots().size());
        assertEquals(1025, MachineDefinitionFiles.startupMachineFiles(temporaryDirectory).size());
    }

    @Test
    void machineDirectoryRejectsTheSameAggregateOverflowAtStartupAndReload() throws Exception {
        Path lastMachine = temporaryDirectory.resolve("zz_over_budget.json");
        Files.writeString(lastMachine, "{}");
        int fileCount = Math.toIntExact(MachineDefinitionFiles.MAX_TOTAL_BYTES / MachineDefinitionFiles.MAX_FILE_BYTES);
        for (int index = fileCount - 1; index >= 0; index--) {
            Path file = temporaryDirectory.resolve("machine_" + index + ".json");
            try (var channel = FileChannel
                    .open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.SPARSE)) {
                channel.write(ByteBuffer.wrap(new byte[1]), MachineDefinitionFiles.MAX_FILE_BYTES - 1);
            }
        }

        var startup = assertThrows(
                MachineDefinitionFiles.DirectorySizeLimitException.class,
                () -> MachineDefinitionFiles.startupMachineFiles(temporaryDirectory));
        var reload = assertThrows(
                MachineDefinitionFiles.DirectorySizeLimitException.class,
                () -> MachineDefinitionFiles.readDefinitions(temporaryDirectory, null));

        assertTrue(startup.getMessage().startsWith(lastMachine.toString()));
        assertEquals(startup.getMessage(), reload.getMessage());
    }

    @Test
    void oversizedMachineIsSkippedAtStartupEvenWhenLargerThanTheDirectoryBudget() throws Exception {
        Path oversized = temporaryDirectory.resolve("a_oversized.json");
        try (var channel = FileChannel
                .open(oversized, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.SPARSE)) {
            channel.write(ByteBuffer.wrap(new byte[1]), MachineDefinitionFiles.MAX_TOTAL_BYTES);
        }
        Path valid = temporaryDirectory.resolve("b_valid.json");
        Files.writeString(valid, HATCHES);

        assertEquals(List.of(oversized, valid), MachineDefinitionFiles.startupMachineFiles(temporaryDirectory));
        assertThrows(
                JsonParseException.class,
                () -> MachineDefinitionFiles.readMachine(oversized, MachineDefinitionFiles.MAX_TOTAL_BYTES));
        assertArrayEquals(
                HATCHES.getBytes(StandardCharsets.UTF_8),
                MachineDefinitionFiles.readMachine(valid, MachineDefinitionFiles.MAX_TOTAL_BYTES));
        var loaded = MachineDefinitionFiles.readDefinitions(temporaryDirectory, null);
        assertEquals(Set.of(id("b_valid")), loaded.roots().keySet());
    }

    @Test
    void aReloadPublishesOnlyAfterTheBarrierAndTheWholeCandidateIsReady() throws Exception {
        Files.writeString(temporaryDirectory.resolve("a.json"), HATCHES);
        Files.writeString(temporaryDirectory.resolve("b.json"), HATCHES);
        var previous = StructureService.definitionsSnapshot();
        long epoch = StructureService.definitionEpoch();
        var background = new QueueExecutor();
        var game = new QueueExecutor();
        var barrier = new Barrier();
        try {
            var task = new MachineDefinitionReloadListener(null, () -> temporaryDirectory).reload(
                    barrier,
                    ResourceManager.Empty.INSTANCE,
                    InactiveProfiler.INSTANCE,
                    InactiveProfiler.INSTANCE,
                    background,
                    game);
            drain(background, game);
            assertTrue(barrier.reached);
            assertFalse(task.isDone());
            assertSame(previous, StructureService.definitionsSnapshot());
            assertEquals(epoch, StructureService.definitionEpoch());
            barrier.release.complete(null);
            drain(background, game);
            task.join();
            assertSame(previous, StructureService.definitionsSnapshot());
            assertEquals(epoch, StructureService.definitionEpoch());
            assertEquals(Set.of(id("a"), id("b")), StructureService.definitionsSnapshot(null).keySet());
            assertEquals(epoch + 1, StructureService.definitionEpoch(null));
            StructureService.commitStagedDefinitions(null, null);
            assertEquals(Set.of(id("a"), id("b")), StructureService.definitionsSnapshot().keySet());
            assertEquals(epoch + 1, StructureService.definitionEpoch());
            var published = StructureService.definitionsSnapshot();
            StructureService.commitStagedDefinitions(null, null);
            assertSame(published, StructureService.definitionsSnapshot());
            assertEquals(epoch + 1, StructureService.definitionEpoch());
        } finally {
            StructureService.discardStagedDefinitions(null);
            StructureService.replaceDefinitions(previous);
        }
    }

    @Test
    void reloadDropsMalformedBlockIdsAndKeepsTheOtherCandidatesAndPositions() throws Exception {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var config = Files.createDirectory(temporaryDirectory.resolve("configuration"));
        var pack = Files.createDirectory(temporaryDirectory.resolve("pack"));
        Files.writeString(config.resolve("blocks.var.json"), """
                {"shell":["minecraft:stone","bad@id","minecraft:iron_block","minecraft:stone"]}
                """);
        Files.writeString(config.resolve("mixed.json"), """
                {"parts":[
                  {"offset":[1,0,0],"block":"bad@id"},
                  {"offset":[2,0,0],"block":"shell"},
                  {"offset":[3,0,0],"block":["bad@id","also!bad"]},
                  {"offset":[4,0,0],"block":"energy_input"}
                ]}
                """);
        var previous = StructureService.definitionsSnapshot();
        try {
            reloadFixturePack(config, pack).join();
            StructureService.commitStagedDefinitions(null, null);
            var definition = StructureService.definition(id("mixed"));
            assertNotNull(definition);
            var parts = definition.parts();
            assertEquals(List.of("offset:2,0,0", "offset:4,0,0"), parts.stream().map(MachineDefinition.Part::id).toList());
            assertEquals(
                    List.of("minecraft:stone", "minecraft:iron_block"),
                    parts.getFirst().rule().alternatives().stream().map(alt -> alt.snapshot().id().toString()).toList());
            assertEquals("ENERGY_INPUT", parts.getLast().rule().hatch().name());
        } finally {
            StructureService.discardStagedDefinitions(null);
            StructureService.replaceDefinitions(previous);
        }
    }

    @Test
    void malformedBlockIdsDoNotRelaxCandidateTypesOrEnableTags() {
        var root = json(HATCHES);
        var part = root.getAsJsonArray("parts").get(0).getAsJsonObject();
        for (String block : List.of("[]", "false", "[\"bad@id\",42]", "\"#minecraft:logs\"")) {
            part.add("block", JsonParser.parseString(block));
            assertPath(root, "$.parts[0].block");
        }
    }

    @Test
    void malformedJsonAndInvalidDeclarationsDoNotBlockFirstLoad() throws Exception {
        assertPublishedMachines(
                Map.of(
                        "a_bad_json", "{\"parts\":",
                        "b_bad_root", "[]",
                        "c_bad_reference", "{\"parts\":[{\"offset\":[1,0,0],\"blocks\":[]}]}",
                        "d_valid", HATCHES,
                        "e_bad_layout", "{\"parts\":[{\"offset\":[0,0,0],\"block\":\"energy_input\"}]}",
                        "f_valid", HATCHES),
                Set.of(id("d_valid"), id("f_valid")));
    }

    @Test
    void anEntirelyInvalidDirectoryStillPublishesAnEmptyGeneration() throws Exception {
        assertPublishedMachines(Map.of("schema_unit", "{"), Set.of());
    }

    @Test
    void invalidVariableFileIsSkippedAsAUnitWithoutOverridingValidAliases() throws Exception {
        assertPublishedMachines(
                Map.of(
                        "a.var", "{\"input_alias\":\"item_input\"}",
                        "b.var", "{\"input_alias\":\"bad@id\",\"broken\":false}",
                        "c.var", "{",
                        "using_variable", "{\"parts\":[{\"offset\":[1,0,0],\"block\":\"input_alias\"}]}",
                        "independent", HATCHES),
                Set.of(id("using_variable"), id("independent")));
    }

    @Test
    void invalidGameTestFixturesCannotDiscardTheConfigurationOrOtherFixtures() throws Exception {
        var config = Files.createDirectory(temporaryDirectory.resolve("configuration"));
        var pack = Files.createDirectory(temporaryDirectory.resolve("pack"));
        var fixtures = Files.createDirectories(pack.resolve("data/mmcece/mmcece/machines"));
        Files.writeString(config.resolve("test_local.json"), HATCHES);
        Files.writeString(fixtures.resolve("test_valid.json"), HATCHES);
        Files.writeString(fixtures.resolve("test_malformed.json"), "{");
        Files.writeString(fixtures.resolve("test_reference.json"), """
                {"parts":[{"offset":[1,0,0],"blocks":["energy_input"]}]}
                """);
        // Valid JSON and block references, invalid only when compiling the offset.
        Files.writeString(fixtures.resolve("test_local.json"), """
                {"parts":[{"offset":[0,0,0],"block":"energy_input"}]}
                """);
        var previous = StructureService.definitionsSnapshot();
        long epoch = StructureService.definitionEpoch();
        String namespaces = System.setProperty("neoforge.enabledGameTestNamespaces", "mmcece");
        try {
            reloadFixturePack(config, pack).join();
            assertSame(previous, StructureService.definitionsSnapshot());
            assertEquals(epoch, StructureService.definitionEpoch());
            assertEquals(Set.of(id("test_local"), id("test_valid")), StructureService.definitionsSnapshot(null).keySet());
            assertEquals(epoch + 1, StructureService.definitionEpoch(null));
            StructureService.commitStagedDefinitions(null, null);
            var accepted = StructureService.definitionsSnapshot();
            assertEquals(Set.of(id("test_local"), id("test_valid")), accepted.keySet());
            assertEquals(epoch + 1, StructureService.definitionEpoch());
            StructureService.commitStagedDefinitions(null, null);
            assertSame(accepted, StructureService.definitionsSnapshot());
            assertEquals(epoch + 1, StructureService.definitionEpoch());

            Files.writeString(fixtures.resolve("test_local.json"), HATCHES);
            reloadFixturePack(config, pack).join();
            assertEquals(accepted.keySet(), StructureService.definitionsSnapshot(null).keySet());
            StructureService.commitStagedDefinitions(null, null);

            Files.delete(fixtures.resolve("test_local.json"));
            Files.writeString(config.resolve("test_local.json"), "{");
            reloadFixturePack(config, pack).join();
            StructureService.commitStagedDefinitions(null, null);
            assertEquals(Set.of(id("test_valid")), StructureService.definitionsSnapshot().keySet());
            assertEquals(epoch + 3, StructureService.definitionEpoch());
        } finally {
            StructureService.discardStagedDefinitions(null);
            if (namespaces == null) {
                System.clearProperty("neoforge.enabledGameTestNamespaces");
            } else {
                System.setProperty("neoforge.enabledGameTestNamespaces", namespaces);
            }
            StructureService.replaceDefinitions(previous);
        }
    }

    private static CompletableFuture<Void> reloadFixturePack(Path config, Path pack) {
        var location = new PackLocationInfo(
                "fixtures",
                Component.literal("fixtures"),
                PackSource.BUILT_IN,
                Optional.empty());
        var source = new PathPackResources.PathResourcesSupplier(pack).openPrimary(location);
        try (var resources = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(source))) {
            var barrier = new Barrier();
            barrier.release.complete(null);
            return new MachineDefinitionReloadListener(null, () -> config).reload(
                    barrier,
                    resources,
                    InactiveProfiler.INSTANCE,
                    InactiveProfiler.INSTANCE,
                    Runnable::run,
                    Runnable::run);
        }
    }

    private void assertPublishedMachines(Map<String, String> files, Set<ResourceLocation> expected) throws Exception {
        for (var entry : files.entrySet()) {
            Files.writeString(temporaryDirectory.resolve(entry.getKey() + ".json"), entry.getValue());
        }
        var original = StructureService.definitionsSnapshot();
        StructureService.replaceDefinitions(Map.of(ID, parse(json(HATCHES))));
        try {
            var previous = StructureService.definitionsSnapshot();
            long epoch = StructureService.definitionEpoch();
            var background = new QueueExecutor();
            var game = new QueueExecutor();
            var barrier = new Barrier();
            var task = new MachineDefinitionReloadListener(null, () -> temporaryDirectory).reload(
                    barrier,
                    ResourceManager.Empty.INSTANCE,
                    InactiveProfiler.INSTANCE,
                    InactiveProfiler.INSTANCE,
                    background,
                    game);
            drain(background, game);
            assertTrue(barrier.reached);
            assertFalse(task.isDone());
            barrier.release.complete(null);
            drain(background, game);
            task.join();
            assertSame(previous, StructureService.definitionsSnapshot());
            assertEquals(epoch, StructureService.definitionEpoch());
            assertEquals(expected, StructureService.definitionsSnapshot(null).keySet());
            StructureService.commitStagedDefinitions(null, null);
            assertEquals(expected, StructureService.definitionsSnapshot().keySet());
            assertEquals(epoch + 1, StructureService.definitionEpoch());
        } finally {
            StructureService.discardStagedDefinitions(null);
            StructureService.replaceDefinitions(original);
        }
    }

    private static JsonObject json(String value) {
        return JsonParser.parseString(value).getAsJsonObject();
    }

    private static JsonObject all24() {
        var result = json(HATCHES);
        result.add("orientation", json("{\"policy\":\"all_24\"}"));
        return result;
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("mmcece", path);
    }

    private static MachineDefinition parse(JsonObject root) {
        return MachineDefinitionParser.parse(ID, root, EMPTY);
    }

    private static void assertPath(JsonObject root, String path) {
        var exception = assertThrows(JsonParseException.class, () -> parse(root));
        assertTrue(exception.getMessage().contains(path), exception.getMessage());
    }

    private static final class QueueExecutor implements Executor {

        private final ArrayDeque<Runnable> pending = new ArrayDeque<>();

        @Override
        public void execute(Runnable command) {
            pending.addLast(command);
        }
    }

    private static void drain(QueueExecutor background, QueueExecutor game) {
        for (int steps = 0; !background.pending.isEmpty() || !game.pending.isEmpty(); steps++) {
            if (steps > 100) {
                fail("Reload executors did not quiesce");
            }
            if (!background.pending.isEmpty()) {
                background.pending.removeFirst().run();
            }
            if (!game.pending.isEmpty()) {
                game.pending.removeFirst().run();
            }
        }
    }

    private static final class Barrier implements PreparableReloadListener.PreparationBarrier {

        private final CompletableFuture<Void> release = new CompletableFuture<>();
        private boolean reached;

        @Override
        public <T> CompletableFuture<T> wait(T result) {
            reached = true;
            return release.thenApply(ignored -> result);
        }
    }
}

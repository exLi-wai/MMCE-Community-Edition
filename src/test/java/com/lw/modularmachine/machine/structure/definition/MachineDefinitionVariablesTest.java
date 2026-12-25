package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MachineDefinitionVariablesTest {

    @Test
    void largeVariablesAndLiteralArraysExpandWithoutPerPositionCapsOrDuplicates() {
        var choices = new JsonArray();
        for (int index = 0; index < 600; index++) {
            choices.add("example:block_" + index);
        }
        choices.add("example:block_0");
        var source = new JsonObject();
        source.add("all", choices);
        var variables = MachineDefinitionVariables.parse(source, "large.var.json");
        var root = JsonParser
                .parseString("{\"parts\":[{\"offset\":[1,0,0],\"block\":[\"all\",\"all\",\"example:block_0\"]}]}")
                .getAsJsonObject();
        var expanded = variables.expandParts(root, "machine.json").getAsJsonArray("parts").get(0).getAsJsonObject()
                .getAsJsonArray("block");
        assertEquals(600, expanded.size());
        assertEquals("example:block_0", expanded.get(0).getAsString());
        assertEquals("example:block_599", expanded.get(599).getAsString());
        assertEquals(
                "all",
                root.getAsJsonArray("parts").get(0).getAsJsonObject().getAsJsonArray("block").get(0).getAsString());
        root.getAsJsonArray("parts").get(0).getAsJsonObject().add("block", choices);
        assertEquals(
                expanded,
                variables.expandParts(root, "literal.json").getAsJsonArray("parts").get(0).getAsJsonObject()
                        .getAsJsonArray("block"));
    }

    @Test
    void expandsLastVariableOfLargeFile() {
        var source = new JsonObject();
        for (int index = 0; index < 4097; index++) {
            source.addProperty("v" + index, "example:block_" + index);
        }
        var variables = MachineDefinitionVariables.parse(source, "large.var.json");
        var root = JsonParser.parseString("""
                {"parts":[{"offset":[1,0,0],"block":"v4096"}]}
                """).getAsJsonObject();
        var part = variables.expandParts(root, "machine.json").getAsJsonArray("parts").get(0).getAsJsonObject();
        assertEquals("example:block_4096", part.getAsJsonArray("block").get(0).getAsString());
    }

    @Test
    void stringAndArrayVariablesExpandBlockCandidates() {
        var variables = MachineDefinitionVariables.parse(
                JsonParser.parseString("{\"casings\":[\"minecraft:stone\",\"minecraft:deepslate\"]}").getAsJsonObject(),
                "casings.var.json");
        var root = JsonParser.parseString("{\"parts\":[{\"offset\":[1,2,3],\"block\":[\"casings\",\"minecraft:glass\"]}]}")
                .getAsJsonObject();
        var expanded = variables.expandParts(root, "machine.json");
        var part = expanded.getAsJsonArray("parts").get(0).getAsJsonObject();
        assertEquals("[\"minecraft:stone\",\"minecraft:deepslate\",\"minecraft:glass\"]", part.get("block").toString());
    }

    @Test
    void blockVariableUsesTheSameCanonicalField() {
        var variables = MachineDefinitionVariables.parse(
                JsonParser.parseString("{\"casings_all\":[\"minecraft:stone\",\"minecraft:glass\"]}").getAsJsonObject(),
                "casings.var.json");
        var root = JsonParser.parseString("{\"parts\":[{\"offset\":[1,0,0],\"block\":\"casings_all\"}]}").getAsJsonObject();
        var part = variables.expandParts(root, "machine.json").getAsJsonArray("parts").get(0).getAsJsonObject();
        assertEquals("[\"minecraft:stone\",\"minecraft:glass\"]", part.get("block").toString());
    }

    @Test
    void nestedVariablesAreRejected() {
        var variables = MachineDefinitionVariables.parse(
                JsonParser.parseString("{\"base\":\"minecraft:stone\",\"nested\":[\"base\"]}").getAsJsonObject(),
                "casings.var.json");
        var root = JsonParser.parseString("{\"parts\":[{\"offset\":[1,0,0],\"block\":\"nested\"}]}").getAsJsonObject();
        assertThrows(RuntimeException.class, () -> variables.expandParts(root, "machine.json"));
    }

    @Test
    void variableFilesCanBeMergedWithLaterDefinitionsWinning() {
        var values = new LinkedHashMap<String, List<String>>();
        values.putAll(
                MachineDefinitionVariables
                        .parse(JsonParser.parseString("{\"casings\":\"minecraft:stone\"}").getAsJsonObject(), "a.var.json")
                        .values());
        values.putAll(
                MachineDefinitionVariables
                        .parse(JsonParser.parseString("{\"casings\":\"minecraft:glass\"}").getAsJsonObject(), "b.var.json")
                        .values());
        assertEquals(Map.of("casings", List.of("minecraft:glass")), values);
    }

    @Test
    void unifiedBlockFieldRecognizesHatchNames() {
        var root = JsonParser.parseString("{\"parts\":[{\"offset\":[1,0,0],\"block\":\"item_input_bus\"}]}")
                .getAsJsonObject();
        var definition = MachineDefinitionParser.parse(
                ResourceLocation.fromNamespaceAndPath("test", "unified"),
                root,
                new StateOrientationAdapters.RegistrySnapshot(Map.of()));
        assertEquals(HatchKind.ITEM_INPUT, definition.parts().getFirst().rule().hatch());
        assertEquals("item_input_bus", root.getAsJsonArray("parts").get(0).getAsJsonObject().get("block").getAsString());
    }

    @Test
    void nonCanonicalPartFieldsAreRejected() {
        for (String field : new String[] { "port", "blocks", "elements" }) {
            var root = JsonParser.parseString("{\"parts\":[{\"offset\":[1,0,0],\"" + field + "\":\"item_input\"}]}")
                    .getAsJsonObject();
            assertThrows(
                    RuntimeException.class,
                    () -> MachineDefinitionParser.parse(
                            ResourceLocation.fromNamespaceAndPath("test", "non_canonical_" + field),
                            root,
                            new StateOrientationAdapters.RegistrySnapshot(Map.of())));
        }
    }
}

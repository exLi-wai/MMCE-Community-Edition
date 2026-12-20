package com.lw.modularmachine.machine.structure;

import java.util.Map;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.assembly.ProjectionRules;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.neoforged.fml.loading.LoadingModList;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FunctionalReplacementTest {
  private static final HashMap<ResourceLocation, StateOrientationAdapters.BlockSnapshot> BLOCKS = new HashMap<>();
  private static Block candidate;

  @BeforeAll
  static void setup() {
    if (LoadingModList.get() == null) {
      LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
    }
    SharedConstants.tryDetectVersion();
    Bootstrap.bootStrap();
    candidate = block("candidate", Blocks.IRON_BLOCK);
    block("shell", Blocks.STONE);
    block("key", Blocks.GOLD_BLOCK);
  }

  private static Block block(String name, Block block) {
    var id = ResourceLocation.parse("test:" + name);
    BLOCKS.put(id, new StateOrientationAdapters.BlockSnapshot(id, block, Map.of()));
    return block;
  }

  private static CompiledStructure compile(String groups) {
    var json = JsonParser.parseString("""
        {"orientation":{"policy":"all_24"},"interfaces":[{"id":"dial"}],
         "parts":[{"part_id":"a","offset":[1,0,0],"block":"test:shell"},
                  {"part_id":"b","offset":[17,0,0],"block":["test:key","test:shell"]}],
         "structure_modifiers":[%s]}
        """.formatted(groups)).getAsJsonObject();
    var definition = MachineDefinitionParser
        .parse(ResourceLocation.parse("test:roles"), json, new StateOrientationAdapters.RegistrySnapshot(BLOCKS));
    var builder = CompiledStructure.prepare(definition, BlockPos.ZERO, MachineOrientation.all().get(12));
    while (!builder.complete()) {
      assertEquals(1, builder.advance(1));
    }
    return builder.result().relocate(new BlockPos(-10, 40, 11));
  }

  private static StructureRoles resolve(CompiledStructure pattern, StructureRoles previous, Block first, Block second) {
    BlockState[] states = {first.defaultBlockState(), second.defaultBlockState()};
    var reference = pattern.modifierPlan().referenceSnapshot(index -> states[index]);
    assertEquals(VerificationFailure.NONE, reference.failure());
    for (int index = 0; index < states.length; index++) {
      assertTrue(
          pattern.matchSnapshot(index, states[index], CheckResult.MATCH) == CheckResult.MATCH
              || pattern.modifierPlan().allows(index, reference));
    }
    return previous.resolve(reference);
  }

  @Test
  void typedPortProjectionAndRoleConflicts() {
    var groups = """
        {"id":"one","parts":[{"part_id":"a","block":"item_input","selector":"feed"}],"modifiers":[]},
        {"id":"two","parts":[{"part_id":"a","block":"item_input_bus","selector":"feed"}],"modifiers":[]}
        """;
    var pattern = compile(groups);
    assertEquals(List.of(0), pattern.recipePartIndices());
    assertEquals(
        PortKind.ITEM_INPUT,
        ProjectionRules.compile(pattern.definition, pattern.orientation, List.of("one", "two")).getFirst().port());
    var conflict = compile(
        groups.replace("item_input_bus\",\"selector\":\"feed", "item_input_bus\",\"selector\":\"other"));
    assertThrows(
        ProjectionRules.SelectionException.class,
        () -> ProjectionRules.compile(conflict.definition, conflict.orientation, List.of("one", "two")));
  }

  @Test
  void aliasesMustBeTheOnlyCandidateEvenBeforeRegistryCapture() {
    var id = ResourceLocation.parse("test:roles");
    var json = JsonParser.parseString("""
        {"parts":[{"part_id":"slot","offset":[1,0,0],"block":"test:shell"}],
         "structure_modifiers":[{"id":"input","parts":[{"part_id":"slot",
           "block":["item_input","mmcece:laser_input_hatch"],"selector":"feed"}],"modifiers":[]}]}
        """).getAsJsonObject();
    var error = assertThrows(JsonParseException.class, () -> MachineDefinitionParser.blockReferences(Map.of(id, json)));
    assertTrue(error.getMessage().contains("$.structure_modifiers[0].parts[0].block[0]"), error.getMessage());
    assertTrue(error.getMessage().contains("item_input"));
    var snapshot = new StateOrientationAdapters.RegistrySnapshot(BLOCKS);
    var slot = json.getAsJsonArray("structure_modifiers").get(0).getAsJsonObject().getAsJsonArray("parts").get(0)
        .getAsJsonObject();
    slot.add("block", JsonParser.parseString("[\"test:candidate\",\"ITEM_INPUT_BUS\"]"));
    var reversed = assertThrows(JsonParseException.class, () -> MachineDefinitionParser.parse(id, json, snapshot));
    assertTrue(reversed.getMessage().contains("$.structure_modifiers[0].parts[0].block[1]"), reversed.getMessage());
    slot.add("block", JsonParser.parseString("[\"item_input\"]"));
    var pattern = new CompiledStructure(
        MachineDefinitionParser.parse(id, json, snapshot),
        BlockPos.ZERO,
        MachineOrientation.IDENTITY);
    assertEquals(List.of(0), pattern.recipePartIndices());
    assertEquals(
        PortKind.ITEM_INPUT,
        pattern.definition.structureModifiers().getFirst().conditions().getFirst().rule().port());
  }

  @Test
  void inactiveReplacementsEachConsumeOneCandidateBeforeAnActiveHatch() {
    int inactive = 4096;
    var json = JsonParser.parseString("""
        {"parts":[], "structure_modifiers":[{"id":"shells","parts":[],"modifiers":[]}]}
        """).getAsJsonObject();
    var parts = json.getAsJsonArray("parts");
    var conditions = json.getAsJsonArray("structure_modifiers").get(0).getAsJsonObject().getAsJsonArray("parts");
    for (int i = 0; i <= inactive; i++) {
      var part = new JsonObject();
      part.addProperty("part_id", "slot_" + i);
      part.add("offset", JsonParser.parseString("[" + (i + 1) + ",0,0]"));
      part.addProperty("block", i == inactive ? "test:candidate" : "test:shell");
      parts.add(part);
      if (i < inactive) {
        var condition = new JsonObject();
        condition.addProperty("part_id", "slot_" + i);
        condition.addProperty("block", "test:candidate");
        conditions.add(condition);
      }
    }
    var definition = MachineDefinitionParser
        .parse(ResourceLocation.parse("test:budget"), json, new StateOrientationAdapters.RegistrySnapshot(BLOCKS));
    var pattern = new CompiledStructure(definition, BlockPos.ZERO, MachineOrientation.IDENTITY);
    var proof = pattern.modifierPlan().referenceSnapshot(index -> Blocks.STONE.defaultBlockState());
    var positions = new StructureRoles(pattern).resolve(proof).indexedCandidates(candidate);
    for (int i = 0; i < inactive; i++) {
      assertTrue(positions.hasNext());
      assertTrue(positions.next().isEmpty());
    }
    assertEquals(pattern.position(inactive), positions.next().orElseThrow());
    assertFalse(positions.hasNext());
  }

  @Test
  void transferNeedsTwoDistinctEligiblePositions() {
    var json = JsonParser.parseString("""
        {"operation":{"type":"energy_transfer","energy_per_tick":10},
         "parts":[{"part_id":"a","offset":[1,0,0],"block":"test:shell"},
                  {"part_id":"b","offset":[2,0,0],"block":"test:shell"}],
         "structure_modifiers":[
           {"id":"in","parts":[{"part_id":"a","block":"energy_input"}],"modifiers":[]},
           {"id":"out","parts":[{"part_id":"b","block":"energy_output"}],"modifiers":[]}]}
        """).getAsJsonObject();
    var snapshot = new StateOrientationAdapters.RegistrySnapshot(BLOCKS);
    var id = ResourceLocation.parse("test:transfer");
    assertEquals(10, MachineDefinitionParser.parse(id, json, snapshot).energyPerTick());
    var output = json.getAsJsonArray("structure_modifiers").get(1).getAsJsonObject();
    output.addProperty("allow_replacement", false);
    assertThrows(IllegalArgumentException.class, () -> MachineDefinitionParser.parse(id, json, snapshot));
    output.addProperty("allow_replacement", true);
    output.getAsJsonArray("parts").get(0).getAsJsonObject().addProperty("part_id", "a");
    assertThrows(IllegalArgumentException.class, () -> MachineDefinitionParser.parse(id, json, snapshot));
  }

  @Test
  void incompleteGroupAndBonusOnlyCannotSupplyAComponent() {
    var pattern = compile("""
        {"id":"pair","parts":[{"part_id":"a","block":"test:candidate"},
          {"part_id":"b","block":"test:key"}],"modifiers":[]},
        {"id":"bonus","allow_replacement":false,"parts":[{"part_id":"a","block":"test:key"}],"modifiers":[]}
        """);
    assertEquals(List.of(1), pattern.componentIndices(Set.of(Blocks.GOLD_BLOCK)));
    assertEquals(List.of(0), pattern.componentIndices(Set.of(candidate)));
    var roles = resolve(pattern, new StructureRoles(pattern), candidate, Blocks.GOLD_BLOCK);
    assertTrue(roles.permits(0, candidate));
    var incomplete = pattern.modifierPlan()
        .referenceSnapshot(i -> (i == 0 ? candidate : Blocks.STONE).defaultBlockState());
    assertFalse(pattern.modifierPlan().allows(0, incomplete));
    assertFalse(roles.matches(incomplete));
    var reverted = resolve(pattern, roles, Blocks.STONE, Blocks.STONE);
    assertTrue(reverted.bindings().isEmpty());
    assertFalse(reverted.permits(0, candidate));
  }

}

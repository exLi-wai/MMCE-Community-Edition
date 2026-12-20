package com.lw.modularmachine.machine.recipe.adapter.compilation;

import com.lw.modularmachine.machine.recipe.adapter.definition.RecipeAdapterScriptSources;
import com.google.gson.JsonParser;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MachineRecipeCopiesTest {
  private static final ResourceLocation A = ResourceLocation.parse("test:a");
  private static final ResourceLocation B = ResourceLocation.parse("test:b");
  private static final ResourceLocation C = ResourceLocation.parse("test:c");
  private static final RecipeAdapterTags NO_TAGS = new RecipeAdapterTags(Map.of());

  private static RecipeAdapterImport from(String id, ResourceLocation source) {
    return new RecipeAdapterImport(id, source, List.of(), true, 0, 0, 0);
  }

  @Test
  void dependencyOrderIncludesUpstreamImportsOnceAndKeepsRegisteredAdaptersFirst() {
    var imports = Map.of(
        A,
        List.of(from("first", B), from("second", B)),
        B,
        List.of(from("parent", C)),
        C,
        List.of(from("furnace", ResourceLocation.parse("minecraft:furnace"))));
    assertEquals(List.of(C, B, A), RecipeAdapterDependencies.order(imports));
  }

  @Test
  void cyclesAndMissingMachinesRejectTheWholeProspectiveSet() {
    assertThrows(
        IllegalArgumentException.class,
        () -> RecipeAdapterDependencies.order(Map.of(A, List.of(from("from_b", B)), B, List.of(from("from_a", A)))));
    assertThrows(
        IllegalArgumentException.class,
        () -> RecipeAdapterDependencies.order(Map.of(A, List.of(from("self", A)))));
    assertThrows(
        IllegalArgumentException.class,
        () -> RecipeAdapterDependencies.order(Map.of(A, List.of(from("missing", B)))));
  }

  @Test
  void deepMachineChainsDoNotUseRecursiveJavaCalls() {
    var imports = new LinkedHashMap<ResourceLocation, List<RecipeAdapterImport>>();
    for (int index = 0; index < 3000; index++) {
      var machine = ResourceLocation.parse("test:machine_" + index);
      imports.put(
          machine,
          index == 0 ? List.of() : List.of(from("parent", ResourceLocation.parse("test:machine_" + (index - 1)))));
    }
    var order = RecipeAdapterDependencies.order(imports);
    assertEquals(3000, order.size());
    assertEquals(ResourceLocation.parse("test:machine_0"), order.getFirst());
    assertEquals(ResourceLocation.parse("test:machine_2999"), order.getLast());
  }

  @Test
  void missingExplicitCopySourceRejectsTheGeneration() {
    var root = JsonParser.parseString("""
        {"parts":[{"offset":[1,0,0],"block":"energy_input"}]}
        """).getAsJsonObject();
    var target = ResourceLocation.parse("test:target");
    var adapters = new StateOrientationAdapters.RegistrySnapshot(Map.of());
    var machine = MachineDefinitionParser.parse(target, root, adapters);
    var source = ResourceLocation.parse("test:source");
    var origin = MachineDefinitionParser.parse(source, root, adapters);
    var previous = RecipeAdapterScriptSources.snapshot();
    var copy = new RecipeAdapterImport("copy", source, List.of(ResourceLocation.parse("test:missing")), false, 0, 0, 0);
    try {
      RecipeAdapterScriptSources.install(previous.scriptGeneration() + 1, Map.of(target, List.of(copy)), true);
      assertThrows(
          IllegalArgumentException.class,
          () -> RecipeAdapterImports
              .generate(List.of(), Map.of(target, machine, source, origin), RegistryAccess.EMPTY, NO_TAGS, Map.of()));
    } finally {
      RecipeAdapterScriptSources.install(previous.scriptGeneration() + 2, previous.imports(), previous.valid());
    }
  }

}

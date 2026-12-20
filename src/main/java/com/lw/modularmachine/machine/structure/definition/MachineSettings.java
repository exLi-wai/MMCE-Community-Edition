package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.smart.SmartInterfaceType;
import java.util.List;
import java.util.Map;

/**
 * Internal immutable machine settings. Missing overrides resolve against the
 * reload's single defaults snapshot.
 */
public record MachineSettings(
    Boolean parallelizable,
    int internalParallelism,
    Integer maximumParallelism,
    Integer threadLimit,
    FactoryThreadPreset factory,
    List<RecipeModifier> modifiers,
    Map<String, SmartInterfaceType> interfaces,
    boolean requiresBlueprint,
    RecipeFailureAction failureAction,
    String prefix,
    int energyTransfer) {
  public MachineSettings {
    modifiers = List.copyOf(modifiers);
    interfaces = Map.copyOf(interfaces);
    if (energyTransfer < 0 || threadLimit != null && (threadLimit < 0 || factory.maximumExtraThreads() >= 0)) {
      throw new IllegalArgumentException("Invalid energy transfer or conflicting thread limits");
    }
  }

  /**
   * Script fields are optional so edits to a machine file survive partial
   * overrides.
   */
  public record Overrides(
      Boolean parallelizable,
      Integer internalParallelism,
      Integer maximumParallelism,
      Integer threadLimit,
      int extraThreads,
      boolean clearThreads,
      List<FactoryThreadPreset.Thread> threads,
      List<RecipeModifier> modifiers,
      Map<String, SmartInterfaceType> interfaces,
      Boolean requiresBlueprint,
      RecipeFailureAction failureAction,
      String prefix,
      Integer energyTransfer) {
    static final Overrides EMPTY = new Overrides(
        null,
        null,
        null,
        null,
        -1,
        false,
        List.of(),
        List.of(),
        Map.of(),
        null,
        null,
        null,
        null);
    public Overrides {
      threads = List.copyOf(threads);
      modifiers = List.copyOf(modifiers);
      interfaces = Map.copyOf(interfaces);
    }
  }

  int maximumThreads(MachineDefinitionDefaults defaults) {
    if (factory.maximumExtraThreads() < 0)
      return threadLimit == null ? defaults.maximumFactoryThreads() : threadLimit;
    return Math.addExact(
        factory.maximumExtraThreads(),
        Math.toIntExact(factory.threads().stream().filter(FactoryThreadPreset.Thread::core).count()));
  }

  int maximum(MachineDefinitionDefaults defaults) {
    return maximumParallelism == null ? Math
        .max(internalParallelism, defaults.maximumParallelism()) : maximumParallelism;
  }
}

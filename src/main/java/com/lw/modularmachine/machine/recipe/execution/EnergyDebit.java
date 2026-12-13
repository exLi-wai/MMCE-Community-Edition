package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.component.PortKind;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/** One ordered input-hatch debit for a frozen tick fee. */
record EnergyDebit(RecipePortSnapshot port, long amount) {
  /** Small pure helper retained for focused allocation fixtures. Runtime uses EnergyTickPlanning. */
  static @Nullable List<EnergyDebit> plan(List<RecipePortSnapshot> ports, String selector, long amount) {
    if (amount == 0) {
      return List.of();
    }
    long remaining = amount;
    var debits = new ArrayList<EnergyDebit>();
    for (var port : ports) {
      if (port.kind() != PortKind.ENERGY_INPUT || !port.selector().equals(selector)) {
        continue;
      }
      long take = Math.min(remaining, port.energyExtractable());
      if (take > 0) {
        debits.add(new EnergyDebit(port, take));
        remaining -= take;
        if (remaining == 0) {
          return List.copyOf(debits);
        }
      }
    }
    return null;
  }
}

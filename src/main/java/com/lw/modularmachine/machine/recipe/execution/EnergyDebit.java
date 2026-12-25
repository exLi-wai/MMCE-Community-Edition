package com.lw.modularmachine.machine.recipe.execution;

/** One ordered input-hatch debit for a frozen tick fee. */
record EnergyDebit(RecipeHatchSnapshot hatch, long amount) {}

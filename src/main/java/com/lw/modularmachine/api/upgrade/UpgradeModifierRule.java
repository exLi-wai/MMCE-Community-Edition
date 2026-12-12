package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import java.util.Objects;

/**
 * One keyed fixed rule; applications are frozen after multiplying its source
 * stack.
 */
public record UpgradeModifierRule(boolean stackAble, String modifierKey, RecipeModifier modifier, int applications) {
  public UpgradeModifierRule(boolean stackAble, String modifierKey, RecipeModifier modifier) {
    this(stackAble, modifierKey, modifier, 1);
  }

  public UpgradeModifierRule {
    Objects.requireNonNull(modifierKey, "modifierKey");
    Objects.requireNonNull(modifier, "modifier");
    if (modifierKey.isBlank()
        || modifierKey.length() > 256
        || applications < 1
        || applications > 256
        || !stackAble && applications != 1) {
      throw new IllegalArgumentException("Invalid keyed upgrade modifier");
    }
  }

  public UpgradeModifierRule multipliedBy(int count) {
    if (count < 1 || count > 256) {
      throw new IllegalArgumentException("Upgrade stack count outside supported bound");
    }
    return new UpgradeModifierRule(
        stackAble,
        modifierKey,
        modifier,
        stackAble ? Math.multiplyExact(applications, count) : 1);
  }
}

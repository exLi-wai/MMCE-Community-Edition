package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.machine.recipe.RecipeModifiers;
import java.util.ArrayList;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Strict bounded NBT codec for a published factory upgrade snapshot. */
public final class UpgradeSnapshotCodec {
  private UpgradeSnapshotCodec() {
  }

  public static CompoundTag write(UpgradeSnapshot snapshot) {
    if (snapshot == null) {
      throw new IllegalArgumentException("Missing factory upgrade snapshot");
    }
    var tag = new CompoundTag();
    tag.putInt("schema", 2);
    tag.putLong("revision", snapshot.revision());
    tag.putInt("parallel_limit", snapshot.parallelLimit());
    tag.putInt("speed_num", snapshot.speedNumerator());
    tag.putInt("speed_den", snapshot.speedDenominator());
    tag.putInt("energy_num", snapshot.energyNumerator());
    tag.putInt("energy_den", snapshot.energyDenominator());
    tag.putInt("fluid_num", snapshot.fluidNumerator());
    tag.putInt("fluid_den", snapshot.fluidDenominator());
    var rules = new ListTag();
    for (var rule : snapshot.unkeyedRecipeModifiers()) {
      rules.add(writeRule(rule));
    }
    tag.put("recipe_modifiers", rules);
    var keyed = new ListTag();
    for (var rule : snapshot.fixedModifiers()) {
      var saved = new CompoundTag();
      saved.putBoolean("stack_able", rule.stackAble());
      saved.putString("modifier_key", rule.modifierKey());
      saved.putInt("applications", rule.applications());
      saved.put("modifier", writeRule(rule.modifier()));
      keyed.add(saved);
    }
    tag.put("fixed_modifiers", keyed);
    return tag;
  }

  public static UpgradeSnapshot read(CompoundTag tag) {
    if (tag == null
        || !tag.contains("schema", Tag.TAG_INT)
        || tag.getInt("schema") != 2
        || !tag.contains("revision", Tag.TAG_LONG)
        || !tag.contains("parallel_limit", Tag.TAG_INT)
        || !tag.contains("speed_num", Tag.TAG_INT)
        || !tag.contains("speed_den", Tag.TAG_INT)
        || !tag.contains("energy_num", Tag.TAG_INT)
        || !tag.contains("energy_den", Tag.TAG_INT)
        || !tag.contains("fluid_num", Tag.TAG_INT)
        || !tag.contains("fluid_den", Tag.TAG_INT)
        || !tag.contains("recipe_modifiers", Tag.TAG_LIST)
        || !tag.contains("fixed_modifiers", Tag.TAG_LIST)) {
      throw new IllegalArgumentException("Incomplete factory upgrade snapshot");
    }
    var savedRules = (ListTag) tag.get("recipe_modifiers");
    if (savedRules.size() > RecipeModifiers.MAX_RULES
        || !savedRules.isEmpty() && savedRules.getElementType() != Tag.TAG_COMPOUND) {
      throw new IllegalArgumentException("Invalid saved recipe modifier list");
    }
    var rules = new ArrayList<RecipeModifier>();
    for (var element : savedRules) {
      rules.add(readRule((CompoundTag) element));
    }
    var savedKeyed = (ListTag) tag.get("fixed_modifiers");
    if (savedKeyed.size() > RecipeModifiers.MAX_RULES
        || !savedKeyed.isEmpty() && savedKeyed.getElementType() != Tag.TAG_COMPOUND) {
      throw new IllegalArgumentException("Invalid saved keyed upgrade modifier list");
    }
    var keyed = new ArrayList<UpgradeModifierRule>();
    var keys = new java.util.HashSet<String>();
    for (var element : savedKeyed) {
      var rule = (CompoundTag) element;
      if (!rule.getAllKeys().equals(Set.of("stack_able", "modifier_key", "applications", "modifier"))
          || !rule.contains("stack_able", Tag.TAG_BYTE)
          || rule.getByte("stack_able") < 0
          || rule.getByte("stack_able") > 1
          || !rule.contains("modifier_key", Tag.TAG_STRING)
          || !keys.add(rule.getString("modifier_key"))
          || !rule.contains("applications", Tag.TAG_INT)
          || !rule.contains("modifier", Tag.TAG_COMPOUND)) {
        throw new IllegalArgumentException("Invalid saved keyed upgrade modifier");
      }
      keyed.add(
          new UpgradeModifierRule(
              rule.getBoolean("stack_able"),
              rule.getString("modifier_key"),
              readRule(rule.getCompound("modifier")),
              rule.getInt("applications")));
    }

    return new UpgradeSnapshot(
        tag.getLong("revision"),
        tag.getInt("parallel_limit"),
        tag.getInt("speed_num"),
        tag.getInt("speed_den"),
        tag.getInt("energy_num"),
        tag.getInt("energy_den"),
        tag.getInt("fluid_num"),
        tag.getInt("fluid_den"),
        rules,
        keyed);
  }

  private static CompoundTag writeRule(RecipeModifier rule) {
    var saved = new CompoundTag();
    saved.putString("target", rule.target().serialized());
    saved.putString("io", rule.io().serialized());
    saved.putString("operation", rule.operation().serialized());
    saved.putDouble("value", rule.value());
    saved.putBoolean("affect_chance", rule.affectChance());
    return saved;
  }

  private static RecipeModifier readRule(CompoundTag rule) {
    if (!rule.getAllKeys().equals(Set.of("target", "io", "operation", "value", "affect_chance"))
        || !rule.contains("target", Tag.TAG_STRING)
        || !rule.contains("io", Tag.TAG_STRING)
        || !rule.contains("operation", Tag.TAG_STRING)
        || !rule.contains("value", Tag.TAG_DOUBLE)
        || !rule.contains("affect_chance", Tag.TAG_BYTE)
        || rule.getByte("affect_chance") < 0
        || rule.getByte("affect_chance") > 1) {
      throw new IllegalArgumentException("Invalid saved recipe modifier");
    }
    return new RecipeModifier(
        RecipeModifier.Target.parse(rule.getString("target")),
        RecipeModifier.Io.parse(rule.getString("io")),
        RecipeModifier.Operation.parse(rule.getString("operation")),
        rule.getDouble("value"),
        rule.getBoolean("affect_chance"));
  }
}

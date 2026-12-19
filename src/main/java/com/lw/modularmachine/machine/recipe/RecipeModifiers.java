package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.RecipeDecimals;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.mojang.serialization.JsonOps;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Compiled (base + sum(add)) * product(multiply), with exact long bases. */
public final class RecipeModifiers {
  private static final Set<String> FIELDS = Set.of("target", "io", "operation", "value", "affect_chance");
  private final Map<Key, ModifierExpression> expressions;

  public RecipeModifiers(List<RecipeModifier> rules) {
    var terms = new HashMap<Key, ModifierExpression.Builder>();
    collect(terms, rules, 1);
    var compiled = new HashMap<Key, ModifierExpression>();
    terms.forEach((key, term) -> compiled.put(key, term.build()));
    expressions = Map.copyOf(compiled);
  }

  private static void collect(Map<Key, ModifierExpression.Builder> terms, List<RecipeModifier> rules, int count) {
    if (rules instanceof ModifierSequence) {
      for (var block : ModifierSequence.blocks(rules)) {
        collect(terms, block.rules(), Math.multiplyExact(count, block.count()));
      }
      return;
    }
    for (var rule : rules) {
      var key = new Key(rule.target(), rule.io(), rule.affectChance());
      terms.computeIfAbsent(key, ignored -> new ModifierExpression.Builder()).include(rule, count);
    }
  }

  public static List<RecipeModifier> parse(JsonElement source, String path) {
    if (source == null || !source.isJsonArray()) {
      throw new JsonParseException(path + ": Expected an array of modifiers");
    }
    var result = new ArrayList<RecipeModifier>();
    int index = 0;
    for (var element : source.getAsJsonArray()) {
      String at = path + "[" + index++ + "]";
      if (!element.isJsonObject() || !FIELDS.containsAll(element.getAsJsonObject().keySet())) {
        throw new JsonParseException(at + ": Expected a modifier object with known fields");
      }
      var object = element.getAsJsonObject();
      for (var field : List.of("target", "io", "operation")) {
        var value = object.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
          throw new JsonParseException(at + "." + field + ": Expected a string");
        }
      }
      var number = object.get("value");
      if (number == null || !number.isJsonPrimitive() || !number.getAsJsonPrimitive().isNumber()) {
        throw new JsonParseException(at + ".value: Expected a finite number");
      }
      var chance = object.get("affect_chance");
      if (chance != null && (!chance.isJsonPrimitive() || !chance.getAsJsonPrimitive().isBoolean())) {
        throw new JsonParseException(at + ".affect_chance: Expected a boolean");
      }
      try {
        result.add(RecipeModifier.CODEC.parse(JsonOps.INSTANCE, element).getOrThrow());
      } catch (RuntimeException invalid) {
        String field = invalid.getMessage() != null && invalid.getMessage().startsWith("value ") ? ".value" : "";
        throw new JsonParseException(at + field + ": " + invalid.getMessage(), invalid);
      }
    }
    new RecipeModifiers(result);

    return List.copyOf(result);
  }

  /** Validate before a resource codec has a chance to narrow the source. */
  public static double probability(JsonObject row, String path) {
    if (!row.has("chance")) {
      return 1;
    }
    var number = row.get("chance");
    if (!number.isJsonPrimitive() || !number.getAsJsonPrimitive().isNumber()) {
      throw new JsonParseException(path + ".chance: Expected a JSON number");
    }
    try {
      return RecipeDecimals.checked(number.getAsNumber(), true, path + ".chance");
    } catch (IllegalArgumentException invalid) {
      throw new JsonParseException(invalid.getMessage(), invalid);
    }
  }

  public long amount(RecipeModifier.Target target, RecipeModifier.Io io, long base, long minimum, long maximum) {
    return amount(target, io, base, minimum, maximum, 1, 1);
  }

  /** Exact contextual ratio is applied before the single amount rounding step. */
  long amount(RecipeModifier.Target target, RecipeModifier.Io io, long base, long minimum, long maximum, int numerator, int denominator) {
    if (base < 0 || minimum < 0 || maximum < minimum) {
      throw new IllegalArgumentException("Invalid modifier amount bounds");
    }
    if (numerator <= 0 || denominator <= 0) {
      throw new IllegalArgumentException("Invalid modifier amount ratio");
    }
    var expression = expressions.getOrDefault(new Key(target, io, false), ModifierExpression.IDENTITY);
    var sum = expression.sum(BigDecimal.valueOf(base));
    if (sum.signum() < 0) {
      throw new IllegalArgumentException("Modifier produced a negative " + target.serialized() + " amount");
    }
    long rounded = expression.amount(sum, numerator, denominator);
    if (rounded < minimum || rounded > maximum) {
      throw new IllegalArgumentException("Modifier result is outside supported " + target.serialized() + " range");
    }

    return rounded;
  }

  public int duration(int base) {
    long result = amount(RecipeModifier.Target.DURATION, RecipeModifier.Io.INPUT, base, 0, Integer.MAX_VALUE);

    return (int) Math.max(1, result);
  }

  public double chance(RecipeModifier.Target target, RecipeModifier.Io io, double base) {
    if (!Double.isFinite(base) || base < 0 || base > 1) {
      throw new IllegalArgumentException("Invalid base probability");
    }
    var expression = expressions.get(new Key(target, io, true));
    return expression == null ? base : expression.chance(BigDecimal.valueOf(base));
  }

  private static BigDecimal groupBase(double group, double choice) {
    return BigDecimal.valueOf(group).multiply(BigDecimal.valueOf(choice));
  }

  double groupChance(RecipeModifier.Target target, double group, double choice) {
    var expression = expressions
        .getOrDefault(new Key(target, RecipeModifier.Io.INPUT, true), ModifierExpression.IDENTITY);
    return expression.chance(groupBase(group, choice));
  }

  /** Already compiled input groups carry 1 and a fully modified choice. */
  public static double selectedChance(double group, double choice) {
    return group == 1 ? choice : groupBase(group, choice).doubleValue();
  }

  private record Key(RecipeModifier.Target target, RecipeModifier.Io io, boolean chance) {
  }
}

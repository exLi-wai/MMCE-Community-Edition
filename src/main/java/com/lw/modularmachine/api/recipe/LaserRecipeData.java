package com.lw.modularmachine.api.recipe;

import com.mojang.serialization.MapCodec;
import java.util.List;

/**
 * Mekanism laser energy consumed at start, routed by exact component selector.
 */
public record LaserRecipeData(List<BufferedAmountRecipeData.Amount> inputs) {
  public static final LaserRecipeData NONE = new LaserRecipeData(0);
  public static final MapCodec<LaserRecipeData> CODEC = BufferedAmountRecipeData.ROWS
      .optionalFieldOf("laser_input", List.of()).xmap(LaserRecipeData::new, LaserRecipeData::inputs);
  public LaserRecipeData(long input) {
    this(input == 0 ? List.of() : List.of(new BufferedAmountRecipeData.Amount(input, "")));
  }
  public LaserRecipeData {
    inputs = List.copyOf(inputs);
    if (inputs.size() > BufferedAmountRecipeData.MAX_ROWS) {
      throw new IllegalArgumentException("Too many laser rows");
    }
  }
  public long input() {
    long total = 0;
    for (var row : inputs) {
      total = Math.addExact(total, row.amount());
    }
    return total;
  }
  public LaserRecipeData scaled(int instances) {
    return new LaserRecipeData(
        inputs.stream().map(row -> row.withAmount(Math.multiplyExact(row.amount(), instances))).toList());
  }
}

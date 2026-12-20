package com.lw.modularmachine.api.smart;

import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/** Start-only read-only numerical admission; no amount is consumed. */
public record SmartNumberRequirement(String type, double minimum, double maximum) {
  public static final Codec<SmartNumberRequirement> CODEC = RecordCodecBuilder.create(
      instance -> instance
          .group(
              Codec.STRING.fieldOf("type").forGetter(SmartNumberRequirement::type),
              Codec.DOUBLE.fieldOf("min").forGetter(SmartNumberRequirement::minimum),
              Codec.DOUBLE.fieldOf("max").forGetter(SmartNumberRequirement::maximum))
          .apply(instance, SmartNumberRequirement::new));

  public SmartNumberRequirement {
    ResourceSelector.require(type);
    if (type.isEmpty() || !Double.isFinite(minimum) || !Double.isFinite(maximum) || minimum > maximum) {
      throw new IllegalArgumentException("Invalid smart interface number requirement");
    }
  }

  public boolean matches(double value) {
    return Double.isFinite(value) && value >= minimum && value <= maximum;
  }

}

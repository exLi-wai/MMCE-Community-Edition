package com.lw.modularmachine.api.recipe.resource.environment;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.mojang.datafixers.util.Either;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;
import java.util.List;
import java.util.Collection;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/** Active constellations required independently of starlight stock. */
public record ConstellationRecipeData(List<Condition> conditions) {
  public static final ConstellationRecipeData NONE = new ConstellationRecipeData(List.<Condition>of());
  private static final Codec<Condition> ROW = Codec.either(ResourceLocation.CODEC, Condition.CODEC)
      .xmap(value -> value.map(id -> new Condition(id, ""), row -> row), Either::right);
  public static final MapCodec<ConstellationRecipeData> CODEC = ROW.listOf(0, 16)
      .optionalFieldOf("constellations", List.of())
      .xmap(ConstellationRecipeData::new, ConstellationRecipeData::conditions);

  public ConstellationRecipeData(Collection<ResourceLocation> active) {
    this(active.stream().map(id -> new Condition(id, "")).toList());
  }

  public List<ResourceLocation> active() {
    return conditions.stream().map(Condition::constellation).distinct().toList();
  }

  public ConstellationRecipeData {
    conditions = conditions.stream().distinct().toList();
    if (conditions.size() > 16) {
      throw new IllegalArgumentException("Too many constellation conditions");
    }
  }

  public record Condition(ResourceLocation constellation, String selector) {
    public static final Codec<Condition> CODEC = RecordCodecBuilder.create(
        instance -> instance
            .group(
                ResourceLocation.CODEC.fieldOf("constellation").forGetter(Condition::constellation),
                Codec.STRING.optionalFieldOf("selector", "").forGetter(Condition::selector))
            .apply(instance, Condition::new));

    public Condition {
      Objects.requireNonNull(constellation, "constellation");
      selector = ResourceSelector.require(selector);
    }

    public Condition withSelector(String value) {
      return new Condition(constellation, value);
    }
  }
}

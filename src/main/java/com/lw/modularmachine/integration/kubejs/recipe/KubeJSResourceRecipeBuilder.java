package com.lw.modularmachine.integration.kubejs.recipe;

import com.mojang.serialization.JavaOps;
import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.CompressedAirRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData;
import com.lw.modularmachine.api.recipe.EmberRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRequirement;
import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.LaserRecipeData;
import com.lw.modularmachine.api.recipe.MeteorRecipeData;
import com.lw.modularmachine.api.recipe.WorldPoolRecipeData;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterCustomization.NativeResource;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceBuilderDeclarations;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

public abstract class KubeJSResourceRecipeBuilder<B extends KubeJSResourceRecipeBuilder<B>> {
  private final Map<ResourceLocation, RecipeResources.Entry<?>> resourceDeclarations = new LinkedHashMap<>();
  private final Set<ResourceLocation> overrides = new LinkedHashSet<>();
  private Consumer<String> lastNativeTag;
  protected final void clearNativeResourceRow() {
    lastNativeTag = null;
  }
  protected final boolean trySetResourceTag(String selector) {
    if (lastNativeTag == null) {
      return false;
    }
    lastNativeTag.accept(selector);
    return true;
  }
  private <D> B taggedResource(RecipeResourceType<D> type, D data, BiFunction<D, String, D> tag) {
    var result = putResource(RecipeResourceBuilderDeclarations.capture(type, data));
    lastNativeTag = value -> {
      D current = type.dataClass().cast(resourceDeclarations.get(type.id()).data());
      resourceDeclarations.put(type.id(), RecipeResourceBuilderDeclarations.capture(type, tag.apply(current, value)));
    };
    return result;
  }
  private static <T> List<T> append(List<T> rows, T row) {
    var result = new ArrayList<>(rows);
    result.add(row);
    return result;
  }
  private static <T> List<T> replaceLast(List<T> rows, UnaryOperator<T> edit) {
    var result = new ArrayList<>(rows);
    result.set(result.size() - 1, edit.apply(result.getLast()));
    return result;
  }

  abstract void requireMutable();

  abstract HolderLookup.Provider resourceRegistries();

  abstract B clearLastResourceRow();

  void requireResourceOverride(ResourceLocation id) {
  }

  /**
   * Explicit resource declarations replace any dedicated rows owned by the same
   * descriptor.
   */
  final RecipeResources resources(RecipeResources.Entry<?>... ordinary) {
    var merged = new LinkedHashMap<ResourceLocation, RecipeResources.Entry<?>>();
    for (var entry : ordinary) {
      merged.put(entry.type().id(), entry);
    }
    merged.putAll(resourceDeclarations);
    return new RecipeResources(List.copyOf(merged.values()));
  }

  final Map<ResourceLocation, NativeResource> captureAdapterResources() {
    var captured = new LinkedHashMap<ResourceLocation, NativeResource>();
    resourceDeclarations.forEach((id, entry) -> captured.put(id, new NativeResource(entry, overrides.contains(id))));
    return captured;
  }

  /**
   * Uses only a Java-installed descriptor and its complete owned native field
   * declaration.
   */
  public B setResource(String resourceId, Map<String, Object> declaration) {
    requireMutable();
    var id = KubeJSRecipeArguments.identifier(resourceId, "recipe resource");
    requireResourceOverride(id);
    var registries = resourceRegistries();
    var entry = RecipeResourceBuilderDeclarations
        .decode(id, declaration, registries.createSerializationContext(JavaOps.INSTANCE), registries);
    overrides.add(id);
    return putResource(entry);
  }

  public abstract B addChemicalInput(String chemical, Number amount);

  public abstract B addChemicalInput(String chemical, String amount);

  public abstract B addChemicalInput(ChemicalRequirement chemical);

  public abstract B addChemicalInputs(List<ChemicalRequirement> chemicals);

  public abstract B addChemicalOutput(String chemical, Number amount);

  public abstract B addChemicalOutput(String chemical, String amount);

  public abstract B addChemicalOutput(ChemicalRequirement chemical);

  public abstract B addChemicalOutputs(List<ChemicalRequirement> chemicals);

  public abstract B addChemicalPerTickInput(String chemical, Number amount);

  public abstract B addChemicalPerTickInput(String chemical, String amount);

  public abstract B addChemicalPerTickInput(ChemicalRequirement chemical);

  public abstract B addChemicalPerTickInputs(List<ChemicalRequirement> chemicals);

  public abstract B addChemicalPerTickOutput(String chemical, Number amount);

  public abstract B addChemicalPerTickOutput(String chemical, String amount);

  public abstract B addChemicalPerTickOutput(ChemicalRequirement chemical);

  public abstract B addChemicalPerTickOutputs(List<ChemicalRequirement> chemicals);

  public B addLaserInput(Number amount) {
    return laser(KubeJSRecipeArguments.integer(amount, "laser", 1, Long.MAX_VALUE));
  }
  public B addLaserInput(String amount) {
    return laser(KubeJSRecipeArguments.integer(amount, "laser", 1, Long.MAX_VALUE));
  }
  private B laser(long amount) {
    requireMutable();
    var type = RecipeResourceDefinitions.LASER;
    var old = resourceDeclarations.get(type.id());
    var rows = old == null ? List.<BufferedAmountRecipeData.Amount>of() : type.dataClass().cast(old.data()).inputs();
    return taggedResource(
        type,
        new LaserRecipeData(append(rows, new BufferedAmountRecipeData.Amount(amount, ""))),
        (data, selector) -> new LaserRecipeData(replaceLast(data.inputs(), row -> row.withSelector(selector))));
  }
  public B addEmberInput(Number amount) {
    requireMutable();
    var type = RecipeResourceDefinitions.EMBER;
    var old = resourceDeclarations.get(type.id());
    var rows = old == null ? List.<BufferedAmountRecipeData.Amount>of() : type.dataClass().cast(old.data()).inputs();
    return taggedResource(
        type,
        new EmberRecipeData(append(rows, new BufferedAmountRecipeData.Amount(EmberRecipeData.of(amount).micros(), ""))),
        (data, selector) -> new EmberRecipeData(replaceLast(data.inputs(), row -> row.withSelector(selector))));
  }
  public B addManaInput(Number amount) {
    return addManaInput(amount, false);
  }
  public B addManaInput(Number amount, boolean perTick) {
    return scalar(RecipeResourceDefinitions.MANA, amount, false, perTick);
  }
  public B addManaOutput(Number amount) {
    return addManaOutput(amount, false);
  }
  public B addManaOutput(Number amount, boolean perTick) {
    return scalar(RecipeResourceDefinitions.MANA, amount, true, perTick);
  }
  public B addAuraInput(Number amount) {
    return scalar(RecipeResourceDefinitions.AURA, amount, false, false);
  }
  private B scalar(RecipeResourceType<BufferedAmountRecipeData> type, Number amount, boolean output, boolean perTick) {
    return scalarUnits(
        type,
        KubeJSRecipeArguments.integer(amount, type.id().toString(), 1, Long.MAX_VALUE),
        output,
        perTick);
  }
  private B scalarUnits(RecipeResourceType<BufferedAmountRecipeData> type, long amount, boolean output, boolean perTick) {
    requireMutable();
    var previous = bufferedDeclaration(type);
    var value = new BufferedAmountRecipeData.Amount(amount, "");
    var data = scalarRows(previous, output, perTick, rows -> append(rows, value));
    return taggedResource(
        type,
        data,
        (current, selector) -> scalarRows(
            current,
            output,
            perTick,
            rows -> replaceLast(rows, row -> row.withSelector(selector))));
  }
  private static BufferedAmountRecipeData scalarRows(BufferedAmountRecipeData data, boolean output, boolean perTick, UnaryOperator<List<BufferedAmountRecipeData.Amount>> edit) {
    return new BufferedAmountRecipeData(
        !output && !perTick ? edit.apply(data.inputs()) : data.inputs(),
        output && !perTick ? edit.apply(data.outputs()) : data.outputs(),
        !output && perTick ? edit.apply(data.perTickInputs()) : data.perTickInputs(),
        output && perTick ? edit.apply(data.perTickOutputs()) : data.perTickOutputs());
  }

  public B addAuraOutput(String type, Number amount, Number maximum) {
    return chunkPool(RecipeResourceDefinitions.AURA_WORLD, true, type, amount, false, 0, maximum);
  }

  public B addAuraOutput(String type, Number amount) {
    return addAuraOutput(type, amount, Integer.MAX_VALUE);
  }

  public B addWillInput(Number amount) {
    return addWillInput("raw", amount);
  }

  public B addWillInput(String type, Number amount) {
    return addWillInput(type, amount, 0);
  }

  public B addWillInput(String type, Number amount, Number minimum) {
    return chunkPoolInUnits(RecipeResourceDefinitions.WILL, false, type, amount, false, 0, minimum);
  }

  public B addWillOutput(String type, Number amount) {
    return addWillOutput(type, amount, Integer.MAX_VALUE);
  }

  public B addWillOutput(String type, Number amount, Number maximum) {
    return chunkPoolInUnits(RecipeResourceDefinitions.WILL, true, type, amount, false, 0, maximum);
  }

  public B addMultiChunkWillInput(String type, int radius, Number amount, Number minimum) {
    return chunkPoolInUnits(RecipeResourceDefinitions.WILL, false, type, amount, true, radius, minimum);
  }

  public B addMultiChunkWillOutput(String type, int radius, Number amount, Number maximum) {
    return chunkPoolInUnits(RecipeResourceDefinitions.WILL, true, type, amount, true, radius, maximum);
  }

  public B addVisInput(Number amount) {
    return addVisInput(amount, 0);
  }

  public B addVisInput(Number amount, int radius) {
    return addVisInput(amount, radius, 0);
  }

  public B addVisInput(Number amount, int radius, Number minimum) {
    return chunkPoolInUnits(RecipeResourceDefinitions.VIS, false, "", amount, false, radius, minimum);
  }

  public B addVisOutput(Number amount) {
    return addVisOutput(amount, 0);
  }

  public B addVisOutput(Number amount, int radius) {
    return addVisOutput(amount, radius, 500);
  }

  public B addVisOutput(Number amount, int radius, Number maximum) {
    return chunkPoolInUnits(RecipeResourceDefinitions.VIS, true, "", amount, false, radius, maximum);
  }

  public B addFluxInput(Number amount) {
    return addFluxInput(amount, 0);
  }

  public B addFluxInput(Number amount, int radius) {
    return addFluxInput(amount, radius, 0);
  }

  public B addFluxInput(Number amount, int radius, Number minimum) {
    return chunkPoolInUnits(RecipeResourceDefinitions.FLUX, false, "", amount, false, radius, minimum);
  }

  public B addFluxOutput(Number amount) {
    return addFluxOutput(amount, 0);
  }

  public B addFluxOutput(Number amount, int radius) {
    return addFluxOutput(amount, radius, 500);
  }

  public B addFluxOutput(Number amount, int radius, Number maximum) {
    return chunkPoolInUnits(RecipeResourceDefinitions.FLUX, true, "", amount, false, radius, maximum);
  }

  private B chunkPoolInUnits(RecipeResourceType<WorldPoolRecipeData> type, boolean output, String kind, Number amount, boolean multichunk, int radius, Number limit) {
    return chunkPool(
        type,
        output,
        kind,
        toMilli(amount, "chunk amount"),
        multichunk,
        radius,
        nonNegativeMilli(limit, "chunk limit"));
  }

  private B chunkPool(RecipeResourceType<WorldPoolRecipeData> type, boolean output, String kind, Number amount, boolean multichunk, int radius, Number limit) {
    requireMutable();
    var entry = resourceDeclarations.get(type.id());
    var previous = entry == null ? WorldPoolRecipeData.NONE : type.dataClass().cast(entry.data());
    var prior = output ? previous.output() : previous.input();
    if (prior.isPresent()) {
      throw new IllegalArgumentException("Only one declaration per chunk resource direction: " + type.id());
    }
    var claim = Optional.of(
        new WorldPoolRecipeData.Claim(
            kind,
            KubeJSRecipeArguments.integer(amount, "chunk amount", 1, Long.MAX_VALUE),
            multichunk,
            radius,
            KubeJSRecipeArguments.integer(limit, "chunk limit", 0, Long.MAX_VALUE)));
    return taggedResource(
        type,
        output ? new WorldPoolRecipeData(previous.input(), claim) : new WorldPoolRecipeData(claim, previous.output()),
        (current, selector) -> new WorldPoolRecipeData(
            output ? current.input() : current.input().map(value -> value.withSelector(selector)),
            output ? current.output().map(value -> value.withSelector(selector)) : current.output()));
  }

  private BufferedAmountRecipeData bufferedDeclaration(RecipeResourceType<BufferedAmountRecipeData> type) {
    var previous = resourceDeclarations.get(type.id());
    return previous == null ? BufferedAmountRecipeData.NONE : type.dataClass().cast(previous.data());
  }

  public B addLifeEssenceInput(Number amount) {
    return addLifeEssenceInput(amount, false);
  }
  public B addLifeEssenceInput(Number amount, boolean perTick) {
    return scalar(RecipeResourceDefinitions.LIFE_ESSENCE, amount, false, perTick);
  }
  public B addLifeEssenceOutput(Number amount) {
    return addLifeEssenceOutput(amount, false);
  }
  public B addLifeEssenceOutput(Number amount, boolean perTick) {
    return scalar(RecipeResourceDefinitions.LIFE_ESSENCE, amount, true, perTick);
  }

  public B addAspectInput(String aspect, Number amount) {
    return addKeyed(RecipeResourceDefinitions.ESSENTIA, aspect, amount, false);
  }

  public B addAspectOutput(String aspect, Number amount) {
    return addKeyed(RecipeResourceDefinitions.ESSENTIA, aspect, amount, true);
  }

  public B addEssentiaInput(String aspect, Number amount) {
    return addAspectInput(aspect, amount);
  }

  public B addEssentiaOutput(String aspect, Number amount) {
    return addAspectOutput(aspect, amount);
  }

  public B addStarlightInput(Number amount) {
    return addStarlightInput(amount, KeyedAmountRecipeData.ANY_STARLIGHT.toString());
  }

  public B addStarlightInput(Number amount, String source) {
    return addKeyed(RecipeResourceDefinitions.STARLIGHT, source, amount, false);
  }

  public B addStarlightOutput(Number amount) {
    return addStarlightOutput(amount, "mmcece:unattuned");
  }

  public B addStarlightOutput(Number amount, String constellation) {
    return addKeyed(RecipeResourceDefinitions.STARLIGHT, constellation, amount, true);
  }

  private B addKeyed(RecipeResourceType<KeyedAmountRecipeData> type, String id, Number amount, boolean output) {
    requireMutable();
    var captured = resourceDeclarations.get(type.id());
    var previous = captured == null ? KeyedAmountRecipeData.NONE : type.dataClass().cast(captured.data());
    long units = type == RecipeResourceDefinitions.STARLIGHT ? toMilli(amount, "starlight") : KubeJSRecipeArguments
        .integer(amount, "essentia", 1, Long.MAX_VALUE);
    var value = new KeyedAmountRecipeData.Amount(ResourceLocation.parse(id), units, "");
    var data = new KeyedAmountRecipeData(
        output ? previous.inputRows() : append(previous.inputRows(), value),
        output ? append(previous.outputRows(), value) : previous.outputRows());
    return taggedResource(
        type,
        data,
        (current, selector) -> new KeyedAmountRecipeData(
            output ? current.inputRows() : replaceLast(current.inputRows(), row -> row.withSelector(selector)),
            output ? replaceLast(current.outputRows(), row -> row.withSelector(selector)) : current.outputRows()));
  }

  public B addConstellationInput(String constellation) {
    requireMutable();
    var type = RecipeResourceDefinitions.CONSTELLATION;
    var old = resourceDeclarations.get(type.id());
    var rows = old == null ? List.<ConstellationRecipeData.Condition>of() : type.dataClass().cast(old.data())
        .conditions();
    return taggedResource(
        type,
        new ConstellationRecipeData(
            append(rows, new ConstellationRecipeData.Condition(ResourceLocation.parse(constellation), ""))),
        (data, selector) -> new ConstellationRecipeData(
            replaceLast(data.conditions(), row -> row.withSelector(selector))));
  }
  public B addMeteorOutput(String catalyst) {
    requireMutable();
    var type = RecipeResourceDefinitions.METEOR;
    if (resourceDeclarations.containsKey(type.id())) {
      throw new IllegalArgumentException("Only one meteor catalyst is allowed per recipe");
    }
    return taggedResource(
        type,
        new MeteorRecipeData(Optional.of(new MeteorRecipeData.Launch(ResourceLocation.parse(catalyst), 1))),
        (data, selector) -> new MeteorRecipeData(data.output().map(row -> row.withSelector(selector))));
  }

  public B addHeatInput(Number amount) {
    return scalarUnits(RecipeResourceDefinitions.HEAT, milliheat(amount), false, false);
  }
  public B addHeatOutput(Number amount) {
    return scalarUnits(RecipeResourceDefinitions.HEAT, milliheat(amount), true, false);
  }

  private static long milliheat(Number amount) {
    return toMilli(amount, "heat");
  }

  private static long toMilli(Number amount, String resource) {
    long exact = nonNegativeMilli(amount, resource);
    if (exact == 0) {
      throw new IllegalArgumentException(resource + " must be positive");
    }
    return exact;
  }

  private static long nonNegativeMilli(Number amount, String resource) {
    try {
      long exact = new BigDecimal(amount.toString()).movePointRight(3).longValueExact();
      if (exact < 0) {
        throw new IllegalArgumentException(resource + " must not be negative");
      }
      return exact;
    } catch (ArithmeticException | NumberFormatException invalid) {
      throw new IllegalArgumentException(
          resource + " requires at most three decimal places and a representable amount",
          invalid);
    }
  }

  public B addCompressedAirInput(float pressure, Number air) {
    return compressedAir(pressure, air, false);
  }
  public B addCompressedAirOutput(float pressure, Number air) {
    return compressedAir(pressure, air, true);
  }
  private B compressedAir(float pressure, Number air, boolean output) {
    requireMutable();
    var type = RecipeResourceDefinitions.COMPRESSED_AIR;
    var old = resourceDeclarations.get(type.id());
    var previous = old == null ? CompressedAirRecipeData.NONE : type.dataClass().cast(old.data());
    var value = new CompressedAirRecipeData.Amount(
        pressure,
        KubeJSRecipeArguments.integer(air, "compressed air", 1, Long.MAX_VALUE));
    var data = new CompressedAirRecipeData(
        output ? previous.inputs() : append(previous.inputs(), value),
        output ? append(previous.outputs(), value) : previous.outputs());
    return taggedResource(
        type,
        data,
        (current, selector) -> new CompressedAirRecipeData(
            output ? current.inputs() : replaceLast(current.inputs(), row -> row.withSelector(selector)),
            output ? replaceLast(current.outputs(), row -> row.withSelector(selector)) : current.outputs()));
  }

  public B setDimension(String... dimensions) {
    return addEnvironment(
        new EnvironmentRequirement.Dimension(
            Arrays.stream(dimensions).map(id -> KubeJSRecipeArguments.identifier(id, "dimension")).toList()));
  }

  public B setBiome(String... biomes) {
    return addEnvironment(
        new EnvironmentRequirement.Biome(
            Arrays.stream(biomes).map(id -> KubeJSRecipeArguments.identifier(id, "biome")).toList()));
  }

  public B setTime(int begin, int end) {
    return addEnvironment(new EnvironmentRequirement.Time(begin, end));
  }

  public B setMoonPhase(int... phases) {
    return addEnvironment(new EnvironmentRequirement.MoonPhase(Arrays.stream(phases).boxed().toList()));
  }

  public B setAltitude(int begin, int end) {
    return addEnvironment(new EnvironmentRequirement.Altitude(begin, end));
  }

  public B setWeather(String weather) {
    return addEnvironment(
        new EnvironmentRequirement.Weather(
            EnvironmentRequirement.Weather.Kind.valueOf(weather.toUpperCase(Locale.ROOT))));
  }

  private B addEnvironment(EnvironmentRequirement requirement) {
    requireMutable();
    var type = RecipeResourceDefinitions.ENVIRONMENT;
    var previous = resourceDeclarations.get(type.id());
    var conditions = new ArrayList<EnvironmentRequirement>();
    if (previous != null) {
      conditions.addAll(type.dataClass().cast(previous.data()).requirements());
    }
    conditions.add(requirement);
    return putResource(RecipeResourceBuilderDeclarations.capture(type, new EnvironmentRecipeData(conditions)));
  }

  private B putResource(RecipeResources.Entry<?> entry) {
    resourceDeclarations.put(entry.type().id(), entry);
    return clearLastResourceRow();
  }
}

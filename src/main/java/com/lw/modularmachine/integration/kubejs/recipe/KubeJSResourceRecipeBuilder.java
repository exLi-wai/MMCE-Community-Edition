package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.CompressedAirRecipeData;
import com.lw.modularmachine.api.recipe.EmberRecipeData;
import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.LaserRecipeData;
import com.lw.modularmachine.api.recipe.MeteorRecipeData;
import com.lw.modularmachine.api.recipe.WorldPoolRecipeData;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterCustomization.NativeResource;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRequirement;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceBuilderDeclarations;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.JavaOps;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

public abstract class KubeJSResourceRecipeBuilder<B extends KubeJSResourceRecipeBuilder<B>> {

    private final Map<ResourceLocation, RecipeResources.Entry<?>> resourceDeclarations = new LinkedHashMap<>();
    private final Set<ResourceLocation> overrides = new LinkedHashSet<>();
    private Consumer<String> lastNativeTag;

    protected final void clearNativeResourceRow() {
        lastNativeTag = null;
    }

    final KubeJSRowEditSupport nativeRow() {
        return new KubeJSRowEditSupport(lastNativeTag, null, null, null);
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

    private boolean rejected;
    private boolean editing;

    abstract void requireMutable();

    abstract void reportInvalid(String phase, String reason);

    final boolean rejected() {
        return rejected;
    }

    final void rejectDeclaration(String phase, String reason) {
        if (!rejected) {
            rejected = true;
            reportInvalid(phase, reason);
        }
    }

    // Check ownership and closure even on an already rejected chain. Nested edits
    // propagate to the outer call so a failed row cannot be used by its caller.
    @SuppressWarnings("unchecked")
    final B edit(Supplier<B> change, Object... required) {
        requireMutable();
        if (rejected) {
            return (B) this;
        }
        if (editing) {
            checkArguments(required);
            return change.get();
        }
        editing = true;
        try {
            checkArguments(required);
            return change.get();
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            rejectDeclaration("edit", invalid.getMessage());
            return (B) this;
        } finally {
            editing = false;
        }
    }

    private static void checkArguments(Object[] required) {
        for (Object value : required) {
            if (value == null || value instanceof List<?> rows && rows.stream().anyMatch(Objects::isNull)) {
                throw new IllegalArgumentException("Missing recipe argument or list entry");
            }
        }
    }

    abstract HolderLookup.Provider resourceRegistries();

    abstract B clearLastResourceRow();

    void requireResourceOverride(ResourceLocation id) {}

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
        return edit(() -> {
            var id = KubeJSRecipeArguments.identifier(resourceId, "recipe resource");
            requireResourceOverride(id);
            var registries = resourceRegistries();
            var entry = RecipeResourceBuilderDeclarations
                    .decode(id, declaration, registries.createSerializationContext(JavaOps.INSTANCE), registries);
            overrides.add(id);
            return putResource(entry);
        }, resourceId, declaration);
    }

    enum RowStage {

        INPUT,
        OUTPUT,
        TICK_INPUT,
        TICK_OUTPUT;

        boolean output() {
            return this == OUTPUT || this == TICK_OUTPUT;
        }

        boolean perTick() {
            return this == TICK_INPUT || this == TICK_OUTPUT;
        }

        static RowStage input(boolean perTick) {
            return perTick ? TICK_INPUT : INPUT;
        }

        static RowStage output(boolean perTick) {
            return perTick ? TICK_OUTPUT : OUTPUT;
        }
    }

    // Each builder owns its rows. Ordinary rows are editable, adapter rows are replaced.
    static final class ChemicalRows<R> {

        final List<R> inputs = new ArrayList<>();
        final List<R> outputs = new ArrayList<>();
        final List<R> perTickInputs = new ArrayList<>();
        final List<R> perTickOutputs = new ArrayList<>();

        List<R> at(RowStage stage) {
            return switch (stage) {
                case INPUT -> inputs;
                case OUTPUT -> outputs;
                case TICK_INPUT -> perTickInputs;
                case TICK_OUTPUT -> perTickOutputs;
            };
        }
    }

    abstract long chemicalAmount(Number amount);

    abstract long chemicalAmount(String amount);

    abstract B appendChemical(RowStage stage, String chemical, long amount);

    abstract B appendChemical(RowStage stage, ChemicalRequirement chemical);

    private B appendChemicals(RowStage stage, List<ChemicalRequirement> chemicals) {
        return edit(() -> {
            for (var chemical : chemicals) {
                appendChemical(stage, chemical);
            }
            return clearLastResourceRow();
        }, chemicals);
    }

    public B addChemicalInput(String chemical, Number amount) {
        return edit(() -> appendChemical(RowStage.INPUT, chemical, chemicalAmount(amount)), chemical, amount);
    }

    public B addChemicalInput(String chemical, String amount) {
        return edit(() -> appendChemical(RowStage.INPUT, chemical, chemicalAmount(amount)), chemical, amount);
    }

    public B addChemicalInput(ChemicalRequirement chemical) {
        return edit(() -> appendChemical(RowStage.INPUT, chemical), chemical);
    }

    public B addChemicalInputs(List<ChemicalRequirement> chemicals) {
        return appendChemicals(RowStage.INPUT, chemicals);
    }

    public B addChemicalOutput(String chemical, Number amount) {
        return edit(() -> appendChemical(RowStage.OUTPUT, chemical, chemicalAmount(amount)), chemical, amount);
    }

    public B addChemicalOutput(String chemical, String amount) {
        return edit(() -> appendChemical(RowStage.OUTPUT, chemical, chemicalAmount(amount)), chemical, amount);
    }

    public B addChemicalOutput(ChemicalRequirement chemical) {
        return edit(() -> appendChemical(RowStage.OUTPUT, chemical), chemical);
    }

    public B addChemicalOutputs(List<ChemicalRequirement> chemicals) {
        return appendChemicals(RowStage.OUTPUT, chemicals);
    }

    public B addChemicalPerTickInput(String chemical, Number amount) {
        return edit(() -> appendChemical(RowStage.TICK_INPUT, chemical, chemicalAmount(amount)), chemical, amount);
    }

    public B addChemicalPerTickInput(String chemical, String amount) {
        return edit(() -> appendChemical(RowStage.TICK_INPUT, chemical, chemicalAmount(amount)), chemical, amount);
    }

    public B addChemicalPerTickInput(ChemicalRequirement chemical) {
        return edit(() -> appendChemical(RowStage.TICK_INPUT, chemical), chemical);
    }

    public B addChemicalPerTickInputs(List<ChemicalRequirement> chemicals) {
        return appendChemicals(RowStage.TICK_INPUT, chemicals);
    }

    public B addChemicalPerTickOutput(String chemical, Number amount) {
        return edit(() -> appendChemical(RowStage.TICK_OUTPUT, chemical, chemicalAmount(amount)), chemical, amount);
    }

    public B addChemicalPerTickOutput(String chemical, String amount) {
        return edit(() -> appendChemical(RowStage.TICK_OUTPUT, chemical, chemicalAmount(amount)), chemical, amount);
    }

    public B addChemicalPerTickOutput(ChemicalRequirement chemical) {
        return edit(() -> appendChemical(RowStage.TICK_OUTPUT, chemical), chemical);
    }

    public B addChemicalPerTickOutputs(List<ChemicalRequirement> chemicals) {
        return appendChemicals(RowStage.TICK_OUTPUT, chemicals);
    }

    public B addLaserInput(Number amount) {
        return edit(() -> laser(KubeJSRecipeArguments.integer(amount, "laser", 1, Long.MAX_VALUE)), amount);
    }

    public B addLaserInput(String amount) {
        return edit(() -> laser(KubeJSRecipeArguments.integer(amount, "laser", 1, Long.MAX_VALUE)), amount);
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
        return edit(() -> {
            var type = RecipeResourceDefinitions.EMBER;
            var old = resourceDeclarations.get(type.id());
            var rows = old == null ? List.<BufferedAmountRecipeData.Amount>of() : type.dataClass().cast(old.data()).inputs();
            return taggedResource(
                    type,
                    new EmberRecipeData(
                            append(rows, new BufferedAmountRecipeData.Amount(EmberRecipeData.of(amount).micros(), ""))),
                    (data, selector) -> new EmberRecipeData(replaceLast(data.inputs(), row -> row.withSelector(selector))));
        }, amount);
    }

    public B addManaInput(Number amount) {
        return edit(() -> addManaInput(amount, false), amount);
    }

    public B addManaInput(Number amount, boolean perTick) {
        return edit(() -> scalar(RecipeResourceDefinitions.MANA, amount, RowStage.input(perTick)), amount);
    }

    public B addManaOutput(Number amount) {
        return edit(() -> addManaOutput(amount, false), amount);
    }

    public B addManaOutput(Number amount, boolean perTick) {
        return edit(() -> scalar(RecipeResourceDefinitions.MANA, amount, RowStage.output(perTick)), amount);
    }

    public B addAuraInput(Number amount) {
        return edit(() -> scalar(RecipeResourceDefinitions.AURA, amount, RowStage.INPUT), amount);
    }

    private B scalar(RecipeResourceType<BufferedAmountRecipeData> type, Number amount, RowStage stage) {
        return scalarUnits(type, KubeJSRecipeArguments.integer(amount, type.id().toString(), 1, Long.MAX_VALUE), stage);
    }

    private B scalarUnits(RecipeResourceType<BufferedAmountRecipeData> type, long amount, RowStage stage) {
        requireMutable();
        var previous = bufferedDeclaration(type);
        var value = new BufferedAmountRecipeData.Amount(amount, "");
        var data = scalarRows(previous, stage, rows -> append(rows, value));
        return taggedResource(type, data, (current, selector) -> scalarRows(current, stage, rows -> replaceLast(rows, row -> row.withSelector(selector))));
    }

    private static BufferedAmountRecipeData scalarRows(BufferedAmountRecipeData data, RowStage stage, UnaryOperator<List<BufferedAmountRecipeData.Amount>> edit) {
        var inputs = data.inputs();
        var outputs = data.outputs();
        var tickInputs = data.perTickInputs();
        var tickOutputs = data.perTickOutputs();
        switch (stage) {
            case INPUT -> inputs = edit.apply(inputs);
            case OUTPUT -> outputs = edit.apply(outputs);
            case TICK_INPUT -> tickInputs = edit.apply(tickInputs);
            case TICK_OUTPUT -> tickOutputs = edit.apply(tickOutputs);
        }
        return new BufferedAmountRecipeData(inputs, outputs, tickInputs, tickOutputs);
    }

    public B addAuraOutput(String type, Number amount, Number maximum) {
        return edit(
                () -> chunkPool(RecipeResourceDefinitions.AURA_WORLD, true, type, amount, false, 0, maximum),
                type,
                amount,
                maximum);
    }

    public B addAuraOutput(String type, Number amount) {
        return edit(() -> addAuraOutput(type, amount, Integer.MAX_VALUE), type, amount);
    }

    public B addWillInput(Number amount) {
        return edit(() -> addWillInput("raw", amount), amount);
    }

    public B addWillInput(String type, Number amount) {
        return edit(() -> addWillInput(type, amount, 0), type, amount);
    }

    public B addWillInput(String type, Number amount, Number minimum) {
        return edit(
                () -> chunkPoolInUnits(RecipeResourceDefinitions.WILL, false, type, amount, false, 0, minimum),
                type,
                amount,
                minimum);
    }

    public B addWillOutput(String type, Number amount) {
        return edit(() -> addWillOutput(type, amount, Integer.MAX_VALUE), type, amount);
    }

    public B addWillOutput(String type, Number amount, Number maximum) {
        return edit(
                () -> chunkPoolInUnits(RecipeResourceDefinitions.WILL, true, type, amount, false, 0, maximum),
                type,
                amount,
                maximum);
    }

    public B addMultiChunkWillInput(String type, int radius, Number amount, Number minimum) {
        return edit(
                () -> chunkPoolInUnits(RecipeResourceDefinitions.WILL, false, type, amount, true, radius, minimum),
                type,
                amount,
                minimum);
    }

    public B addMultiChunkWillOutput(String type, int radius, Number amount, Number maximum) {
        return edit(
                () -> chunkPoolInUnits(RecipeResourceDefinitions.WILL, true, type, amount, true, radius, maximum),
                type,
                amount,
                maximum);
    }

    public B addVisInput(Number amount) {
        return edit(() -> addVisInput(amount, 0), amount);
    }

    public B addVisInput(Number amount, int radius) {
        return edit(() -> addVisInput(amount, radius, 0), amount);
    }

    public B addVisInput(Number amount, int radius, Number minimum) {
        return edit(
                () -> chunkPoolInUnits(RecipeResourceDefinitions.VIS, false, "", amount, false, radius, minimum),
                amount,
                minimum);
    }

    public B addVisOutput(Number amount) {
        return edit(() -> addVisOutput(amount, 0), amount);
    }

    public B addVisOutput(Number amount, int radius) {
        return edit(() -> addVisOutput(amount, radius, 500), amount);
    }

    public B addVisOutput(Number amount, int radius, Number maximum) {
        return edit(
                () -> chunkPoolInUnits(RecipeResourceDefinitions.VIS, true, "", amount, false, radius, maximum),
                amount,
                maximum);
    }

    public B addFluxInput(Number amount) {
        return edit(() -> addFluxInput(amount, 0), amount);
    }

    public B addFluxInput(Number amount, int radius) {
        return edit(() -> addFluxInput(amount, radius, 0), amount);
    }

    public B addFluxInput(Number amount, int radius, Number minimum) {
        return edit(
                () -> chunkPoolInUnits(RecipeResourceDefinitions.FLUX, false, "", amount, false, radius, minimum),
                amount,
                minimum);
    }

    public B addFluxOutput(Number amount) {
        return edit(() -> addFluxOutput(amount, 0), amount);
    }

    public B addFluxOutput(Number amount, int radius) {
        return edit(() -> addFluxOutput(amount, radius, 500), amount);
    }

    public B addFluxOutput(Number amount, int radius, Number maximum) {
        return edit(
                () -> chunkPoolInUnits(RecipeResourceDefinitions.FLUX, true, "", amount, false, radius, maximum),
                amount,
                maximum);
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
        return edit(() -> addLifeEssenceInput(amount, false), amount);
    }

    public B addLifeEssenceInput(Number amount, boolean perTick) {
        return edit(() -> scalar(RecipeResourceDefinitions.LIFE_ESSENCE, amount, RowStage.input(perTick)), amount);
    }

    public B addLifeEssenceOutput(Number amount) {
        return edit(() -> addLifeEssenceOutput(amount, false), amount);
    }

    public B addLifeEssenceOutput(Number amount, boolean perTick) {
        return edit(() -> scalar(RecipeResourceDefinitions.LIFE_ESSENCE, amount, RowStage.output(perTick)), amount);
    }

    public B addAspectInput(String aspect, Number amount) {
        return edit(() -> addKeyed(RecipeResourceDefinitions.ESSENTIA, aspect, amount, false), aspect, amount);
    }

    public B addAspectOutput(String aspect, Number amount) {
        return edit(() -> addKeyed(RecipeResourceDefinitions.ESSENTIA, aspect, amount, true), aspect, amount);
    }

    public B addEssentiaInput(String aspect, Number amount) {
        return addAspectInput(aspect, amount);
    }

    public B addEssentiaOutput(String aspect, Number amount) {
        return addAspectOutput(aspect, amount);
    }

    public B addStarlightInput(Number amount) {
        return edit(() -> addStarlightInput(amount, KeyedAmountRecipeData.ANY_STARLIGHT.toString()), amount);
    }

    public B addStarlightInput(Number amount, String source) {
        return edit(() -> addKeyed(RecipeResourceDefinitions.STARLIGHT, source, amount, false), amount, source);
    }

    public B addStarlightOutput(Number amount) {
        return edit(() -> addStarlightOutput(amount, "mmcece:unattuned"), amount);
    }

    public B addStarlightOutput(Number amount, String constellation) {
        return edit(
                () -> addKeyed(RecipeResourceDefinitions.STARLIGHT, constellation, amount, true),
                amount,
                constellation);
    }

    private B addKeyed(RecipeResourceType<KeyedAmountRecipeData> type, String id, Number amount, boolean output) {
        requireMutable();
        var captured = resourceDeclarations.get(type.id());
        var previous = captured == null ? KeyedAmountRecipeData.NONE : type.dataClass().cast(captured.data());
        long units = type == RecipeResourceDefinitions.STARLIGHT ? toMilli(amount, "starlight") : KubeJSRecipeArguments
                .integer(amount, "essentia", 1, Long.MAX_VALUE);
        var value = new KeyedAmountRecipeData.Amount(KubeJSRecipeArguments.identifier(id, "resource"), units, "");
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
        return edit(() -> {
            var type = RecipeResourceDefinitions.CONSTELLATION;
            var old = resourceDeclarations.get(type.id());
            var rows = old == null ? List.<ConstellationRecipeData.Condition>of() : type.dataClass().cast(old.data())
                    .conditions();
            return taggedResource(
                    type,
                    new ConstellationRecipeData(
                            append(
                                    rows,
                                    new ConstellationRecipeData.Condition(
                                            KubeJSRecipeArguments.identifier(constellation, "resource"),
                                            ""))),
                    (data, selector) -> new ConstellationRecipeData(
                            replaceLast(data.conditions(), row -> row.withSelector(selector))));
        }, constellation);
    }

    public B addMeteorOutput(String catalyst) {
        return edit(() -> {
            var type = RecipeResourceDefinitions.METEOR;
            if (resourceDeclarations.containsKey(type.id())) {
                throw new IllegalArgumentException("Only one meteor catalyst is allowed per recipe");
            }
            return taggedResource(
                    type,
                    new MeteorRecipeData(
                            Optional.of(new MeteorRecipeData.Launch(KubeJSRecipeArguments.identifier(catalyst, "resource"), 1))),
                    (data, selector) -> new MeteorRecipeData(data.output().map(row -> row.withSelector(selector))));
        }, catalyst);
    }

    public B addHeatInput(Number amount) {
        return edit(() -> scalarUnits(RecipeResourceDefinitions.HEAT, milliheat(amount), RowStage.INPUT), amount);
    }

    public B addHeatOutput(Number amount) {
        return edit(() -> scalarUnits(RecipeResourceDefinitions.HEAT, milliheat(amount), RowStage.OUTPUT), amount);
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
        return edit(() -> compressedAir(pressure, air, false), air);
    }

    public B addCompressedAirOutput(float pressure, Number air) {
        return edit(() -> compressedAir(pressure, air, true), air);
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
        return edit(
                () -> addEnvironment(
                        new EnvironmentRequirement.Dimension(
                                Arrays.stream(dimensions).map(id -> KubeJSRecipeArguments.identifier(id, "dimension")).toList())),
                (Object) dimensions);
    }

    public B setBiome(String... biomes) {
        return edit(
                () -> addEnvironment(
                        new EnvironmentRequirement.Biome(
                                Arrays.stream(biomes).map(id -> KubeJSRecipeArguments.identifier(id, "biome")).toList())),
                (Object) biomes);
    }

    public B setTime(int begin, int end) {
        return edit(() -> addEnvironment(new EnvironmentRequirement.Time(begin, end)));
    }

    public B setMoonPhase(int... phases) {
        return edit(
                () -> addEnvironment(new EnvironmentRequirement.MoonPhase(Arrays.stream(phases).boxed().toList())),
                phases);
    }

    public B setAltitude(int begin, int end) {
        return edit(() -> addEnvironment(new EnvironmentRequirement.Altitude(begin, end)));
    }

    public B setWeather(String weather) {
        return edit(
                () -> addEnvironment(
                        new EnvironmentRequirement.Weather(
                                EnvironmentRequirement.Weather.Kind.valueOf(weather.toUpperCase(Locale.ROOT)))),
                weather);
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

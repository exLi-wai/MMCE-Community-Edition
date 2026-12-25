package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemPaymentData;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.machine.recipe.execution.RecipeTriggeredResources;
import com.lw.modularmachine.machine.recipe.execution.RecipeTriggeredResources.Timing;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.ingredient.StackIdentity;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.data.FluidRecipeData;
import com.lw.modularmachine.machine.recipe.resource.data.ItemRecipeData;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements;
import com.lw.modularmachine.util.NbtText;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.fluids.FluidStack;

import com.mojang.serialization.Codec;
import com.mojang.serialization.Decoder;
import com.mojang.serialization.Encoder;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;

import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.zip.CRC32C;

/**
 * Native data definition. This recipe cannot assemble through a crafting grid
 * or bypass machine admission.
 */
public final class MachineRecipe implements Recipe<RecipeInput> {

    public static final String TYPE_ID = "mmcece:machine";
    private static final int WIRE_VERSION = 27;

    private record Extras(
                          RecipeExecutionOptions executionOptions,
                          RecipeScriptOptions scriptOptions,
                          IngredientArrayData ingredientArrays,
                          TriggeredResourceData triggeredResources,
                          Timing timing) {

        private Extras(RecipeExecutionOptions executionOptions, RecipeScriptOptions scriptOptions, IngredientArrayData ingredientArrays, TriggeredResourceData triggeredResources) {
            this(executionOptions, scriptOptions, ingredientArrays, triggeredResources, Timing.DIRECT);
        }

        private static final MapCodec<Extras> CODEC = RecordCodecBuilder
                .mapCodec(
                        instance -> instance
                                .group(
                                        RecipeExecutionOptions.MAP_CODEC.forGetter(Extras::executionOptions),
                                        RecipeScriptOptions.CODEC.forGetter(Extras::scriptOptions),
                                        IngredientArrayData.MAP_CODEC.forGetter(Extras::ingredientArrays),
                                        TriggeredResourceData.MAP_CODEC.forGetter(Extras::triggeredResources))
                                .apply(instance, Extras::new));

        private Extras {
            timing.checkSize(triggeredResources.rows().size());
            Objects.requireNonNull(executionOptions, "executionOptions");
            Objects.requireNonNull(scriptOptions, "scriptOptions");
        }
    }

    public static final MapCodec<MachineRecipe> CODEC = RecordCodecBuilder.mapCodec(
            instance -> instance.group(
                    ResourceLocation.CODEC.fieldOf("machine").forGetter(MachineRecipe::machineId),
                    Codec.INT.optionalFieldOf("priority", 0).forGetter(MachineRecipe::priority),
                    Codec.INT.fieldOf("duration").forGetter(MachineRecipe::duration),
                    RecipeResourceDefinitions.CODEC.forGetter(MachineRecipe::resourceData),
                    Codec.STRING.fieldOf("failure_action").forGetter(value -> value.failureAction().serialized()),
                    Codec.BOOL.fieldOf("parallelized").forGetter(MachineRecipe::parallelized),
                    Codec.LONG.optionalFieldOf("random_seed", 0L).forGetter(MachineRecipe::randomSeed),
                    RecipeSelectors.CODEC.optionalFieldOf("selectors", RecipeSelectors.NONE).forGetter(MachineRecipe::selectors),
                    Extras.CODEC.forGetter(value -> value.extras)).apply(instance, MachineRecipe::new));
    public static final StreamCodec<RegistryFriendlyByteBuf, MachineRecipe> STREAM_CODEC = StreamCodec
            .of(MachineRecipe::write, MachineRecipe::read);
    private final ResourceLocation machineId;
    private final int priority, duration;
    private final RecipeResources resourceData;
    private final Extras extras;
    private final RecipeFailureAction failureAction;
    private final boolean parallelized;
    private final long randomSeed;
    private final RecipeSelectors selectors;
    private final List<RecipeResourceRequirements.RequiredHatch> requiredHatches;

    static MachineRecipe effective(MachineRecipeDeclaration declaration, int duration, RecipeResources resources, RecipeFailureAction failureAction, boolean parallelized, IngredientArrayData groups, TriggeredResourceData triggers, Timing timing) {
        return new MachineRecipe(
                declaration.machineId(),
                declaration.priority(),
                duration,
                resources,
                failureAction.serialized(),
                parallelized,
                declaration.randomSeed(),
                declaration.selectors(),
                new Extras(declaration.executionOptions(), declaration.scriptOptions(), groups, triggers, timing));
    }

    MachineRecipe withResourceData(RecipeResources resources, IngredientArrayData groups, TriggeredResourceData triggers) {
        if (resources == resourceData && groups == extras.ingredientArrays() && triggers == extras.triggeredResources()) {
            return this;
        }
        return withResourceData(resources, groups, triggers, extras.scriptOptions());
    }

    /**
     * Expand a selected branch without reapplying modifiers or losing source
     * trigger positions.
     */
    public MachineRecipe withPreparedInputs(List<ItemAmount> items, List<FluidRequirement> fluids, List<ChemicalRequirement> chemicalInputs, List<RecipeScriptOptions.ItemCallbacks> callbacks) {
        var resources = resourceData
                .with(RecipeResourceDefinitions.ITEM, new ItemRecipeData(items, outputs(), itemPayments()));
        if (fluids != fluidInputRequirements()) {
            resources = resources.with(
                    RecipeResourceDefinitions.FLUID,
                    new FluidRecipeData(fluids, fluidOutputRequirements(), fluidPerTickInputs(), fluidPerTickOutputs()));
        }
        var chemicals = chemicals();
        if (chemicalInputs != chemicals.inputs()) {
            resources = resources.with(
                    RecipeResourceDefinitions.CHEMICAL,
                    new ChemicalRecipeData(chemicalInputs, chemicals.outputs(), chemicals.perTick(), chemicals.perTickOutputs()));
        }
        var options = new RecipeScriptOptions(scriptOptions().tooltips(), callbacks, scriptOptions().loadJei());
        return withResourceData(
                resources,
                new IngredientArrayData(List.of(), ingredientArrays().randomOutputs()),
                triggeredResources(),
                options);
    }

    private MachineRecipe withResourceData(RecipeResources resources, IngredientArrayData groups, TriggeredResourceData triggers, RecipeScriptOptions options) {
        return new MachineRecipe(
                machineId,
                priority,
                duration,
                resources,
                failureAction.serialized(),
                parallelized,
                randomSeed,
                selectors,
                new Extras(extras.executionOptions(), options, groups, triggers, extras.timing()));
    }

    private MachineRecipe(ResourceLocation machineId, int priority, int duration, RecipeResources resourceData, String failureAction, boolean parallelized, long randomSeed, RecipeSelectors selectors, Extras extras) {
        if (duration <= 0) {
            throw new IllegalArgumentException("Nonpositive duration");
        }
        this.machineId = Objects.requireNonNull(machineId, "machine");
        this.priority = priority;
        this.duration = duration;
        this.resourceData = Objects.requireNonNull(resourceData, "resourceData");
        this.extras = Objects.requireNonNull(extras, "extras");
        this.failureAction = RecipeFailureAction.parse(failureAction);
        this.parallelized = parallelized;
        if (randomSeed < 0) {
            throw new IllegalArgumentException("Invalid random seed");
        }
        this.randomSeed = randomSeed;
        this.selectors = Objects.requireNonNull(selectors, "selectors");
        extras.scriptOptions().validateRows(inputs().size(), outputs().size());
        validateAmounts(inputs());
        validateAmounts(outputs());
        if (inputs().stream().anyMatch(ItemAmount::ignoreOutputCheck) || fluidInputRequirements().stream().anyMatch(FluidRequirement::ignoreOutputCheck) || fluidPerTickInputs().stream().anyMatch(FluidRequirement::ignoreOutputCheck) || fluidPerTickOutputs().stream().anyMatch(FluidRequirement::ignoreOutputCheck) || chemicals().inputs().stream().anyMatch(ChemicalRequirement::ignoreOutputCheck) || chemicals().perTick().stream().anyMatch(ChemicalRequirement::ignoreOutputCheck) || chemicals().perTickOutputs().stream().anyMatch(ChemicalRequirement::ignoreOutputCheck)) {
            throw new IllegalArgumentException("Ignored output capacity is supported only by completion output rows");
        }
        RecipeTriggeredResources.validate(extras.triggeredResources(), duration);
        if (fluidPerTickInputs().stream().anyMatch(FluidRequirement::parallelUnaffected) || fluidPerTickOutputs().stream().anyMatch(FluidRequirement::parallelUnaffected)) {
            throw new IllegalArgumentException("Per-tick fluids scale with every parallel instance");
        }
        validateResourceIo(resourceData, extras.ingredientArrays(), extras.triggeredResources());
        if (outputs().stream().anyMatch(ItemAmount::ignoresComponents) || outputs().stream().anyMatch(value -> value.matcher().isPresent())) {
            throw new IllegalArgumentException("Item outputs require exact matching");
        }
        requiredHatches = RecipeResourceRequirements.declared(this);
    }

    /**
     * Stored executions and upgrade checks need the type marker used by their NBT
     * readers.
     */
    public CompoundTag saveDefinition(HolderLookup.Provider registries) {
        var encoded = CODEC.codec().encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), this).getOrThrow();
        if (!(encoded instanceof CompoundTag definition)) {
            throw new IllegalArgumentException("Machine recipe did not encode as a compound");
        }
        definition.putString("type", TYPE_ID);
        return definition;
    }

    public List<RecipeResourceRequirements.RequiredHatch> requiredHatches() {
        return requiredHatches;
    }

    private static void validateResourceIo(RecipeResources resources, IngredientArrayData groups, TriggeredResourceData triggers) {
        if (resources.entries().stream()
                .noneMatch(entry -> entry.type() != RecipeResourceDefinitions.ENVIRONMENT && entry.hasInputs()) && groups.inputs().stream().noneMatch(group -> !group.optional()) && triggers.rows().stream().noneMatch(row -> row.io() == RecipeModifier.Io.INPUT) || !resources.hasOutputs() && groups.randomOutputs().isEmpty() && triggers.rows().stream().noneMatch(row -> row.io() == RecipeModifier.Io.OUTPUT)) {
            throw new IllegalArgumentException("A machine recipe requires resource input and output");
        }
    }

    public RecipeResources resourceData() {
        return resourceData;
    }

    public ItemPaymentData itemPayments() {
        return resourceData.get(RecipeResourceDefinitions.ITEM).payments();
    }

    public static void validateAmounts(List<ItemAmount> values) {
        var totals = new HashMap<StackIdentity, Long>();
        for (var value : values) {
            // Matcher members are alternatives, so their display prototype is not a
            // shared exact quantity whose totals can be added here.
            if (!value.ignoreOutputCheck() && value.matcher().isEmpty()) {
                totals.merge(new StackIdentity(value.ingredientStack(), value.selector()), value.amount(), Math::addExact);
            }
        }
    }

    public ResourceLocation machineId() {
        return machineId;
    }

    public int priority() {
        return priority;
    }

    public int duration() {
        return duration;
    }

    public long energyPerTick() {
        return resourceData.get(RecipeResourceDefinitions.ENERGY).inputPerTick();
    }

    public long energyOutputPerTick() {
        return resourceData.get(RecipeResourceDefinitions.ENERGY).outputPerTick();
    }

    public RecipeExecutionOptions executionOptions() {
        return extras.executionOptions();
    }

    public RecipeScriptOptions scriptOptions() {
        return extras.scriptOptions();
    }

    public IngredientArrayData ingredientArrays() {
        return extras.ingredientArrays();
    }

    public Timing triggerTiming() {
        return extras.timing();
    }

    public TriggeredResourceData triggeredResources() {
        return extras.triggeredResources();
    }

    public FluidStack fluidPerTick() {
        return resourceData.get(RecipeResourceDefinitions.FLUID).perTick();
    }

    public List<FluidRequirement> fluidPerTickInputs() {
        return resourceData.get(RecipeResourceDefinitions.FLUID).perTickInputs();
    }

    public List<FluidRequirement> fluidPerTickOutputs() {
        return resourceData.get(RecipeResourceDefinitions.FLUID).perTickOutputs();
    }

    public List<FluidStack> fluidInputs() {
        return fluidInputRequirements().stream().map(FluidRequirement::stack).toList();
    }

    public List<FluidStack> fluidOutputs() {
        return fluidOutputRequirements().stream().map(FluidRequirement::stack).toList();
    }

    /**
     * Startup capacity covers guaranteed outputs; sampled claims are planned at
     * completion.
     */
    public List<FluidStack> guaranteedFluidOutputs() {
        return guaranteedFluidOutputRequirements().stream().map(FluidRequirement::stack).toList();
    }

    public List<FluidRequirement> guaranteedFluidOutputRequirements() {
        return fluidOutputRequirements().stream().filter(output -> output.chance() == 1.0D && !output.ignoreOutputCheck())
                .toList();
    }

    public List<FluidRequirement> fluidInputRequirements() {
        return resourceData.get(RecipeResourceDefinitions.FLUID).inputs();
    }

    public List<FluidRequirement> fluidOutputRequirements() {
        return resourceData.get(RecipeResourceDefinitions.FLUID).outputs();
    }

    public RecipeFailureAction failureAction() {
        return failureAction;
    }

    public boolean parallelized() {
        return parallelized;
    }

    public long randomSeed() {
        return randomSeed;
    }

    public List<ItemAmount> inputs() {
        return resourceData.get(RecipeResourceDefinitions.ITEM).inputs();
    }

    public List<ItemAmount> outputs() {
        return resourceData.get(RecipeResourceDefinitions.ITEM).outputs();
    }

    public RecipeSelectors selectors() {
        return selectors;
    }

    public ChemicalRecipeData chemicals() {
        return resourceData.get(RecipeResourceDefinitions.CHEMICAL);
    }

    /** Internal cross-package access for recipe orchestration. */
    public RecipeCandidate<ItemResourceKey> compile(ResourceLocation id, HolderLookup.Provider registries) {
        if (!RecipeExecutionOptions.validRecipeId(id)) {
            throw new IllegalArgumentException(
                    "Recipe ID must have a non-empty path and fit the network resource location limit: " + id);
        }
        return new RecipeCandidate<>(
                id.toString(),
                priority,
                IntStream.range(0, inputs().size()).filter(row -> !itemPayments().isTool(row))
                        .mapToObj(row -> inputs().get(row))
                        .map(
                                value -> new RecipeCandidate.Input<>(
                                        inputKey(value, registries),
                                        value.amount(),
                                        value.chance(),
                                        value.parallelUnaffected(),
                                        value.minimumAmount()))
                        .toList(),
                outputs().stream().filter(value -> value.chance() == 1.0D)
                        .map(
                                value -> new RecipeCandidate.Output<>(
                                        ItemResourceKey.of(value.ingredientStack(), registries).withSelector(value.selector()),
                                        value.amount(),
                                        value.parallelUnaffected(),
                                        value.ignoreOutputCheck()))
                        .toList());
    }

    private static ItemResourceKey inputKey(ItemAmount value, HolderLookup.Provider registries) {
        if (value.matcher().isPresent()) {
            return ItemResourceKey.ofMatcher(value.matcher().orElseThrow(), value.selector());
        }
        var key = ItemResourceKey.of(value.ingredientStack(), registries).withSelector(value.selector());

        return value.ignoresComponents() ? key.ignoringComponents() : key;
    }

    boolean sameDefinition(MachineRecipe other) {
        return machineId.equals(other.machineId) && priority == other.priority && duration == other.duration && resourceData.equals(other.resourceData) && extras.equals(other.extras) && failureAction == other.failureAction && parallelized == other.parallelized && randomSeed == other.randomSeed && selectors.equals(other.selectors);
    }

    /**
     * Reuse compiled data only for values with stable registry references. Stack
     * component patches and extension codecs can embed reload-scoped holders whose
     * equality compares only the registry key.
     */
    boolean hasReusableIndexData() {
        if (!ingredientArrays().inputs().isEmpty() || !ingredientArrays().randomOutputs().isEmpty() || !triggeredResources().rows().isEmpty() || resourceData.entries().stream().anyMatch(
                entry -> entry.type() != RecipeResourceDefinitions.ITEM && entry.type() != RecipeResourceDefinitions.FLUID && entry.type() != RecipeResourceDefinitions.ENERGY && entry.type() != RecipeResourceDefinitions.CHEMICAL && !entry.type().empty().equals(entry.data()))) {
            return false;
        }
        return Stream.concat(inputs().stream(), outputs().stream())
                .allMatch(row -> stableItem(row.ingredientStack()) && stableItem(row.previewStack())) &&
                Stream.of(fluidInputRequirements(), fluidOutputRequirements(), fluidPerTickInputs(), fluidPerTickOutputs())
                        .flatMap(List::stream).allMatch(row -> row.stack().getComponentsPatch().isEmpty());
    }

    private static boolean stableItem(ItemStack stack) {
        return stack.isEmpty() || stack.isComponentsPatchEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals(ResourceLocation.DEFAULT_NAMESPACE);
    }

    static final class WireText {

        private WireText() {}

        static void transformTooltipLines(CompoundTag tag, UnaryOperator<ListTag> transform) {
            if (tag.get("recipe_tooltips") instanceof ListTag lines) {
                tag.put("recipe_tooltips", transform.apply(lines));
            }
            if (tag.get("ingredient_arrays") instanceof ListTag groups) {
                for (var value : groups) {
                    if (value instanceof CompoundTag group && group.get("tooltips") instanceof ListTag lines) {
                        group.put("tooltips", transform.apply(lines));
                    }
                }
            }
        }
    }

    private static void write(RegistryFriendlyByteBuf buffer, MachineRecipe value) {
        var ops = buffer.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var encoded = CODEC.codec().encodeStart(ops, value).getOrThrow();
        if (!(encoded instanceof CompoundTag tag)) {
            throw new IllegalArgumentException("Machine recipe codec did not produce a compound");
        }
        WireText.transformTooltipLines(tag, NbtText::encodeLines);
        buffer.writeVarInt(WIRE_VERSION);
        // NeoForge splits the enclosing recipe packet. Frame each declaration so
        // its decoder cannot consume the following recipe or use its byte budget.
        int header = buffer.writerIndex();
        buffer.writeInt(0);
        buffer.writeInt(0);
        int start = buffer.writerIndex();
        buffer.writeNbt(tag);
        int length = buffer.writerIndex() - start;
        buffer.setInt(header, length);
        buffer.setInt(header + Integer.BYTES, checksum(buffer, start, length));
    }

    private static int checksum(ByteBuf buffer, int offset, int length) {
        var crc = new CRC32C();
        for (var part : buffer.nioBuffers(offset, length)) {
            crc.update(part);
        }

        return (int) crc.getValue();
    }

    private static MachineRecipe read(RegistryFriendlyByteBuf buffer) {
        try {
            if (buffer.readVarInt() != WIRE_VERSION) {
                throw new DecoderException("Unsupported machine recipe wire schema");
            }
            int length = buffer.readInt();
            int expected = buffer.readInt();
            if (length <= 0 || length > buffer.readableBytes() || checksum(buffer, buffer.readerIndex(), length) != expected) {
                throw new DecoderException("Incomplete or corrupt machine recipe frame");
            }
            var frame = buffer.readSlice(length);
            // NBT accounts heap overhead, including list references and map entries.
            // Keep the depth guard and bound expansion by verified wire bytes.
            long quota = Math.max(FriendlyByteBuf.DEFAULT_NBT_QUOTA, 32L * length);
            if (!(FriendlyByteBuf.readNbt(frame, NbtAccounter.create(quota)) instanceof CompoundTag encoded) || frame.isReadable()) {
                throw new DecoderException("Invalid machine recipe frame");
            }
            var ops = buffer.registryAccess().createSerializationContext(NbtOps.INSTANCE);

            WireText.transformTooltipLines(encoded, NbtText::decodeLines);
            return CODEC.codec().parse(ops, encoded).getOrThrow();
        } catch (RuntimeException invalid) {
            throw new DecoderException("Invalid machine recipe packet", invalid);
        }
    }

    @Override
    public boolean matches(RecipeInput input, Level level) {
        return false;
    }

    @Override
    public ItemStack assemble(RecipeInput input, HolderLookup.Provider registries) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return false;
    }

    @Override
    public ItemStack getResultItem(HolderLookup.Provider registries) {
        if (outputs().isEmpty()) {
            return ItemStack.EMPTY;
        }
        var result = outputs().getFirst().prototype(registries);
        result.setCount((int) Math.min(outputs().getFirst().amount(), result.getMaxStackSize()));
        return result;
    }

    @Override
    public boolean isSpecial() {
        return true;
    }

    @Override
    public boolean isIncomplete() {
        return false;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return MachineRecipeRegistries.ITEM_SERIALIZER.get();
    }

    @Override
    public RecipeType<?> getType() {
        return MachineRecipeRegistries.ITEM_TYPE.get();
    }

    /**
     * Minecraft requires a registered serializer for client recipe synchronization.
     */
    public static final class Serializer implements RecipeSerializer<MachineRecipe> {

        private static final MapCodec<MachineRecipe> UNSUPPORTED_DATA_PACK = MapCodec.of(
                Encoder.<MachineRecipe>error("Machine recipes cannot be exported to data packs").fieldOf("machine"),
                Decoder.<MachineRecipe>error("Use RecipeBuilder or RegisterMachineRecipesEvent for machine recipes")
                        .fieldOf("machine"));

        @Override
        public MapCodec<MachineRecipe> codec() {
            return UNSUPPORTED_DATA_PACK;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, MachineRecipe> streamCodec() {
            return STREAM_CODEC;
        }
    }
}

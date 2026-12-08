package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.DynamicOps;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/** Reads and scales native keyed fields without publishing an incomplete definition. */
final class KeyedDefinitionFreeze implements RecipeResourceExecution.DefinitionFreeze {
  private CompoundTag definition;
  private RecipeResourceType<KeyedAmountRecipeData> type;
  private DynamicOps<Tag> ops;
  private final String[] fields;
  private final int instances;
  private final List<Map<ResourceLocation, Long>> amounts = List.of(new LinkedHashMap<>(), new LinkedHashMap<>());
  private Iterator<Pair<Tag, Tag>> entries = Collections.emptyIterator();
  private Iterator<Map.Entry<ResourceLocation, Long>> scaling = Collections.emptyIterator();
  private CompoundTag frozen = new CompoundTag();
  private CompoundTag scaledField;
  private int category;
  private boolean fieldOpen;
  private boolean decoded;
  private boolean closed;
  private Status status = Status.PENDING;

  KeyedDefinitionFreeze(CompoundTag definition, int instances, RecipeResourceType<KeyedAmountRecipeData> type, HolderLookup.Provider registries) {
    if (instances < 1) {
      throw new IllegalArgumentException("Invalid frozen keyed instances");
    }
    if (type != RecipeResourceDefinitions.ESSENTIA && type != RecipeResourceDefinitions.STARLIGHT) {
      throw new IllegalArgumentException("Unsupported native keyed definition: " + type);
    }
    this.definition = Objects.requireNonNull(definition, "definition");
    this.type = type;
    this.instances = instances;
    ops = Objects.requireNonNull(registries, "registries").createSerializationContext(NbtOps.INSTANCE);
    fields = new String[]{type.id().getPath() + "_input", type.id().getPath() + "_output"};
  }

  @Override
  public Status status() {
    return status;
  }

  @Override
  public Progress advance(int budget) {
    if (closed) {
      throw new IllegalStateException("Keyed definition freeze is closed");
    }
    if (budget < 0) {
      throw new IllegalArgumentException("Negative keyed definition freeze budget");
    }
    int used = 0;
    try {
      while (status == Status.PENDING && used < budget) {
        used++;
        if (decoded) {
          scale();
        } else {
          decode();
        }
      }
      return new Progress(status, used);
    } catch (RuntimeException | Error failure) {
      close();
      throw failure;
    }
  }

  private void decode() {
    if (!fieldOpen) {
      var field = definition.get(fields[category]);
      if (field == null) {
        finishDecodeField();
      } else {
        entries = ops.getMap(field).getOrThrow().entries().iterator();
        fieldOpen = true;
      }
      return;
    }
    if (!entries.hasNext()) {
      finishDecodeField();
      return;
    }
    var entry = entries.next();
    var value = new CompoundTag();
    value.put(ops.getStringValue(entry.getFirst()).getOrThrow(), entry.getSecond());
    var single = new CompoundTag();
    single.put(fields[category], value);
    // The descriptor's one-entry decoder retains the original AMOUNT codec's
    // exact-number and positivity rules without decoding either complete map.
    var data = type.nativeCodec().codec().parse(ops, single).getOrThrow();
    var decodedAmounts = category == 0 ? data.input() : data.output();
    var amount = decodedAmounts.entrySet().iterator().next();
    var captured = amounts.get(category);
    if (captured.putIfAbsent(amount.getKey(), amount.getValue()) != null) {
      // unboundedMap rejects different spellings of the same ResourceLocation.
      throw new IllegalArgumentException("Duplicate entry for key: '" + amount.getKey() + "'");
    }
    if (captured.size() > KeyedAmountRecipeData.MAX_KEYS) {
      throw new IllegalArgumentException("Invalid keyed recipe resource amounts");
    }
  }

  private void finishDecodeField() {
    fieldOpen = false;
    entries = Collections.emptyIterator();
    if (++category == fields.length) {
      category = 0;
      decoded = true;
      definition = null;
      type = null;
      ops = null;
    }
  }

  private void scale() {
    if (!fieldOpen) {
      scaling = amounts.get(category).entrySet().iterator();
      scaledField = new CompoundTag();
      fieldOpen = true;
      return;
    }
    if (scaling.hasNext()) {
      var amount = scaling.next();
      scaledField.putLong(amount.getKey().toString(), Math.multiplyExact(amount.getValue(), instances));
      return;
    }
    if (!scaledField.isEmpty()) {
      frozen.put(fields[category], scaledField);
    }
    amounts.get(category).clear();
    fieldOpen = false;
    scaledField = null;
    scaling = Collections.emptyIterator();
    if (++category == fields.length) {
      status = Status.READY;
    }
  }

  @Override
  public Optional<CompoundTag> frozenFields() {
    if (closed || status != Status.READY) {
      throw new IllegalStateException("Keyed definition freeze is incomplete or closed");
    }
    return frozen.isEmpty() ? Optional.empty() : Optional.of(frozen);
  }

  @Override
  public void close() {
    closed = true;
    definition = null;
    type = null;
    ops = null;
    entries = Collections.emptyIterator();
    scaling = Collections.emptyIterator();
    amounts.forEach(Map::clear);
    frozen = null;
    scaledField = null;
  }
}

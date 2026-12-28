package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.component.HatchBlockVariants;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.orientation.PropertySpace;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.structure.StructureScriptChecks;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition.Alternative;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition.FieldCondition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition.Part;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition.Rule;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.properties.Property;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;

import static com.lw.modularmachine.machine.structure.definition.MachineDefinitionJson.*;

/**
 * Part declarations, bounded alternatives and property expansion from captured
 * registry values.
 */
final class MachinePartParser {

    static final long ALTERNATIVE_RESOURCE_BUDGET = 4_194_304L;
    private static final Logger LOGGER = LogUtils.getLogger();

    private MachinePartParser() {}

    static List<Part> parse(ResourceLocation id, JsonArray elements, String path, StateOrientationAdapters.RegistrySnapshot snapshot, boolean allowAnchor) {
        List<Part> parts = new ArrayList<>();
        var alternativeBudget = new AlternativeBudget();
        int skippedParts = 0;
        Set<BlockPos> offsets = new HashSet<>();
        Set<String> partIds = new HashSet<>();
        for (int index = 0; index < elements.size(); index++) {
            String partPath = path + "[" + index + "]";
            JsonObject part = object(elements.get(index), partPath);
            partFields(part, partPath);
            BlockPos offset = offset(part, partPath);
            if (!allowAnchor && offset.equals(BlockPos.ZERO) || !offsets.add(offset)) {
                throw error(partPath + ".offset", "Duplicate/controller-anchor part");
            }
            String partId = partId(part, offset, partPath);
            if (partId.isBlank() || partId.length() > LogicalHatchIds.MAX_LENGTH || !partIds.add(partId)) {
                throw error(partPath + ".part_id", "Expected unique nonblank part ID of at most 128 characters");
            }
            PropertySpace space;
            try {
                space = part.has("properties_space") ? PropertySpace
                        .parse(string(part.get("properties_space"), partPath + ".properties_space")) : PropertySpace.LOCAL;
            } catch (IllegalArgumentException exception) {
                throw error(partPath + ".properties_space", exception.getMessage());
            }
            if (!part.has("block")) {
                throw error(partPath, "Expected block");
            }
            HatchKind hatch = candidateHatch(part);
            Rule rule;
            if (hatch != null) {
                if (part.has("properties") || part.has("properties_space")) {
                    throw error(partPath, "Core ports do not have state properties");
                }
                rule = new Rule(hatch, List.of());
            } else {
                List<Alternative> alternatives = new ArrayList<>();
                JsonObject properties = part
                        .has("properties") ? object(part.get("properties"), partPath + ".properties") : new JsonObject();
                var options = propertyOptions(properties, partPath + ".properties");
                var aliases = EnumSet.noneOf(HatchKind.class);
                var literals = new HashSet<ResourceLocation>();
                var ids = blockIds(part, partPath + ".block", InvalidBlockId.WARN, (blockId, alias) -> {
                    if (snapshot.has(blockId)) {
                        if (alias == null) {
                            literals.add(blockId);
                        } else {
                            aliases.add(alias);
                        }
                    }
                });
                for (var blockId : ids) {
                    if (!snapshot.has(blockId)) {
                        LOGGER.debug("{}: skipping unknown block {}", partPath, blockId);
                        continue;
                    }
                    var block = snapshot.block(blockId, partPath);
                    var resolved = resolveProperties(block, options, partPath + ".properties");
                    int count = alternativeBudget.add(1, resolved, partPath);
                    for (var required : propertyVariants(resolved, count)) {
                        alternatives.add(new Alternative(block, required));
                    }
                }
                if (alternatives.isEmpty()) {
                    offsets.remove(offset);
                    partIds.remove(partId);
                    skippedParts++;
                    LOGGER.debug("{}: no loadable blocks left; skipping the whole part", partPath);
                    continue;
                }
                rule = aliases.isEmpty() ? new Rule(null, alternatives) : new Rule(null, alternatives, aliases, literals);
            }
            FieldCondition condition = null;
            if (part.has("field")) {
                if (hatch == null) {
                    throw error(partPath + ".field", "BE fields require an explicitly typed core port");
                }
                JsonObject field = object(part.get("field"), partPath + ".field");
                fields(field, partPath + ".field", "name", "min", "max");
                String name = string(field.get("name"), partPath + ".field.name");
                ResourceType expected = switch (name) {
                    case "energy_stored" -> ResourceType.ENERGY;
                    case "fluid_amount" -> ResourceType.FLUID;
                    case "item_count" -> ResourceType.ITEM;
                    default -> throw error(partPath + ".field.name", "Unsupported BE field: " + name);
                };
                if (hatch.resource() != expected) {
                    throw error(partPath + ".field", "BE field/port resource mismatch");
                }
                long min = optionalInteger(field, "min", 0, partPath + ".field");
                long max = optionalInteger(field, "max", Long.MAX_VALUE, partPath + ".field");
                if (min < 0 || max < min) {
                    throw error(partPath + ".field", "Invalid BE field range");
                }
                condition = new FieldCondition(name, min, max);
            }
            String selector = part.has("selector") ? string(part.get("selector"), partPath + ".selector") : "";
            var script = part.has("script_condition") ? StructureScriptChecks
                    .find(string(part.get("script_condition"), partPath + ".script_condition")) : null;
            parts.add(new Part(partId, offset, rule, condition, space, selector, script));
        }
        if (skippedParts > 0) {
            LOGGER.warn(
                    "{}: skipped {} part(s) with no valid registered block candidates",
                    id,
                    skippedParts);
        }
        return List.copyOf(parts);
    }

    static BlockPos offset(JsonObject part, String path) {
        JsonArray xyz = array(part.get("offset"), path + ".offset");
        if (xyz.size() != 3) {
            throw error(path + ".offset", "Expected three integer coordinates");
        }
        int[] values = new int[3];
        for (int axis = 0; axis < 3; axis++) {
            long value = integer(xyz.get(axis), path + ".offset[" + axis + "]");
            if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
                throw error(path + ".offset[" + axis + "]", "Offset outside the 32-bit coordinate range");
            }
            values[axis] = (int) value;
        }
        return new BlockPos(values[0], values[1], values[2]);
    }

    static String partId(JsonObject part, BlockPos offset, String path) {
        return part.has("part_id") ? string(
                part.get("part_id"),
                path + ".part_id") : "offset:" + offset.getX() + "," + offset.getY() + "," + offset.getZ();
    }

    static void partFields(JsonObject part, String path) {
        fields(
                part,
                path,
                "offset",
                "block",
                "properties",
                "field",
                "part_id",
                "properties_space",
                "selector",
                "script_condition");
    }

    /** Only compilation logs skipped IDs. The earlier budget and reference passes see the same candidates. */
    enum InvalidBlockId {

        SKIP,
        WARN,
        REJECT;

        void handle(String name, String path) {
            if (this == REJECT || name.startsWith("#")) {
                throw error(path, "Invalid block ID: " + name);
            }
            if (this == WARN) {
                LOGGER.warn("{}: skipping invalid block ID '{}'", path, name);
            }
        }
    }

    /** Single hatch aliases stay typed. Mixed candidates become ordinary block IDs before capture. */
    static List<ResourceLocation> blockIds(JsonObject part, String blockPath, InvalidBlockId invalid) {
        return blockIds(part, blockPath, invalid, (id, alias) -> {});
    }

    private static List<ResourceLocation> blockIds(JsonObject part, String blockPath, InvalidBlockId invalid, BiConsumer<ResourceLocation, HatchKind> declaration) {
        if (part.get("block").isJsonPrimitive()) {
            String name = string(part.get("block"), blockPath);
            var id = ResourceLocation.tryParse(name);
            if (id == null) {
                invalid.handle(name, blockPath);
                return List.of();
            }
            return List.of(id);
        }
        JsonArray elements = array(part.get("block"), blockPath);
        if (elements.isEmpty()) {
            throw error(blockPath, "Expected at least one alternative");
        }
        var result = new LinkedHashSet<ResourceLocation>();
        for (int i = 0; i < elements.size(); i++) {
            String candidatePath = blockPath + "[" + i + "]";
            String name = string(elements.get(i), candidatePath);
            if (!HatchBlockVariants.collectCandidate(name, (id, alias) -> {
                result.add(id);
                declaration.accept(id, alias);
            })) {
                invalid.handle(name, candidatePath);
            }
        }
        return List.copyOf(result);
    }

    static Map<String, List<String>> propertyOptions(JsonObject properties, String path) {
        var result = new LinkedHashMap<String, List<String>>();
        for (var entry : properties.entrySet()) {
            String propertyPath = path + "." + entry.getKey();
            var values = new LinkedHashSet<String>();
            if (entry.getValue().isJsonArray()) {
                JsonArray array = entry.getValue().getAsJsonArray();
                if (array.isEmpty()) {
                    throw error(propertyPath, "Expected at least one property value");
                }
                for (int index = 0; index < array.size(); index++) {
                    values.add(literal(array.get(index), propertyPath + "[" + index + "]"));
                }
            } else {
                values.add(literal(entry.getValue(), propertyPath));
            }
            result.put(entry.getKey(), List.copyOf(values));
        }
        return result;
    }

    static Map<Property<?>, List<Comparable<?>>> resolveProperties(StateOrientationAdapters.BlockSnapshot block, Map<String, List<String>> options, String path) {
        var result = new LinkedHashMap<Property<?>, List<Comparable<?>>>();
        for (var entry : options.entrySet()) {
            String propertyPath = path + "." + entry.getKey();
            var property = block.property(entry.getKey(), propertyPath);
            var values = new LinkedHashSet<Comparable<?>>();
            for (var literal : entry.getValue()) {
                values.add(property.value(literal, propertyPath));
            }
            result.put(property.property(), List.copyOf(values));
        }
        return result;
    }

    /**
     * Only the current combination is materialized; declared property order is
     * preserved.
     */
    static Iterable<Map<Property<?>, Comparable<?>>> propertyVariants(Map<Property<?>, List<Comparable<?>>> options, int count) {
        var properties = List.copyOf(options.keySet());
        var values = List.copyOf(options.values());
        return () -> new Iterator<>() {

            private int cursor;

            @Override
            public boolean hasNext() {
                return cursor < count;
            }

            @Override
            public Map<Property<?>, Comparable<?>> next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                if ((cursor & 4095) == 0 && Thread.currentThread().isInterrupted()) {
                    throw new CancellationException();
                }
                int combination = cursor++;
                var selected = new Comparable<?>[properties.size()];
                for (int index = properties.size() - 1; index >= 0; index--) {
                    var choices = values.get(index);
                    selected[index] = choices.get(combination % choices.size());
                    combination /= choices.size();
                }
                var result = new LinkedHashMap<Property<?>, Comparable<?>>();
                for (int index = 0; index < properties.size(); index++) {
                    result.put(properties.get(index), selected[index]);
                }
                return result;
            }
        };
    }

    /**
     * Shared reload/direct-parse resource budget, separate from per-position
     * candidate semantics.
     */
    static final class AlternativeBudget {

        private long used;
        private long parts;

        private void countPart(JsonObject part, String path, String blockPath) {
            checkPartCount(++parts, path);
            if (!part.has("block") || candidateHatch(part) != null) {
                return;
            }
            var properties = part.has("properties") ? object(part.get("properties"), path + ".properties") : new JsonObject();
            add(blockIds(part, blockPath, InvalidBlockId.SKIP).size(), propertyOptions(properties, path + ".properties"), path);
        }

        int add(int blocks, Map<?, ? extends List<?>> options, String path) {
            long count = blocks;
            long remaining = ALTERNATIVE_RESOURCE_BUDGET - used;
            if (count > remaining) {
                throw error(path, "Reload exceeds 4194304 block alternatives");
            }
            for (var values : options.values()) {
                if (count > remaining / values.size()) {
                    throw error(path, "Reload exceeds 4194304 block alternatives");
                }
                count *= values.size();
            }
            used += count;
            return Math.toIntExact(count);
        }
    }

    record DefinitionCost(long parts, long alternatives) {

        DefinitionCost plus(DefinitionCost other, String path) {
            checkPartCount(parts + other.parts, path + ".parts");
            if (alternatives + other.alternatives > ALTERNATIVE_RESOURCE_BUDGET) {
                throw error(path, "Reload exceeds 4194304 block alternatives");
            }
            return new DefinitionCost(parts + other.parts, alternatives + other.alternatives);
        }
    }

    static DefinitionCost checkAlternativeBudget(Map<ResourceLocation, ? extends JsonElement> roots) {
        var budget = new AlternativeBudget();
        visitDeclarations(roots, budget::countPart);
        return new DefinitionCost(budget.parts, budget.used);
    }

    /**
     * Keep the source location of each candidate through budget and registry
     * checks.
     */
    @FunctionalInterface
    interface PartVisitor {

        void visit(JsonObject part, String path, String blockPath);

        default void visitParts(JsonArray parts, String path) {
            for (int index = 0; index < parts.size(); index++) {
                String partPath = path + "[" + index + "]";
                visit(object(parts.get(index), partPath), partPath, partPath + ".block");
            }
        }
    }

    static void visitDeclarations(Map<ResourceLocation, ? extends JsonElement> roots, PartVisitor visitor) {
        for (var entry : roots.entrySet()) {
            String path = entry.getKey() + ": $";
            var root = object(entry.getValue(), path);
            MachineDefinitionParser.header(root, path);
            visitor.visitParts(MachineDefinitionParser.parts(root, path), path + ".parts");
            StructureModifierDefinition.visitParts(entry.getKey(), root, path, visitor);
            DynamicPatternDefinition.visitParts(root, path, visitor);
        }
    }

    private static void checkPartCount(long count, String path) {
        if (count > 4_194_304L) {
            throw error(path, "Reload exceeds 4194304 total parts");
        }
    }

    static HatchKind blockHatch(JsonElement value) {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return HatchKind.tryParseAlias(value.getAsString());
        }
        if (value.isJsonArray() && value.getAsJsonArray().size() == 1) {
            JsonElement candidate = value.getAsJsonArray().get(0);
            if (candidate.isJsonPrimitive() && candidate.getAsJsonPrimitive().isString()) {
                return HatchKind.tryParseAlias(candidate.getAsString());
            }
        }
        return null;
    }

    static HatchKind candidateHatch(JsonObject part) {
        return blockHatch(part.get("block"));
    }
}

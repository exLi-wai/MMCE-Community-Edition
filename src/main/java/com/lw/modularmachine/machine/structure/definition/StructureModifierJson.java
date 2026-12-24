package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.api.recipe.RecipeDecimals;
import com.lw.modularmachine.api.recipe.RecipeModifier;

import net.minecraft.world.item.ItemStack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.util.ArrayList;
import java.util.List;

import static com.lw.modularmachine.machine.structure.definition.MachineDefinitionJson.*;

/**
 * Structure file declarations. Capture only needs the blocks, rules are decoded
 * during compilation.
 */
record StructureModifierJson(String path, String id, JsonArray parts, JsonObject source) {

    static List<StructureModifierJson> read(JsonObject root, String path) {
        var result = new ArrayList<StructureModifierJson>();
        if (root.has("structure_modifiers")) {
            String key = path + ".structure_modifiers";
            var groups = array(root.get("structure_modifiers"), key);
            for (int index = 0; index < groups.size(); index++) {
                String at = key + "[" + index + "]";
                var group = object(groups.get(index), at);
                fields(group, at, "id", "parts", "modifiers", "description", "allow_replacement");
                var conditions = array(group.get("parts"), at + ".parts");
                for (int i = 0; i < conditions.size(); i++) {
                    String position = at + ".parts[" + i + "]";
                    var part = object(conditions.get(i), position);
                    fields(part, position, "part_id", "block", "properties", "properties_space", "selector");
                    string(part.get("part_id"), position + ".part_id");
                    if (!part.has("block")) {
                        throw error(position + ".block", "Expected a block or list of alternatives");
                    }
                }
                array(group.get("modifiers"), at + ".modifiers");
                result.add(new StructureModifierJson(at, string(group.get("id"), at + ".id"), conditions, group));
            }
        }
        if (root.has("modifiers")) {
            String key = path + ".modifiers";
            var groups = array(root.get("modifiers"), key);
            for (int index = 0; index < groups.size(); index++) {
                String at = key + "[" + index + "]";
                var group = object(groups.get(index), at);
                fields(
                        group,
                        at,
                        "id",
                        "x",
                        "y",
                        "z",
                        "elements",
                        "selector",
                        "description",
                        "modifier",
                        "modifiers",
                        "allow_replacement");
                if (group.has("modifier") == group.has("modifiers")) {
                    throw error(at, "Specify either modifier or modifiers");
                }
                if (!group.has("elements")) {
                    throw error(at + ".elements", "Expected a block or list of alternatives");
                }
                var offset = new JsonArray();
                for (var axis : List.of("x", "y", "z")) {
                    offset.add(integer(group.get(axis), at + "." + axis));
                }
                var part = new JsonObject();
                part.add("offset", offset);
                part.add("block", group.get("elements"));
                if (group.has("selector")) {
                    part.add("selector", group.get("selector"));
                }
                var conditions = new JsonArray();
                conditions.add(part);
                String name = group.has("id") ? string(group.get("id"), at + ".id") : "modifier_" + index;
                result.add(new StructureModifierJson(at, name, conditions, group));
            }
        }
        return result;
    }

    StructureModifierDefinition.Group compile() {
        boolean replace = !source.has("allow_replacement") || MachineDefinitionParser.bool(source.get("allow_replacement"), path + ".allow_replacement");
        String description = source.has("description") ? string(source.get("description"), path + ".description") : "";
        if (description.length() > 512) {
            throw error(path + ".description", "Expected at most 512 characters");
        }
        return new StructureModifierDefinition.Group(
                id,
                parts,
                rules(),
                replace,
                new StructureModifierDefinition.Display("", description, ItemStack.EMPTY));
    }

    List<RecipeModifier> rules() {
        String key = source.has("modifier") ? "modifier" : "modifiers";
        var value = source.get(key);
        var rules = new ArrayList<RecipeModifier>();
        if (value.isJsonArray()) {
            int index = 0;
            for (var element : value.getAsJsonArray()) {
                rules.add(rule(element, path + "." + key + "[" + index++ + "]"));
            }
        } else {
            rules.add(rule(value, path + "." + key));
        }
        return List.copyOf(rules);
    }

    private static RecipeModifier rule(JsonElement element, String at) {
        var rule = object(element, at);
        boolean legacy = rule.has("multiplier");
        String amount = legacy ? "multiplier" : "value";
        String chance = legacy ? "affectChance" : "affect_chance";
        fields(rule, at, "target", "io", "operation", amount, chance);
        String target = string(rule.get("target"), at + ".target");
        if (legacy && target.startsWith("modularmachinery:")) {
            target = target.substring("modularmachinery:".length());
        }
        String io = string(rule.get("io"), at + ".io");
        var number = rule.get(amount);
        if (number == null || !number.isJsonPrimitive() || !number.getAsJsonPrimitive().isNumber()) {
            throw error(at + "." + amount, "Expected a number");
        }
        boolean affectChance = rule.has(chance) && MachineDefinitionParser.bool(rule.get(chance), at + "." + chance);
        try {
            var operation = legacy ? legacyOperation(rule, at) : RecipeModifier.Operation
                    .parse(string(rule.get("operation"), at + ".operation"));
            return new RecipeModifier(
                    RecipeModifier.Target.parse(target),
                    RecipeModifier.Io.parse(io),
                    operation,
                    RecipeDecimals.checked(number.getAsNumber(), false, amount),
                    affectChance);
        } catch (IllegalArgumentException invalid) {
            throw new JsonParseException(at + ": " + invalid.getMessage(), invalid);
        }
    }

    private static RecipeModifier.Operation legacyOperation(JsonObject rule, String path) {
        long operation = integer(rule.get("operation"), path + ".operation");
        if (operation != 0 && operation != 1) {
            throw error(path + ".operation", "Expected 0 (add) or 1 (multiply)");
        }
        return operation == 0 ? RecipeModifier.Operation.ADD : RecipeModifier.Operation.MULTIPLY;
    }
}

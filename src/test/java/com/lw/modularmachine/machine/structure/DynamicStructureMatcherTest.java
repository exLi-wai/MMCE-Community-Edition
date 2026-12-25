package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonParser;
import it.unimi.dsi.fastutil.ints.IntSet;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DynamicStructureMatcherTest {

    private static final BlockPos ORIGIN = new BlockPos(10, 40, 10);

    @Test
    void scriptNbtSubscribesMatchedPartsAndTheFirstUnmatchedDynamicBoundary() {
        var source = JsonParser.parseString("""
                {"parts":[{"offset":[2,0,0],"block":"energy_input"}],
                 "dynamic_patterns":[{"id":"line","minimum":0,"maximum":1,
                   "start_offset":[0,0,1],"step":[0,0,1],
                   "parts":[{"offset":[0,0,0],"block":"item_input","script_condition":"content"}]}]}
                """).getAsJsonObject();
        var condition = new StructureScriptChecks.Condition(new CompoundTag(), null, null);
        var definition = StructureScriptChecks.capture(
                Map.of("content", condition),
                () -> MachineDefinitionParser.parse(
                        ResourceLocation.parse("mmcece:dynamic_script_contents"),
                        source,
                        new StateOrientationAdapters.RegistrySnapshot(Map.of())));
        var matcher = new DynamicStructureMatcher(definition, ORIGIN, MachineOrientation.IDENTITY);
        var watches = new HashMap<BlockPos, Boolean>();
        matcher.advance(
                100,
                (segment, position, contents) -> watches.put(position, contents),
                (position, part, rule, inverse) -> position
                        .equals(ORIGIN.offset(0, 0, 1)) ? CheckResult.MATCH : CheckResult.MISMATCH);

        assertTrue(matcher.matched());
        assertEquals(Boolean.TRUE, watches.get(ORIGIN.offset(0, 0, 1)));
        assertEquals(Boolean.TRUE, watches.get(ORIGIN.offset(0, 0, 2)));
    }

    @Test
    void maximumLengthAcceptsATailThatAlsoMatchesTheBody() {
        for (int maximum : new int[] { 0, 1, 3 }) {
            var definition = definition(maximum, true);
            for (int budget : new int[] { 1, 64 }) {
                var matcher = match(definition, expanded(definition, maximum), budget, null);
                assertTrue(matcher.matched(), "maximum=" + maximum + ", budget=" + budget);
                assertEquals(Map.of("line", maximum), matcher.lengths());
            }
        }
    }

    @Test
    void anExtraBodyBeforeTheTailStillExceedsTheMaximum() {
        var matcher = match(definition(1, true), expanded(definition(2, true), 2), 1, null);
        assertFalse(matcher.matched());
        assertEquals(VerificationFailure.MISMATCH, matcher.failure().reason());
        // The side marker at the legal tail position is absent: do not skip ahead.
        assertEquals(ORIGIN.offset(1, 0, 2), matcher.failure().position());
    }

    @Test
    void maximumWithoutATailStillRejectsAnExtraBody() {
        var definition = definition(1, false);
        assertEquals(Map.of("line", 1), match(definition, expanded(definition, 1), 1, null).lengths());
        var overlong = match(definition, expanded(definition(2, false), 2), 1, null);
        assertFalse(overlong.matched());
        assertEquals(VerificationFailure.MISMATCH, overlong.failure().reason());
    }

    @Test
    void unavailableTailAtMaximumCannotPublishLengths() {
        var definition = definition(1, true);
        var matcher = match(definition, expanded(definition, 1), 1, ORIGIN.offset(1, 0, 2));
        assertFalse(matcher.matched());
        assertEquals(VerificationFailure.CHUNK_UNAVAILABLE, matcher.failure().reason());
        assertThrows(IllegalStateException.class, matcher::lengths);
    }

    @Test
    void aShorterBodyLikeTailStillUsesTheExistingFallback() {
        var definition = definition(3, true);
        var matcher = match(definition, expanded(definition, 1), 1, null);
        assertTrue(matcher.matched());
        assertEquals(Map.of("line", 1), matcher.lengths());
    }

    @Test
    void changedSegmentReusesOtherLengthsAndStillWatchesItsNewBoundary() {
        var definition = definition(3, false, 2);
        var world = new HashMap<>(expanded(definition, 1));
        var matcher = match(definition, world, 1, null);
        world.put(ORIGIN.offset(0, 0, 2), HatchKind.ITEM_INPUT);
        matcher.invalidate(IntSet.of(0));
        var watched = new HashSet<BlockPos>();
        while (!matcher.complete()) {
            assertEquals(1, matcher.advance(1, (segment, position, contents) -> {
                assertEquals(0, segment, "The unchanged segment must not be read again");
                watched.add(position);
            },
                    (position, part, rule, inverse) -> world.get(position) == rule
                            .hatch() ? CheckResult.MATCH : CheckResult.MISMATCH));
        }
        assertEquals(Map.of("line", 2, "line1", 1), matcher.lengths());
        assertEquals(match(definition, world, 1, null).lengths(), matcher.lengths());
        assertTrue(watched.contains(ORIGIN.offset(0, 0, 3)), "The new missing boundary remains a dependency");
    }

    @Test
    void invalidatingPreviouslyReadPartRestartsOnlyThatSegmentDuringASlicedCheck() {
        var definition = definition(3, false, 2);
        var world = new HashMap<>(expanded(definition, 2));
        var matcher = match(definition, world, 1, null);
        matcher.invalidate(IntSet.of(1));
        // START transition, then the first body part: invalidate that already-read
        // part.
        for (int i = 0; i < 2; i++) {
            matcher.advance(1, (position, contents) -> {}, (position, part, rule, inverse) -> CheckResult.MATCH);
        }
        world.remove(ORIGIN.offset(4, 0, 1));
        matcher.invalidate(IntSet.of(1));
        while (!matcher.complete()) {
            matcher.advance(
                    1,
                    (segment, position, contents) -> assertEquals(1, segment),
                    (position, part, rule, inverse) -> world.get(position) == rule
                            .hatch() ? CheckResult.MATCH : CheckResult.MISMATCH);
        }
        assertEquals(Map.of("line", 2, "line1", 0), matcher.lengths());
        assertEquals(match(definition, world, 64, null).lengths(), matcher.lengths());
    }

    @Test
    void lastOfSixtyFiveSegmentsCanBeInvalidatedIndependently() {
        var definition = definition(1, false, 65);
        var world = expanded(definition, 1);
        var matcher = match(definition, world, 64, null);
        matcher.invalidate(IntSet.of(64));
        while (!matcher.complete()) {
            matcher.advance(
                    1,
                    (segment, position, contents) -> assertEquals(64, segment),
                    (position, part, rule, inverse) -> world.get(position) == rule
                            .hatch() ? CheckResult.MATCH : CheckResult.MISMATCH);
        }
        assertEquals(65, matcher.lengths().size());
        assertEquals(1, matcher.lengths().get("line64"));
    }

    private static DynamicStructureMatcher match(MachineDefinition definition, Map<BlockPos, HatchKind> world, int budget, BlockPos unavailable) {
        var matcher = new DynamicStructureMatcher(definition, ORIGIN, MachineOrientation.IDENTITY);
        var watched = new HashSet<BlockPos>();
        int calls = 0;
        while (!matcher.complete()) {
            int used = matcher
                    .advance(budget, (position, contents) -> watched.add(position), (position, part, rule, inverse) -> {
                        assertTrue(watched.contains(position), "Every probe must be subscribed before reading");
                        if (position.equals(unavailable)) {
                            return CheckResult.UNAVAILABLE;
                        }
                        return world.get(position) == rule.hatch() ? CheckResult.MATCH : CheckResult.MISMATCH;
                    });
            assertTrue(used > 0 && used <= budget);
            assertTrue(++calls < 100, "Length discovery must complete under one-unit slices");
        }
        return matcher;
    }

    private static Map<BlockPos, HatchKind> expanded(MachineDefinition definition, int length) {
        var world = new HashMap<BlockPos, HatchKind>();
        var lengths = new HashMap<String, Integer>();
        definition.dynamicPatterns().forEach(segment -> lengths.put(segment.id(), length));
        for (var part : definition.resolveDynamic(lengths).parts()) {
            assertNull(world.put(ORIGIN.offset(part.offset()), part.rule().hatch()), "Expanded parts cannot overlap");
        }
        return Map.copyOf(world);
    }

    private static MachineDefinition definition(int maximum, boolean tail) {
        return definition(maximum, tail, 1);
    }

    private static MachineDefinition definition(int maximum, boolean tail, int count) {
        var root = JsonParser.parseString("""
                {"parts":[{"offset":[2,0,0],"block":"energy_input"}],
                "dynamic_patterns":[{"id":"line","minimum":0,"maximum":3,
                  "start_offset":[0,0,1],"step":[0,0,1],
                  "parts":[{"offset":[0,0,0],"block":"item_input"}],
                  "parts_end":[{"offset":[0,0,0],"block":"item_input"},
                               {"offset":[1,0,0],"block":"item_output"}]}]}
                """).getAsJsonObject();
        var segment = root.getAsJsonArray("dynamic_patterns").get(0).getAsJsonObject();
        segment.addProperty("maximum", maximum);
        if (!tail) {
            segment.remove("parts_end");
        }
        for (int i = 1; i < count; i++) {
            var additional = segment.deepCopy();
            additional.addProperty("id", "line" + i);
            additional.add("start_offset", JsonParser.parseString("[" + (i * 4) + ",0,1]"));
            root.getAsJsonArray("dynamic_patterns").add(additional);
        }
        return MachineDefinitionParser.parse(
                ResourceLocation.fromNamespaceAndPath("mmcece", "dynamic_matcher_test"),
                root,
                new StateOrientationAdapters.RegistrySnapshot(Map.of()));
    }
}

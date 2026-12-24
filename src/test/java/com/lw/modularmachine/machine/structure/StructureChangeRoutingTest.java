package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters.RegistrySnapshot;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class StructureChangeRoutingTest {

    private static CompiledStructure enclosingPattern(BlockPos origin) {
        var source = JsonParser.parseString("""
                {"parts":[{"offset":[-1,0,0],"block":"energy_input"},
                          {"offset":[1,0,0],"block":"energy_output"}]}
                """).getAsJsonObject();
        var definition = MachineDefinitionParser
                .parse(ResourceLocation.parse("mmcece:origin_routing"), source, new RegistrySnapshot(Map.of()));

        return new CompiledStructure(definition, origin, MachineOrientation.IDENTITY);
    }

    @Test
    void ownerVisualChangeCannotDirtyItsEnclosingPartGroups() {
        var origin = new BlockPos(164, 69, 175);
        var pattern = enclosingPattern(origin);
        assertTrue(pattern.contains(origin), "The bounding box contains the undeclared controller anchor");
        assertFalse(StructureChangeRouter.observesComponentChange(pattern, origin));
        assertTrue(StructureChangeRouter.observesComponentChange(pattern, origin.west()));
        assertTrue(StructureChangeRouter.observesComponentChange(pattern, origin.east()));
    }

    @Test
    void anotherStructureStillObservesThisControllerWhenItIsARealPart() {
        var controller = BlockPos.ZERO;
        var other = enclosingPattern(controller.east());
        assertEquals(controller, other.position(0));
        assertTrue(StructureChangeRouter.observesComponentChange(other, controller));
        assertFalse(StructureChangeRouter.observesComponentChange(other, other.origin));
    }

    @Test
    void ownOriginAsTheFirstUnmatchedDynamicBoundaryDoesNotRestartItsLengthProof() {
        var origin = BlockPos.ZERO;
        var source = JsonParser.parseString("""
                {"parts":[{"offset":[1,0,0],"block":"energy_output"}],
                 "dynamic_patterns":[{"id":"line","minimum":1,"maximum":1,
                   "start_offset":[-1,0,0],"step":[1,0,0],
                   "parts":[{"offset":[0,0,0],"block":"energy_input"}]}]}
                """).getAsJsonObject();
        var definition = MachineDefinitionParser
                .parse(ResourceLocation.parse("mmcece:origin_boundary"), source, new RegistrySnapshot(Map.of()));
        var matcher = new DynamicStructureMatcher(definition, origin, MachineOrientation.IDENTITY);
        var watches = new DynamicStructureWatches();
        matcher.advance(
                32,
                (segment, position, contents) -> watches.add(segment, position, contents),
                (position, part, rule, inverse) -> position.equals(origin.west()) ? CheckResult.MATCH : CheckResult.MISMATCH);
        assertTrue(matcher.matched());
        assertEquals(
                Set.of(),
                watches.affected(origin, false),
                "The reserved owner anchor is not a repeated-component dependency");
        if (StructureChangeRouter.observesDynamicChange(origin, origin)) {
            matcher.invalidate(watches.affected(origin, false));
        }
        assertTrue(matcher.matched(), "The owner's visual state must not invalidate its own boundary proof");
        assertTrue(StructureChangeRouter.observesDynamicChange(origin.east(), origin));
    }
}

package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import com.google.gson.JsonParser;

import java.util.Map;

import static org.mockito.Mockito.*;

/** One matched structure position without installing a block in the game's registry. */
public final class RecipeHatchStructure {

    private RecipeHatchStructure() {}

    private abstract static class FixtureBlock extends Block implements HatchBlock {

        FixtureBlock() {
            super(Properties.of());
        }
    }

    public static StructureService.Registration create(StructureService.StructureSubject owner, HatchDefinition hatch, String selector) throws ReflectiveOperationException {
        var block = mock(FixtureBlock.class);
        when(block.hatchDefinition()).thenReturn(hatch);
        when(block.getStateDefinition()).thenReturn(Blocks.STONE.getStateDefinition());
        when(block.defaultBlockState()).thenReturn(Blocks.STONE.defaultBlockState());
        var id = ResourceLocation.parse("test:fixture");
        var registry = new StateOrientationAdapters.RegistrySnapshot(Map.of(id, new StateOrientationAdapters.BlockSnapshot(id, block, Map.of())));
        var json = JsonParser.parseString("""
                {"parts":[{"part_id":"line/feed","offset":[1,0,0],"block":"test:fixture","selector":"%s"}]}
                """.formatted(selector)).getAsJsonObject();
        var definition = MachineDefinitionParser.parse(ResourceLocation.parse("mmcece:test"), json, registry);
        var pattern = new CompiledStructure(definition, BlockPos.ZERO, MachineOrientation.IDENTITY);
        var prepared = new PreparedStructure(pattern, 0);
        var constructor = StructureService.Registration.class.getDeclaredConstructor(StructureAnchor.class, PreparedStructure.class);
        constructor.setAccessible(true);
        var registration = constructor.newInstance(new StructureAnchor(owner), prepared);
        var part = definition.parts().getFirst().resolveHatch(block);
        registration.publishRoles(StructureRoles.resolve(pattern, null, new int[0], ignored -> null, Map.of(0, block), Map.of(0, part)));
        return registration;
    }
}

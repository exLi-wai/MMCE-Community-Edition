package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.component.BlockEntityVisualState;
import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.client.appearance.MachineColorHandlers;
import com.lw.modularmachine.machine.appearance.MachineColorState;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters.RegistrySnapshot;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;
import com.lw.modularmachine.network.appearance.MachineColorPayloads;

import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.fml.loading.LoadingModList;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StructureColorTest {

    private static RegistryAccess registries;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    private static class Part extends MMBaseBlockEntity {

        int changes;

        Part() {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), ClientSync.VISUAL);
        }

        @Override
        protected void onColorChanged() {
            changes++;
        }
    }

    private static final class ExternalPart extends BlockEntity implements MachineColorable {

        private final MachineColorState state = new MachineColorState(this);

        ExternalPart() {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState());
        }

        @Override
        public Tint machineTint() {
            return state.tint();
        }
    }

    @Test
    void explicitDefaultPersistsAndSnapshotRestoreDoesNotRepublish() {
        var part = new Part();
        var tint = part.machineTint();
        assertTrue(part.acceptsStructureColor());
        assertFalse(tint instanceof BlockEntityVisualState);
        assertFalse(part.machineColorAssigned());
        assertFalse(part.saveWithoutMetadata(registries).contains(MachineColorable.COLOR_TAG));
        int initial = part.machineColor();
        part.setMachineColor(initial | 0xFF000000);
        tint.assign(initial);
        assertEquals(1, part.changes);
        var saved = part.saveWithoutMetadata(registries);
        assertTrue(saved.contains(MachineColorable.COLOR_TAG));
        assertEquals(initial, saved.getInt(MachineColorable.COLOR_TAG));

        var restored = new Part();
        restored.loadWithComponents(saved, registries);
        assertTrue(restored.machineColorAssigned());
        assertEquals(initial, restored.machineColor());
        assertEquals(0, restored.changes);
        tint.assign(initial ^ 0x00AAFF);
        assertEquals(2, part.changes);
        restored.handleUpdateTag(part.getUpdateTag(registries), registries);
        assertEquals(tint.color(), restored.machineColor());
        restored.handleUpdateTag(new CompoundTag(), registries);
        assertEquals(initial, restored.machineColor());
        assertFalse(restored.machineColorAssigned());
        assertEquals(0, restored.changes);
    }

    @Test
    void thirdPartyHostInheritsPermissionAndReadOnlyPartsKeepTheirOwnSource() {
        var external = new ExternalPart();
        assertTrue(external.acceptsStructureColor());
        external.setMachineColor(0xFE123456);
        assertEquals(0x123456, external.machineColor());
        var tag = new CompoundTag();
        external.state.save(tag);

        var readOnly = new Part() {

            @Override
            public boolean acceptsStructureColor() {
                return false;
            }
        };
        readOnly.loadWithComponents(tag, registries);
        readOnly.setMachineColor(0xFF1122);
        readOnly.machineTint().assign(0x001234);
        assertTrue(readOnly.machineColorAssigned());
        assertEquals(0x123456, readOnly.machineColor());
        assertEquals(0, readOnly.changes);
    }

    @Test
    void controllersSkipTheBudgetAndWritablePartsResumeAtTheCursor() throws ReflectiveOperationException {
        var json = JsonParser.parseString("""
                {"color":"#C12345","parts":[
                    {"offset":[1,0,0],"block":"item_input"},
                    {"offset":[2,0,0],"block":"item_input"},
                    {"offset":[3,0,0],"block":"item_input"},
                    {"offset":[4,0,0],"block":"item_input"}
                ]}
                """).getAsJsonObject();
        var definition = MachineDefinitionParser.parse(ResourceLocation.parse("test:color"), json, new RegistrySnapshot(Map.of()));
        var pattern = new CompiledStructure(definition, BlockPos.ZERO, MachineOrientation.IDENTITY);
        var constructor = StructureService.Registration.class.getDeclaredConstructor(StructureAnchor.class, PreparedStructure.class);
        constructor.setAccessible(true);
        var visuals = constructor.newInstance(new StructureAnchor(mock(StructureService.StructureSubject.class)), new PreparedStructure(pattern, 0)).visuals;
        var level = mock(ServerLevel.class);
        var ordinary = mock(MachineControllerBlockEntity.class, CALLS_REAL_METHODS);
        var factory = mock(FactoryControllerBlockEntity.class, CALLS_REAL_METHODS);
        assertFalse(ordinary.acceptsStructureColor());
        assertFalse(factory.acceptsStructureColor());
        assertTrue(mock(ParallelControllerBlockEntity.class, CALLS_REAL_METHODS).acceptsStructureColor());
        var first = new Part();
        var second = new Part();
        when(level.hasChunkAt(any(BlockPos.class))).thenReturn(true);
        when(level.getBlockState(any(BlockPos.class))).thenReturn(Blocks.CHEST.defaultBlockState());
        when(level.getBlockEntity(pattern.position(0))).thenReturn(ordinary);
        when(level.getBlockEntity(pattern.position(1))).thenReturn(factory);
        when(level.getBlockEntity(pattern.position(2))).thenReturn(first);
        when(level.getBlockEntity(pattern.position(3))).thenReturn(second);

        when(level.hasChunkAt(pattern.position(0))).thenReturn(false, true);
        assertEquals(0, visuals.advanceColors(level, 1));
        assertFalse(visuals.colorsComplete());
        verify(level, never()).getBlockEntity(pattern.position(0));
        assertEquals(1, visuals.advanceColors(level, 1));
        assertEquals(0xC12345, first.machineColor());
        assertFalse(second.machineColorAssigned());
        assertFalse(visuals.colorsComplete());
        assertEquals(1, visuals.advanceColors(level, 1));
        assertEquals(0xC12345, second.machineColor());
        assertTrue(visuals.colorsComplete());

        visuals.resetColors();
        first.setMachineColor(0);
        visuals.advanceColors(level, 4);
        assertTrue(visuals.colorsComplete());
        assertEquals(0xC12345, first.machineColor());
        assertEquals(1, second.changes);
        verify(ordinary, never()).setMachineColor(anyInt());
        verify(factory, never()).setMachineColor(anyInt());
    }

    @Test
    void delayedPacketChecksTheCurrentOccupantBeforeCallingItsSetter() {
        var minecraft = mock(Minecraft.class);
        minecraft.level = mock(ClientLevel.class);
        var level = minecraft.level;
        var update = new MachineColorPayloads.Update(Level.OVERWORLD.location(), BlockPos.ZERO, 0x123456);
        var original = new Part();
        var replacement = mock(FactoryControllerBlockEntity.class, CALLS_REAL_METHODS);
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(original, replacement);
        try (var client = mockStatic(Minecraft.class)) {
            client.when(Minecraft::getInstance).thenReturn(minecraft);
            MachineColorHandlers.receive(update);
            assertEquals(update.color(), original.machineColor());
            MachineColorHandlers.receive(update);
            verify(replacement).acceptsStructureColor();
            verify(replacement, never()).setMachineColor(anyInt());
        }
    }
}

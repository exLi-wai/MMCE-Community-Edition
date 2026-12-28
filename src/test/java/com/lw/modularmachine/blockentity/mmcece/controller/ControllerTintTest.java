package com.lw.modularmachine.blockentity.mmcece.controller;

import com.lw.modularmachine.IsolatedModClasses;
import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.block.mmcece.controller.ControllerBlock;
import com.lw.modularmachine.config.MachineStartupConfig;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionConfig;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ControllerTintTest {

    @Test
    void controllerReadsLiveDefinitionsAndFallsBackWithoutSavingASecondColor(@TempDir Path root) throws Exception {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Files.writeString(root.resolve("registered.json"), "{\"color\":\"#123456\"}");
        try (var isolated = new IsolatedModClasses()) {
            var probe = isolated.loadClass(TintProbe.class.getName()).getConstructor(Path.class).newInstance(root);
            ((Runnable) probe).run();
        }
    }

    public record TintProbe(Path root) implements Runnable {

        @Override
        public void run() {
            var id = ResourceLocation.parse("mmcece:registered");
            var other = ResourceLocation.parse("mmcece:other");
            try (var config = mockStatic(MachineStartupConfig.class);
                    var files = mockStatic(MachineDefinitionConfig.class);
                    var service = mockStatic(StructureService.class)) {
                config.when(MachineStartupConfig::defaultCasingColorAtStartup).thenReturn(0x102030);
                files.when(MachineDefinitionConfig::ensureDirectory).thenReturn(root);
                files.when(() -> MachineDefinitionConfig.id(Path.of("registered.json"))).thenReturn(id);
                var controller = mock(ControllerBlockEntity.class, withSettings()
                        .useConstructor(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState()).defaultAnswer(CALLS_REAL_METHODS));
                controller.machineId = other;
                var tint = controller.machineTint();
                assertEquals(0x102030, tint.color());
                var block = mock(ControllerBlock.class);
                var state = mock(BlockState.class);
                when(block.dedicated()).thenReturn(DedicatedControllerCatalog.entries().getFirst());
                when(state.getBlock()).thenReturn(block);
                doReturn(state).when(controller).getBlockState();
                assertEquals(0x123456, tint.color());
                var definition = mock(MachineDefinition.class);
                when(definition.color()).thenReturn(0x987654);
                service.when(() -> StructureService.definition(id)).thenReturn(definition);
                assertEquals(0x987654, controller.machineColor());
                controller.setMachineColor(0xAA0000);
                tint.assign(0xBB0000);
                assertFalse(controller.acceptsStructureColor());
                assertFalse(controller.machineColorAssigned());
                assertEquals(0x987654, tint.color());
                assertEquals(other, controller.machineId());
                service.when(() -> StructureService.definition(id)).thenReturn(null);
                assertEquals(0x123456, tint.color());
                var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
                assertFalse(controller.saveWithoutMetadata(registries).contains(MachineColorable.COLOR_TAG));
                assertFalse(controller.getUpdateTag(registries).contains(MachineColorable.COLOR_TAG));
            }
        }
    }
}

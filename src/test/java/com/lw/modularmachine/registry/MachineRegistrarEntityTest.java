package com.lw.modularmachine.registry;

import com.lw.modularmachine.block.MMBaseBlock;
import com.lw.modularmachine.block.mmcece.MachineCasingBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineCasingBlockEntity;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.registries.DeferredBlock;

import org.junit.jupiter.api.Test;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class MachineRegistrarEntityTest {

    @Test
    void entityFactoryRejectsTheSameResolvedBlockTwice() {
        @SuppressWarnings("unchecked")
        var first = (DeferredBlock<? extends MMBaseBlock<MachineCasingBlockEntity>>) mock(DeferredBlock.class);
        @SuppressWarnings("unchecked")
        var second = (DeferredBlock<? extends MMBaseBlock<MachineCasingBlockEntity>>) mock(DeferredBlock.class);
        var same = mock(MachineCasingBlock.class);
        when(first.get()).thenReturn(same);
        when(second.get()).thenReturn(same);
        when(first.getId()).thenReturn(ResourceLocation.fromNamespaceAndPath("test", "first"));
        when(second.getId()).thenReturn(ResourceLocation.fromNamespaceAndPath("test", "second"));

        assertThrows(
                IllegalStateException.class,
                () -> MachineRegistrar.createEntity(
                        ResourceLocation.fromNamespaceAndPath("test", "entity"),
                        MachineCasingBlockEntity.class,
                        null,
                        Stream.of(first, second)));
    }
}

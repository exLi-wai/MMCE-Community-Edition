package com.lw.modularmachine.blockentity;

import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.machine.component.RemovalDrops;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HatchRemovalTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final class ExtraDrop implements RemovalDrops {

        int claims;
        int collections;

        @Override
        public boolean claimRemoval() {
            claims++;
            return true;
        }

        @Override
        public void collectRemovalDrops(List<ItemStack> drops) {
            collections++;
            drops.add(new ItemStack(Items.GOLD_INGOT, 7));
        }
    }

    @Test
    void rechecksEveryLeaseAndDrainsOnlyTheSealedComponentsInOrder() {
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        when(level.getServer()).thenReturn(server);
        when(server.isSameThread()).thenReturn(true);
        when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
        when(level.getBlockState(BlockPos.ZERO)).thenReturn(Blocks.CHEST.defaultBlockState());
        var tasks = new ArrayDeque<TickTask>();
        doAnswer(call -> tasks.add(call.getArgument(0))).when(server).tell(any(TickTask.class));

        var tier = HatchTier.ITEMS.getFirst();
        var definition = HatchBuilder.create("combo").itemInput("a", tier).itemOutput("b", tier).build();
        var hatch = new MachineHatchBlockEntity(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), definition);
        var extra = ((MMBaseBlockEntity) hatch).addComponent(new ExtraDrop());
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(hatch);
        hatch.setLevel(level);
        var first = hatch.resources("a");
        var second = hatch.resources("b");
        first.inventory().setStackInSlot(0, new ItemStack(Items.STONE, 3));
        second.inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 5));
        var counts = new ArrayList<Integer>();
        try (var a = first.items().acquire(first.resourceRevision()); var b = second.items().acquire(second.resourceRevision())) {
            a.replaceSlot(0, new ItemStack(Items.STONE, 1));
            b.replaceSlot(0, new ItemStack(Items.DIRT, 2));
            hatch.dropContents(stack -> {
                assertTrue(first.inventory().getStackInSlot(0).isEmpty());
                assertTrue(second.inventory().getStackInSlot(0).isEmpty());
                assertEquals(1, extra.collections);
                hatch.dropContents(duplicate -> fail("reentry"));
                counts.add(stack.getCount());
            });
            hatch.dropContents(duplicate -> fail("repeat"));
            assertEquals(1, extra.claims);
            assertTrue(tasks.isEmpty());
            hatch.setRemoved();
            var next = new MachineHatchBlockEntity(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), definition);
            when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(next);
            next.setLevel(level);
            next.resources("a").inventory().setStackInSlot(0, new ItemStack(Items.STONE, 42));
            a.resolve(true);
            tasks.remove().run();
            assertTrue(tasks.isEmpty());
            assertTrue(counts.isEmpty());
            assertEquals(0, extra.collections);
            assertEquals(1, first.inventory().getStackInSlot(0).getCount());
            b.resolve(false);
            a.publish();
            tasks.remove().run();
            assertTrue(tasks.isEmpty());
            assertEquals(List.of(1, 5, 7), counts);
            assertEquals(42, next.resources("a").inventory().getStackInSlot(0).getCount());
        }
    }
}

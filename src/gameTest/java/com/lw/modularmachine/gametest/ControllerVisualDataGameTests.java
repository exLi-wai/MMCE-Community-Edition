package com.lw.modularmachine.gametest;

import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.controller.script.ControllerVisualData;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

@GameTestHolder("mmcece")
@PrefixGameTestTemplate(false)
public final class ControllerVisualDataGameTests {

    private record View(ControllerVisualData data, ResourceLocation machine) {}

    private static final class RecordingEntity extends BlockEntity {

        private final List<View> refreshes = new ArrayList<>();
        private View view = new View(null, ResourceLocation.parse("mmcece:previous_visual_machine"));

        RecordingEntity(BlockEntity source) {
            super(source.getType(), source.getBlockPos(), source.getBlockState());
            setLevel(source.getLevel());
        }

        void receive(CompoundTag tag) {
            ControllerVisualData.applyClientTag(
                    this,
                    tag,
                    view.data(),
                    view.machine(),
                    (visual, machine) -> view = new View(visual, machine));
        }

        @Override
        public void requestModelDataUpdate() {
            refreshes.add(view);
        }
    }

    @GameTest(template = "empty16")
    public static void controller_visual_tag_installs_before_refresh(GameTestHelper helper) {
        var pos = new BlockPos(5, 4, 5);
        helper.setBlock(pos, MachineRegistries.CONTROLLER.get().defaultBlockState());
        var controller = (MachineControllerBlockEntity) helper.getBlockEntity(pos);
        var tag = controller.getUpdateTag(helper.getLevel().registryAccess());
        var target = new RecordingEntity(controller);
        var script = controller.scriptState().snapshot();
        var machine = controller.structureMachineId();
        var installed = new View(new ControllerVisualData(machine, script.revision(), script.customData()), machine);
        target.receive(tag);
        helper.assertTrue(target.refreshes.equals(List.of(installed)), "Refresh did not see the new snapshot and machine");
        target.receive(tag.copy());
        helper.assertTrue(target.refreshes.equals(List.of(installed)), "Equal visual data refreshed again");
        var cleared = new View(null, machine);
        target.receive(new CompoundTag());
        helper.assertTrue(
                target.refreshes.equals(List.of(installed, cleared)),
                "Missing visual data did not clear the snapshot before refresh");
        target.receive(new CompoundTag());
        helper.assertTrue(
                target.view.equals(cleared) && target.refreshes.size() == 2,
                "Repeated empty update changed the cleared view");
        helper.succeed();
    }
}

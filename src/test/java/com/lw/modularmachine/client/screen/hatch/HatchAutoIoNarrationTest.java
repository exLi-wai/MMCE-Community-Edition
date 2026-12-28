package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.item.tool.WrenchInteractions;
import com.lw.modularmachine.machine.component.HatchBuilder;
import com.lw.modularmachine.util.client.gui.PanelDragHandle;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.ScreenNarrationCollector;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HatchAutoIoNarrationTest {

    @Test
    void keyboardFocusReadsCurrentFaceAfterToggleAndRejectionBeforeRendering() {
        var edits = new HatchAutoIoEdits();
        edits.synchronize(0, 0, true);
        var panel = new HatchAutoIoPanel(Component.literal("Auto-pull"), null, BlockPos.ZERO, edits, edits::click, () -> {}, List.of(), () -> {}, 0, 0);
        panel.init();
        var collector = new ScreenNarrationCollector();
        var up = (Button) panel.getFocused();
        assertEquals(faceLabel(Direction.UP, false), up.getMessage());
        collector.update(output -> panel.narrate(output, true));
        assertTrue(collector.collectNarrationText(true).contains(up.getMessage().getString()));

        var buttons = panel.children().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
        var west = buttons.get(1);
        var next = panel.nextFocusPath(new FocusNavigationEvent.TabNavigation(true));
        panel.clearFocus();
        next.applyFocus(true);
        assertEquals(west, panel.getFocused());
        west.onPress();
        assertEquals(faceLabel(Direction.WEST, true), west.getMessage());
        collector.update(output -> panel.narrate(output, true));
        assertTrue(collector.collectNarrationText(false).contains(west.getMessage().getString()));

        edits.synchronize(0, 1, false);
        collector.update(output -> panel.narrate(output, true));
        String spoken = collector.collectNarrationText(false);
        assertTrue(spoken.contains(faceLabel(Direction.WEST, false).getString()));
        assertTrue(spoken.contains(Component.translatable("gui.mmcece.port_auto_io.read_only").getString()));
        for (var button : List.of(up, buttons.get(2))) {
            assertTrue(button.nextFocusPath(new FocusNavigationEvent.TabNavigation(true)) != null);
        }
    }

    @Test
    void channelSelectionAndSixFacesFollowPanelPosition() {
        var channels = HatchBuilder.create("triple").itemInput("ore", HatchTier.ITEMS.getFirst())
                .fluidOutput("water", HatchTier.FLUIDS.getFirst()).chemicalInput("gas", HatchTier.CHEMICALS.getFirst()).build().channels();
        var edits = new HatchAutoIoEdits();
        var panel = new HatchAutoIoPanel(Component.literal("IO"), null, BlockPos.ZERO, edits, face -> {}, () -> {},
                channels, () -> edits.displayModule(1 << Direction.UP.get3DDataValue(), true), 0, 0);
        panel.init();
        assertEquals(112, panel.bounds().width());
        assertEquals(120, panel.bounds().height());
        var handle = (PanelDragHandle) panel.children().getFirst();
        assertTrue(handle.isMouseOver(100, 12));
        panel.beginDrag(100, 12).moveTo(130, 52, 400, 300);
        assertTrue(handle.isMouseOver(130, 52));
        assertEquals(Component.translatable("gui.mmcece.port_auto_io.input"), panel.getTitle());
        var buttons = panel.children().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
        assertEquals(9, buttons.size());
        assertEquals("ore", panel.selectedChannel());
        assertEquals(6, buttons.stream().filter(button -> !button.active).count());
        var fluid = buttons.get(1);
        assertTrue(fluid.isMouseOver(86, 74));
        fluid.onPress();
        assertEquals("water", panel.selectedChannel());
        assertEquals(Component.translatable("gui.mmcece.port_auto_io.output"), panel.getTitle());
        assertTrue(panel.getNarrationMessage().getString().contains(fluid.getMessage().getString()));
        panel.updatePermissions();
        assertTrue(buttons.stream().allMatch(button -> button.active));
        var directions = List.of(Direction.UP, Direction.WEST, Direction.NORTH, Direction.EAST, Direction.DOWN, Direction.SOUTH);
        for (int i = 0; i < directions.size(); i++) {
            var direction = directions.get(i);
            var face = buttons.get(i + 3);
            assertEquals(faceLabel(direction, direction == Direction.UP), face.getMessage());
            assertEquals(75 + direction.getStepX() * 22 + (direction == Direction.SOUTH ? 22 : 0), face.getX());
            assertEquals(109 - direction.getStepY() * 22 + (direction == Direction.SOUTH ? 22 : 0), face.getY());
        }
        buttons.get(2).onPress();
        assertEquals("gas", panel.selectedChannel());
        assertEquals(Component.translatable("gui.mmcece.port_auto_io.input"), panel.getTitle());
    }

    @Test
    void oneConfigurableChannelNeedsOnlyTheWrenchAndSixFaces() {
        var channels = HatchBuilder.create("fixture").fluidOutput("water", HatchTier.FLUIDS.getFirst()).build().channels();
        var edits = new HatchAutoIoEdits();
        var panel = new HatchAutoIoPanel(Component.literal("IO"), null, BlockPos.ZERO, edits, face -> {}, () -> {},
                channels, () -> {}, 0, 0);
        panel.init();
        assertEquals("water", panel.selectedChannel());
        assertEquals(Component.translatable("gui.mmcece.port_auto_io.output"), panel.getTitle());
        assertEquals(panel.getTitle(), panel.getNarrationMessage());
        assertEquals(112, panel.bounds().width());
        assertEquals(100, panel.bounds().height());
        assertEquals(7, panel.children().size());
        assertTrue(panel.children().getFirst() instanceof PanelDragHandle);
        assertTrue(panel.children().getFirst().isMouseOver(100, 12));
        var up = (Button) panel.getFocused();
        assertTrue(up.getRectangle().containsPoint(56, 37));
        assertFalse(up.active);
        edits.displayModule(0, true);
        panel.updatePermissions();
        assertTrue(up.isMouseOver(56, 37));
    }

    private static Component faceLabel(Direction face, boolean enabled) {
        return Component.translatable(
                "gui.mmcece.port_auto_io." + (enabled ? "enabled" : "disabled"),
                WrenchInteractions.direction(face));
    }

    @Test
    void synchronizedChangesScheduleOnlyCurrentKeyboardFaceOrPermission() {
        var edits = new HatchAutoIoEdits();
        edits.synchronize(0, 0, true);
        var panel = new HatchAutoIoPanel(Component.literal("Auto-pull"), null, BlockPos.ZERO, edits, edits::click, () -> {}, List.of(), () -> {}, 0, 0);
        panel.init();
        var next = panel.nextFocusPath(new FocusNavigationEvent.TabNavigation(true));
        panel.clearFocus();
        next.applyFocus(true);
        var west = (Button) panel.getFocused();
        west.onPress();

        var collector = new ScreenNarrationCollector();
        Runnable narrate = () -> collector.update(output -> panel.narrate(output, true));
        narrate.run();
        assertTrue(collector.collectNarrationText(true).contains(faceLabel(Direction.WEST, true).getString()));
        var delayed = new ArrayDeque<Runnable>();
        Runnable schedule = () -> delayed.add(narrate);
        int east = 1 << Direction.EAST.get3DDataValue();
        panel.syncKeyboardEdits(() -> edits.synchronize(east, 0, true), schedule);
        assertTrue(delayed.isEmpty());

        panel.syncKeyboardEdits(() -> edits.synchronize(east, 1, true), schedule);
        panel.syncKeyboardEdits(() -> edits.synchronize(east, 1, true), schedule);
        panel.syncKeyboardEdits(() -> edits.synchronize(0, 1, true), schedule);
        assertEquals(1, delayed.size());
        delayed.remove().run();
        assertTrue(collector.collectNarrationText(false).contains(faceLabel(Direction.WEST, false).getString()));
        assertEquals(west, panel.getFocused());

        edits.click(Direction.EAST);
        panel.syncKeyboardEdits(() -> edits.synchronize(east, 2, true), schedule);
        assertTrue(delayed.isEmpty());
        panel.syncKeyboardEdits(() -> edits.synchronize(east, 2, false), schedule);
        delayed.remove().run();
        assertTrue(
                collector.collectNarrationText(false)
                        .contains(Component.translatable("gui.mmcece.port_auto_io.read_only").getString()));
        panel.syncKeyboardEdits(() -> edits.synchronize(east, 2, true), schedule);
        delayed.remove().run();
        assertTrue(
                collector.collectNarrationText(false)
                        .contains(Component.translatable("gui.mmcece.port_auto_io.editable").getString()));
        panel.syncKeyboardEdits(() -> edits.synchronize(east, 2, true), schedule);
        assertTrue(delayed.isEmpty());
    }
}

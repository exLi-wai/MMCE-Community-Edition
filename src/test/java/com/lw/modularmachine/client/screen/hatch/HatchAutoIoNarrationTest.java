package com.lw.modularmachine.client.screen.hatch;

import com.lw.modularmachine.item.tool.WrenchInteractions;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

class HatchAutoIoNarrationTest {

    @Test
    void keyboardFocusReadsCurrentFaceAfterToggleAndRejectionBeforeRendering() {
        var edits = new HatchAutoIoEdits();
        edits.synchronize(0, 0, true);
        var panel = new HatchAutoIoPanel(Component.literal("Auto-pull"), null, BlockPos.ZERO, edits, edits::click, () -> {}, 0, 0);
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

    private static Component faceLabel(Direction face, boolean enabled) {
        return Component.translatable(
                "gui.mmcece.port_auto_io." + (enabled ? "enabled" : "disabled"),
                WrenchInteractions.direction(face));
    }

    @Test
    void synchronizedChangesScheduleOnlyCurrentKeyboardFaceOrPermission() {
        var edits = new HatchAutoIoEdits();
        edits.synchronize(0, 0, true);
        var panel = new HatchAutoIoPanel(Component.literal("Auto-pull"), null, BlockPos.ZERO, edits, edits::click, () -> {}, 0, 0);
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
        panel.syncKeyboardEdits(east, 0, true, schedule);
        assertTrue(delayed.isEmpty());

        panel.syncKeyboardEdits(east, 1, true, schedule);
        panel.syncKeyboardEdits(east, 1, true, schedule);
        panel.syncKeyboardEdits(0, 1, true, schedule);
        assertEquals(1, delayed.size());
        delayed.remove().run();
        assertTrue(collector.collectNarrationText(false).contains(faceLabel(Direction.WEST, false).getString()));
        assertEquals(west, panel.getFocused());

        edits.click(Direction.EAST);
        panel.syncKeyboardEdits(east, 2, true, schedule);
        assertTrue(delayed.isEmpty());
        panel.syncKeyboardEdits(east, 2, false, schedule);
        delayed.remove().run();
        assertTrue(
                collector.collectNarrationText(false)
                        .contains(Component.translatable("gui.mmcece.port_auto_io.read_only").getString()));
        panel.syncKeyboardEdits(east, 2, true, schedule);
        delayed.remove().run();
        assertTrue(
                collector.collectNarrationText(false)
                        .contains(Component.translatable("gui.mmcece.port_auto_io.editable").getString()));
        panel.syncKeyboardEdits(east, 2, true, schedule);
        assertTrue(delayed.isEmpty());
    }
}

package com.lw.modularmachine.client.screen.controller;

import com.lw.modularmachine.api.client.controller.ControllerClientEvents.GuiEvent;
import com.lw.modularmachine.client.controller.ControllerClientPublisher;
import com.lw.modularmachine.client.screen.LegacyGuiScrollbar;
import com.lw.modularmachine.client.ui.ControllerUiAssembler;
import com.lw.modularmachine.client.ui.CustomDrawElement;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.client.ui.template.UiControls.Action;
import com.lw.modularmachine.menu.controller.FactoryControllerMenu;
import com.lw.modularmachine.menu.controller.FactoryMenuModules;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusThread;
import com.lw.modularmachine.util.client.gui.GuiTextures;
import com.lw.modularmachine.util.minecraft.text.ControllerStatusFormat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class FactoryControllerScreen extends ControllerScreen<FactoryControllerMenu> {

    private static final GuiTextures.Atlas THREAD_ELEMENTS = new GuiTextures.Atlas(
            ResourceLocation.fromNamespaceAndPath("mmcece", "textures/gui/guifactoryelements.png"),
            256,
            256);
    private static final int MAX_VISIBLE_THREADS = 6;
    private static final int THREAD_X = 8;
    private static final int THREAD_Y = 8;
    private static final int THREAD_WIDTH = 86;
    private static final int THREAD_HEIGHT = 32;
    private static final int THREAD_STEP = 33;
    private static final int FONT_COLOR = 0x222222;
    private static final UiBounds THREADS = new UiBounds(THREAD_X, THREAD_Y, 98, 197);
    private final LegacyGuiScrollbar scrollbar = new LegacyGuiScrollbar().position(THREAD_WIDTH, 0).height(THREADS.height());
    private final FactoryThreadEditor editor = new FactoryThreadEditor(this);
    private String selectedId;
    private long selectedGeneration;
    private MachinePayloads.FactoryStatusPayload counted;
    private long runningCount;

    record PendingAction(MachinePayloads.FactoryActionRequest request, int parallelValue, long sentAt) {

        boolean delayed(long now) {
            return now - sentAt > 4000;
        }

        Component message(long now, @Nullable MachinePayloads.FactoryThreadResultPayload response) {
            if (response == null) {
                return tr(delayed(now) ? "unconfirmed" : "waiting");
            }
            return switch (response.result()) {
                case SUCCESS -> tr("applied");
                case NO_CHANGE -> tr("unchanged");
                case BUSY -> tr("busy");
                case STALE -> tr("changed");
                default -> Component.translatable("commands.mmcece.factory.result." + response.result().name().toLowerCase(Locale.ROOT));
            };
        }
    }

    public FactoryControllerScreen(FactoryControllerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, ControllerUiAssembler.Layout.FACTORY, Set.of("status", "threads"));
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.mmcece.factory_thread." + key, args);
    }

    static String parallelText(int limit) {
        return limit == Integer.MAX_VALUE ? "" : Integer.toString(limit);
    }

    @Override
    GuiEvent guiEvent() {
        return ControllerClientPublisher.guiEvent(menu.factory(), menu.guiCustomData());
    }

    boolean editable() {
        var status = menu.status();
        if (status == null || !status.persistentStateValid() || minecraft.player == null || minecraft.player.isSpectator()) {
            return false;
        }
        var view = menu.moduleView();
        // A peer without the optional module still uses the original factory editor protocol.
        return view == null || !(view.get("thread_editor.editable") instanceof UiBindingValue.BooleanValue value) || value.value();
    }

    private FactoryStatusThread selected() {
        if (selectedId != null && menu.status() != null && selectedGeneration == menu.status().generation()) {
            var row = menu.thread(selectedId);
            if (row != null) {
                return row;
            }
        }
        var rows = menu.threads();
        return rows.isEmpty() ? null : rows.get(Math.min(scrollbar.current(), rows.size() - 1));
    }

    @Override
    UiBindingValue binding(String key) {
        if (key.startsWith("thread_editor.") && menu.moduleView() != null) {
            return menu.moduleView().get(key);
        }
        var status = menu.status();
        if (status == null) {
            return "factory.ready".equals(key) ? new UiBindingValue.BooleanValue(false) : UiBindingValue.EMPTY;
        }
        if (key.startsWith("factory.thread.")) {
            return FactoryMenuModules.binding(selected(), key.substring("factory.thread.".length()));
        }
        return switch (key) {
            case "factory.ready" -> new UiBindingValue.BooleanValue(true);
            case "factory.formed" -> new UiBindingValue.BooleanValue("CONFIRMED".equals(status.structureState()));
            case "factory.editable" -> new UiBindingValue.BooleanValue(editable());
            case "factory.structure_state" -> new UiBindingValue.TextValue(status.structureState());
            case "factory.machine" -> new UiBindingValue.TextValue(status.machineId().toString());
            case "factory.thread_count" -> new UiBindingValue.LongValue(menu.threads().size());
            case "factory.running_count" -> {
                if (counted != status) {
                    runningCount = menu.threads().stream().filter(row -> "RUNNING".equals(row.state())).count();
                    counted = status;
                }
                yield new UiBindingValue.LongValue(runningCount);
            }
            case "factory.tick_micros" -> new UiBindingValue.LongValue(status.averageTickMicros());
            case "factory.search_micros" -> new UiBindingValue.LongValue(status.averageSearchMicros());
            default -> UiBindingValue.EMPTY;
        };
    }

    @Override
    void actions(Map<String, Action> actions) {
        actions.put("factory.scroll_up", new Action(() -> scrollbar.current() > 0, () -> scroll(1)));
        actions.put("factory.scroll_down", new Action(() -> scrollbar.current() < maxScroll(), () -> scroll(-1)));
        actions.put("factory.edit", new Action(() -> selected() != null && menu.getCarried().isEmpty(), () -> openEditor(selected())));
        actions.put("factory.toggle", new Action(() -> editable() && selected() != null && menu.moduleView() != null && menu.moduleView().get("thread_editor.editable") instanceof UiBindingValue.BooleanValue flag && flag.value(),
                () -> menu.toggleThread(0, selected().threadId())));
    }

    private int maxScroll() {
        return Math.max(0, menu.threads().size() - MAX_VISIBLE_THREADS);
    }

    private void scroll(int delta) {
        scrollbar.range(0, maxScroll(), 1).wheel(delta);
        selectedId = null;
    }

    private void openEditor(FactoryStatusThread row) {
        cancelSlotGesture();
        selectedId = row.threadId();
        selectedGeneration = menu.status().generation();
        editor.openEditor(row, leftPos, topPos);
    }

    @Override
    void mount(ControllerUiAssembler ui, Map<String, Action> actions) {
        var area = ui.place("threads", THREADS);
        if (area.width() < THREADS.width() || area.height() < THREADS.height()) {
            throw new IllegalArgumentException("Factory thread list needs six rows and a scrollbar");
        }
        var visible = ui.rule("threads").visible();
        var panel = ui.panel();
        var bounds = panel.bounds();
        // The legacy wheel works anywhere on the screen. Higher layers and modals still get first refusal.
        panel.add(new CustomDrawElement(UiLayer.BEHIND_SLOTS, new UiBounds(-bounds.x(), -bounds.y(), width, height), c -> {}, (e, source, host) -> {
            if (e.kind() == UiEvent.Kind.SCROLL && e.dy() != 0 && maxScroll() > 0) {
                scroll(e.dy() > 0 ? 1 : -1);
                return true;
            }
            return false;
        }).visibleWhen(visible));
        panel.add(new CustomDrawElement(UiLayer.BEHIND_SLOTS, area, c -> {
            scrollbar.range(0, maxScroll(), 1);
            drawThreadBackgrounds(c.graphics(), menu.threads(), scrollbar.current());
            scrollbar.draw(c.graphics());
        }, (event, source, host) -> listInput(event)).visibleWhen(visible));
        panel.add(new CustomDrawElement(UiLayer.FOREGROUND, area, c -> {
            c.graphics().pose().translate(-THREAD_X, -THREAD_Y, 0);
            c.panel().scaled(ControllerStatusLabels.SCALE, () -> drawThreads(c.graphics()));
        }).visibleWhen(visible));
        mountStatus(ui, new UiBounds(113, 8, 135, 120), this::drawStatus);
        panel.add(new CustomDrawElement(UiLayer.OVERLAY, area, c -> {
            if (threadAt(c.mouseX(), c.mouseY()) != null && menu.getCarried().isEmpty()) {
                c.tooltip(List.of(tr("open")));
            }
        }).visibleWhen(visible));
    }

    private boolean listInput(UiEvent event) {
        if (event.kind() == UiEvent.Kind.PRESS && event.code() == 0) {
            var thread = threadAt(event.x(), event.y());
            if (thread != null && menu.getCarried().isEmpty()) {
                openEditor(thread);
                return true;
            }
        }
        if ((event.kind() == UiEvent.Kind.PRESS || event.kind() == UiEvent.Kind.DRAG && event.code() == 0) && event.x() >= THREAD_WIDTH) {
            scrollbar.range(0, maxScroll(), 1).click(event.x(), event.y());
            selectedId = null;
            return true;
        }
        return false;
    }

    @Override
    void installed(ControllerUiAssembler screen) {
        editor.init(minecraft, font);
        screen.root().exclude(editor::threadEditorBounds);
        screen.panel().add(new CustomDrawElement(UiLayer.OVERLAY, new UiBounds(-leftPos, -topPos, width, height),
                c -> editor.renderEditor(c.graphics(), c.mouseX(), c.mouseY(), c.partialTick()),
                (event, source, actions) -> editor.input(event)).visibleWhen(source -> editor.open()).modalOnly());
    }

    public @Nullable ScreenRectangle threadEditorBounds() {
        return editor.threadEditorBounds();
    }

    @Override
    protected void containerTick() {
        counted = null;
        super.containerTick();
        editor.tick();
        if (editor.open()) {
            selectedGeneration = menu.status().generation();
        }
    }

    private MachinePayloads.FactoryStatusThread threadAt(double localX, double localY) {
        if (localX < 0 || localX >= THREAD_WIDTH || localY < 0 || localY >= MAX_VISIBLE_THREADS * THREAD_STEP) {
            return null;
        }
        int row = (int) localY / THREAD_STEP;
        if (localY - row * THREAD_STEP >= THREAD_HEIGHT) {
            return null;
        }
        var threads = menu.threads();
        int index = Math.min(scrollbar.current(), Math.max(0, threads.size() - MAX_VISIBLE_THREADS)) + row;
        return index < threads.size() ? threads.get(index) : null;
    }

    private void drawThreadBackgrounds(GuiGraphics graphics, List<MachinePayloads.FactoryStatusThread> threads, int threadScroll) {
        for (int row = 0; row < Math.min(MAX_VISIBLE_THREADS, threads.size() - threadScroll); row++) {
            MachinePayloads.FactoryStatusThread thread = threads.get(row + threadScroll);
            int y = row * THREAD_STEP;
            THREAD_ELEMENTS.draw(graphics, 0, y, 0, 0, THREAD_WIDTH, THREAD_HEIGHT);
            int progressWidth = progressWidth(thread);
            if (progressWidth > 0) {
                if ("RUNNING".equals(thread.state()) || "OUTPUT_PLANNING".equals(thread.reason())) {
                    graphics.setColor(.6F, 1F, .75F, 1F);
                } else {
                    graphics.setColor(1F, .6F, .6F, 1F);
                }
                try {
                    THREAD_ELEMENTS.draw(graphics, 0, y, 0, 0, progressWidth, THREAD_HEIGHT);
                } finally {
                    graphics.setColor(1F, 1F, 1F, 1F);
                }
            }
        }
    }

    private void drawThreads(GuiGraphics graphics) {
        List<MachinePayloads.FactoryStatusThread> threads = menu.threads();
        int threadScroll = Math.min(scrollbar.current(), Math.max(0, threads.size() - MAX_VISIBLE_THREADS));
        for (int row = 0; row < Math.min(MAX_VISIBLE_THREADS, threads.size() - threadScroll); row++) {
            drawThreadStatus(graphics, threads.get(row + threadScroll), row);
        }
    }

    private void drawStatus(GuiGraphics graphics) {
        var threads = menu.threads();
        int infoX = (int) (113 / ControllerStatusLabels.SCALE);
        int infoY = 12;
        var status = menu.status();
        if (status == null) {
            ControllerStatusLabels.drawWaiting(graphics, font, menu, infoX, infoY);
            return;
        }
        infoY = ControllerStatusLabels.drawStatus(
                graphics,
                font,
                menu,
                infoX,
                infoY,
                status.structureState(),
                status.machineId(),
                ControllerStatusLabels.factoryState(status, threads));
        infoY = ControllerStatusLabels.drawParagraph(
                graphics,
                font,
                infoX,
                infoY,
                Component.translatable("menu.mmcece.factory.threads", threads.size()));
        if ("INVALID".equals(status.structureState())) {
            infoY = ControllerStatusLabels.drawParagraph(
                    graphics,
                    font,
                    infoX,
                    infoY,
                    Component.translatable(
                            "menu.mmcece.factory.structure_failure",
                            ControllerStatusFormat.structureFailure(status.structureFailure())));
        }
        ControllerStatusLabels
                .drawPerformance(graphics, font, infoX, infoY, status.averageTickMicros(), status.averageSearchMicros());
        drawInfo(graphics, infoX, infoY, 247);
    }

    private void drawThreadStatus(GuiGraphics graphics, MachinePayloads.FactoryStatusThread thread, int row) {
        int x = (int) ((THREAD_X + 2) / ControllerStatusLabels.SCALE);
        int y = (int) ((THREAD_Y + row * THREAD_STEP + 2) / ControllerStatusLabels.SCALE);
        graphics.drawString(font, Component.literal(thread.threadId()), x, y, FONT_COLOR, false);
        Component threadState = ControllerStatusFormat.factoryThreadState(thread.state());
        if (thread.duration() > 0 && "WAITING".equals(thread.state()) && !"NONE".equals(thread.reason())) {
            threadState = ControllerStatusFormat.factoryThreadReason(thread.reason());
        }
        if (menu.status().signalPaused() && thread.enabled() && thread.duration() > 0) {
            threadState = Component.translatable("menu.mmcece.controller.state.paused");
        }
        graphics.drawString(font, threadState, x, y + 12, FONT_COLOR, false);
        int available = menu.status().allowance().limit(thread.parallelLimit(), thread.parallelIntent());
        if (thread.duration() == 0 && available > 1) {
            graphics.drawString(font, Component.literal("x" + available), x, y + 22, FONT_COLOR, false);
        }
        if (thread.duration() > 0) {
            graphics.drawString(
                    font,
                    ControllerStatusLabels.progressLine(thread.progress(), thread.duration()),
                    x,
                    y + 22,
                    FONT_COLOR,
                    false);
        } else if (!"NONE".equals(thread.reason())) {
            graphics
                    .drawString(font, ControllerStatusFormat.factoryThreadReason(thread.reason()), x, y + 22, FONT_COLOR, false);
        }
    }

    private static int progressWidth(MachinePayloads.FactoryStatusThread thread) {
        if (thread.duration() <= 0 || thread.progress() <= 0) {
            return 0;
        }

        return (int) Math.min(THREAD_WIDTH, (long) THREAD_WIDTH * thread.progress() / thread.duration());
    }

    void addEditorWidget(EditBox widget) {
        addWidget(widget);
    }

    void removeEditorWidget(EditBox widget) {
        removeWidget(widget);
    }

    @Override
    public void removed() {
        editor.closeEditor();
        super.removed();
    }
}

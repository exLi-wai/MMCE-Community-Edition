package com.lw.modularmachine.client.preview.screen;

import com.lw.modularmachine.api.client.preview.PreviewSceneData;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.preview.model.MachinePreviewDefinition;
import com.lw.modularmachine.client.preview.model.MachinePreviewSelection;
import com.lw.modularmachine.client.preview.model.PreviewLayout;
import com.lw.modularmachine.client.preview.render.CachedPreviewRenderer;
import com.lw.modularmachine.client.preview.render.PreparedPreview;
import com.lw.modularmachine.client.preview.render.PreviewRequest;
import com.lw.modularmachine.client.preview.render.PreviewSceneCache;

import net.minecraft.Util;

import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One screen's pending/visible selections, scene publication, statistics and
 * animation clock.
 */
final class PreviewDisplayState {

    interface Host {

        int initialLength(String key, int minimum, int maximum);

        boolean failed();

        void cleared();

        void selectionPublished();

        void sceneChanged();

        void showLayer(Integer layer);
    }

    private final Host host;
    private ClientMachineCatalog.Machine machine;
    private PreviewRequest request;
    private PreviewRequest displayed;
    MachinePreviewDefinition definition;
    MachinePreviewDefinition pendingDefinition;
    MachinePreviewSelection pendingSelection;
    int color, pendingColor;
    MachinePreviewSelection selection;
    final Map<String, Boolean> includedGroups = new LinkedHashMap<>();
    final CachedPreviewRenderer renderer = new CachedPreviewRenderer();
    PreviewSceneData scene;
    boolean hasAnimatedEntries;
    int step;
    long lastCycle;
    PreviewLayout statistics;
    Integer shownY;
    boolean cycle = true;

    PreviewDisplayState(Host host) {
        this.host = host;
    }

    /**
     * Live sources can finish the current display before capturing further changes.
     */
    boolean preparing() {
        return pendingSelection != null && pendingSelection.building() || selection != null && selection.building();
    }

    /** Only completed, nonempty scenes may be exported by an editor subclass. */
    @Nullable
    Map<String, Integer> completedLengths(MachinePreviewDefinition expected) {
        if (expected == null || definition != expected || pendingSelection != null || selection == null || scene == null || scene.entries().isEmpty() || preparing() || host.failed()) {
            return null;
        }
        var lengths = new LinkedHashMap<String, Integer>();
        for (int index = 0; index < definition.segments().size(); index++) {
            lengths.put(definition.segments().get(index).id(), selection.length(index));
        }

        return Map.copyOf(lengths);
    }

    /**
     * A replacement is published after its complete display layout has been built.
     */
    void setMachine(ClientMachineCatalog.Machine next) {
        if (machine != next) {
            release();
            selection = null;
            pendingSelection = null;
            definition = null;
            pendingDefinition = null;
            scene = null;
            statistics = null;
            hasAnimatedEntries = false;
            host.sceneChanged();
        }
        machine = next;
        set(next.preview(), next.color());
    }

    void set(MachinePreviewDefinition next, int nextColor) {
        if (next == null) {
            definition = null;
            pendingDefinition = null;
            selection = null;
            pendingSelection = null;
            scene = null;
            statistics = null;
            shownY = null;
            hasAnimatedEntries = false;
            host.sceneChanged();
            renderer.clearPrepared();
            host.cleared();
            return;
        }
        if (pendingDefinition == next && pendingColor == nextColor || pendingSelection == null && definition == next && color == nextColor) {
            return;
        }
        pendingDefinition = next;
        pendingColor = nextColor;
        int[] lengths = new int[next.segments().size()];
        for (int i = 0; i < lengths.length; i++) {
            var segment = next.segments().get(i);
            lengths[i] = host.initialLength(segment.id(), segment.minimum(), segment.maximum());
        }
        pendingSelection = new MachinePreviewSelection(next, nextColor, lengths);
    }

    void receiveCatalogScene() {
        if (machine == null) {
            return;
        }
        if (displayed != null && !displayed.current() || request != null && !request.current()) {
            release();
        }
        if (preparing()) {
            advance(0, 0);
        }
    }

    void lengthAccepted() {
        var target = pendingSelection == null ? selection : pendingSelection;
        if (machine == null || target == null || !target.building()) {
            return;
        }
        if (request == null || !request.matches(target.requested())) {
            if (request != null) {
                request.close();
            }
            request = PreviewSceneCache.details(machine, target.requested());
        }
    }

    private PreparedPreview prepare(MachinePreviewSelection target, int budget, long deadline) {
        if (target == null || !target.building()) {
            return null;
        }
        if (machine == null) {
            target.advance(budget, deadline);
            if (target.building() || target.failed()) {
                return null;
            }
            return PreparedPreview.draft(target.layout());
        }
        lengthAccepted();
        var ready = request.poll();
        if (request.failed()) {
            target.reject();
            request.close();
            request = null;
        } else if (ready != null) {
            if (displayed != null) {
                displayed.close();
            }
            displayed = request;
            request = null;
            target.publish(ready.layout());
        }
        return ready;
    }

    void release() {
        if (request != null) {
            request.close();
            request = null;
        }
        if (displayed != null) {
            displayed.close();
            displayed = null;
        }
        if (selection != null && machine != null) {
            selection.discardLayout();
            scene = null;
            statistics = null;
            hasAnimatedEntries = false;
            host.sceneChanged();
        }
        renderer.clearPrepared();
    }

    void advance(int budget, long deadline) {
        var target = pendingSelection == null ? selection : pendingSelection;
        var ready = prepare(target, budget, deadline);
        boolean publishSelection = pendingSelection != null && !pendingSelection.building() && (!pendingSelection.failed() || selection == null);
        if (publishSelection) {
            for (int i = 0; i <= pendingDefinition.segments().size(); i++) {
                String key = "";
                if (i != 0) {
                    key = pendingDefinition.segments().get(i - 1).id();
                }
                if (!includedGroups.getOrDefault(key, true)) {
                    pendingSelection.toggleIncluded(i);
                }
            }
            definition = pendingDefinition;
            color = pendingColor;
            selection = pendingSelection;
            pendingDefinition = null;
            pendingSelection = null;
        }
        if (ready != null) {
            statistics = ready.layout();
            scene = statistics.scene();
            hasAnimatedEntries = statistics.animated();
            renderer.setPrepared(ready, machine != null);
            host.sceneChanged();
            if (shownY != null && !statistics.layers().containsKey(shownY)) {
                host.showLayer(null);
            }
        }
        if (publishSelection) {
            host.selectionPublished();
        }
    }

    void tick(int budget, long deadline) {
        if (machine == null) {
            advance(budget, deadline);
        } else {
            receiveCatalogScene();
        }
        if (cycle && hasAnimatedEntries && Util.getMillis() - lastCycle >= 1500) {
            step++;
            lastCycle = Util.getMillis();
        }
    }
}

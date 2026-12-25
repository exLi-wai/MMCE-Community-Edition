package com.lw.modularmachine.integration.kubejs.gui;

import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.rhino.ContextFactory;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class KubeJSGuiRegistrationTest {

    private static final String ID = "myaddon:mixed_hatch";
    private static final String PNG = "myaddon:textures/gui/bar.png";

    @Test
    void rhinoDeclaresAndSealsAPlanWithoutExposingSnapshotsOrConstructors() {
        var event = new KubeJSGuiRegistration();
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        scope.put(context, "event", scope, context.javaToJS(event, scope));
        context.evaluateString(scope, """
                event.register('myaddon:mixed_hatch', gui => {
                  if (event.snapshot || gui.finish || gui.close) throw Error('visible internals')
                  gui.window(240, 210).layout('absolute').region('items', 10, 10, 90, 54, 4, true)
                  gui.regionWhen('player.hotbar', 28, 178, 162, 18, 9, s => s.flag('ready'))
                  gui.at('foreground', 1, 1, 16, 16).dynamicText(s => 'x' + s.text('label'), 0xffaabbcc, false)
                  gui.at('overlay', 1, 1, 16, 16).draw((s, c) => c.rectangle(0, 0, 2, 2, 0xffaabbcc))
                })
                """, "example.js", 1, null);
        var snapshot = event.snapshot();
        var plan = snapshot.get(ResourceLocation.parse(ID));
        assertEquals(240, plan.window().width());
        assertEquals("ABSOLUTE", plan.layout());
        assertEquals(4, plan.regions().getFirst().columns());
        var state = new KubeJSGuiState(key -> true, key -> true, key -> 0, key -> 0, key -> "label");
        assertTrue(plan.regions().getLast().visible().test(state));
        var text = assertInstanceOf(GuiPlan.Text.class, plan.elements().getFirst().paint());
        assertEquals("xlabel", GuiPlan.text(text.value().apply(state)));
        assertEquals(0xffaabbcc, text.color());
        var draw = assertInstanceOf(GuiPlan.Draw.class, plan.elements().getLast().paint());
        var canvas = new KubeJSGuiCanvas(plan.window(), 64);
        draw.callback().accept(state, canvas);
        assertEquals(1, canvas.finish().size());
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        assertThrows(UnsupportedOperationException.class, plan.regions()::clear);
        assertThrows(UnsupportedOperationException.class, plan.elements()::clear);
        assertThrows(IllegalStateException.class, event::snapshot);
        assertThrows(IllegalStateException.class, () -> event.register(ID, gui -> {}));
    }

    @Test
    void invalidOrDuplicateFullIdRejectsTheEntireLoad() {
        for (String id : new String[] { null, "", "port", ":port", "myaddon:", "A:B", "a:../b", "a:./b", "a:b/.", "a://x", "a:" + "a".repeat(255), ID }) {
            var event = new KubeJSGuiRegistration();
            event.register(ID, gui -> gui.layout("tabs"));
            assertThrows(IllegalArgumentException.class, () -> event.register(id, gui -> {}));
            assertTrue(event.snapshot().isEmpty());
        }
        var event = new KubeJSGuiRegistration();
        event.register(ID, gui -> gui.layout("auto"));
        event.register("other:mixed_hatch", gui -> gui.layout("tabs"));
        assertEquals(2, event.snapshot().size());
    }

    @Test
    void targetAndRegionLimitsRejectTheFirstExcessEntryAndNestingIsForbidden() {
        var event = new KubeJSGuiRegistration();
        for (int i = 0; i < 256; i++) {
            event.register("addon:gui_" + i, gui -> gui.layout("auto"));
        }
        assertThrows(IllegalArgumentException.class, () -> event.register(ID, gui -> {}));
        assertTrue(event.snapshot().isEmpty());
        var regions = new KubeJSGuiRegistration();
        assertThrows(IllegalArgumentException.class, () -> regions.register(ID, gui -> {
            for (int i = 0; i < 128; i++) {
                gui.region("slot_" + i, i, 0, 1, 1);
            }
            assertThrows(IllegalArgumentException.class, () -> gui.region("excess", 0, 0, 1, 1));
        }));
        assertTrue(regions.snapshot().isEmpty());
        var nested = new KubeJSGuiRegistration();
        assertThrows(IllegalArgumentException.class, () -> nested.register(ID, gui -> nested.register("addon:other", other -> {})));
        assertTrue(nested.snapshot().isEmpty());
        var outside = new KubeJSGuiRegistration();
        assertThrows(IllegalArgumentException.class, () -> outside.register(ID, gui -> gui.region("items", 90, 8, 18, 18).window(100, 100)));
        assertTrue(outside.snapshot().isEmpty());
    }

    @Test
    void caughtValidationErrorsAlsoPoisonTheGenerationAndCloseRetainedBuilders() {
        var cases = List.<Consumer<KubeJSGuiBuilder>>of(
                gui -> gui.window(-1, 100),
                gui -> gui.window(300.5, 100),
                gui -> gui.layout("layers"),
                gui -> gui.region("items", 1, 1, 1, 1, 65, true),
                gui -> gui.region("items", 1, 1, 1, 1).region("items", 2, 2, 1, 1),
                gui -> gui.at("hidden", 1, 1, 1, 1),
                gui -> gui.at("overlay", 0, 0, 1, 1).text("x".repeat(513), 1, false),
                gui -> gui.at("overlay", 0, 0, 1, 1).text("X", 0x100000000L, false),
                gui -> gui.at("overlay", 0, 0, 1, 1).dynamicText(null, 1, true),
                gui -> gui.at("overlay", 0, 0, 1, 1).button("X", "admin:open"),
                gui -> gui.at("overlay", 0, 0, 1, 1).texture("x:textures/../bad.png", 8, 8, 0, 0),
                gui -> gui.at("overlay", 0, 0, 1, 1).texture("x:textures/bar.jpg", 8, 8, 0, 0),
                gui -> gui.at("overlay", 0, 0, 1, 1).texture(PNG, 8, 8, Integer.MAX_VALUE, 0),
                gui -> gui.at("overlay", 0, 0, 1, 1).nineSlice(PNG, 8, 8, 0, 0, 8, 8, 4),
                gui -> gui.at("overlay", 0, 0, 1, 1).animation(PNG, 8, 8, 0, 0, 2, 8, 0, 1),
                gui -> gui.at("overlay", 0, 0, 1, 1).progress("a", "bad", 0),
                gui -> {
                    for (int i = 0; i < 128; i++) {
                        gui.addExclusion(i, 0, 1, 1);
                    }
                    gui.at("overlay", 0, 0, 1, 1).tooltip("no");
                });
        for (var invalid : cases) {
            var event = new KubeJSGuiRegistration();
            var retained = new AtomicReference<KubeJSGuiBuilder>();
            event.register("addon:other", gui -> gui.window(200, 200));
            assertThrows(IllegalArgumentException.class, () -> event.register(ID, gui -> {
                retained.set(gui);
                assertThrows(RuntimeException.class, () -> invalid.accept(gui));
            }));
            assertThrows(IllegalStateException.class, () -> retained.get().window(200, 200));
            assertTrue(event.snapshot().isEmpty());
        }
    }

    @Test
    void bothScopesRejectCrossThreadMutationAndEscapedPlacements() throws Exception {
        var event = new KubeJSGuiRegistration();
        var builder = new AtomicReference<KubeJSGuiBuilder>();
        var element = new AtomicReference<KubeJSGuiBuilder.Elements>();
        event.register(ID, gui -> {
            builder.set(gui);
            element.set(gui.at("overlay", -1, 0, 1, 1).floating().tooltip("x"));
        });
        assertThrows(IllegalStateException.class, () -> element.get().floating());
        assertThrows(IllegalStateException.class, () -> builder.get().layout("tabs"));
        wrongThread(() -> event.register("other:port", gui -> {}));
        assertTrue(event.snapshot().isEmpty());
        var second = new KubeJSGuiRegistration();
        assertThrows(IllegalArgumentException.class, () -> second.register(ID, gui -> wrongThread(() -> gui.window(100, 100))));
        assertTrue(second.snapshot().isEmpty());
    }

    private static void wrongThread(Runnable work) {
        var task = new FutureTask<>(work, null);
        Thread.startVirtualThread(task);
        assertInstanceOf(IllegalStateException.class, assertThrows(ExecutionException.class, task::get).getCause());
    }
}

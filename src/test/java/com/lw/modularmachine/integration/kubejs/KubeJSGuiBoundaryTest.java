package com.lw.modularmachine.integration.kubejs;

import com.lw.modularmachine.client.ui.AbsoluteLayer;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiEvent;
import com.lw.modularmachine.client.ui.UiRoot;
import com.lw.modularmachine.client.ui.template.UiControls;
import com.lw.modularmachine.client.ui.template.UiTemplateLoader;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiActionContext;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiBuilder;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiCanvas;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiInstaller;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiRegistration;
import com.lw.modularmachine.integration.kubejs.gui.KubeJSGuiState;
import com.lw.modularmachine.menu.module.UiBindingSource;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.loading.FMLPaths;

import dev.latvian.mods.kubejs.plugin.ClassFilter;
import dev.latvian.mods.kubejs.plugin.KubeJSPlugin;
import dev.latvian.mods.kubejs.script.KubeJSContext;
import dev.latvian.mods.kubejs.script.KubeJSContextFactory;
import dev.latvian.mods.kubejs.script.ScriptManager;
import dev.latvian.mods.kubejs.script.ScriptType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class KubeJSGuiBoundaryTest {

    private static final String ROOT = "com.lw.modularmachine.";
    private static final String KJS = ROOT + "integration.kubejs.";

    @BeforeAll
    static void scriptPaths(@TempDir Path directory) throws Exception {
        var path = FMLPaths.class.getDeclaredField("absolutePath");
        path.setAccessible(true);
        var previous = FMLPaths.GAMEDIR.get();
        try {
            path.set(FMLPaths.GAMEDIR, directory);
            ScriptType.values();
        } finally {
            path.set(FMLPaths.GAMEDIR, previous);
        }
    }

    @Test
    void realClientHandlerPublishesAndClearsThroughThePluginLifecycle() {
        var plugin = new MMCECEKubeJSPlugin();
        var handler = MMCECEKubeJSPlugin.GUI_EVENTS.getHandlers().get("register");
        assertTrue(handler.scriptTypePredicate.test(ScriptType.CLIENT));
        assertFalse(handler.scriptTypePredicate.test(ScriptType.SERVER));
        assertEquals(KubeJSGuiRegistration.class, handler.eventType.get());
        var manager = new ScriptManager(ScriptType.CLIENT);
        var id = ResourceLocation.parse("myaddon:mixed_hatch");
        var loader = UiTemplateLoader.INSTANCE;
        KubeJSGuiInstaller.initialize();
        try {
            handler.listenJava(ScriptType.CLIENT, null, event -> {
                ((KubeJSGuiRegistration) event).register(id.toString(), gui -> gui.window(240, 210));
                return null;
            });
            plugin.beforeScriptsLoaded(manager);
            plugin.afterScriptsLoaded(manager);
            UiBlueprint applied = loader.assemble(id, UiBlueprint.DEFAULT, Set.of(), Map.of(), blueprint -> blueprint);
            assertEquals(240, applied.window().width());
        } finally {
            handler.clear(ScriptType.CLIENT);
            plugin.afterScriptsLoaded(manager);
        }
        assertSame(UiBlueprint.DEFAULT, loader.assemble(id, UiBlueprint.DEFAULT, Set.of(), Map.of(), blueprint -> blueprint));
    }

    @Test
    void documentedClientScriptRegistersThroughRhinoAndRequestsOnlyItsDeclaredAction() throws IOException {
        var plugin = new MMCECEKubeJSPlugin();
        var filter = new ClassFilter(ScriptType.CLIENT);
        plugin.registerClasses(filter);
        var manager = new ScriptManager(ScriptType.CLIENT) {

            @Override
            public boolean isClassAllowed(String name) {
                return filter.isAllowed(name);
            }
        };
        manager.contextFactory = new KubeJSContextFactory(manager);
        var context = (KubeJSContext) manager.contextFactory.enter();
        var scope = context.topLevelScope;
        var events = MMCECEKubeJSPlugin.GUI_EVENTS;
        plugin.registerEvents(group -> {
            if (group == events) {
                var object = context.newObject(scope);
                group.getHandlers().forEach((name, handler) -> object.put(context, name, object, handler));
                scope.put(context, group.name, scope, object);
            }
        });
        var loader = UiTemplateLoader.INSTANCE;
        var id = ResourceLocation.parse("mmcece_testaddon:mixed_hatch");
        var controls = Set.of("items", "water", "player.inventory", "player.hotbar");
        var clicks = new AtomicInteger();
        var actions = Map.of("gauge_water.activate", new UiControls.Action(() -> true, clicks::incrementAndGet));
        KubeJSGuiInstaller.initialize();
        try (var input = getClass().getResourceAsStream("/kubejs/client_scripts/mmce_gui.js")) {
            assertNotNull(input);
            plugin.beforeScriptsLoaded(manager);
            manager.canListenEvents = true;
            context.evaluateString(scope, new String(input.readAllBytes(), StandardCharsets.UTF_8), "mmce_gui.js", 1, null);
            manager.canListenEvents = false;
            plugin.afterScriptsLoaded(manager);
            UiBlueprint applied = loader.assemble(id, UiBlueprint.DEFAULT, controls, actions, blueprint -> blueprint);
            assertEquals(240, applied.window().width());
            assertEquals(6, applied.rule("player.inventory").columns());
            var panel = new AbsoluteLayer(applied.window(), false);
            applied.decorate().accept(panel);
            var root = new UiRoot(panel, UiBindingSource.EMPTY, (module, action, payload) -> fail());
            assertTrue(root.covers(-35, 10));
            assertTrue(root.dispatch(UiEvent.mouse(UiEvent.Kind.PRESS, -35, 10, 0, 0, 0)));
            assertEquals(1, clicks.get());
        } finally {
            events.getHandlers().get("register").clear(ScriptType.CLIENT);
            plugin.afterScriptsLoaded(manager);
        }
        assertSame(UiBlueprint.DEFAULT, loader.assemble(id, UiBlueprint.DEFAULT, controls, actions, blueprint -> blueprint));
    }

    @Test
    void onlyClientFacadesAreLoadableAndExposeNoHostTypes() {
        for (var type : ScriptType.values()) {
            var filter = new ClassFilter(type);
            KubeJSScriptBindings.registerClasses(filter);
            for (var facade : List.of(KubeJSGuiRegistration.class, KubeJSGuiBuilder.class, KubeJSGuiBuilder.Elements.class,
                    KubeJSGuiState.class, KubeJSGuiCanvas.class, KubeJSGuiActionContext.class)) {
                assertEquals(type == ScriptType.CLIENT, filter.isAllowed(facade.getName()), facade.getName());
                assertEquals(0, facade.getConstructors().length);
                for (var method : facade.getDeclaredMethods()) {
                    if (Modifier.isPublic(method.getModifiers())) {
                        assertFalse(method.toGenericString().contains(".client."), method::toGenericString);
                    }
                }
            }
            for (var denied : List.of("net.minecraft.client.gui.GuiGraphics", "net.minecraft.client.gui.Font",
                    "net.minecraft.client.gui.screens.Screen", ROOT + "client.ui.UiRoot", ROOT + "client.screen.MachineContainerScreen",
                    ROOT + "api.client.gui.GuiDrawContext", ROOT + "api.client.gui.MachineGuiExtensions",
                    ROOT + "client.ui.template.ClientGuiExtensionAdapter", ROOT + "network.gui.MenuModuleNetwork", ROOT + "util.client.gui.GuiTextures",
                    KJS + "gui.GuiPlan", KJS + "gui.KubeJSGuiCanvas$Image",
                    KJS + "gui.KubeJSGuiRenderer", KJS + "gui.KubeJSGuiInstaller", KJS + "gui.KubeJSGuiClientBridge")) {
                assertFalse(filter.isAllowed(denied), denied);
            }
        }
    }

    @Test
    void isolatedPluginAndPendingScriptDeclarationsNeverRequestAClientClass() throws Exception {
        var loader = new ClassLoader(getClass().getClassLoader()) {

            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("net.minecraft.client.") || name.startsWith(ROOT + "api.client.") || name.startsWith(ROOT + "client.") || name.startsWith(KJS + "gui.KubeJSGuiInstaller") || name.startsWith(KJS + "gui.KubeJSGuiRenderer")) {
                    throw new AssertionError("Client linkage " + name);
                }
                if (!name.startsWith(KJS)) {
                    return super.loadClass(name, resolve);
                }
                var existing = findLoadedClass(name);
                if (existing != null) {
                    return existing;
                }
                try (var input = getResourceAsStream(name.replace('.', '/') + ".class")) {
                    var bytes = input.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        };
        var plugin = (KubeJSPlugin) loader.loadClass(KJS + "MMCECEKubeJSPlugin").getConstructor().newInstance();
        plugin.registerClasses(new ClassFilter(ScriptType.SERVER));
        plugin.registerClasses(new ClassFilter(ScriptType.STARTUP));
        var bridge = loader.loadClass(KJS + "gui.KubeJSGuiClientBridge");
        Predicate<Object> post = event -> {
            Consumer<Object> build = builder -> {
                try {
                    builder.getClass().getMethod("window", Number.class, Number.class).invoke(builder, 240, 210);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            };
            try {
                event.getClass().getMethod("register", String.class, Consumer.class).invoke(event, "myaddon:mixed_hatch", build);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            return true;
        };
        bridge.getMethod("reload", Predicate.class).invoke(null, post);
        var install = bridge.getDeclaredMethod("setInstaller", Consumer.class);
        install.setAccessible(true);
        var received = new ArrayList<Integer>();
        Consumer<Map<?, ?>> receiver = plans -> received.add(plans.size());
        install.invoke(null, receiver);
        assertEquals(List.of(1), received);
    }
}

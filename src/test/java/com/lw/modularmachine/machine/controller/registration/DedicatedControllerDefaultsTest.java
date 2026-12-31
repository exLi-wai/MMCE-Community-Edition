package com.lw.modularmachine.machine.controller.registration;

import com.lw.modularmachine.IsolatedModClasses;
import com.lw.modularmachine.config.MachineStartupConfig;
import com.lw.modularmachine.integration.kubejs.KubeJSTestBootstrap;
import com.lw.modularmachine.integration.kubejs.machine.KubeJSControllerBuilder;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Appearance;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Entry;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionConfig;

import net.minecraft.SharedConstants;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.neoforged.fml.loading.LoadingModList;

import dev.latvian.mods.kubejs.script.KubeJSContext;
import dev.latvian.mods.kubejs.script.ScriptType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DedicatedControllerDefaultsTest {

    private static final List<String> MACHINES = List.of("short", "named", "plain", "texture");

    @BeforeAll
    static void bootstrap(@TempDir Path directory) throws ReflectiveOperationException {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        KubeJSTestBootstrap.scriptTypes(directory);
    }

    @Test
    void startupDefaultsDoNotSealRegistrationOrOverrideExplicitFields(@TempDir Path root) throws Exception {
        for (var machine : MACHINES) {
            Files.writeString(root.resolve(machine + ".json"), machine.equals("named") ? "{}" : "{\"has_factory\":true}");
        }
        try (var classes = new IsolatedModClasses()) {
            var probe = classes.loadClass(StartupProbe.class.getName()).getConstructor(Path.class).newInstance(root);
            ((Runnable) probe).run();
        }
    }

    @Test
    void builderRequiresStartupAndTheCreatingThread() {
        var context = mock(KubeJSContext.class);
        when(context.getType()).thenReturn(ScriptType.SERVER);
        assertThrows(IllegalStateException.class, () -> KubeJSControllerBuilder.create(context, "plain", false));
        when(context.getType()).thenReturn(ScriptType.STARTUP);
        var builder = KubeJSControllerBuilder.create(context, "plain", false);
        var attempt = CompletableFuture.runAsync(() -> builder.setName("off-thread"));
        assertInstanceOf(IllegalStateException.class, assertThrows(CompletionException.class, attempt::join).getCause());
        assertThrows(IllegalArgumentException.class, () -> builder.setId("invalid/path"));
        assertSame(builder, builder.setName("owner"));
    }

    public record StartupProbe(Path root) implements Runnable {

        @Override
        public void run() {
            try (var startup = mockStatic(MachineStartupConfig.class);
                    var files = mockStatic(MachineDefinitionConfig.class)) {
                startup.when(MachineStartupConfig::enabledAtStartup).thenReturn(false);
                files.when(MachineDefinitionConfig::ensureDirectory).thenReturn(root);
                for (var machine : MACHINES) {
                    files.when(() -> MachineDefinitionConfig.id(Path.of(machine + ".json"))).thenReturn(id(machine));
                }
                var ordinary = Entry.defaults(id("plain"), false);
                var factory = Entry.defaults(id("plain"), true);
                assertEquals("ordinary/example/line/plain", ordinary.id());
                assertEquals("factory/example/line/plain", factory.id());
                assertEquals("controller/example/line/plain", ordinary.registryPath());
                assertEquals("factory_controller/example/line/plain", factory.registryPath());
                assertEquals(ResourceLocation.parse("mmcece:block/blockcasing_plain"), ordinary.casing());
                assertEquals(ordinary.casing(), factory.casing());
                assertEquals(ResourceLocation.parse("mmcece:block/overlay/controllers/overlay_controller"), ordinary.overlay());
                assertEquals(ResourceLocation.parse("mmcece:block/overlay/controllers/overlay_factory_controller"), factory.overlay());

                var context = mock(KubeJSContext.class);
                when(context.getType()).thenReturn(ScriptType.STARTUP);
                var named = id("named");
                KubeJSControllerBuilder.setRoles(context, named.toString(), true, false);
                assertThrows(IllegalArgumentException.class, () -> ControllerStartup.registerRoles(named, true, false));
                registerOverrides(context, false, "press");
                registerOverrides(context, true, "line");
                var entries = DedicatedControllerCatalog.entries();
                assertEquals(List.of("factory/example/line/named", "factory/example/line/plain", "factory/example/line/texture",
                        "line", "ordinary/example/line/named", "ordinary/example/line/plain", "ordinary/example/line/texture", "press"),
                        entries.stream().map(Entry::id).toList());
                checkRole(entries, ordinary, "press", "controller_press", "block.mmcece.registered_controller");
                checkRole(entries, factory, "line", "factory_controller_line", "block.mmcece.registered_factory_controller");
                assertThrows(IllegalStateException.class, () -> ControllerStartup.registerRoles(id("late"), false, false));
                assertThrows(IllegalStateException.class, () -> ControllerStartup.register(ordinary));
            }
        }

        private static void registerOverrides(KubeJSContext context, boolean factory, String shortId) {
            var named = KubeJSControllerBuilder.create(context, id("named").toString(), factory).setName("The press");
            named.build(context);
            assertThrows(IllegalStateException.class, () -> named.setName("too late"));
            assertThrows(IllegalArgumentException.class, () -> KubeJSControllerBuilder.create(context, id("named").toString(), factory).build(context));
            KubeJSControllerBuilder.create(context, id("texture").toString(), factory)
                    .setAppearance("running", "", "example:block/lit", "")
                    .setAppearance("base", "example:block/shell", "", "")
                    .build(context);
            KubeJSControllerBuilder.create(context, id("short").toString(), factory).setId(shortId).build(context);
        }

        private static void checkRole(List<Entry> entries, Entry plain, String shortId, String path, String translation) {
            assertEquals(plain, entry(entries, "plain", plain.factory()));
            assertEquals("", plain.name());
            assertNull(plain.model());
            assertTrue(plain.appearances().isEmpty());
            var translated = DedicatedControllerCatalog.displayName(plain, "unused");
            assertEquals(translation, assertInstanceOf(TranslatableContents.class, translated.getContents()).getKey());

            var named = entry(entries, "named", plain.factory());
            assertEquals(plain.baseAppearance(), named.baseAppearance());
            assertEquals("The press", named.name());
            var name = DedicatedControllerCatalog.displayName(named, "block.example.test");
            assertEquals("The press", assertInstanceOf(TranslatableContents.class, name.getContents()).getFallback());
            var texture = entry(entries, "texture", plain.factory());
            var shell = ResourceLocation.parse("example:block/shell");
            assertEquals(new Appearance(shell, plain.overlay(), null), texture.baseAppearance());
            assertEquals(texture.baseAppearance(), texture.appearance(ControllerAppearanceState.PAUSED));
            assertEquals(new Appearance(shell, ResourceLocation.parse("example:block/lit"), null), texture.appearance(ControllerAppearanceState.RUNNING));
            assertThrows(UnsupportedOperationException.class, () -> texture.appearances().clear());
            var custom = entry(entries, "short", plain.factory());
            assertEquals(shortId, custom.id());
            assertEquals(path, custom.registryPath());
            assertEquals(plain.baseAppearance(), custom.baseAppearance());
        }

        private static ResourceLocation id(String machine) {
            return ResourceLocation.parse("example:line/" + machine);
        }

        private static Entry entry(List<Entry> entries, String machine, boolean factory) {
            return entries.stream().filter(e -> e.factory() == factory && e.machine().equals(id(machine))).findFirst().orElseThrow();
        }
    }
}

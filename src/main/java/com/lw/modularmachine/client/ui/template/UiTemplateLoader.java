package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.client.ui.NineSliceElement;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiElement;
import com.lw.modularmachine.client.ui.UiLayer;
import com.lw.modularmachine.util.client.gui.GuiTextures;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Client-thread publication. Stored factories contain resource names and scalar values only, never screen instances.
 */
public final class UiTemplateLoader implements ResourceManagerReloadListener {

    public static final UiTemplateLoader INSTANCE = new UiTemplateLoader();
    public static final int MAX_ELEMENTS = 128;
    public static final int MAX_BYTES = 65536;
    private static final int MAX_FILES = 256;
    private static final String PREFIX = "mmce_ui/";
    private static final Logger LOGGER = LoggerFactory.getLogger(UiTemplateLoader.class);
    private Map<ResourceLocation, Template> templates = Map.of();
    private Set<ResourceLocation> rejected = Set.of();
    private final Set<ResourceLocation> warned = new HashSet<>();
    private long generation;
    private Consumer<GuiTextures.Atlas> textureCheck = atlas -> {};

    @FunctionalInterface
    interface Paint {

        UiElement create(UiLayer layer, UiBounds bounds, UiStyle style, UiControls.Action action);
    }

    record Element(String id, UiBlueprint.Rule rule, String action, boolean floating, Paint paint) {}

    record Template(UiBounds window, UiBlueprint.Layout layout, UiStyle style, Map<String, UiBlueprint.Rule> rules, List<Element> elements) {

        UiBlueprint bind(UiBlueprint base, Set<String> controls, Map<String, UiControls.Action> actions) {
            if (!controls.containsAll(rules.keySet())) {
                throw new IllegalArgumentException("Unknown control override");
            }
            for (var element : elements) {
                if (controls.contains(element.id()) || element.action() != null && !actions.containsKey(element.action())) {
                    throw new IllegalArgumentException("Conflicting control or unknown action on " + element.id());
                }
            }
            var merged = new HashMap<>(base.rules());
            merged.putAll(rules);
            var theme = style == null ? base.style() : style;
            Function<UiBounds, UiElement> background;
            if (theme.background() == null) {
                background = base.background();
            } else {
                background = area -> new NineSliceElement(UiLayer.BACKGROUND, area, theme.background());
            }
            return new UiBlueprint(merged, background, panel -> {
                base.decorate().accept(panel);
                for (var element : elements) {
                    var rule = element.rule();
                    var area = rule.place(null, panel.bounds().width(), theme.padding());
                    if (!element.floating()) {
                        area.requireInside(panel.bounds().width(), panel.bounds().height());
                    }
                    var action = element.action() == null ? null : actions.get(element.action());
                    var control = element.paint().create(rule.layer(), area, theme, action).visibleWhen(rule.visible());
                    if (element.floating()) {
                        control = control.floating(false);
                    }
                    panel.add(control);
                }
            }, window == null ? base.window() : window, theme, layout == null ? base.layout() : layout);
        }
    }

    public long generation() {
        return generation + ClientGuiExtensionAdapter.revision();
    }

    public boolean contains(ResourceLocation id) {
        return templates.containsKey(id);
    }

    /** An invalid dedicated template must fall back to the built-in layout, just like any other rejected file. */
    public ResourceLocation resolve(ResourceLocation id, ResourceLocation fallback) {
        if (id != null && (templates.containsKey(id) || rejected.contains(id))) {
            return id;
        }

        return fallback;
    }

    public <T> T assemble(ResourceLocation id, UiBlueprint base, Set<String> controls, Map<String, UiControls.Action> actions, Function<UiBlueprint, T> mount) {
        return assemble(new Targets(id, id, id), base, controls, actions, mount);
    }

    /** Each layer chooses its most specific ID independently. */
    public record Targets(ResourceLocation template, ResourceLocation extension, ResourceLocation script) {}

    public Targets targets(ResourceLocation id, ResourceLocation fallback) {
        return prefer(id, new Targets(fallback, fallback, fallback));
    }

    public Targets prefer(ResourceLocation id, Targets fallback) {
        if (id == null) {
            return fallback;
        }
        return new Targets(resolve(id, fallback.template()),
                ClientGuiExtensionAdapter.contains(id) ? id : fallback.extension(),
                ClientGuiExtensionAdapter.script(id) != null ? id : fallback.script());
    }

    /** Only a fully validated candidate may publish slots. Never reuse decorations from a failed mount. */
    public <T> T assemble(Targets targets, UiBlueprint base, Set<String> controls, Map<String, UiControls.Action> actions, Function<UiBlueprint, T> mount) {
        var id = targets.template();
        var template = templates.get(id);
        var script = ClientGuiExtensionAdapter.script(targets.script());
        if (!rejected.contains(id) && (script != null || template != null || base != UiBlueprint.DEFAULT || ClientGuiExtensionAdapter.contains(targets.extension()))) {
            try {
                var allowed = Map.copyOf(actions);
                var customized = ClientGuiExtensionAdapter.apply(targets.extension(), base, controls, allowed, textureCheck);
                if (script != null) {
                    try {
                        var scripted = ClientGuiExtensionAdapter.apply(targets.script(), customized, controls, allowed, textureCheck, script);
                        if (template != null) {
                            scripted = template.bind(scripted, controls, allowed);
                        }
                        return mount.apply(scripted);
                    } catch (RuntimeException | LinkageError failure) {
                        if (warned.size() < 16 && warned.add(targets.script())) {
                            LOGGER.warn("Retrying GUI {} without script customization ({})", targets.script(), failure.getClass().getSimpleName());
                        }
                        customized = ClientGuiExtensionAdapter.apply(targets.extension(), base, controls, allowed, textureCheck);
                    }
                }
                if (template != null) {
                    return mount.apply(template.bind(customized, controls, allowed));
                }
                return mount.apply(customized);
            } catch (RuntimeException | LinkageError failure) {
                warn(id, failure);
            }
        }
        return mount.apply(UiBlueprint.DEFAULT);
    }

    public void checkTexture(GuiTextures.Atlas atlas) {
        textureCheck.accept(atlas);
    }

    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        var sources = new HashMap<ResourceLocation, Source>();
        try {
            manager.listResources("mmce_ui", id -> id.getPath().endsWith(".json")).entrySet().stream()
                    .sorted(Map.Entry.comparingByKey()).limit(MAX_FILES).forEach(entry -> {
                        var file = entry.getKey();
                        var path = file.getPath();
                        var id = file.withPath(path.substring(PREFIX.length(), path.length() - 5));
                        sources.put(id, () -> {
                            try (var input = entry.getValue().open()) {
                                return input.readNBytes(MAX_BYTES + 1);
                            }
                        });
                    });
        } catch (RuntimeException failure) {
            LOGGER.warn("Cannot enumerate mmce_ui resources, clearing client templates");
            sources.clear();
        }
        // Dynamic draws and script reloads may reference new names without a resource pack reload.
        var headers = new LinkedHashMap<ResourceLocation, GuiTextures.Atlas>();
        replace(sources, declared -> {
            var actual = headers.computeIfAbsent(declared.texture(), id -> readHeader(manager, id));
            if (headers.size() > 512) {
                headers.pollFirstEntry();
            }
            if (!actual.equals(declared)) {
                throw new IllegalArgumentException("Incorrect atlas dimensions for " + declared.texture());
            }
        });
    }

    private static GuiTextures.Atlas readHeader(ResourceManager manager, ResourceLocation id) {
        var resource = manager.getResource(id).orElseThrow(() -> new IllegalArgumentException("Missing texture " + id));
        // Only read the signature, first chunk length, IHDR tag and two big-endian dimensions (24 bytes).
        try (var input = new DataInputStream(resource.open())) {
            if (input.readLong() != 0x89504E470D0A1A0AL || input.readInt() != 13 || input.readInt() != 0x49484452) {
                throw new IllegalArgumentException("Invalid PNG header for " + id);
            }
            return new GuiTextures.Atlas(id, input.readInt(), input.readInt());
        } catch (IOException invalid) {
            throw new UncheckedIOException("Cannot read PNG header for " + id, invalid);
        }
    }

    @FunctionalInterface
    private interface Source {

        byte[] read() throws IOException;
    }

    /** In-memory test entry point. Resource reloads always verify the PNG header. */
    public void reload(Map<ResourceLocation, String> json) {
        var sources = new HashMap<ResourceLocation, Source>();
        json.entrySet().stream().sorted(Map.Entry.comparingByKey()).limit(MAX_FILES).forEach(entry -> sources.put(entry.getKey(), () -> entry.getValue().getBytes(StandardCharsets.UTF_8)));
        replace(sources, atlas -> {});
    }

    private void replace(Map<ResourceLocation, Source> sources, Consumer<GuiTextures.Atlas> textures) {
        var next = new HashMap<ResourceLocation, Template>();
        var invalid = new HashSet<ResourceLocation>();
        warned.clear();
        sources.forEach((id, source) -> {
            try {
                var bytes = source.read();
                if (bytes.length > MAX_BYTES) {
                    throw new IllegalArgumentException("Template exceeds byte budget");
                }
                String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                next.put(id, UiTemplateParser.parse(json, textures));
            } catch (IOException | RuntimeException failure) {
                invalid.add(id);
                warn(id, failure);
            }
        });
        textureCheck = textures;
        templates = Map.copyOf(next);
        rejected = Set.copyOf(invalid);
        generation++;
    }

    private void warn(ResourceLocation id, Throwable error) {
        if (warned.size() < 16 && warned.add(id)) {
            String reason = String.valueOf(error.getMessage()).replaceAll("[\\p{Cntrl}]", " ");
            LOGGER.warn("Ignoring GUI customization for {}. Using built-in layout. {}", id, reason.substring(0, Math.min(180, reason.length())));
        }
    }
}

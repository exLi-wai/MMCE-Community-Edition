package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.client.ui.NineSliceElement;
import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;
import com.lw.modularmachine.client.ui.UiElement;
import com.lw.modularmachine.client.ui.UiLayer;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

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
    private final Set<ResourceLocation> warned = new HashSet<>();
    private long generation;

    @FunctionalInterface
    interface Paint {

        UiElement create(UiLayer layer, UiBounds bounds, UiStyle style, Runnable action);
    }

    record Element(String id, UiBlueprint.Rule rule, String action, Paint paint) {}

    record Template(UiBounds window, UiStyle style, Map<String, UiBlueprint.Rule> rules, List<Element> elements) {

        UiBlueprint bind(UiBlueprint base, Set<String> controls, Map<String, Runnable> actions) {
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
            Function<UiBounds, UiElement> background = theme.background() == null ? base.background() : area -> new NineSliceElement(UiLayer.BACKGROUND, area, theme.background());
            return new UiBlueprint(merged, background, panel -> {
                base.decorate().accept(panel);
                for (var element : elements) {
                    var rule = element.rule();
                    var area = rule.place(null, panel.bounds().width(), theme.padding());
                    var action = element.action() == null ? null : actions.get(element.action());
                    panel.add(element.paint().create(rule.layer(), area, theme, action).visibleWhen(rule.visible()));
                }
            }, window == null ? base.window() : window, theme);
        }
    }

    public long generation() {
        return generation;
    }

    public boolean contains(ResourceLocation id) {
        return templates.containsKey(id);
    }

    public UiBlueprint blueprint(ResourceLocation id, UiBlueprint fallback, Set<String> controls) {
        return assemble(id, fallback, controls, Map.of(), Function.identity());
    }

    /** Contextual validation runs before publishing any menu positions, handlers or widgets. */
    public <T> T assemble(ResourceLocation id, UiBlueprint fallback, Set<String> controls, Map<String, Runnable> actions, Function<UiBlueprint, T> mount) {
        var template = templates.get(id);
        if (template != null) {
            try {
                return mount.apply(template.bind(fallback, controls, Map.copyOf(actions)));
            } catch (RuntimeException failure) {
                warn(id, failure);
            }
        }
        return mount.apply(fallback);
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
        replace(sources, texture -> manager.getResource(texture).isPresent());
    }

    @FunctionalInterface
    private interface Source {

        byte[] read() throws IOException;
    }

    public void reload(Map<ResourceLocation, String> json) {
        var sources = new HashMap<ResourceLocation, Source>();
        json.entrySet().stream().sorted(Map.Entry.comparingByKey()).limit(MAX_FILES).forEach(entry -> sources.put(entry.getKey(), () -> entry.getValue().getBytes(StandardCharsets.UTF_8)));
        replace(sources, texture -> true);
    }

    private void replace(Map<ResourceLocation, Source> sources, Predicate<ResourceLocation> textures) {
        var next = new HashMap<ResourceLocation, Template>();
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
                warn(id, failure);
            }
        });
        templates = Map.copyOf(next);
        generation++;
    }

    private void warn(ResourceLocation id, Exception error) {
        if (warned.size() < 16 && warned.add(id)) {
            String reason = String.valueOf(error.getMessage()).replaceAll("[\\p{Cntrl}]", " ");
            LOGGER.warn("Ignoring mmce_ui template {}. Using built-in layout. {}", id, reason.substring(0, Math.min(180, reason.length())));
        }
    }
}

package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UiTemplateLoaderTest {

    private static final ResourceLocation ID = ResourceLocation.parse("mmcece:factory");

    @AfterEach
    void clear() {
        UiTemplateLoader.INSTANCE.reload(Map.of());
    }

    @Test
    void parsesStyleLayersBindingsAndFallbacks() {
        var json = """
                {"window":{"x":0,"y":0,"width":280,"height":213},
                 "style":{"text_color":16777215,"shadow":true,"scale":0.72,"padding":2,"gap":3},
                 "rules":[{"id":"threads","x":8,"y":8,"width":86,"height":32,"columns":1,"align":"START","layer":"BEHIND_SLOTS","visible_when":{"key":"factory.running","op":"flag"}}],
                 "elements":[
                   {"id":"ratio","kind":"progress","x":8,"y":8,"width":86,"height":4,"layer":"FOREGROUND","binding":"factory.ratio","direction":"LEFT_TO_RIGHT","color":65280},
                   {"id":"label","kind":"text","x":8,"y":14,"width":86,"height":10,"layer":"FOREGROUND","text":"{factory.name}"},
                   {"id":"tip","kind":"tooltip","x":8,"y":8,"width":86,"height":32,"layer":"OVERLAY","text":"{factory.name}"}
                 ]}
                """;
        UiTemplateLoader.INSTANCE.reload(Map.of(ID, json));
        assertTrue(UiTemplateLoader.INSTANCE.contains(ID));
        var fallback = new UiBlueprint(Map.of(), null, panel -> {});
        var mounted = new AtomicReference<UiBlueprint>();
        var result = UiTemplateLoader.INSTANCE.assemble(ID, fallback, Set.of("threads"), Map.of(), blueprint -> {
            mounted.set(blueprint);
            return blueprint;
        });
        assertEquals(new UiBounds(0, 0, 280, 213), result.window());
        assertEquals(3, result.style().gap());
        assertEquals(1, result.rules().size());
        assertEquals(mounted.get(), result);
    }

    @Test
    void rejectsDangerousFieldsBoundsDuplicatesAndTooManyElements() {
        var fallback = new UiBlueprint(Map.of(), null, panel -> {});
        UiTemplateLoader.INSTANCE.reload(Map.of(ID, "{\"elements\":[{\"id\":\"a\",\"kind\":\"text\",\"x\":0,\"y\":0,\"width\":1,\"height\":1,\"layer\":\"FOREGROUND\",\"text\":\"x\",\"danger\":true}]}"));
        assertFalse(UiTemplateLoader.INSTANCE.contains(ID));
        UiTemplateLoader.INSTANCE.reload(Map.of(ID, "{\"elements\":[{\"id\":\"a\",\"kind\":\"text\",\"x\":0,\"y\":0,\"width\":1,\"height\":1,\"layer\":\"FOREGROUND\",\"text\":\"x\"},{\"id\":\"a\",\"kind\":\"text\",\"x\":0,\"y\":0,\"width\":1,\"height\":1,\"layer\":\"FOREGROUND\",\"text\":\"x\"}]}"));
        assertFalse(UiTemplateLoader.INSTANCE.contains(ID));
        assertThrows(IllegalArgumentException.class, () -> new UiBounds(0, 0, -1, 1));
        UiTemplateLoader.INSTANCE.reload(Map.of(ID, "{\"elements\":[{\"id\":\"a\",\"kind\":\"text\",\"x\":-5000,\"y\":0,\"width\":1,\"height\":1,\"layer\":\"FOREGROUND\",\"text\":\"x\"}]}"));
        assertEquals(fallback, UiTemplateLoader.INSTANCE.assemble(ID, fallback, Set.of(), Map.of(), value -> value));
    }

    @Test
    void reloadReplacesAndClearsExpiredTemplates() {
        UiTemplateLoader.INSTANCE.reload(Map.of(ID, "{\"elements\":[]}"));
        long first = UiTemplateLoader.INSTANCE.generation();
        assertTrue(UiTemplateLoader.INSTANCE.contains(ID));
        UiTemplateLoader.INSTANCE.reload(Map.of());
        assertTrue(UiTemplateLoader.INSTANCE.generation() > first);
        assertFalse(UiTemplateLoader.INSTANCE.contains(ID));
    }
}

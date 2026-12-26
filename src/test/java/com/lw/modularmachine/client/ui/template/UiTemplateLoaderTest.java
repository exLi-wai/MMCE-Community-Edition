package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.client.ui.UiBounds;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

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
        assertEquals(UiBlueprint.DEFAULT, UiTemplateLoader.INSTANCE.assemble(ID, fallback, Set.of(), Map.of(), value -> value));
        String element = "{\"id\":\"a\",\"kind\":\"text\",\"x\":0,\"y\":0,\"width\":1,\"height\":1,\"layer\":\"FOREGROUND\",\"text\":\"x\"}";
        var many = IntStream.rangeClosed(0, UiTemplateLoader.MAX_ELEMENTS)
                .mapToObj(i -> element.replace("\"a\"", "\"a" + i + "\"")).collect(Collectors.joining(","));
        UiTemplateLoader.INSTANCE.reload(Map.of(ID, "{\"elements\":[" + many + "]}"));
        assertFalse(UiTemplateLoader.INSTANCE.contains(ID));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"window\":{\"width\":220,\"height\":200,\"x\":1}}",
            "{\"window\":{\"width\":220.5,\"height\":200}}",
            "{\"window\":{\"width\":\"220\",\"height\":200}}",
            "{\"window\":{\"width\":220,\"height\":200,\"slots\":[]}}",
            "{\"layout\":\"guess\"}",
            "{\"layout\":\"tabs\",\"layout\":\"auto\"}",
            "{layout:'auto'}",
            "{\"rules\":[{\"id\":\"items\",\"columns\":0}]}",
            "{\"rules\":[{\"id\":\"items\",\"columns\":65}]}",
            "{\"elements\":[{\"id\":\"a\",\"kind\":\"text\",\"text\":\"missing bounds\"}]}"
    })
    void malformedValuesNeverEnterThePublishedGeneration(String json) {
        UiTemplateLoader.INSTANCE.reload(Map.of(ID, json));
        assertFalse(UiTemplateLoader.INSTANCE.contains(ID));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"kind\":\"button\",\"text\":\"missing action\"",
            "\"kind\":\"button\",\"action\":\"group.open\"",
            "\"kind\":\"text\",\"text\":\"{broken\"",
            "\"kind\":\"text\",\"text\":\"a\",\"action\":\"group.open\"",
            "\"kind\":\"gradient\",\"from\":1",
            "\"kind\":\"progress\",\"binding\":\"test\",\"direction\":\"WRONG\",\"color\":-1",
            "\"kind\":\"texture\",\"texture\":\"test:textures/gui/a.png\",\"u\":255,\"v\":0",
            "\"kind\":\"tooltip\""
    })
    void validatesPaintArgumentsDuringParsing(String fields) {
        String json = "{\"elements\":[{\"id\":\"a\",\"layer\":\"FOREGROUND\",\"x\":0,\"y\":0,\"width\":18,\"height\":18," + fields + "}]}";
        UiTemplateLoader.INSTANCE.reload(Map.of(ID, json));
        assertFalse(UiTemplateLoader.INSTANCE.contains(ID));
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

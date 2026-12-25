package com.lw.modularmachine.client.ui.template;

import com.lw.modularmachine.client.ui.UiBlueprint;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class UiTemplateSafetyTest {

    private static final ResourceLocation ID = ResourceLocation.parse("test:panel");
    private static final String ATLAS = "\"texture\":\"test:textures/p.png\",\"u\":0,\"v\":0";
    private static final String TEXTURE = "\"kind\":\"texture\"," + ATLAS;
    private static final String SOURCE = "{" + ATLAS + ",\"width\":16,\"height\":12}";
    private static final String LEAF = "{\"key\":\"on\",\"op\":\"flag\"}";
    private static final UiBindingSource VALUES = UiBindingSource.snapshot(Map.of(
            "on", new UiBindingValue.BooleanValue(true), "off", new UiBindingValue.BooleanValue(false),
            "ratio", new UiBindingValue.DoubleValue(.75), "name", new UiBindingValue.TextValue("true"),
            "amount", new UiBindingValue.LongValue(9007199254740993L), "max", new UiBindingValue.LongValue(Long.MAX_VALUE)));
    private final UiTemplateLoader loader = new UiTemplateLoader();

    private static String element(String fields) {
        return """
                {"id":"e","x":0,"y":0,"width":16,"height":12,"layer":"BACKGROUND",%s}
                """.formatted(fields);
    }

    private static String template(String fields) {
        return "{\"window\":{\"width\":200,\"height\":200},\"elements\":[" + element(fields) + "]}";
    }

    private static String rule(String condition) {
        return "{\"rules\":[{\"id\":\"main\",\"visible_when\":" + condition + "}]}";
    }

    private void accepted(String json) {
        loader.reload(Map.of(ID, json));
        assertTrue(loader.contains(ID), () -> json.substring(0, Math.min(json.length(), 180)));
    }

    private void fallback() {
        assertFalse(loader.contains(ID));
        var override = new UiBlueprint(Map.of(), null, panel -> fail("Partial decorator escaped"));
        var mounts = new AtomicInteger();
        var mounted = loader.assemble(ID, override, Set.of("main"), Map.of(), candidate -> {
            mounts.incrementAndGet();
            return candidate;
        });
        assertSame(UiBlueprint.DEFAULT, mounted);
        assertEquals(1, mounts.get());
    }

    private void rejected(String json) {
        loader.reload(Map.of(ID, json));
        fallback();
    }

    private boolean visible(String condition) {
        accepted(rule(condition));
        return loader.assemble(ID, UiBlueprint.DEFAULT, Set.of("main"), Map.of(), b -> b.rule("main").visible().test(VALUES));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"key\":\"off\"}", "{\"op\":\"exists\",\"key\":\"on\"}", LEAF,
            "{\"op\":\"eq\",\"key\":\"off\",\"value\":false}",
            "{\"op\":\"eq\",\"key\":\"name\",\"value\":\"true\"}",
            "{\"op\":\"eq\",\"key\":\"ratio\",\"value\":0.75}",
            "{\"op\":\"eq\",\"key\":\"amount\",\"value\":9007199254740993}",
            "{\"op\":\"ne\",\"key\":\"amount\",\"value\":9007199254740992}",
            "{\"op\":\"lt\",\"key\":\"ratio\",\"value\":1}",
            "{\"op\":\"le\",\"key\":\"amount\",\"value\":9007199254740993}",
            "{\"op\":\"gt\",\"key\":\"max\",\"value\":9223372036854775806}",
            "{\"op\":\"ge\",\"key\":\"ratio\",\"value\":0.75}",
            "{\"op\":\"not\",\"condition\":{\"key\":\"off\",\"op\":\"flag\"}}",
            "{\"op\":\"all\",\"conditions\":[" + LEAF + ",{\"op\":\"any\",\"conditions\":[{\"key\":\"absent\"}," + LEAF + "]}]}"
    })
    void typedConditionsMatchWithoutCoercingIntegers(String json) {
        assertTrue(visible(json));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"key\":\"missing\"}", "{\"op\":\"flag\",\"key\":\"name\"}",
            "{\"op\":\"ne\",\"key\":\"absent\",\"value\":false}",
            "{\"op\":\"eq\",\"key\":\"on\",\"value\":\"true\"}",
            "{\"op\":\"ne\",\"key\":\"name\",\"value\":true}",
            "{\"op\":\"gt\",\"key\":\"name\",\"value\":0}",
            "{\"op\":\"any\",\"conditions\":[]}", "{\"op\":\"all\",\"conditions\":[]}",
            "{\"op\":\"all\",\"conditions\":[" + LEAF + ",{\"key\":\"missing\"}]}"
    })
    void unknownStaysHiddenEvenUnderNegation(String condition) {
        assertFalse(visible(condition));
        assertFalse(visible("{\"op\":\"not\",\"condition\":" + condition + "}"));
    }

    @Test
    void knownNonMatchesAndEmptyValuesAreDifferent() {
        assertFalse(visible("{\"key\":\"amount\",\"op\":\"eq\",\"value\":9007199254740992}"));
        assertFalse(visible("{\"key\":\"amount\",\"op\":\"le\",\"value\":9007199254740992}"));
        assertFalse(visible("{\"op\":\"any\",\"conditions\":[{\"key\":\"off\",\"op\":\"flag\"}]}"));
        assertFalse(visible("{\"op\":\"not\",\"condition\":" + LEAF + "}"));
    }

    private static String group(String op, String child, int count) {
        return "{\"op\":\"" + op + "\",\"conditions\":[" + (child + ",").repeat(count - 1) + child + "]}";
    }

    @Test
    void budgetsSpanRulesAndElementsAndResetAtReload() {
        String deep = LEAF;
        for (int i = 1; i < 8; i++) {
            deep = group("all", deep, 1);
        }
        assertTrue(visible(deep));
        rejected(rule(group("any", deep, 1)));
        for (String op : Set.of("all", "any")) {
            assertTrue(visible(group(op, LEAF, 16)));
            rejected(rule(group(op, LEAF, 17)));
        }
        String rules = IntStream.range(0, 15).mapToObj(i -> "{\"id\":\"r" + i + "\",\"visible_when\":" + group("all", LEAF, 16) + "}").collect(Collectors.joining(","));
        String prefix = "{\"rules\":[" + rules + "],\"elements\":[";
        String label = "\"kind\":\"text\",\"text\":\"ok\",\"visible_when\":";
        accepted(prefix + element(label + LEAF) + "]}");
        rejected(prefix + element(label + group("all", LEAF, 1)) + "]}");
        assertTrue(visible(LEAF));
    }

    @Test
    void fileArrayAndJsonBudgetsAreBoundedDuringReading() {
        var files = new HashMap<ResourceLocation, String>();
        for (int i = 0; i <= 256; i++) {
            files.put(ResourceLocation.parse("test:f" + i), "{}");
        }
        loader.reload(files);
        assertEquals(256, files.keySet().stream().filter(loader::contains).count());
        String full = "{}" + " ".repeat(65534);
        accepted(full);
        rejected(full + " ");
        String entries = IntStream.range(0, 128).mapToObj(i -> "{\"id\":\"r" + i + "\"}").collect(Collectors.joining(","));
        String elements = IntStream.range(0, 128).mapToObj(i -> element("\"kind\":\"text\",\"text\":\"x\"").replace("\"e\"", "\"e" + i + "\"")).collect(Collectors.joining(","));
        accepted("{\"rules\":[" + entries + "],\"elements\":[" + elements + "]}");
        rejected("{\"rules\":[" + entries + ",{\"id\":\"last\"}]}");
        rejected("{\"elements\":[" + elements + "," + element("\"kind\":\"text\",\"text\":\"x\"") + "]}");
        String deep = "{\"rules\":" + "[".repeat(16000) + "]".repeat(16000) + "}";
        rejected(deep);
        String row = "[" + "0,".repeat(127) + "0]";
        String broad = "{\"rules\":[" + (row + ",").repeat(31) + row + "]}";
        for (var json : new String[] { deep, broad }) {
            var error = assertThrows(IllegalArgumentException.class, () -> UiTemplateJson.read(json));
            assertTrue(error.getMessage().contains("budget"));
            rejected(json);
        }
    }

    @Test
    void textAndInterpolationBudgetsAreInclusive() {
        String fields = "\"kind\":\"text\",\"text\":\"%s\"";
        accepted(template(fields.formatted("x".repeat(512))));
        rejected(template(fields.formatted("x".repeat(513))));
        accepted(template(fields.formatted("{k}".repeat(32))));
        rejected(template(fields.formatted("{k}".repeat(33))));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"window\":{\"width\":1.0,\"height\":2}}", "{\"rules\":[{\"id\":\"main\",\"order\":1e0}]}",
            "{\"style\":{\"shadow\":\"false\"}}", "{\"style\":{\"scale\":1e99999}}", "{}{}",
            "{\"style\":{\"slot\":{\"u\":1,\"u\":0,\"v\":0,\"width\":10,\"height\":12,\"texture\":\"test:textures/a.png\"}}}",
            "{\"style\":{\"button\":false}}", "{\"style\":{\"scroll_background\":{}}}"
    })
    void invalidStructureDoesNotPublish(String json) {
        rejected(json);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{\"op\":\"ne\",\"key\":\"x\"}", "{\"op\":\"lt\",\"key\":\"x\",\"value\":\"1\"}",
            "{\"op\":\"eq\",\"key\":\"x\",\"value\":9223372036854775808}", "{\"op\":\"exists\",\"key\":\"x\",\"value\":1}",
            "{\"op\":\"any\",\"conditions\":{}}", "{\"op\":\"not\",\"condition\":true}", "{\"op\":\"execute\",\"key\":\"x\"}" })
    void invalidConditionRejectsWholeTemplate(String condition) {
        rejected(rule(condition));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"kind\":\"text\",\"text\":\"abc\",\"source\":{}", "\"kind\":\"tooltip\",\"text\":false",
            "\"kind\":\"gradient\",\"from\":1.0,\"to\":2", "\"kind\":\"nine_slice\",\"source\":" + SOURCE + ",\"u\":1",
            "\"kind\":\"progress\",\"binding\":\"r\",\"direction\":\"TOP_TO_BOTTOM\",\"empty\":" + SOURCE,
            "\"kind\":\"progress\",\"binding\":\"r\",\"direction\":\"TOP_TO_BOTTOM\",\"color\":1,\"fill\":" + SOURCE,
            TEXTURE + ",\"texture_width\":4097", TEXTURE + ",\"texture_height\":0", TEXTURE + ",\"texture_height\":11",
            TEXTURE + ",\"frames\":{\"count\":257,\"ticks\":1}", TEXTURE + ",\"frames\":{\"count\":2,\"ticks\":0}",
            TEXTURE + ",\"frames\":{\"count\":2,\"binding\":\"r\",\"ticks\":1}", TEXTURE + ",\"frames\":{\"count\":2,\"ticks\":1,\"script\":1}",
            TEXTURE + ",\"frames\":{\"count\":2,\"ticks\":1,\"step_v\":-1}", TEXTURE + ",\"frames\":{\"count\":2,\"binding\":\"r\",\"step_u\":241}",
            TEXTURE + ",\"frames\":{\"count\":5,\"ticks\":1,\"step_u\":1073741824}", TEXTURE + ",\"frames\":{\"count\":3,\"ticks\":1,\"step_v\":-2147483648}"
    })
    void malformedPaintOrOverflowInvalidatesEvenAValidWindow(String fields) {
        rejected(template(fields));
    }

    @Test
    void atlasEdgesAndAllSurfacePathsShareTheSameChecks() {
        accepted(template(TEXTURE + ",\"texture_width\":4096,\"texture_height\":4096,\"frames\":{\"count\":256,\"ticks\":1,\"step_u\":16}"));
        for (var path : Set.of("textures/../escape.png", "textures//a.png", "textures/A.png", "textures/b.jpg", "bad.png", "textures/b?.png")) {
            rejected(template(TEXTURE.replace("textures/p.png", path)));
        }
        for (var invalid : Set.of(SOURCE.replace("\"u\":0", "\"u\":2147483647"), SOURCE.replace("}", ",\"border\":6}"),
                SOURCE.replace("}", ",\"border\":{\"top\":1,\"left\":1,\"right\":2147483647,\"bottom\":1}}"), SOURCE.replace("}", ",\"extra\":1}"))) {
            rejected(template("\"kind\":\"nine_slice\",\"source\":" + invalid));
            for (var field : Set.of("background", "slot", "scroll_background", "button")) {
                rejected("{\"style\":{\"" + field + "\":" + invalid + "}}");
            }
            rejected(template("\"kind\":\"progress\",\"binding\":\"r\",\"direction\":\"TOP_TO_BOTTOM\",\"color\":1,\"empty\":" + invalid));
        }
    }

    private static byte[] header(int width, int height) {
        return ByteBuffer.allocate(32).putLong(0x89504E470D0A1A0AL).putInt(13).putInt(0x49484452).putInt(width).putInt(height).array();
    }

    @Test
    void resourceReloadReadsOnlyHeaderAndCannotReuseStaleDimensions() {
        var manager = mock(ResourceManager.class);
        var file = ID.withPath("mmce_ui/panel.json");
        var png = ID.withPath("textures/p.png");
        var json = "{\"style\":{\"slot\":" + SOURCE + ",\"button\":" + SOURCE + "}}";
        when(manager.listResources(eq("mmce_ui"), any())).thenReturn(Map.of(file, new Resource(null, () -> new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)))));
        var stream = new ByteArrayInputStream(header(256, 256));
        when(manager.getResource(png)).thenReturn(Optional.of(new Resource(null, () -> stream)));
        loader.onResourceManagerReload(manager);
        assertTrue(loader.contains(ID));
        assertEquals(8, stream.available());
        verify(manager, times(1)).getResource(png);
        when(manager.getResource(png)).thenReturn(Optional.empty());
        loader.onResourceManagerReload(manager);
        fallback();
        var badSignature = header(256, 256);
        badSignature[0] = 0;
        var badChunk = header(256, 256);
        badChunk[12] = 0;
        var badLength = header(256, 256);
        badLength[11] = 1;
        for (byte[] bytes : new byte[][] { badSignature, badChunk, badLength, Arrays.copyOf(header(256, 256), 23), header(255, 256), header(256, 257), header(4097, 1), header(-1, 0) }) {
            when(manager.getResource(png)).thenReturn(Optional.of(new Resource(null, () -> new ByteArrayInputStream(bytes))));
            loader.onResourceManagerReload(manager);
            fallback();
        }
    }
}

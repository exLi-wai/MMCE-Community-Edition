package com.lw.modularmachine.integration.kubejs.lifecycle;

import com.lw.modularmachine.api.recipe.RecipeCommandActions;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;

import net.minecraft.resources.ResourceLocation;

import dev.latvian.mods.rhino.ContextFactory;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KubeJSRecipeLifecycleRegistrationTest {

    @Test
    void invalidDeclarationsDoNotStopLaterLinesOfTheSameScript() {
        var registration = new KubeJSRecipeLifecycleRegistration();
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        context.addToScope(scope, "event", registration);
        context.evaluateString(scope, """
                event.onEvent('kubejs:before', e => {})
                event.onRecipeStart('kubejs:bad_machine', 'invalid machine', e => {})
                event.onRecipeTick('kubejs:bad_recipe', 'test:press', 'invalid recipe', e => {})
                event.onEvent('wrong:id', e => {})
                event.onResourceFailure('kubejs:bad_policy', 'test:press', 'invalid recipe', e => 'RESET')
                event.onStartedCommand('kubejs:denied', 'test:press', 'say bad').source('ownr').build()
                event.onResourceFailure('kubejs:policy', e => 'DEFAULT')
                event.onFinishedCommand('kubejs:ok', 'test:press', 'say done').source('owner').permissionLevel(1).build()
                event.onEvent('kubejs:after', e => {})
                """, "recipe-registration", 1, null);
        registration.seal();

        assertEquals(List.of("after", "before"), registration.snapshot().stream().map(h -> h.id().getPath()).toList());
        assertEquals(List.of("policy"), registration.failurePolicies().stream().map(p -> p.id().getPath()).toList());
        assertEquals(1, registration.commands().size());
        var action = registration.commands().getFirst();
        assertEquals(ResourceLocation.parse("kubejs:ok"), action.id());
        assertEquals(RecipeCommandActions.Source.OWNER, action.source());
        assertEquals(1, action.permissionLevel());
    }

    @Test
    void onlyTheFirstCompleteDeclarationClaimsEachSharedId() {
        var registration = new KubeJSRecipeLifecycleRegistration();
        RecipeLifecycleEvents.Listener listener = context -> {};
        RecipeLifecycleEvents.FailurePolicy policy = context -> RecipeLifecycleEvents.FailureDecision.STILL;
        registration.onEvent("kubejs:observer", null);
        registration.onType("kubejs:observer", RecipeLifecycleEvents.Type.TICK, listener);
        registration.onEvent("kubejs:observer", context -> {});
        registration.onResourceFailure("kubejs:observer", policy);
        registration.onTickCommand("kubejs:policy", "test:press", 0, "say bad").build();
        registration.onResourceFailure("kubejs:policy", policy);
        registration.onStartedCommand("kubejs:policy", "test:press", "say duplicate").build();
        registration.onStartedCommand("kubejs:action", "test:press", "say first").build();
        registration.onFinishedCommand("kubejs:action", "test:press", "say second").build();
        registration.onEvent("kubejs:action", listener);
        registration.seal();

        assertEquals(1, registration.snapshot().size());
        assertSame(listener, registration.snapshot().getFirst().listener());
        assertEquals(1, registration.failurePolicies().size());
        assertSame(policy, registration.failurePolicies().getFirst().policy());
        assertEquals(1, registration.commands().size());
        assertEquals("say first", registration.commands().getFirst().command());
    }

    @Test
    void invalidCommandNeverFallsBackToDefaultSourcePermissionOrFilter() {
        var registration = new KubeJSRecipeLifecycleRegistration();
        registration.onStartedCommand("wrong:id", "test:press", "say bad").build();
        registration.onStartedCommand("kubejs:machine", "bad machine", "say bad").build();
        registration.onStartedCommand("kubejs:source", "test:press", "say bad").source("bad").source("owner").build();
        registration.onStartedCommand("kubejs:filter", "test:press", "say bad").recipe("bad recipe").build();
        registration.onStartedCommand("kubejs:empty", "test:press", "say bad").recipe("").build();
        registration.onStartedCommand("kubejs:permission", "test:press", "say bad").permissionLevel(3).permissionLevel(0)
                .build();
        registration.onStartedCommand("kubejs:syntax", "test:press", "say first\nsay second").build();
        registration.onStartedCommand("kubejs:unfinished", "test:press", "say bad").source("owner");
        registration.seal();

        assertTrue(registration.commands().isEmpty());
    }

    @Test
    void duplicateBuildAndLateEditsStillFail() {
        var registration = new KubeJSRecipeLifecycleRegistration();
        var command = registration.onStartedCommand("kubejs:built", "test:press", "say once");
        var unfinished = registration.onFinishedCommand("kubejs:late", "test:press", "say late");
        command.build();
        assertThrows(IllegalStateException.class, command::build);
        assertThrows(IllegalStateException.class, () -> command.source("owner"));
        registration.seal();

        assertThrows(IllegalStateException.class, unfinished::build);
        assertThrows(IllegalStateException.class, () -> registration.onEvent("kubejs:late", context -> {}));
        assertEquals(1, registration.commands().size());
        assertTrue(registration.snapshot().isEmpty());
    }
}

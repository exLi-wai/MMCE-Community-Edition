package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.controller.script.ControllerScriptState.Stamp;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceCapture.CaptureMode;
import com.lw.modularmachine.machine.recipe.execution.RecipeTicketProof.FactoryConfiguration;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RecipePreparationViewTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), java.util.Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Exercise both predicates before world validation without publishing a live owner.
    private static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static RecipeExecutionTicket ticket(RecipeTicketProof proof) throws ReflectiveOperationException {
        set(proof, "hatches", List.of());
        set(proof, "mode", CaptureMode.ALL);
        set(proof, "configuration", new FactoryConfiguration("line", 4));
        return new RecipeExecutionTicket(proof, null);
    }

    private static void check(RecipeExecutionTicket first, RecipeExecutionTicket next, boolean bind, boolean rebind) throws ReflectiveOperationException {
        var strict = RecipeExecutionTicket.class.getDeclaredMethod("samePreparationView", RecipeExecutionTicket.class);
        var resource = RecipeExecutionTicket.class.getDeclaredMethod("sameResourcePreparationView", RecipeExecutionTicket.class);
        strict.setAccessible(true);
        resource.setAccessible(true);
        assertEquals(bind, strict.invoke(first, next));
        assertEquals(rebind, resource.invoke(first, next));
    }

    @Test
    void eachContextFenceRejectsIndependently() throws ReflectiveOperationException {
        var first = ticket(mock(RecipeTicketProof.class));
        check(first, null, false, false);
        check(first, ticket(mock(RecipeTicketProof.class)), true, true);
        var changes = java.util.Map.of(
                "owner", mock(StructureService.StructureSubject.class),
                "level", mock(ServerLevel.class),
                "registration", mock(StructureService.Registration.class),
                "mode", CaptureMode.OUTPUTS,
                "structureRevision", 1L,
                "scriptStamp", new Stamp(1, true),
                "configuration", new FactoryConfiguration("line", 5));
        for (var entry : changes.entrySet()) {
            var proof = mock(RecipeTicketProof.class);
            var other = ticket(proof);
            set(proof, entry.getKey(), entry.getValue());
            check(first, other, false, false);
        }
        for (var field : List.of("inputGroup", "recipeHatches", "preparationOutputKeys")) {
            var other = ticket(mock(RecipeTicketProof.class));
            set(other, field, field.equals("inputGroup") ? 1 : Set.of());
            check(first, other, false, false);
        }
    }

    @Test
    void equalScriptRevisionsStillRequireTheSameStampBeforePaymentScope() throws ReflectiveOperationException {
        var a = mock(RecipeTicketProof.class);
        var b = mock(RecipeTicketProof.class);
        var first = ticket(a);
        var next = ticket(b);
        var source = mock(PatternInputSource.class);
        set(first, "patternSource", source);
        set(next, "patternSource", source);
        set(a, "scriptStamp", new Stamp(7, true));
        set(b, "scriptStamp", new Stamp(7, true));
        check(first, next, false, false);
        verifyNoInteractions(source);
    }

    @Test
    void onlyRebindingAcceptsRefreshedPaymentScopeAndIgnoresVirtualSlots() throws ReflectiveOperationException {
        var first = ticket(mock(RecipeTicketProof.class));
        var next = ticket(mock(RecipeTicketProof.class));
        var source = mock(PatternInputSource.class);
        var refreshed = mock(PatternInputSource.class);
        set(next, "patternSource", refreshed);
        check(first, next, false, false);
        set(first, "patternSource", source);
        check(first, next, false, false);
        when(source.samePaymentScope(refreshed)).thenReturn(true);
        check(first, next, false, true);
        set(next, "patternSource", source);
        when(source.samePaymentScope(source)).thenReturn(true);
        check(first, next, true, true);
        var hatch = mock(RecipeHatchSnapshot.class);
        set(next, "selectedHatches", List.of(hatch));
        check(first, next, false, false);
        when(hatch.patternInput()).thenReturn(true);
        check(first, next, false, true);
        when(hatch.patternInput()).thenReturn(false);
        set(first, "selectedHatches", List.of(hatch));
        when(hatch.samePreparationView(hatch)).thenReturn(true);
        check(first, next, true, false);
        when(hatch.sameResourcePreparationView(hatch)).thenReturn(true);
        check(first, next, true, true);
    }
}

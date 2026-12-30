package com.lw.modularmachine.menu.module;

import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.module.UiBindingPredicate.Comparison;
import com.lw.modularmachine.menu.module.UiBindingValue.BooleanValue;
import com.lw.modularmachine.menu.module.UiBindingValue.DoubleValue;
import com.lw.modularmachine.menu.module.UiBindingValue.LongValue;
import com.lw.modularmachine.menu.module.UiBindingValue.TextValue;
import com.lw.modularmachine.network.gui.MenuModulePayloads.MenuOpenData;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleActionResult;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleResyncRequest;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ModuleStateUpdate;
import com.lw.modularmachine.network.gui.MenuModulePayloads.ResultCode;

import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class MenuModuleSessionTest {

    private static final SlotPlan PLAN = SlotPlan.itemHatch(40, 33, true);
    private static final ResourceLocation TYPE = ResourceLocation.parse("mmcece:counter");
    private final ModuleCodecRegistry codecs = new ModuleCodecRegistry();
    private final ModuleCodecRegistry.Type<Counter, Integer> counter = codecs.register(TYPE, 2,
            StreamCodec.of((b, c) -> b.writeLong(c.value()), b -> new Counter(b.readLong())),
            Map.of(1, StreamCodec.<FriendlyByteBuf, Integer>of((b, n) -> b.writeInt(n), FriendlyByteBuf::readInt)));
    private long revision;
    private long value;
    private boolean allowed = true;

    private record Counter(long value) implements UiBindingSource {

        @Override
        public UiBindingValue get(String key) {
            return key.equals("value") ? new LongValue(value) : UiBindingValue.EMPTY;
        }
    }

    private MenuModule<Counter, Integer> module(int index) {
        return counter.bind("items" + index, index, () -> new MenuModule.Snapshot<>(revision, new Counter(value)),
                () -> allowed, (expected, n) -> {
                    if (n <= 0) {
                        return false;
                    }
                    value += n;
                    revision++;
                    return true;
                });
    }

    private MenuModuleSession session() {
        return new MenuModuleSession(9, 4, List.of(module(0), module(1)), PLAN);
    }

    private ModuleActionRequest action(MenuOpenData open, int index, long expected, long sequence) {
        return new ModuleActionRequest(9, open.session(), 4, index, 1, expected, sequence, counter.encodeAction(1, 3));
    }

    @Test
    void typeVersionInstanceAndIndexAreIndependentAndBounded() {
        var list = new ArrayList<MenuModule<?, ?>>();
        for (int i = 0; i < ModuleDescriptor.MAX_MODULES; i++) {
            list.add(module(i));
        }
        var open = new MenuModuleSession(1, 0, list, PLAN).open();
        int last = ModuleDescriptor.MAX_MODULES - 1;
        assertEquals(new ModuleDescriptor(TYPE, "items" + last, last, 2), open.modules().getLast());
        assertSame(counter, codecs.require(open.modules().getFirst()));
        list.add(module(0));
        assertThrows(IllegalArgumentException.class, () -> new MenuModuleSession(1, 0, list, PLAN));
        assertEquals(ModuleDescriptor.MAX_MODULES, open.modules().size());
        assertThrows(UnsupportedOperationException.class, () -> open.modules().clear());
        assertThrows(IllegalArgumentException.class, () -> module(ModuleDescriptor.MAX_MODULES));
        assertThrows(IllegalArgumentException.class, () -> new MenuModuleSession(1, 0, List.of(module(1)), PLAN));
        assertThrows(IllegalArgumentException.class, () -> ModuleDescriptor.validate(List.of(counter.descriptor("main", 0), counter.descriptor("main", 1))));
        assertThrows(IllegalArgumentException.class, () -> counter.descriptor("items.slot", 0));
        assertThrows(IllegalArgumentException.class, () -> codecs.require(new ModuleDescriptor(TYPE, "main", 0, 1)));
        assertThrows(IllegalArgumentException.class, () -> codecs.require(new ModuleDescriptor(ResourceLocation.parse("mmcece:other"), "main", 0, 2)));
    }

    @Test
    void onlyCurrentAuthorizedRequestsCanCommitAndReplaysCannotCrossModules() {
        var session = session();
        var open = session.open();
        var request = action(open, 0, 0, 1);
        assertEquals(ResultCode.STALE, session.apply(action(session().open(), 0, 0, 1), 3).code());
        assertEquals(ResultCode.STALE, session.apply(new ModuleActionRequest(9, open.session(), 5, 0, 1, 0, 1, request.payload()), 3).code());
        assertEquals(ResultCode.STALE, session.apply(new ModuleActionRequest(8, open.session(), 4, 0, 1, 0, 1, request.payload()), 3).code());
        assertEquals(ResultCode.STALE, session.apply(action(open, 2, 0, 1), 3).code());
        var result = session.apply(request, 3);
        assertEquals(ResultCode.OK, result.code());
        assertEquals(1, result.revision());
        assertEquals(result, session.apply(request, 3));
        var changed = new ModuleActionRequest(9, open.session(), 4, 0, 1, 0, 1, counter.encodeAction(1, 20));
        assertEquals(ResultCode.STALE, session.apply(changed, 3).code());
        assertEquals(ResultCode.STALE, session.apply(action(open, 1, 1, 1), 3).code());
        assertEquals(ResultCode.CONFLICT, session.apply(action(open, 0, 0, 2), 3).code());
        allowed = false;
        assertEquals(ResultCode.REJECTED, session.apply(action(open, 0, 1, 3), 3).code());
        allowed = true;
        assertEquals(ResultCode.REJECTED, session.apply(action(open, 0, 1, 3), 4).code());
        assertEquals(ResultCode.STALE, session.apply(request, 4).code());
        assertEquals(3, value);
        assertEquals(1, revision);
    }

    @Test
    void unknownTruncatedTrailingAndDomainRejectedActionsNeverMutate() {
        var session = session();
        long sequence = 0;
        for (var bytes : List.of(new byte[0], new byte[3], new byte[5], counter.encodeAction(1, -1))) {
            var action = new ModuleActionRequest(9, session.open().session(), 4, 0, 1, 0, ++sequence, bytes);
            assertEquals(ResultCode.REJECTED, session.apply(action, 2).code());
        }
        var unknown = new ModuleActionRequest(9, session.open().session(), 4, 0, 2, 0, ++sequence, new byte[0]);
        assertEquals(ResultCode.REJECTED, session.apply(unknown, 2).code());
        assertEquals(0, value);
    }

    @Test
    void resyncAndActionsShareTickAllowanceAndResetOnlyNextTick() {
        var session = session();
        var open = session.open();
        var request = new ModuleResyncRequest(9, open.session(), 4, 1, 0);
        var sent = new ArrayList<ModuleStateUpdate>();
        session.broadcast(5, sent::add);
        session.broadcast(5, sent::add);
        assertEquals(2, sent.size());
        assertFalse(session.resync(new ModuleResyncRequest(9, UUID.randomUUID(), 4, 1, 0), 5));
        for (int i = 0; i < 32; i++) {
            assertTrue(session.resync(request, 5));
        }
        assertNull(session.apply(action(open, 0, 0, 1), 5));
        session.broadcast(5, sent::add);
        assertEquals(3, sent.size());
        assertEquals(1, sent.getLast().moduleIndex());
        assertFalse(session.resync(request, 5));
        assertEquals(ResultCode.OK, session.apply(action(open, 0, 0, 1), 6).code());
    }

    @Test
    void oversizedStateCannotGrowEncoderAndDeferredStateResumesInOrder() {
        var type = codecs.<Counter, Integer>register(ResourceLocation.parse("mmcece:large"), 1,
                StreamCodec.of((b, c) -> b.writeZero((int) c.value()), b -> new Counter(0)), Map.of());
        assertThrows(IndexOutOfBoundsException.class, () -> type.encodeState(new Counter(8193)));
        assertThrows(IllegalArgumentException.class, () -> type.decodeState(new byte[8193]));
        var modules = new ArrayList<MenuModule<?, ?>>();
        for (int i = 0; i < 6; i++) {
            modules.add(type.bind("large" + i, i, () -> new MenuModule.Snapshot<>(0, new Counter(8192)), () -> false, (r, n) -> false));
        }
        var owner = new MenuModuleSession(1, 0, modules, PLAN);
        var received = new ArrayList<Integer>();
        owner.broadcast(1, u -> received.add(u.moduleIndex()));
        owner.broadcast(1, u -> received.add(u.moduleIndex()));
        assertEquals(List.of(0, 1, 2), received);
        owner.broadcast(2, u -> received.add(u.moduleIndex()));
        assertEquals(List.of(0, 1, 2, 3, 4, 5), received);
    }

    @Test
    void clientOnlyInstallsMatchingSnapshotsAndCorrelatesReplies() {
        var session = session();
        var open = session.open();
        var view = new MenuModuleView(codecs, open.modules(), PLAN);
        var updates = new ArrayList<ModuleStateUpdate>();
        session.broadcast(1, updates::add);
        view.accept(new MenuOpenData(9, open.session(), 4, open.modules(), SlotPlan.itemHatch(40, 40, true)));
        view.accept(updates.getFirst());
        assertSame(UiBindingValue.EMPTY, view.get("items0.value"));
        view.accept(open);
        view.accept(updates.getFirst());
        assertEquals(0, view.integer("items0.value"));
        assertNull(view.request(1, 1, new byte[0]));
        var request = view.request(0, 1, counter.encodeAction(1, 5));
        var result = session.apply(request, 1);
        view.accept(new ModuleActionResult(9, open.session(), 4, 0, 2, ResultCode.OK, 5, new byte[0]));
        assertNull(view.result(0));
        view.accept(result);
        assertEquals(result, view.result(0));
        assertEquals(0, view.integer("items0.value"));
        session.broadcast(1, view::accept);
        view.accept(updates.getFirst());
        view.accept(new ModuleStateUpdate(9, UUID.randomUUID(), 4, 0, 5, true, new byte[0]));
        assertEquals(5, view.integer("items0.value"));
        var resync = view.accept(new ModuleStateUpdate(9, open.session(), 4, 0, 2, false, new byte[0]));
        assertEquals(1, resync.lastKnownRevision());
        assertEquals(5, view.integer("items0.value"));
    }

    @Test
    void writablePrefixAndRoutingProtectPhysicalSlots() {
        assertEquals(SlotSemantic.INPUT, PLAN.segment(39).semantic());
        assertTrue(PLAN.writable(32));
        assertFalse(PLAN.writable(33));
        assertEquals(SlotSemantic.PLAYER_INVENTORY, PLAN.segment(40).semantic());
        assertEquals(SlotSemantic.PLAYER_HOTBAR, PLAN.segment(67).semantic());
        assertEquals(new SlotPlan.Route(40, 76, true), PLAN.segment(39).quickMove());
        assertEquals(new SlotPlan.Route(0, 33, false), PLAN.segment(75).quickMove());
        assertEquals(SlotSemantic.OUTPUT, SlotPlan.itemHatch(8, 8, false).segment(0).semantic());
        assertThrows(IndexOutOfBoundsException.class, () -> PLAN.segment(76));
        assertThrows(IllegalArgumentException.class, () -> new SlotPlan(List.of(PLAN.segment(0), PLAN.segment(0))));
        assertThrows(IllegalArgumentException.class, () -> new SlotPlan(List.of(PLAN.segment(40))));
        assertThrows(IllegalArgumentException.class, () -> new SlotPlan(List.of(PLAN.segment(0),
                new SlotPlan.Segment(40, 76, SlotSemantic.CUSTOM, 76, new SlotPlan.Route(0, 34, false)))));
    }

    @Test
    void bindingsAreImmutableTypedAndPreserveLongPrecision() {
        var values = new HashMap<String, UiBindingValue>();
        values.put("energy.ratio", new DoubleValue(.75));
        values.put("energy.amount", new LongValue(Long.MAX_VALUE));
        values.put("items.label", new TextValue("ok"));
        values.put("auto_io.open", new BooleanValue(true));
        var source = UiBindingSource.snapshot(values);
        values.clear();
        assertTrue(UiBindingPredicate.flag("auto_io.open").test(source));
        assertFalse(UiBindingPredicate.flag("energy.amount").test(source));
        assertTrue(UiBindingPredicate.exists("items.label").test(source));
        assertFalse(UiBindingPredicate.exists("missing").test(source));
        assertTrue(UiBindingPredicate.equal("items.label", new TextValue("ok")).test(source));
        assertTrue(UiBindingPredicate.compare("energy.amount", Comparison.GT, new LongValue(Long.MAX_VALUE - 1)).test(source));
        assertTrue(UiBindingPredicate.compare("energy.ratio", Comparison.LT, new LongValue(1)).test(source));
        assertTrue(UiBindingPredicate.compare("energy.ratio", Comparison.LE, new DoubleValue(.75)).test(source));
        assertTrue(UiBindingPredicate.compare("energy.ratio", Comparison.GE, new DoubleValue(.75)).test(source));
        assertFalse(UiBindingPredicate.compare("missing", Comparison.LE, new LongValue(0)).test(source));
        assertThrows(IllegalArgumentException.class, () -> new DoubleValue(Double.NaN));
    }

    @Test
    void faceAdapterRoundTripsActualFaceActionsAndRejectsInvalidDirection() {
        var type = HatchMenuModules.AUTO_IO;
        var action = new HatchMenuModules.SetFace(Direction.EAST, true);
        assertEquals(action, type.decodeAction(0, type.encodeAction(0, action)));
        assertThrows(IllegalArgumentException.class, () -> type.decodeAction(0, new byte[] { 6, 1 }));
        assertThrows(IllegalArgumentException.class, () -> type.decodeAction(0, new byte[] { 0, 2 }));
        var source = type.decodeState(type.encodeState(new HatchMenuModules.Faces(42, true)));
        assertEquals(42, source.integer("mask"));
        assertTrue(UiBindingPredicate.flag("editable").test(source));
    }

    @Test
    void wireArraysAreBoundedAndCopiedInBothDirections() {
        UUID id = UUID.randomUUID();
        byte[] state = new byte[8192];
        byte[] action = new byte[1024];
        var update = new ModuleStateUpdate(1, id, 0, 0, 0, true, state);
        var request = new ModuleActionRequest(1, id, 0, 0, 0, 0, 1, action);
        var result = new ModuleActionResult(1, id, 0, 0, 1, ResultCode.OK, 0, action);
        state[0] = action[0] = 1;
        update.payload()[1] = request.payload()[1] = result.receipt()[1] = 2;
        assertArrayEquals(new byte[8192], update.payload());
        assertArrayEquals(new byte[1024], request.payload());
        assertArrayEquals(new byte[1024], result.receipt());
        assertThrows(IllegalArgumentException.class, () -> new ModuleStateUpdate(1, id, 0, 0, 0, true, new byte[8193]));
        assertThrows(IllegalArgumentException.class, () -> new ModuleActionRequest(1, id, 0, 0, 0, 0, 1, new byte[1025]));
        assertThrows(IllegalArgumentException.class, () -> new ModuleActionResult(1, id, 0, 0, 1, ResultCode.OK, 0, new byte[1025]));
    }
}

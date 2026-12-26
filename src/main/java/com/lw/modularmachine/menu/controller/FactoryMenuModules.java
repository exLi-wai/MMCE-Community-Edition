package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.menu.module.MenuModule;
import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.menu.module.ModuleCodecRegistry;
import com.lw.modularmachine.menu.module.ModuleDescriptor;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.SlotSemantic;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryAction;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusThread;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadActionPayload;

import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Both endpoints derive their manifest from the same providers, independently of the screen. */
public final class FactoryMenuModules {

    private static final ModuleCodecRegistry TYPES = new ModuleCodecRegistry();
    public static final SlotPlan SLOTS = new SlotPlan(List.of(
            new SlotPlan.Segment(0, 27, SlotSemantic.PLAYER_INVENTORY, 27, new SlotPlan.Route(27, 36, false)),
            new SlotPlan.Segment(27, 36, SlotSemantic.PLAYER_HOTBAR, 36, new SlotPlan.Route(0, 27, false)),
            new SlotPlan.Segment(36, 37, SlotSemantic.CUSTOM, 37, new SlotPlan.Route(0, 36, false))));

    public static final String EDITOR = "thread_editor";
    public static final int TOGGLE = 0;
    // The factory codec contains only scalar values, positions and resource names.
    public static final ModuleCodecRegistry.Type<Access, FactoryThreadActionPayload> THREADS = TYPES.register(
            ResourceLocation.fromNamespaceAndPath("mmcece", EDITOR), 1,
            StreamCodec.of((b, state) -> b.writeBoolean(state.editable()), b -> new Access(b.readBoolean())),
            Map.of(TOGGLE, StreamCodec.<FriendlyByteBuf, FactoryThreadActionPayload>of(
                    (b, edit) -> MachinePayloads.FACTORY_ACTION_CODEC.encode(new RegistryFriendlyByteBuf(b, RegistryAccess.EMPTY), edit),
                    b -> MachinePayloads.FACTORY_ACTION_CODEC.decode(new RegistryFriendlyByteBuf(b, RegistryAccess.EMPTY)))));

    public record Access(boolean editable) implements UiBindingSource {

        @Override
        public UiBindingValue get(String key) {
            return "editable".equals(key) ? new UiBindingValue.BooleanValue(editable) : UiBindingValue.EMPTY;
        }
    }

    @FunctionalInterface
    private interface Provider {

        MenuModule<?, ?> bind(int index, FactoryControllerMenu menu, ServerPlayer viewer);
    }

    private record Entry(String name, ModuleCodecRegistry.Type<?, ?> type, Provider provider) {}

    private static final List<Entry> MODULES = List.of(new Entry(EDITOR, THREADS, (index, menu, viewer) -> editor(index, menu::statusGeneration, () -> menu.mayEdit(viewer), edit -> {
        var result = menu.handleAction(viewer, edit);
        if (result == null || !menu.mayEdit(viewer)) {
            return false;
        }
        MachineNetwork.sendToPlayer(viewer, MachinePayloads.FACTORY_RESULT_TYPE, result);
        return result.result().accepted();
    })));

    private FactoryMenuModules() {}

    public static MenuModuleView view() {
        var descriptors = new ArrayList<ModuleDescriptor>();
        for (var entry : MODULES) {
            descriptors.add(entry.type().descriptor(entry.name(), descriptors.size()));
        }
        return new MenuModuleView(TYPES, descriptors, SLOTS);
    }

    static MenuModuleSession server(FactoryControllerMenu menu, ServerPlayer viewer) {
        var modules = new ArrayList<MenuModule<?, ?>>();
        for (var entry : MODULES) {
            modules.add(entry.provider().bind(modules.size(), menu, viewer));
        }
        return new MenuModuleSession(menu.containerId, 1, modules, SLOTS);
    }

    /**
     * Module revision checks the catalog generation. The original handler checks session, sequence and row revision.
     */
    public static MenuModule<?, ?> editor(int index, LongSupplier generation, BooleanSupplier allowed, Predicate<FactoryThreadActionPayload> submit) {
        return THREADS.bind(EDITOR, index,
                () -> new MenuModule.Snapshot<>(generation.getAsLong(), new Access(allowed.getAsBoolean())),
                allowed, (revision, edit) -> revision > 0 && edit.request().action() == FactoryAction.SET_ENABLED && submit.test(edit));
    }

    public static UiBindingValue binding(FactoryStatusThread row, String key) {
        if (row == null) {
            return UiBindingValue.EMPTY;
        }
        return switch (key) {
            case "id" -> new UiBindingValue.TextValue(row.threadId());
            case "enabled" -> new UiBindingValue.BooleanValue(row.enabled());
            case "state" -> new UiBindingValue.TextValue(row.state());
            case "running" -> new UiBindingValue.BooleanValue("RUNNING".equals(row.state()));
            case "run_state" -> new UiBindingValue.TextValue(row.runState());
            case "reason" -> new UiBindingValue.TextValue(row.reason());
            case "parallel" -> new UiBindingValue.LongValue(row.parallelIntent());
            case "limit" -> new UiBindingValue.LongValue(row.parallelLimit());
            case "progress" -> new UiBindingValue.LongValue(row.progress());
            case "duration" -> new UiBindingValue.LongValue(row.duration());
            case "ratio" -> new UiBindingValue.DoubleValue(row.duration() == 0 ? 0 : (double) row.progress() / row.duration());
            default -> UiBindingValue.EMPTY;
        };
    }
}

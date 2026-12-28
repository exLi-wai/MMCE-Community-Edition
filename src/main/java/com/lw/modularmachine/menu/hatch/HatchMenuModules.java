package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.hatch.HatchFeatures.Module;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchConfigurationState;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.menu.module.MenuModule;
import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.menu.module.ModuleCodecRegistry;
import com.lw.modularmachine.menu.module.ModuleDescriptor;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;

import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Hatch adapter shared by the independent v1 channel and the existing face data slot. */
public final class HatchMenuModules {

    private static final ModuleCodecRegistry REGISTRY = new ModuleCodecRegistry();
    public static final int SET_FACE = 0;
    public static final ModuleCodecRegistry.Type<Faces, SetFace> AUTO_IO = REGISTRY.register(
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "auto_io"), 1,
            StreamCodec.of((b, s) -> {
                b.writeByte(s.mask());
                b.writeBoolean(s.editable());
            }, b -> new Faces(b.readUnsignedByte(), b.readBoolean())),
            Map.of(SET_FACE, StreamCodec.<FriendlyByteBuf, SetFace>of((b, a) -> {
                b.writeByte(a.face().get3DDataValue());
                b.writeBoolean(a.enabled());
            }, b -> {
                int face = b.readUnsignedByte();
                int enabled = b.readUnsignedByte();
                if (face >= 6 || enabled > 1) {
                    throw new IllegalArgumentException("Invalid auto IO action");
                }
                return new SetFace(Direction.from3DDataValue(face), enabled == 1);
            })));

    public static final int ACTIVATE = 0;
    private static final StreamCodec<FriendlyByteBuf, Boolean> CLICK = StreamCodec.of((buffer, ignored) -> {}, buffer -> true);
    public static final ModuleCodecRegistry.Type<Reading, Boolean> GAUGE = REGISTRY.register(
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "port_gauge"), 1,
            StreamCodec.of((b, state) -> {
                b.writeVarLong(state.amount());
                b.writeVarLong(state.capacity());
                b.writeUtf(state.label(), 512);
            }, b -> new Reading(b.readVarLong(), b.readVarLong(), b.readUtf(512))), Map.of(ACTIVATE, CLICK));
    public static final String INPUT_GROUP = "input_group";
    public static final ModuleCodecRegistry.Type<Group, Boolean> GROUP = REGISTRY.register(
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, INPUT_GROUP), 2,
            StreamCodec.of((b, state) -> b.writeVarInt(state.value()), b -> new Group(b.readVarInt())), Map.of(ACTIVATE, CLICK));

    public record Reading(long amount, long capacity, String label) implements UiBindingSource {

        @Override
        public UiBindingValue get(String property) {
            return switch (property) {
                case "amount" -> new UiBindingValue.LongValue(amount);
                case "capacity" -> new UiBindingValue.LongValue(capacity);
                case "label" -> new UiBindingValue.TextValue(label);
                case "ratio" -> new UiBindingValue.DoubleValue(capacity <= 0 ? 0 : (double) amount / capacity);
                default -> UiBindingValue.EMPTY;
            };
        }
    }

    public record Group(int value) implements UiBindingSource {

        @Override
        public UiBindingValue get(String property) {
            return "value".equals(property) ? new UiBindingValue.LongValue(value) : UiBindingValue.EMPTY;
        }
    }

    public static List<ModuleDescriptor> descriptors(HatchDefinition definition) {
        var modules = new ArrayList<ModuleDescriptor>();
        for (var channel : definition.channels()) {
            for (var module : channel.spec().modules()) {
                String name = module.instanceId(channel.id());
                modules.add(switch (module) {
                    case GAUGE -> GAUGE.descriptor(name, modules.size());
                    case AUTO_IO -> AUTO_IO.descriptor(name, modules.size());
                });
            }
        }
        if (definition.supportsInputGroup()) {
            modules.add(GROUP.descriptor(INPUT_GROUP, modules.size()));
        }
        return List.copyOf(modules);
    }

    public static MenuModuleView view(SlotPlan plan, HatchDefinition definition) {
        return new MenuModuleView(REGISTRY, descriptors(definition), plan);
    }

    public static MenuModuleSession combined(int container, SlotPlan plan, MachineHatchBlockEntity host, ServerPlayer viewer) {
        var modules = new ArrayList<MenuModule<?, ?>>();
        for (var descriptor : descriptors(host.definition())) {
            String name = descriptor.instanceId();
            int index = descriptor.moduleIndex();
            if (INPUT_GROUP.equals(name)) {
                var settings = host.inputGroup();
                modules.add(GROUP.bind(name, index,
                        () -> new MenuModule.Snapshot<>(settings.revision(), new Group(settings.number())),
                        () -> host.inputGroupMenuValid(viewer),
                        (revision, click) -> settings.revision() == revision && GroupInputMenu.open(viewer, host, GroupInputMenu.OPEN_BUTTON)));
                continue;
            }
            String id = name.substring(name.indexOf('_') + 1);
            if (Module.AUTO_IO.matches(name)) {
                modules.add(faces(host, viewer, id, name, index));
            } else {
                var target = host.resources(id);
                modules.add(GAUGE.bind(name, index, () -> {
                    var reading = target.schemaSupported() && !target.resourceTransactionInProgress() ? new Reading(target.displayAmount(), target.tankCapacity(0), id) : new Reading(0, 0, id);
                    return new MenuModule.Snapshot<>(target.resourceRevision(), reading);
                }, () -> host.menuValid(viewer, id) && !viewer.isSpectator(),
                        (revision, click) -> revision == target.resourceRevision() && target.interact(viewer, viewer.getMainHandItem().isEmpty() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND)));
            }
        }
        return new MenuModuleSession(container, 1, modules, plan);
    }

    private HatchMenuModules() {}

    public record SetFace(Direction face, boolean enabled) {}

    public record Faces(int mask, boolean editable) implements UiBindingSource {

        public Faces {
            if (!HatchConfigurationState.validFaces(mask)) {
                throw new IllegalArgumentException("Invalid face mask");
            }
        }

        @Override
        public UiBindingValue get(String property) {
            return switch (property) {
                case "mask" -> new UiBindingValue.LongValue(mask);
                case "editable" -> new UiBindingValue.BooleanValue(editable);
                default -> UiBindingValue.EMPTY;
            };
        }
    }

    static MenuModuleView view(SlotPlan plan) {
        return new MenuModuleView(REGISTRY, List.of(AUTO_IO.descriptor("auto_io", 0)), plan);
    }

    static MenuModuleSession server(int container, SlotPlan plan, HatchMenuHost host, ServerPlayer viewer) {
        var module = faces(host, viewer, host.resources().id(), "auto_io", 0);
        return new MenuModuleSession(container, 1, List.of(module), plan);
    }

    private static MenuModule<Faces, SetFace> faces(HatchMenuHost host, ServerPlayer viewer, String id, String name, int index) {
        var settings = host.resources(id).configuration();
        return AUTO_IO.bind(name, index,
                () -> new MenuModule.Snapshot<>(settings.autoIoRevision(), new Faces(settings.autoIoMask(),
                        settings.canConfigureAutoIo() && host.mayConfigure(viewer, id))),
                () -> settings.canConfigureAutoIo() && host.mayConfigure(viewer, id),
                (revision, action) -> settings.setAutoIoEnabled(action.face(), action.enabled(), revision));
    }
}

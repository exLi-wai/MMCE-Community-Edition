package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.hatch.HatchFeatures.Module;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchConfigurationState;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.ResourceHatchComponent;
import com.lw.modularmachine.menu.module.MenuModule;
import com.lw.modularmachine.menu.module.MenuModuleSession;
import com.lw.modularmachine.menu.module.MenuModuleView;
import com.lw.modularmachine.menu.module.ModuleCodecRegistry;
import com.lw.modularmachine.menu.module.ModuleDescriptor;
import com.lw.modularmachine.menu.module.SlotPlan;
import com.lw.modularmachine.menu.module.UiBindingSource;
import com.lw.modularmachine.menu.module.UiBindingValue;
import com.lw.modularmachine.menu.module.UiBindingValue.FluidValue;

import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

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
    private static final ResourceLocation GAUGE_ID = ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "port_gauge");
    private static final int GAUGE_VERSION = 3;

    private static ModuleCodecRegistry.Type<Reading, Boolean> gauge(ModuleCodecRegistry registry, RegistryAccess registries) {
        return registry.register(GAUGE_ID, GAUGE_VERSION,
                StreamCodec.of((b, state) -> {
                    b.writeVarLong(state.amount());
                    b.writeVarLong(state.capacity());
                    b.writeUtf(state.label(), 512);
                    b.writeUtf(state.resource(), 2048);
                    b.writeVarLong(state.transferLimit());
                    int start = b.writerIndex();
                    var buffer = new RegistryFriendlyByteBuf(b, registries, ConnectionType.NEOFORGE);
                    try {
                        FluidStack.OPTIONAL_STREAM_CODEC.encode(buffer, state.fluid().value());
                    } catch (IndexOutOfBoundsException oversized) {
                        // Keep the ID and numeric readings if components exceed the bounded module buffer.
                        b.writerIndex(start);
                        b.writeVarInt(0);
                    }
                }, b -> new Reading(b.readVarLong(), b.readVarLong(), b.readUtf(512), b.readUtf(2048), b.readVarLong(),
                        new FluidValue(FluidStack.OPTIONAL_STREAM_CODEC.decode(new RegistryFriendlyByteBuf(b, registries, ConnectionType.NEOFORGE))))),
                Map.of(ACTIVATE, CLICK));
    }

    public static final String INPUT_GROUP = "input_group";
    public static final ModuleCodecRegistry.Type<Group, Boolean> GROUP = REGISTRY.register(
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, INPUT_GROUP), 2,
            StreamCodec.of((b, state) -> b.writeVarInt(state.value()), b -> new Group(b.readVarInt())), Map.of(ACTIVATE, CLICK));

    public record Reading(long amount, long capacity, String label, String resource, long transferLimit, FluidValue fluid) implements MenuModule.DeltaState {

        public Reading(long amount, long capacity, String label, String resource, long transferLimit) {
            this(amount, capacity, label, resource, transferLimit, new FluidValue(FluidStack.EMPTY));
        }

        @Override
        public boolean canUpdateFrom(UiBindingSource previous) {
            if (!(previous instanceof Reading old) || amount <= 0 || old.amount <= 0 || amount == old.amount) {
                return false;
            }
            if (capacity != old.capacity || transferLimit != old.transferLimit || !label.equals(old.label)) {
                return false;
            }
            return resource.equals(old.resource) && fluid.sameFluid(old.fluid);
        }

        @Override
        public void writeDelta(FriendlyByteBuf buffer) {
            buffer.writeVarLong(amount);
        }

        @Override
        public Reading readDelta(FriendlyByteBuf buffer) {
            long updated = buffer.readVarLong();
            if (updated <= 0 || amount <= 0) {
                throw new IllegalArgumentException("Invalid gauge amount delta");
            }
            return new Reading(updated, capacity, label, resource, transferLimit, fluid);
        }

        @Override
        public UiBindingValue get(String property) {
            return switch (property) {
                case "amount" -> new UiBindingValue.LongValue(amount);
                case "capacity" -> new UiBindingValue.LongValue(capacity);
                case "label" -> new UiBindingValue.TextValue(label);
                case "resource" -> new UiBindingValue.TextValue(resource);
                case "fluid" -> fluid;
                case "transfer_limit" -> new UiBindingValue.LongValue(transferLimit);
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
            for (var module : channel.modules()) {
                String name = module.instanceId(channel.id());
                modules.add(switch (module) {
                    case GAUGE -> new ModuleDescriptor(GAUGE_ID, name, modules.size(), GAUGE_VERSION);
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
        return view(plan, definition, RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
    }

    public static MenuModuleView view(SlotPlan plan, HatchDefinition definition, RegistryAccess registries) {
        var registry = new ModuleCodecRegistry(REGISTRY);
        gauge(registry, registries);
        return new MenuModuleView(registry, descriptors(definition), plan);
    }

    public static MenuModuleSession combined(int container, SlotPlan plan, MachineHatchBlockEntity host, ServerPlayer viewer) {
        var modules = new ArrayList<MenuModule<?, ?>>();
        var gauge = gauge(new ModuleCodecRegistry(), viewer.level().registryAccess());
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
                modules.add(gauge.bind(name, index, readings(target), () -> host.menuValid(viewer, id) && !viewer.isSpectator(),
                        (revision, click) -> revision == target.resourceRevision() && target.interact(viewer, viewer.getMainHandItem().isEmpty() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND)));
            }
        }
        return new MenuModuleSession(container, 1, modules, plan);
    }

    private static Supplier<MenuModule.Snapshot<Reading>> readings(ResourceHatchComponent target) {
        return new Supplier<>() {

            private MenuModule.Snapshot<Reading> last;

            @Override
            public MenuModule.Snapshot<Reading> get() {
                long revision = target.resourceRevision();
                if (!target.gaugeAvailable()) {
                    last = null;
                    return new MenuModule.Snapshot<>(revision, new Reading(0, 0, target.id(), "", 0));
                }
                if (last == null || last.revision() != revision || last.value().capacity() != target.tankCapacity(0)) {
                    var snapshot = target.displayContents();
                    var fluid = snapshot.fluid();
                    String resource = "";
                    if (!snapshot.chemical().isEmpty()) {
                        resource = snapshot.chemical().chemical().toString();
                    } else if (snapshot.amount() > 0 && target.spec().supportsContainer()) {
                        resource = BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString();
                    }
                    var reading = new Reading(snapshot.amount(), snapshot.capacity(), target.id(), resource, snapshot.transferLimit(), new FluidValue(fluid));
                    last = new MenuModule.Snapshot<>(revision, reading);
                }
                return last;
            }
        };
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
        BooleanSupplier editable = () -> host.mayConfigure(viewer, id) && settings.canEditAutoIo();
        return AUTO_IO.bind(name, index,
                () -> new MenuModule.Snapshot<>(settings.autoIoRevision(), new Faces(settings.autoIoMask(), editable.getAsBoolean())),
                editable,
                (revision, action) -> settings.setAutoIoEnabled(action.face(), action.enabled(), revision));
    }
}

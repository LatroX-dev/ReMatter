package dev.latrox.rematter.client;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.IndustrialModuleBlock;
import dev.latrox.rematter.content.IndustrialModuleKind;
import dev.latrox.rematter.content.LoadedChunks;
import dev.latrox.rematter.content.MachineBlock;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.network.StructureHintPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextKey;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import org.joml.Vector3f;

/** A bounded chamber preview persists while toggled on and hides immediately when toggled off or satisfied. */
@EventBusSubscriber(modid = ReMatter.MOD_ID, value = Dist.CLIENT)
public final class ClientStructureHints {
    private static final long ACTIVE_PERSIST_TICKS = 24_000L;

    private record WireBox(AABB box, int color, float width) {}
    private record RenderHint(List<WireBox> boxes) {}

    private static final ContextKey<RenderHint> KEY = new ContextKey<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "construction_hint"));
    private static final long BEACON_HIGHLIGHT_TICKS = 200L;
    private static final Overlay overlay = new Overlay();
    private static @org.jspecify.annotations.Nullable Identifier beaconDimension;
    private static net.minecraft.core.@org.jspecify.annotations.Nullable BlockPos beaconPos;
    private static long beaconExpires;

    static final class Overlay {
        private StructureHintPayload hint = StructureHintPayload.EMPTY;
        private long expires;

        void accept(StructureHintPayload value, long now) {
            hint = value.showOverlay() && value.present() ? value : StructureHintPayload.EMPTY;
            expires = now + ACTIVE_PERSIST_TICKS;
        }

        void keepWhileOpen(StructureHintPayload displayed, long now) {
            if (hint == displayed && hint.present()) expires = now + ACTIVE_PERSIST_TICKS;
        }

        boolean visible(Identifier dimension, long now) {
            return hint.present() && hint.dimension().equals(dimension) && now <= expires;
        }
    }

    private ClientStructureHints() {}

    public static void accept(StructureHintPayload value) {
        var current = Minecraft.getInstance().level;
        overlay.accept(value, current == null ? 0L : current.getGameTime());
    }

    public static void highlightBlock(Identifier dimension, net.minecraft.core.BlockPos pos) {
        var current = Minecraft.getInstance().level;
        beaconDimension = dimension;
        beaconPos = pos.immutable();
        beaconExpires = (current == null ? 0L : current.getGameTime()) + BEACON_HIGHLIGHT_TICKS;
    }

    public static void clear() {
        overlay.accept(StructureHintPayload.EMPTY, 0);
        beaconDimension = null;
        beaconPos = null;
        beaconExpires = 0L;
    }

    @SubscribeEvent public static void tick(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        var current = client.level;
        if (current == null) {
            clear();
            return;
        }
        Identifier dim = current.dimension().identifier();
        if (overlay.hint.present() && !overlay.hint.dimension().equals(dim)) {
            overlay.accept(StructureHintPayload.EMPTY, 0);
        }
        if (beaconPos != null && (beaconDimension == null || !beaconDimension.equals(dim) || current.getGameTime() > beaconExpires)) {
            beaconDimension = null;
            beaconPos = null;
            beaconExpires = 0L;
        }
        if (client.player != null && client.player.containerMenu instanceof MachineMenu menu) {
            overlay.keepWhileOpen(menu.structureHint(), current.getGameTime());
        }
    }

    @SubscribeEvent public static void levelUnload(net.neoforged.neoforge.event.level.LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) clear();
    }

    @SubscribeEvent public static void logout(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    public static boolean satisfied(BlockState state, String expected) {
        return switch (expected) {
            case "block.minecraft.air" -> state.isAir();
            case "block.rematter.reactor_casing" -> state.is(ModContent.REACTOR_CASING.get());
            case "block.rematter.reactor_glass" -> state.is(ModContent.REACTOR_GLASS.get())
                    || state.is(ModContent.REACTOR_CASING.get()) || state.is(ModContent.MACHINE_PORT.get());
            case "block.rematter.machine_port" -> state.is(ModContent.MACHINE_PORT.get());
            case "block.rematter.transmutation_reactor_casing" -> state.is(ModContent.TRANSMUTATION_REACTOR_CASING.get());
            case "block.rematter.transmutation_reactor_glass" -> state.is(ModContent.TRANSMUTATION_REACTOR_GLASS.get())
                    || state.is(ModContent.TRANSMUTATION_REACTOR_CASING.get()) || state.is(ModContent.TRANSMUTATION_MACHINE_PORT.get());
            case "block.rematter.transmutation_machine_port" -> state.is(ModContent.TRANSMUTATION_MACHINE_PORT.get());
            case "block.rematter.primal_reactor_casing" -> state.is(ModContent.PRIMAL_REACTOR_CASING.get());
            case "block.rematter.primal_reactor_glass" -> state.is(ModContent.PRIMAL_REACTOR_GLASS.get())
                    || state.is(ModContent.PRIMAL_REACTOR_CASING.get()) || state.is(ModContent.PRIMAL_MACHINE_PORT.get());
            case "block.rematter.primal_machine_port" -> state.is(ModContent.PRIMAL_MACHINE_PORT.get());
            case "block.rematter.energy_matrix_casing" -> state.is(ModContent.ENERGY_MATRIX_CASING.get());
            case "block.rematter.energy_matrix_glass" -> state.is(ModContent.ENERGY_MATRIX_GLASS.get())
                    || state.is(ModContent.ENERGY_MATRIX_CASING.get()) || state.is(ModContent.ENERGY_MATRIX_PORT.get());
            case "block.rematter.energy_matrix_port" -> state.is(ModContent.ENERGY_MATRIX_PORT.get());
            case "block.rematter.energy_reactor_casing" -> state.is(ModContent.ENERGY_REACTOR_CASING.get());
            case "block.rematter.energy_reactor_glass" -> state.is(ModContent.ENERGY_REACTOR_GLASS.get())
                    || state.is(ModContent.ENERGY_REACTOR_CASING.get()) || state.is(ModContent.ENERGY_REACTOR_PORT.get());
            case "block.rematter.energy_reactor_port" -> state.is(ModContent.ENERGY_REACTOR_PORT.get());
            default -> {
                if (state.getBlock() instanceof IndustrialModuleBlock module) {
                    yield ("block.rematter." + module.kind().name().toLowerCase(Locale.ROOT)).equals(expected);
                }
                if (state.getBlock() instanceof dev.latrox.rematter.energy.EnergyMatrixCellBlock cell) {
                    yield ("block.rematter." + cell.tier().id()).equals(expected);
                }
                if (state.getBlock() instanceof dev.latrox.rematter.energy.EnergyMatrixProviderBlock provider) {
                    yield ("block.rematter." + provider.tier().id()).equals(expected);
                }
                if (state.getBlock() instanceof MachineBlock block) {
                    yield ("block.rematter." + block.kind().id()).equals(expected);
                }
                yield false;
            }
        };
    }

    public static int colorFor(String expected, boolean primary) {
        if (primary) return UiPalette.STRUCTURE_HINT;
        return switch (expected) {
            case "block.minecraft.air" -> UiPalette.STRUCTURE_HINT_CLEAR;
            case "block.rematter.reactor_casing", "block.rematter.transmutation_reactor_casing",
                    "block.rematter.primal_reactor_casing", "block.rematter.energy_matrix_casing",
                    "block.rematter.energy_reactor_casing" -> UiPalette.STRUCTURE_HINT_SHELL;
            case "block.rematter.reactor_glass", "block.rematter.transmutation_reactor_glass",
                    "block.rematter.primal_reactor_glass", "block.rematter.energy_matrix_glass",
                    "block.rematter.energy_reactor_glass" -> UiPalette.STRUCTURE_HINT_GLASS;
            case "block.rematter.machine_port", "block.rematter.transmutation_machine_port",
                    "block.rematter.primal_machine_port", "block.rematter.energy_matrix_port",
                    "block.rematter.energy_reactor_port" -> UiPalette.STRUCTURE_HINT_PORT;
            case "block.rematter.mixing_basin" -> UiPalette.moduleAccent(IndustrialModuleKind.MIXING_BASIN);
            case "block.rematter.separation_unit" -> UiPalette.moduleAccent(IndustrialModuleKind.SEPARATION_UNIT);
            case "block.rematter.grinding_unit" -> UiPalette.moduleAccent(IndustrialModuleKind.GRINDING_UNIT);
            case "block.rematter.field_coil" -> UiPalette.moduleAccent(IndustrialModuleKind.FIELD_COIL);
            case "block.rematter.reaction_chamber" -> UiPalette.moduleAccent(IndustrialModuleKind.REACTION_CHAMBER);
            case "block.rematter.particle_emitter" -> UiPalette.moduleAccent(IndustrialModuleKind.PARTICLE_EMITTER);
            case "block.rematter.primal_condenser_core" -> UiPalette.moduleAccent(IndustrialModuleKind.PRIMAL_CONDENSER_CORE);
            case "block.rematter.reactor_fuel_core" -> UiPalette.moduleAccent(IndustrialModuleKind.REACTOR_FUEL_CORE);
            case "block.rematter.reactor_induction_coil" -> UiPalette.moduleAccent(IndustrialModuleKind.REACTOR_INDUCTION_COIL);
            case "block.rematter.energy_matrix_cell", "block.rematter.reinforced_energy_matrix_cell",
                    "block.rematter.resonant_energy_matrix_cell", "block.rematter.primal_energy_matrix_cell" -> UiPalette.EMBER;
            case "block.rematter.energy_matrix_provider", "block.rematter.reinforced_energy_matrix_provider",
                    "block.rematter.resonant_energy_matrix_provider", "block.rematter.primal_energy_matrix_provider" -> UiPalette.PORT_ENERGY_INPUT;
            default -> UiPalette.STRUCTURE_HINT;
        };
    }

    @SubscribeEvent public static void extract(ExtractLevelRenderStateEvent event) {
        var boxes = new ArrayList<WireBox>();
        var hint = overlay.hint;
        if (event.getLevel() instanceof ClientLevel cl) {
            Identifier dim = cl.dimension().identifier();
            long now = cl.getGameTime();
            if (overlay.visible(dim, now)
                    && hint.position().getCenter().distanceToSqr(event.getCamera().position()) < 128 * 128) {
                var cam = event.getCamera().position();
                boolean primaryAssigned = false;
                for (var entry : hint.entries()) {
                    if (LoadedChunks.contains(cl, entry.position()) && satisfied(cl.getBlockState(entry.position()), entry.expected())) {
                        continue;
                    }
                    boolean primary = !primaryAssigned;
                    primaryAssigned = true;
                    int color = colorFor(entry.expected(), primary);
                    float width = primary ? 2.5F : (entry.expected().endsWith("_casing") || entry.expected().endsWith("_glass")) ? 1.5F : 2.0F;
                    boxes.add(new WireBox(new AABB(entry.position()).inflate(primary ? 0.008 : -0.02)
                            .move(-cam.x, -cam.y, -cam.z), color, width));
                    if ("up".equals(entry.orientation()) || "down".equals(entry.orientation())) {
                        double y0 = "up".equals(entry.orientation()) ? 0.02 : 0.86;
                        double y1 = "up".equals(entry.orientation()) ? 0.14 : 0.98;
                        var p = entry.position();
                        boxes.add(new WireBox(new AABB(p.getX() + 0.15, p.getY() + y0, p.getZ() + 0.15,
                                p.getX() + 0.85, p.getY() + y1, p.getZ() + 0.85).move(-cam.x, -cam.y, -cam.z), color, 2.0F));
                    }
                }
                if (!boxes.isEmpty() && hint.hasBounds()) {
                    var min = hint.minBounds();
                    var max = hint.maxBounds();
                    boxes.addFirst(new WireBox(new AABB(min.getX(), min.getY(), min.getZ(),
                            max.getX() + 1, max.getY() + 1, max.getZ() + 1).inflate(0.015)
                            .move(-cam.x, -cam.y, -cam.z), UiPalette.STRUCTURE_BOUNDS, 1.5F));
                }
            }
            if (beaconPos != null && beaconDimension != null && dim.equals(beaconDimension) && now <= beaconExpires) {
                var cam = event.getCamera().position();
                double pulse = 0.02 + 0.03 * Math.abs(Math.sin((now % 20L) * Math.PI / 10.0));
                boxes.add(new WireBox(new AABB(beaconPos).inflate(pulse).move(-cam.x, -cam.y, -cam.z), UiPalette.AMBER, 3.0F));
                boxes.add(new WireBox(new AABB(beaconPos).inflate(pulse + 0.06).move(-cam.x, -cam.y, -cam.z), UiPalette.ACCENT_BRIGHT, 2.0F));
            }
        }
        event.getRenderState().setRenderData(KEY, new RenderHint(List.copyOf(boxes)));
    }

    @SubscribeEvent public static void submit(SubmitCustomGeometryEvent event) {
        var extracted = event.getLevelRenderState().getRenderData(KEY);
        if (extracted == null || extracted.boxes().isEmpty()) return;
        event.getSubmitNodeCollector().submitCustomGeometry(event.getPoseStack(), RenderTypes.lines(), (pose, vertices) -> {
            for (var wire : extracted.boxes()) {
                var box = wire.box();
                for (int axis = 0; axis < 3; axis++) {
                    for (int first = 0; first < 2; first++) {
                        for (int second = 0; second < 2; second++) {
                            float[] a = {(float) box.minX, (float) box.minY, (float) box.minZ};
                            float[] b = {(float) box.minX, (float) box.minY, (float) box.minZ};
                            float[] high = {(float) box.maxX, (float) box.maxY, (float) box.maxZ};
                            int u = (axis + 1) % 3, v = (axis + 2) % 3;
                            if (first == 1) a[u] = b[u] = high[u];
                            if (second == 1) a[v] = b[v] = high[v];
                            b[axis] = high[axis];
                            var normal = new Vector3f(b[0] - a[0], b[1] - a[1], b[2] - a[2]).normalize();
                            vertices.addVertex(pose, a[0], a[1], a[2]).setColor(wire.color()).setNormal(pose, normal).setLineWidth(wire.width());
                            vertices.addVertex(pose, b[0], b[1], b[2]).setColor(wire.color()).setNormal(pose, normal).setLineWidth(wire.width());
                        }
                    }
                }
            }
        });
    }
}

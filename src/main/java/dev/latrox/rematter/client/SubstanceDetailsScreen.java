package dev.latrox.rematter.client;

import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import dev.latrox.rematter.network.ClientChemistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.inventory.AbstractContainerMenu;

/** A scrollable read-only layer: opening it does not close its machine or send a server action. */
public final class SubstanceDetailsScreen extends SubstanceScreenLayer {
    private static final int LINE = 11;
    private static final int ICON_ROW_H = 18;

    private record EntryRow(
            boolean interactive,
            boolean fluid,
            boolean allowRouteJump,
            String resourceId,
            List<String> variants,
            List<FormattedCharSequence> lines,
            int color,
            int height) {
        static EntryRow text(FormattedCharSequence line, int color) {
            return new EntryRow(false, false, false, "", List.of(), List.of(line), color, LINE);
        }
        static EntryRow resource(boolean fluid, boolean allowRouteJump, String id, List<String> variants,
                                 List<FormattedCharSequence> lines, int color) {
            int h = Math.max(ICON_ROW_H, lines.size() * LINE + 4);
            return new EntryRow(true, fluid, allowRouteJump, id, variants, lines, color, h);
        }
    }

    private record ResourceHit(int x, int y, int w, int h, boolean fluid, boolean allowRouteJump, String id, List<String> variants) {}

    private final SubstanceDetails.Hover substance;
    private final AbstractContainerMenu menu;
    private final int accent;
    private final ScrollModel scroll = new ScrollModel(12);
    private final ScrollBar bar = new ScrollBar(scroll);
    private final List<ResourceHit> resourceHits = new ArrayList<>();
    private List<EntryRow> rows = List.of();
    private Object catalogue, language;
    private int left, top, panelWidth, panelHeight, textTop, contentBottom;
    private DarkButton recipes, uses;

    public SubstanceDetailsScreen(SubstanceDetails.Hover substance, AbstractContainerMenu menu, int accent) {
        super(SubstanceDetails.tr("title")); this.substance = substance; this.menu = menu; this.accent = accent;
    }

    @Override protected void init() {
        rememberLayout();
        panelWidth = Math.min(340, width - 12); panelHeight = Math.min(256, height - 12);
        left = (width - panelWidth) / 2; top = (height - panelHeight) / 2;
        textTop = top + 45; contentBottom = top + panelHeight - 30;
        recipes = addRenderableWidget(DarkButton.icon(UiIcon.RECIPE, SubstanceDetails.tr("recipes"), SubstanceDetails.tr("recipes_hint"),
                left + 8, top + panelHeight - 25, 20, 18, button -> SubstanceDetails.recipes(substance)));
        uses = addRenderableWidget(DarkButton.icon(UiIcon.DERIVE, SubstanceDetails.tr("uses"), SubstanceDetails.tr("uses_hint"),
                left + 32, top + panelHeight - 25, 20, 18, button -> SubstanceDetails.uses(substance)));
        var routeBtn = addRenderableWidget(DarkButton.icon(UiIcon.LOCATE, SubstanceDetails.tr("route"), SubstanceDetails.tr("route_hint"),
                left + 56, top + panelHeight - 25, 20, 18, button -> ClientRouteContext.open(
                        menu instanceof MachineMenu mm ? mm : null,
                        TargetKind.SUBSTANCE,
                        substance.key().id().toString(),
                        substance.key().phase().name().toLowerCase(Locale.ROOT),
                        1)));
        routeBtn.active = !dev.latrox.rematter.chemistry.ReservedSubstances.reserved(substance.key());
        addRenderableWidget(DarkButton.icon(UiIcon.BACK, SubstanceDetails.tr("back"), SubstanceDetails.tr("back_hint"),
                left + panelWidth - 28, top + panelHeight - 25, 20, 18, button -> onClose()));
        for (var button : List.of(recipes, uses, routeBtn)) button.setAccent(accent);
        bar.setBounds(left + panelWidth - 13, textTop, 5, Math.max(20, contentBottom - textTop));
        rebuild();
    }

    private void rebuild() {
        catalogue = ClientChemistry.current(); language = net.minecraft.locale.Language.getInstance();
        int wrapW = Math.max(80, panelWidth - 32);
        int iconWrapW = Math.max(64, panelWidth - 52);
        List<EntryRow> out = new ArrayList<>();
        for (Component line : SubstanceDetails.informationBase(substance)) {
            for (var seq : font.split(line, wrapW)) out.add(EntryRow.text(seq, UiPalette.TEXT));
        }
        var sources = SubstanceDetails.topSources(substance);
        if (!sources.isEmpty()) {
            for (var seq : font.split(SubstanceDetails.tr("top_sources"), wrapW)) out.add(EntryRow.text(seq, UiPalette.ACCENT));
            for (var source : sources) {
                var split = font.split(SynthesisRouteScreen.formatSourceOption(source), iconWrapW);
                if (split.isEmpty()) continue;
                switch (source.type()) {
                    case DECOMPOSE_ITEM -> out.add(EntryRow.resource(false, true, source.id(), source.variantIds(), split,
                            source.inInventory() ? UiPalette.PORT_ENERGY_INPUT : UiPalette.TEXT));
                    case DECOMPOSE_FLUID -> out.add(EntryRow.resource(true, true, source.id(), List.of(), split, UiPalette.LIQUID));
                    case ENVIRONMENT -> out.add(EntryRow.resource(false, false, machineItemId(MachineKind.ATMOSPHERIC_COLLECTOR),
                            List.of(), split, UiPalette.VIOLET));
                    case PROCESS -> out.add(EntryRow.resource(false, false,
                            machineItemId(source.minField() > 0 ? MachineKind.INDUSTRIAL_REACTOR : MachineKind.REACTOR),
                            List.of(), split, UiPalette.VIOLET));
                    case PRIMAL -> out.add(EntryRow.resource(false, false, machineItemId(MachineKind.PRIMAL_CONVERTER),
                            List.of(), split, UiPalette.PRIMAL_LIGHT));
                }
            }
        }
        for (var seq : font.split(SubstanceDetails.tr("read_only"), wrapW)) out.add(EntryRow.text(seq, UiPalette.MUTED));
        rows = List.copyOf(out);
        scroll.setVisibleRows(tailVisibleRows(rows, Math.max(LINE, contentBottom - textTop)));
        scroll.setSize(rows.size());
    }

    private static String machineItemId(MachineKind kind) {
        return BuiltInRegistries.ITEM.getKey(ModContent.MACHINES.get(kind).get().asItem()).toString();
    }

    private static int tailVisibleRows(List<EntryRow> list, int viewportHeight) {
        int used = 0, count = 0;
        for (int i = list.size() - 1; i >= 0; i--) {
            int h = list.get(i).height();
            if (count > 0 && used + h > viewportHeight) break;
            used += h;
            count++;
        }
        return Math.max(1, count);
    }

    @Override public void tick() {
        if (minecraft.player == null || minecraft.player.containerMenu != menu) { onClose(); return; }
        if (catalogue != ClientChemistry.current() || language != net.minecraft.locale.Language.getInstance()) rebuild();
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        recipes.active = uses.active = SubstanceDetails.viewerAvailable();
        ScreenChrome.panel(graphics, left, top, panelWidth, panelHeight);
        ScreenChrome.icon(graphics, UiIcon.INFO, left + 6, top + 1, accent);
        ScreenChrome.text(graphics, font, title.getString(), left + 24, top + 5, panelWidth - 32, UiPalette.TEXT);
        graphics.fill(left + 8, top + 17, left + panelWidth - 8, top + 18, UiPalette.BORDER);
        SubstanceIcon.draw(graphics, left + 8, top + 23, substance.key());
        ScreenChrome.text(graphics, font, SubstanceNames.labelled(substance.key()).getString(), left + 30, top + 27, panelWidth - 38, UiPalette.TEXT);

        resourceHits.clear();
        int rowX = left + 8;
        int rowW = panelWidth - 24;
        int y = textTop;
        int drawn = 0;
        for (int i = scroll.offset(); i < rows.size(); i++) {
            EntryRow row = rows.get(i);
            if (drawn > 0 && y + row.height() > contentBottom) break;
            if (row.interactive()) {
                boolean hovered = mouseX >= rowX && mouseX < rowX + rowW && mouseY >= y && mouseY < y + row.height();
                if (hovered) {
                    graphics.fill(rowX, y, rowX + rowW, y + row.height(), UiPalette.SURFACE_ACTIVE);
                    graphics.fill(rowX, y, rowX + 2, y + row.height(), accent);
                }
                int iconY = y + Math.max(1, (row.height() - 16) / 2);
                ClientRouteContext.drawResourceIcon(graphics, row.fluid(), row.resourceId(), rowX + 3, iconY, row.color());
                int textStart = y + Math.max(2, (row.height() - row.lines().size() * LINE) / 2 + 1);
                for (int li = 0; li < row.lines().size(); li++) {
                    graphics.text(font, row.lines().get(li), rowX + 22, textStart + li * LINE, row.color(), false);
                }
                resourceHits.add(new ResourceHit(rowX, y, rowW, row.height(), row.fluid(), row.allowRouteJump(), row.resourceId(), row.variants()));
            } else {
                graphics.text(font, row.lines().getFirst(), left + 9, y + 1, row.color(), false);
            }
            y += row.height();
            drawn++;
        }
        if (scroll.scrollable()) bar.extractRenderState(graphics);
        if (!SubstanceDetails.viewerAvailable()) ScreenChrome.text(graphics, font, SubstanceDetails.tr("no_viewer").getString(),
                left + 82, top + panelHeight - 20, panelWidth - 116, UiPalette.MUTED);
        super.extractRenderState(graphics, mouseX, mouseY, partial);
        if (substanceAt(mouseX, mouseY).isPresent()) {
            graphics.setComponentTooltipForNextFrame(font, SubstanceDetails.tooltip(substance, false), mouseX, mouseY);
            return;
        }
        var res = resourceHitAt(mouseX, mouseY);
        if (res.isPresent()) {
            var h = res.get();
            ClientRouteContext.renderResourceTooltip(minecraft, font, graphics, h.fluid(), h.id(), h.variants(), true, h.allowRouteJump(), mouseX, mouseY);
        }
    }

    private Optional<ResourceHit> resourceHitAt(double x, double y) {
        for (var hit : resourceHits) {
            if (x >= hit.x() && x < hit.x() + hit.w() && y >= hit.y() && y < hit.y() + hit.h()) return Optional.of(hit);
        }
        return Optional.empty();
    }

    @Override public Optional<SubstanceDetails.Hover> substanceAt(double x, double y) {
        return x >= left + 8 && x < left + panelWidth - 8 && y >= top + 22 && y < top + 41 ? Optional.of(substance) : Optional.empty();
    }

    @Override public Optional<ResourceHover> resourceAt(double x, double y) {
        return resourceHitAt(x, y).map(h -> new ResourceHover(h.fluid(), h.id()));
    }

    @Override public Rect2i substancePanelBounds() { return new Rect2i(left, top, panelWidth, panelHeight); }
    @Override public int substanceAccent() { return accent; }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) { scroll.wheel(dy); return true; }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (bar.mouseClicked(event.x(), event.y(), event.button())) return true;
        var res = resourceHitAt(event.x(), event.y());
        if (res.isPresent()) {
            var h = res.get();
            if (event.button() == 0) {
                if (ClientRouteContext.openViewerForResource(h.fluid(), h.id(), false)) return true;
            } else if (event.button() == 1) {
                if (ClientRouteContext.openViewerForResource(h.fluid(), h.id(), true)) return true;
            } else if (event.button() == 2 && h.allowRouteJump()) {
                ClientRouteContext.open(menu instanceof MachineMenu mm ? mm : null,
                        h.fluid() ? TargetKind.SYNTHESIS_FLUID : TargetKind.SYNTHESIS_ITEM, h.id(), "", 1);
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return bar.mouseDragged(event.x(), event.y()) || super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) { return bar.mouseReleased() | super.mouseReleased(event); }
    @Override public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        switch (key) {
            case 265 -> scroll.scroll(-1);
            case 264 -> scroll.scroll(1);
            case 266 -> scroll.scroll(-scroll.visibleRows());
            case 267 -> scroll.scroll(scroll.visibleRows());
            case 268 -> scroll.setOffset(0);
            case 269 -> scroll.setOffset(scroll.maxOffset());
            default -> { return super.keyPressed(event); }
        }
        return true;
    }
}

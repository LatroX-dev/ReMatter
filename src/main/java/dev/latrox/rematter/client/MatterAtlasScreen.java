package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.MatterAtlasData;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import dev.latrox.rematter.network.ClientChemistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * Interactive Periodic & Matter Atlas overlay displaying all real elements, exotic elements,
 * compounds, mixtures, research completion, live network stock, and a clickable upstream/downstream reaction graph.
 */
public final class MatterAtlasScreen extends SubstanceScreenLayer {
    public enum Tab { PERIODIC, COMPOUNDS, MIXTURES }

    private record TileHit(int x, int y, int w, int h, MatterAtlasData.SubstanceEntry entry) {}
    private record LinkHit(int x, int y, int w, int h, SubstanceId id) {}

    private static final int COLS = 18;
    private static final int LIST_ROWS = 8;

    private final @Nullable MachineMenu menu;
    private final int accent;
    private Tab tab = Tab.PERIODIC;
    private String query = "";
    private @Nullable SubstanceId selectedId;
    private @Nullable Phase selectedPhase;
    private EditBox search;
    private DarkButton periodicBtn, compoundsBtn, mixturesBtn, detailsBtn, routeBtn;
    private final ScrollModel listScroll = new ScrollModel(LIST_ROWS);
    private final ScrollBar listBar = new ScrollBar(listScroll);
    private MatterAtlasData.Snapshot atlas = MatterAtlasData.build(ClientChemistry.current(), ClientResearchState::knownSubstance);
    private List<MatterAtlasData.SubstanceEntry> filteredList = List.of();
    private final List<TileHit> tileHits = new ArrayList<>();
    private final List<LinkHit> linkHits = new ArrayList<>();
    private final List<PhaseHit> phaseHits = new ArrayList<>();
    private Map<SubstanceKey, Long> liveStockByPhase = Map.of();
    private boolean stockReadable;
    private boolean stockComplete;
    private Object lastCatalogue;
    private int left, top, panelW, panelH, mainW, detailX, detailW, searchX, searchW;

    private record PhaseHit(int x, int y, int w, int h, Phase phase) {}

    public MatterAtlasScreen(@Nullable MachineMenu menu, int accent) {
        super(Component.translatable("screen.rematter.atlas.title"));
        this.menu = menu;
        this.accent = accent;
    }

    @Override
    protected void init() {
        rememberLayout();
        panelW = Math.min(436, Math.max(296, width - 12));
        panelH = Math.min(254, Math.max(200, height - 12));
        left = Math.max(2, (width - panelW) / 2);
        top = Math.max(2, (height - panelH) / 2);
        detailW = Math.min(138, Math.max(98, panelW / 3));
        mainW = Math.max(150, panelW - detailW - 20);
        detailX = left + 8 + mainW + 4;

        boolean compact = mainW < 230;
        int pW = compact ? 52 : 68;
        int cW = compact ? 56 : 74;
        int mW = compact ? 50 : 64;
        periodicBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.MATTER,
                Component.translatable("screen.rematter.atlas.tab.periodic"),
                Component.translatable("screen.rematter.atlas.tab.periodic_hint"),
                left + 8, top + 20, pW, 16, b -> switchTab(Tab.PERIODIC)));
        compoundsBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.CHEMICAL,
                Component.translatable("screen.rematter.atlas.tab.compounds"),
                Component.translatable("screen.rematter.atlas.tab.compounds_hint"),
                left + 8 + pW + 3, top + 20, cW, 16, b -> switchTab(Tab.COMPOUNDS)));
        mixturesBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.FAMILIES,
                Component.translatable("screen.rematter.atlas.tab.mixtures"),
                Component.translatable("screen.rematter.atlas.tab.mixtures_hint"),
                left + 8 + pW + cW + 6, top + 20, mW, 16, b -> switchTab(Tab.MIXTURES)));
        for (var btn : List.of(periodicBtn, compoundsBtn, mixturesBtn)) btn.setAccent(accent);

        searchX = left + 8 + pW + cW + mW + 10;
        searchW = Math.max(0, detailX - searchX - 4);
        search = addRenderableWidget(new EditBox(font, searchX + 2, top + 23, Math.max(16, searchW - 4), 11,
                Component.translatable("screen.rematter.search")));
        search.setBordered(false);
        search.setTextColor(UiPalette.TEXT);
        search.setMaxLength(64);
        search.setValue(query);
        search.visible = search.active = searchW >= 28;
        search.setResponder(v -> {
            query = v;
            listScroll.setOffset(0);
            rebuildFiltered();
        });

        int btnY = top + panelH - 24;
        int halfBtnW = Math.max(40, (detailW - 12) / 2);
        detailsBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.INFO,
                Component.translatable("screen.rematter.atlas.details"),
                Component.translatable("screen.rematter.atlas.details_hint"),
                detailX + 4, btnY, halfBtnW, 16, b -> openSelectedDetails()));
        routeBtn = addRenderableWidget(DarkButton.labelIcon(UiIcon.LOCATE,
                Component.translatable("screen.rematter.atlas.route"),
                Component.translatable("screen.rematter.atlas.route_hint"),
                detailX + 8 + halfBtnW, btnY, detailW - 12 - halfBtnW, 16, b -> openSelectedRoute()));
        detailsBtn.setAccent(accent);
        routeBtn.setAccent(accent);

        addRenderableWidget(DarkButton.icon(UiIcon.BACK,
                Component.translatable("screen.rematter.substance.back"),
                Component.translatable("screen.rematter.substance.back_hint"),
                left + panelW - 24, top + 3, 16, 16, b -> onClose()));

        listBar.setBounds(left + 8 + mainW - 6, top + 42, 5, panelH - 52);
        rebuildAtlas();
    }

    private void switchTab(Tab next) {
        tab = next;
        listScroll.setOffset(0);
        rebuildFiltered();
    }

    private long lastResearchRev = -1L;

    private void rebuildAtlas() {
        ChemistryRegistry reg = ClientChemistry.current();
        lastCatalogue = reg;
        lastResearchRev = ClientResearchState.revision();
        boolean researchOn = ClientResearchState.enabled();
        atlas = MatterAtlasData.build(reg, key -> !researchOn || ClientResearchState.knownSubstance(key));
        rebuildLiveStock();
        if (selectedId == null || !MatterAtlasData.allIds(atlas).contains(selectedId)) {
            if (!atlas.periodicElements().isEmpty()) {
                selectedId = atlas.periodicElements().getFirst().definition().id();
            } else if (!atlas.compounds().isEmpty()) {
                selectedId = atlas.compounds().getFirst().definition().id();
            }
        }
        rebuildFiltered();
    }

    private void rebuildLiveStock() {
        if (menu == null || !menu.stock().readable()) {
            liveStockByPhase = Map.of();
            stockReadable = false;
            stockComplete = false;
            return;
        }
        stockReadable = true;
        stockComplete = menu.stock().complete();
        Map<SubstanceKey, Long> map = new HashMap<>();
        for (var entry : menu.stock().entries()) {
            try {
                SubstanceId id = SubstanceId.parse(entry.id());
                Phase phase = Phase.valueOf(entry.phase().toUpperCase(Locale.ROOT));
                map.put(new SubstanceKey(id, phase), entry.amount());
            } catch (IllegalArgumentException ignored) {}
        }
        liveStockByPhase = map;
    }

    private Phase defaultPhaseFor(MatterAtlasData.SubstanceEntry entry) {
        var def = entry.definition();
        Phase bestStocked = null;
        long bestAmt = 0L;
        for (Phase p : List.of(Phase.SOLID, Phase.GAS, Phase.LIQUID)) {
            if (!def.phases().contains(p)) continue;
            long amt = liveStockByPhase.getOrDefault(new SubstanceKey(def.id(), p), 0L);
            if (amt > bestAmt) {
                bestAmt = amt;
                bestStocked = p;
            }
        }
        if (bestStocked != null) return bestStocked;
        if (def.phases().contains(Phase.SOLID)) return Phase.SOLID;
        if (def.phases().contains(Phase.GAS) && def.phases().contains(Phase.LIQUID)) {
            // Prefer ambient phase: cryogenic/elemental gases default to GAS, ordinary liquids default to LIQUID.
            return switch (def.id().path()) {
                case "water", "ethanol", "nitric_acid", "crude_hydrocarbon", "mineral_slurry", "saline_brine", "magmatic_filtrate" -> Phase.LIQUID;
                default -> Phase.GAS;
            };
        }
        return entry.primaryPhase();
    }

    private SubstanceKey activeKeyFor(MatterAtlasData.SubstanceEntry entry) {
        var def = entry.definition();
        if (selectedId != null && selectedId.equals(def.id()) && selectedPhase != null && def.phases().contains(selectedPhase)) {
            return new SubstanceKey(def.id(), selectedPhase);
        }
        return new SubstanceKey(def.id(), defaultPhaseFor(entry));
    }

    private void selectSubstance(SubstanceId id) {
        selectedId = id;
        var sel = findSelected();
        selectedPhase = sel == null ? null : defaultPhaseFor(sel);
        updateButtons();
    }

    /** Returns exact stock for a key, or -1 if the stock list is unavailable/truncated and the key was not synced. */
    private long exactStockOrUnknown(SubstanceKey key) {
        if (!stockReadable) return -1L;
        Long v = liveStockByPhase.get(key);
        if (v != null) return v;
        return stockComplete ? 0L : -1L;
    }

    /** Returns total observed stock across supported phases, or -1 if unavailable/truncated with none present. */
    private long observedTotalStock(MatterAtlasData.SubstanceEntry entry) {
        if (!stockReadable) return -1L;
        long sum = 0L;
        boolean anySeen = false;
        for (Phase p : entry.definition().phases()) {
            Long v = liveStockByPhase.get(new SubstanceKey(entry.definition().id(), p));
            if (v != null) {
                sum = Long.MAX_VALUE - sum < v ? Long.MAX_VALUE : sum + v;
                anySeen = true;
            }
        }
        if (anySeen) return sum;
        return stockComplete ? 0L : -1L;
    }

    private void rebuildFiltered() {
        List<MatterAtlasData.SubstanceEntry> base = switch (tab) {
            case PERIODIC -> atlas.periodicElements();
            case COMPOUNDS -> atlas.compounds();
            case MIXTURES -> atlas.mixtures();
        };
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            filteredList = base;
        } else {
            filteredList = base.stream().filter(e -> matchesQuery(e, q)).toList();
        }
        listScroll.setSize(filteredList.size());
        updateButtons();
    }

    private boolean matchesQuery(MatterAtlasData.SubstanceEntry e, String q) {
        if (q.isEmpty()) return true;
        String id = e.definition().id().path().toLowerCase(Locale.ROOT);
        String sym = e.definition().symbol().toLowerCase(Locale.ROOT);
        String name = Component.translatableWithFallback(e.definition().translationKey(), id).getString().toLowerCase(Locale.ROOT);
        return id.contains(q) || sym.contains(q) || name.contains(q);
    }

    private MatterAtlasData.@Nullable SubstanceEntry findSelected() {
        if (selectedId == null) return null;
        for (var list : List.of(atlas.periodicElements(), atlas.exoticElements(), atlas.compounds(), atlas.mixtures())) {
            for (var entry : list) {
                if (entry.definition().id().equals(selectedId)) return entry;
            }
        }
        return null;
    }

    private void updateButtons() {
        if (periodicBtn == null) return;
        periodicBtn.setSelected(tab == Tab.PERIODIC);
        compoundsBtn.setSelected(tab == Tab.COMPOUNDS);
        mixturesBtn.setSelected(tab == Tab.MIXTURES);
        var sel = findSelected();
        boolean hasSel = sel != null;
        detailsBtn.active = hasSel && menu != null;
        routeBtn.active = hasSel && !ReservedSubstances.reserved(sel.definition().id());
    }

    private void openSelectedDetails() {
        var sel = findSelected();
        if (sel == null || menu == null) return;
        SubstanceKey key = activeKeyFor(sel);
        long stock = exactStockOrUnknown(key);
        var hover = stock >= 0L ? new SubstanceDetails.Hover(key, stock) : SubstanceDetails.Hover.unknownAmount(key);
        minecraft.pushGuiLayer(new SubstanceDetailsScreen(hover, menu, accent));
    }

    private void openSelectedRoute() {
        var sel = findSelected();
        if (sel == null || ReservedSubstances.reserved(sel.definition().id())) return;
        SubstanceKey key = activeKeyFor(sel);
        ClientRouteContext.open(menu, TargetKind.SUBSTANCE, key.id().toString(),
                key.phase().name().toLowerCase(Locale.ROOT), 1);
    }

    @Override
    public boolean isPauseScreen() {
        return menu == null;
    }

    @Override
    public void tick() {
        if (menu != null && (minecraft.player == null || minecraft.player.containerMenu != menu)) {
            onClose();
            return;
        }
        if (lastCatalogue != ClientChemistry.current() || lastResearchRev != ClientResearchState.revision()) {
            rebuildAtlas();
        } else {
            rebuildLiveStock();
        }
        updateButtons();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, UiPalette.BADGE_BACKGROUND);
        ScreenChrome.panel(g, left, top, panelW, panelH);
        g.fill(left + 1, top + 1, left + panelW - 1, top + 3, accent);

        String header = title.getString() + " (" + atlas.knownCount() + "/" + atlas.totalCount()
                + " • " + atlas.completionPercent() + "%)";
        ScreenChrome.text(g, font, header, left + 8, top + 6, panelW - 40, UiPalette.TEXT);

        // Search recess
        if (searchW >= 28) {
            ScreenChrome.inset(g, searchX, top + 20, searchW, 16);
        }

        // Main left content box
        ScreenChrome.inset(g, left + 8, top + 40, mainW, panelH - 48);
        // Right detail & reaction graph box
        ScreenChrome.inset(g, detailX, top + 20, detailW, panelH - 28);

        tileHits.clear();
        linkHits.clear();
        phaseHits.clear();
        if (tab == Tab.PERIODIC) {
            renderPeriodicGrid(g, mouseX, mouseY);
        } else {
            renderSubstanceList(g, mouseX, mouseY);
        }
        renderDetailPanel(g, mouseX, mouseY);

        super.extractRenderState(g, mouseX, mouseY, partialTick);

        for (var hit : tileHits) {
            if (mouseX >= hit.x && mouseX < hit.x + hit.w && mouseY >= hit.y && mouseY < hit.y + hit.h) {
                var def = hit.entry.definition();
                String name = Component.translatableWithFallback(def.translationKey(), def.id().path()).getString();
                List<Component> tip = new ArrayList<>();
                tip.add(Component.literal(name + (def.symbol().isEmpty() ? "" : " (" + def.symbol() + ")")));
                if (hit.entry.periodic() != null) {
                    tip.add(Component.translatable("screen.rematter.atlas.atomic_number", hit.entry.periodic().atomicNumber()));
                } else if (hit.entry.exotic()) {
                    tip.add(Component.translatable("screen.rematter.atlas.exotic_element"));
                }
                for (Phase p : List.of(Phase.SOLID, Phase.LIQUID, Phase.GAS)) {
                    if (!def.phases().contains(p)) continue;
                    long st = exactStockOrUnknown(new SubstanceKey(def.id(), p));
                    if (st > 0L) {
                        tip.add(Component.translatable("screen.rematter.atlas.in_stock",
                                SubstanceNames.phase(p).getString() + " " + Quantities.compact(st)));
                    }
                }
                tip.add(Component.translatable(hit.entry.known()
                        ? "screen.rematter.atlas.status_known"
                        : "screen.rematter.atlas.status_unknown"));
                g.setComponentTooltipForNextFrame(font, tip, mouseX, mouseY);
                break;
            }
        }
    }

    private void renderPeriodicGrid(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int areaX = left + 10;
        int areaY = top + 44;
        int availW = mainW - 4;
        int tileW = Math.max(8, availW / COLS);
        int tileH = Math.min(16, Math.max(12, (panelH - 84) / 9));
        String q = query.trim().toLowerCase(Locale.ROOT);

        for (var entry : atlas.periodicElements()) {
            var cell = entry.periodic();
            if (cell == null) continue;
            int tx = areaX + cell.col() * tileW;
            if (tx + Math.max(7, tileW - 1) > left + 8 + mainW - 2) continue;
            int ty = areaY + cell.row() * (tileH + 1) + (cell.row() >= 7 ? 4 : 0);
            drawElementTile(g, tx, ty, Math.max(7, tileW - 1), tileH, entry, matchesQuery(entry, q), mouseX, mouseY);
        }

        // Exotic Elements strip along the bottom of the Periodic tab
        int exoticLabelY = areaY + 8 * (tileH + 1) + 10;
        if (exoticLabelY + 26 <= top + panelH - 10) {
            ScreenChrome.text(g, font, Component.translatable("screen.rematter.atlas.exotic_header").getString(),
                    areaX, exoticLabelY, availW, UiPalette.PRIMAL_LIGHT);
            int exY = exoticLabelY + 11;
            int exTileW = Math.max(18, Math.min(30, availW / Math.max(1, atlas.exoticElements().size())));
            int exX = areaX;
            for (var entry : atlas.exoticElements()) {
                if (exX + exTileW - 2 > areaX + availW) break;
                drawElementTile(g, exX, exY, exTileW - 2, tileH, entry, matchesQuery(entry, q), mouseX, mouseY);
                exX += exTileW;
            }
        }
    }

    private void drawElementTile(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                 MatterAtlasData.SubstanceEntry entry, boolean matches, int mx, int my) {
        boolean sel = entry.definition().id().equals(selectedId);
        boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
        int bg = sel ? UiPalette.SURFACE_ACTIVE : hover ? UiPalette.HIGHLIGHT : entry.known() ? UiPalette.PANEL : UiPalette.RECESS;
        int border = sel ? accent : entry.exotic() ? UiPalette.PRIMAL_LIGHT : entry.known() ? UiPalette.BORDER : UiPalette.SEAM;
        g.fill(x, y, x + w, y + h, border);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, bg);

        String rawSym = entry.definition().symbol().isEmpty()
                ? entry.definition().id().path().substring(0, Math.min(2, entry.definition().id().path().length()))
                : entry.definition().symbol();
        // Strip diatomic subscript 2 on tiny periodic tiles so "O", "H", "N", "Cl" stay razor-sharp
        String sym = rawSym.replace("₂", "");
        int textColor = !matches ? UiPalette.DISABLED : entry.known() ? UiPalette.TEXT : UiPalette.MUTED;
        ScreenChrome.text(g, font, sym, x + 1, y + Math.max(2, (h - 8) / 2), Math.max(6, w - 2), textColor);

        if (observedTotalStock(entry) > 0L) {
            g.fill(x + w - 3, y + 2, x + w - 1, y + 4, UiPalette.PORT_ENERGY_INPUT);
        }
        tileHits.add(new TileHit(x, y, w, h, entry));
    }

    private void renderSubstanceList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int listX = left + 12;
        int listY = top + 44;
        int rowW = mainW - 14;
        int rowH = 22;
        listBar.extractRenderState(g);

        if (filteredList.isEmpty()) {
            ScreenChrome.text(g, font, Component.translatable("screen.rematter.atlas.empty").getString(),
                    listX + 4, listY + 6, rowW - 8, UiPalette.MUTED);
            return;
        }
        for (int i = 0; i < LIST_ROWS; i++) {
            int idx = listScroll.offset() + i;
            if (idx >= filteredList.size()) break;
            var entry = filteredList.get(idx);
            int ry = listY + i * (rowH + 2);
            boolean sel = entry.definition().id().equals(selectedId);
            boolean hover = mouseX >= listX && mouseX < listX + rowW && mouseY >= ry && mouseY < ry + rowH;
            g.fill(listX, ry, listX + rowW, ry + rowH, sel ? accent : UiPalette.BORDER);
            g.fill(listX + 1, ry + 1, listX + rowW - 1, ry + rowH - 1, sel ? UiPalette.SURFACE_ACTIVE : hover ? UiPalette.HIGHLIGHT : UiPalette.PANEL);

            SubstanceKey activeKey = activeKeyFor(entry);
            SubstanceIcon.draw(g, listX + 3, ry + 3, activeKey);
            var def = entry.definition();
            String name = Component.translatableWithFallback(def.translationKey(), def.id().path()).getString();
            ScreenChrome.text(g, font, name, listX + 22, ry + 3, rowW - 76, entry.known() ? UiPalette.TEXT : UiPalette.MUTED);
            String sub = (def.symbol().isEmpty() ? def.kind().name().toLowerCase(Locale.ROOT) : def.symbol())
                    + " • " + phaseSummary(def);
            ScreenChrome.text(g, font, sub, listX + 22, ry + 12, rowW - 76, UiPalette.MUTED);

            long stock = observedTotalStock(entry);
            if (stock > 0L) {
                String st = Quantities.compact(stock);
                ScreenChrome.text(g, font, st, listX + rowW - 50, ry + 7, 46, UiPalette.PORT_ENERGY_INPUT);
            }
            tileHits.add(new TileHit(listX, ry, rowW, rowH, entry));
        }
    }

    private void renderDetailPanel(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        var sel = findSelected();
        int dx = detailX + 5;
        int dw = detailW - 10;
        int dy = top + 25;
        if (sel == null) {
            ScreenChrome.text(g, font, Component.translatable("screen.rematter.atlas.select_hint").getString(),
                    dx, dy, dw, UiPalette.MUTED);
            return;
        }
        var def = sel.definition();
        SubstanceKey activeKey = activeKeyFor(sel);
        SubstanceIcon.draw(g, dx, dy, activeKey);
        String name = Component.translatableWithFallback(def.translationKey(), def.id().path()).getString();
        ScreenChrome.text(g, font, name, dx + 20, dy + 1, dw - 20, UiPalette.TEXT);
        String badge = def.symbol().isEmpty() ? def.id().path() : def.symbol();
        if (sel.periodic() != null) badge = "#" + sel.periodic().atomicNumber() + " " + badge;
        ScreenChrome.text(g, font, badge, dx + 20, dy + 10, dw - 20, sel.exotic() ? UiPalette.PRIMAL_LIGHT : accent);
        dy += 22;

        // Status + clickable per-phase chips when multiple phases exist
        ScreenChrome.text(g, font,
                Component.translatable(sel.known() ? "screen.rematter.atlas.status_known" : "screen.rematter.atlas.status_unknown").getString(),
                dx, dy + 1, dw - 48, sel.known() ? UiPalette.PORT_ENERGY_INPUT : UiPalette.WARNING);
        int px = detailX + detailW - 5;
        var phases = List.of(Phase.GAS, Phase.LIQUID, Phase.SOLID);
        for (Phase p : phases) {
            if (!def.phases().contains(p)) continue;
            int chipW = 13;
            px -= chipW + 2;
            boolean active = p == activeKey.phase();
            boolean hover = mouseX >= px && mouseX < px + chipW && mouseY >= dy && mouseY < dy + 11;
            g.fill(px, dy, px + chipW, dy + 11, active ? accent : hover ? UiPalette.HIGHLIGHT : UiPalette.SURFACE);
            String letter = switch (p) { case SOLID -> "S"; case LIQUID -> "L"; case GAS -> "G"; };
            ScreenChrome.text(g, font, letter, px + 4, dy + 2, chipW - 4, active ? UiPalette.TEXT : UiPalette.MUTED);
            phaseHits.add(new PhaseHit(px, dy, chipW, 11, p));
        }
        dy += 13;

        long stock = exactStockOrUnknown(activeKey);
        String stockText = stock < 0L ? "—" : Quantities.compact(stock);
        ScreenChrome.text(g, font,
                Component.translatable("screen.rematter.atlas.in_stock",
                        SubstanceNames.phase(activeKey.phase()).getString() + " " + stockText).getString(),
                dx, dy, dw, stock > 0L ? UiPalette.ACCENT_BRIGHT : UiPalette.MUTED);
        dy += 12;

        var graph = MatterAtlasData.reactionGraph(ClientChemistry.current(), def.id());
        ScreenChrome.text(g, font,
                Component.translatable("screen.rematter.atlas.sources_summary", graph.itemSources(), graph.fluidSources()).getString(),
                dx, dy, dw, UiPalette.MUTED);
        dy += 13;

        // Upstream Producers
        ScreenChrome.text(g, font, Component.translatable("screen.rematter.atlas.upstream").getString(), dx, dy, dw, UiPalette.ACCENT);
        dy += 10;
        dy = renderGraphChips(g, dx, dy, dw, graph.upstream(), mouseX, mouseY);
        dy += 4;

        // Downstream Uses
        if (dy < top + panelH - 42) {
            ScreenChrome.text(g, font, Component.translatable("screen.rematter.atlas.downstream").getString(), dx, dy, dw, UiPalette.VIOLET);
            dy += 10;
            renderGraphChips(g, dx, dy, dw, graph.downstream(), mouseX, mouseY);
        }
    }

    private int renderGraphChips(GuiGraphicsExtractor g, int x, int startY, int maxW,
                                 List<MatterAtlasData.GraphLink> links, int mx, int my) {
        if (links.isEmpty()) {
            ScreenChrome.text(g, font, Component.translatable("screen.rematter.atlas.none").getString(), x, startY, maxW, UiPalette.DISABLED);
            return startY + 11;
        }
        int y = startY;
        int limitY = top + panelH - 32;
        int shown = 0;
        ChemistryRegistry reg = ClientChemistry.current();
        for (var link : links) {
            if (y + 13 > limitY || shown >= 4) break;
            if (link.environment()) {
                String label = "↑ " + Component.translatable(
                        "process." + link.id().namespace() + "." + link.id().path().replace('/', '.')).getString();
                ScreenChrome.text(g, font, label, x, y + 2, maxW, UiPalette.GAS);
            } else {
                var linkedDef = reg.definition(link.id()).orElse(null);
                String label = linkedDef == null ? link.id().path()
                        : (linkedDef.symbol().isEmpty() ? "" : linkedDef.symbol() + " ")
                        + Component.translatableWithFallback(linkedDef.translationKey(), link.id().path()).getString();
                boolean hover = mx >= x && mx < x + maxW && my >= y && my < y + 12;
                g.fill(x, y, x + maxW, y + 12, hover ? UiPalette.HIGHLIGHT : UiPalette.SURFACE);
                ScreenChrome.text(g, font, label, x + 3, y + 2, maxW - 6, hover ? UiPalette.ACCENT_BRIGHT : UiPalette.TEXT);
                linkHits.add(new LinkHit(x, y, maxW, 12, link.id()));
            }
            y += 13;
            shown++;
        }
        return y;
    }

    private static String phaseSummary(dev.latrox.rematter.chemistry.SubstanceDefinition def) {
        StringBuilder sb = new StringBuilder();
        if (def.phases().contains(Phase.SOLID)) sb.append('S');
        if (def.phases().contains(Phase.LIQUID)) { if (!sb.isEmpty()) sb.append('/'); sb.append('L'); }
        if (def.phases().contains(Phase.GAS)) { if (!sb.isEmpty()) sb.append('/'); sb.append('G'); }
        return sb.toString();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        TextInputFocus.beforeMouseClick(this, event);
        if (tab != Tab.PERIODIC && listBar.mouseClicked(event.x(), event.y(), event.button())) return true;
        if (event.button() == 0) {
            for (var pHit : phaseHits) {
                if (event.x() >= pHit.x && event.x() < pHit.x + pHit.w && event.y() >= pHit.y && event.y() < pHit.y + pHit.h) {
                    selectedPhase = pHit.phase;
                    updateButtons();
                    return true;
                }
            }
            for (var hit : tileHits) {
                if (event.x() >= hit.x && event.x() < hit.x + hit.w && event.y() >= hit.y && event.y() < hit.y + hit.h) {
                    selectSubstance(hit.entry.definition().id());
                    if (doubleClick) openSelectedDetails();
                    return true;
                }
            }
            for (var link : linkHits) {
                if (event.x() >= link.x && event.x() < link.x + link.w && event.y() >= link.y && event.y() < link.y + link.h) {
                    selectSubstance(link.id);
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return (tab != Tab.PERIODIC && listBar.mouseDragged(event.x(), event.y())) || super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        listBar.mouseReleased();
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (tab != Tab.PERIODIC && mx >= left + 8 && mx < left + 8 + mainW && my >= top + 40 && my < top + panelH - 8) {
            listScroll.wheel(sy);
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public net.minecraft.client.renderer.Rect2i substancePanelBounds() {
        return new net.minecraft.client.renderer.Rect2i(left, top, panelW, panelH);
    }

    @Override
    public java.util.Optional<SubstanceDetails.Hover> substanceAt(double mouseX, double mouseY) {
        for (var hit : tileHits) {
            if (mouseX >= hit.x && mouseX < hit.x + hit.w && mouseY >= hit.y && mouseY < hit.y + hit.h) {
                SubstanceKey key = activeKeyFor(hit.entry);
                long stock = exactStockOrUnknown(key);
                return java.util.Optional.of(stock >= 0L
                        ? new SubstanceDetails.Hover(key, stock)
                        : SubstanceDetails.Hover.unknownAmount(key));
            }
        }
        return java.util.Optional.empty();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isEscape()) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }
}

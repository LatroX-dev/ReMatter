package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.QuantumScreen.*;
import static dev.latrox.rematter.client.UiPalette.*;
import static dev.latrox.rematter.network.QuantumDevices.PAGE;

import dev.latrox.rematter.client.QuantumBatchPanel.Settings;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.network.QuantumBatch;
import dev.latrox.rematter.network.QuantumDevices;
import dev.latrox.rematter.network.QuantumDevices.Page;
import dev.latrox.rematter.network.QuantumDevices.Row;
import dev.latrox.rematter.network.QuantumPayload;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jspecify.annotations.Nullable;

/** A page is valid only for its originating query. Selection follows connector revisions across pages. */
final class QuantumDeviceBrowser {
    private static final int TOP = 84, HEIGHT = 20;
    private static final Mode[] MODES = Mode.values();
    private final QuantumScreen s;
    private final QuantumBatchPanel batch;
    private final Map<UUID, Selection> selected = new LinkedHashMap<>();
    private final Control[] entries = new Control[PAGE];
    private @Nullable Settings clipboard;
    private DarkButton browse, previous, next, selectPage, clear;
    private EditBox search;
    private int status, mode, offset, debounce;
    private @Nullable QuantumDevices request;
    private @Nullable Page results, beforeRequest;

    QuantumDeviceBrowser(QuantumScreen screen) {
        s = screen;
        batch = new QuantumBatchPanel(screen, this);
    }

    private boolean open() { return s.showing(View.DEVICES); }
    private boolean editing() { return open() && managesNetwork(s.getMenu().state()); }
    boolean active() { return open() || s.showing(View.BATCH); }

    void init() {
        browse = s.tool(UiIcon.SEARCH, 56, 147, "devices", this::start);
        previous = s.tool(UiIcon.PREVIOUS, 267, 21, "previous", () -> page(-1));
        next = s.tool(UiIcon.NEXT, 290, 21, "next", () -> page(1));
        selectPage = s.tool(UiIcon.CONFIRM, 9, 65, "select_page", this::selectVisible);
        clear = s.tool(UiIcon.CLEAR, 32, 65, "clear_selection", selected::clear);
        search = s.input(search, 31, 51, 98, "search", CustomNames.MAX_LENGTH);
        search.setResponder(value -> { if (open()) changed(4); });
        s.hit(this::open, 138, 45, 94, 19, "filter_mode", "filter_mode_hint", () -> {
            mode = (mode + 1) % (MODES.length + 1);
            changed(0);
        }).readOnlyAction = true;
        s.hit(this::editing, 235, 45, 76, 19, "filter_status", "filter_status_hint", () -> {
            status = (status + 1) % 3;
            changed(0);
        });
        for (int i = 0; i < PAGE; ++i) {
            int row = i;
            entries[i] = s.hit(() -> open() && row(row) != null, 9, TOP + HEIGHT * i, 302, HEIGHT,
                    "toggle_device", null, () -> toggle(row));
            entries[i].enabled = () -> selectable(row(row));
        }
        s.hit(this::open, 9, 206, 62, 21, "back", "back_hint", this::back).readOnlyAction = true;
        s.hit(this::editing, 74, 206, 68, 21, "edit_selection", "edit_selection_hint", () -> edit(false))
                .enabled = () -> !selected.isEmpty();
        s.hit(this::editing, 145, 206, 76, 21, "copy", "copy_hint", this::copy).enabled = () -> selected.size() == 1;
        s.hit(this::editing, 224, 206, 87, 21, "paste", "paste_hint", () -> edit(true))
                .enabled = () -> !selected.isEmpty() && clipboard != null;
        batch.init();
    }

    private void start() {
        reset();
        send();
        s.show(View.DEVICES);
    }

    void reset() {
        request = null;
        results = beforeRequest = null;
        offset = status = mode = debounce = 0;
        selected.clear();
        if (!search.getValue().isEmpty()) search.setValue("");
    }

    void close() {
        var menu = s.getMenu();
        if (request != null) ClientPacketDistributor.sendToServer(
                new QuantumDevices(menu.containerId, menu.position(), request.network(), "", QuantumDevices.CLOSE, 0, 0));
        reset();
    }

    void back() {
        if (s.showing(View.BATCH)) s.show(View.DEVICES);
        else { close(); s.show(View.PAGE); }
    }

    boolean click(MouseButtonEvent event) {
        return TextInputFocus.clickSearchInset(s, search, event, s.getLeftPos() + 9, s.getTopPos() + 45, 126, 19)
                || batch.click(event);
    }

    void enter() {
        if (!open()) { batch.save(); return; }
        if (debounce > 0) send();
        TextInputFocus.blur(s, search);
    }

    private void changed(int delay) {
        selected.clear();
        offset = 0;
        results = null;
        debounce = delay;
        if (debounce == 0) send();
    }

    void tick() { if (open() && debounce > 0 && --debounce == 0) send(); }

    void page(int delta) {
        if (results == null) return;
        int target = offset + delta * PAGE;
        if (target < 0 || target >= results.total()) return;
        offset = target;
        send();
    }

    private void send() {
        var menu = s.getMenu();
        var state = menu.state();
        if (state == null || state.network() == null) return;
        // On reopening, an identically filtered page from the previous visit can still be cached.
        beforeRequest = menu.devices();
        request = new QuantumDevices(menu.containerId, menu.position(), state.network().id(),
                CustomNames.sanitize(search.getValue()), status, mode, offset);
        debounce = 0;
        results = null;
        ClientPacketDistributor.sendToServer(request);
    }

    private void receive(@Nullable Page page) {
        if (request == null || debounce > 0 || page == results) return;
        if (page == null) { results = null; return; }
        if (page == beforeRequest) return;
        var actual = page.query();
        if (!actual.sameFilter(request)
                || actual.offset() != offset && !(actual.offset() == 0 && page.total() <= offset)) return;
        results = page;
        beforeRequest = null;
        request = actual;
        offset = actual.offset();
        for (int i = 0; i < page.rows().size(); i++) {
            var row = page.rows().get(i);
            if (!selected.isEmpty()) {
                var remote = row.link().remote();
                reconcile(selected, Location.of(row), remote == null ? null : remote.key());
            }
            entries[i].setMessage(deviceName(row.link()).copy().append(" · ").append(tr(row.loaded() ? "online" : "offline")));
        }
    }

    void refresh(@Nullable QuantumPayload state) {
        if (!managesNetwork(state)) {
            if (open() && status != 0) {
                status = 0;
                changed(0);
            }
            selected.clear();
            clipboard = null;
        }
        if (active()) receive(s.getMenu().devices());
        if (s.showing(View.BATCH) && !batch.current(selected.keySet())) s.show(View.DEVICES);
        browse.visible = browse.active = s.on(Tab.OVERVIEW) && state != null && state.network() != null;
        previous.visible = next.visible = open();
        previous.active = open() && results != null && offset > 0;
        next.active = open() && results != null && offset + PAGE < results.total();
        selectPage.visible = clear.visible = editing();
        selectPage.active = selectPage.visible && results != null && selected.size() < QuantumBatch.MAX
                && results.rows().stream().anyMatch(row -> selectable(row) && !checked(row));
        clear.active = clear.visible && !selected.isEmpty();
        search.visible = search.active = open();
        if (!open()) TextInputFocus.blur(s, search);
        batch.refresh();
    }

    private @Nullable Row row(int i) {
        return results != null && i >= 0 && i < results.rows().size() ? results.rows().get(i) : null;
    }

    record Location(Identifier dimension, BlockPos pos) {
        static @Nullable Location of(Row row) {
            var point = row.position();
            return point == null ? null : new Location(point.dimension().identifier(), point.pos().immutable());
        }
    }

    record Selection(@Nullable Location location, Settings settings) {}

    /** A missing row may just have shifted to another page. Only a known location can invalidate a revision. */
    static void reconcile(Map<UUID, Selection> selected, @Nullable Location location, @Nullable UUID revision) {
        if (location != null) selected.entrySet().removeIf(entry -> location.equals(entry.getValue().location())
                && !entry.getKey().equals(revision));
    }

    private boolean checked(Row row) {
        return row.link().remote() != null && selected.containsKey(row.link().remote().key());
    }

    private boolean selectable(@Nullable Row row) {
        return row != null && row.loaded() && row.link().remote() != null && editing()
                && (checked(row) || selected.size() < QuantumBatch.MAX);
    }

    private void toggle(int i) {
        var row = row(i);
        if (!selectable(row)) return;
        var id = row.link().remote().key();
        if (selected.remove(id) == null) selected.put(id, new Selection(Location.of(row), Settings.from(row.link())));
    }

    private void selectVisible() {
        for (int i = 0; i < PAGE; ++i) if (selectable(row(i)) && !checked(row(i))) toggle(i);
    }

    private void copy() {
        if (selected.size() != 1) return;
        clipboard = selected.values().iterator().next().settings();
        selected.clear();
    }

    private void edit(boolean paste) {
        if (selected.isEmpty() || paste && clipboard == null) return;
        batch.begin(List.copyOf(selected.keySet()), paste ? clipboard : selected.values().iterator().next().settings(), paste);
    }

    void saved() {
        selected.clear();
        s.show(View.DEVICES);
    }

    void draw(QuantumPayload state) {
        if (!open()) { batch.draw(state); return; }
        s.icon(UiIcon.DEVICES, 9, 24, BLUE);
        s.text(tr("devices"), 30, 28, 68, TEXT);
        s.text(QuantumNetworkPanel.display(state.host().networks(), state.network()), 103, 28, 99,
                tint(QuantumNetworkColors.argb(state.network().color()), .42f));
        if (results != null) s.right(tr("page", offset / PAGE + 1,
                Math.max(0, results.total() - 1) / PAGE + 1), 262, 28, 54, SKY);
        s.inset(9, 45, 126, 19);
        s.icon(UiIcon.SEARCH, 12, 47, MUTED);
        if (search.isFocused()) s.line(10, 62, 124, SKY);
        else if (search.getValue().isEmpty()) s.text(tr("search"), 31, 51, 98, MUTED);
        s.option(138, 45, 94, 19, UiIcon.EXCHANGE, tr(mode == 0 ? "all_modes" : MODES[mode - 1].getSerializedName()),
                SKY, mode != 0, true);
        if (editing()) {
            s.option(235, 45, 76, 19, UiIcon.WIRELESS, tr(status == 0 ? "all_status" : status == 1 ? "online" : "offline"),
                    SKY, status != 0, true);
            s.text(tr("selected", selected.size(), QuantumBatch.MAX), 57, 71, 108, selected.isEmpty() ? MUTED : SKY);
            if (clipboard != null) s.text(tr("copied"), 169, 71, 62, IN);
        } else {
            s.right(tr("online"), 305, 51, 65, MUTED);
            s.text(tr("readonly"), 13, 71, 186, MUTED);
        }
        if (results != null) s.right(tr("matches", results.total()), 305, 71, 70, MUTED);
        s.inset(9, TOP - 1, 302, PAGE * HEIGHT + 2);
        if (results == null || results.rows().isEmpty()) s.text(tr(results == null ? "loading" : "no_matches"),
                16, TOP + 10, 288, MUTED);
        else for (int i = 0; i < results.rows().size(); ++i) drawRow(results.rows().get(i), i);
        s.option(9, 206, 62, 21, UiIcon.BACK, tr("back"), MUTED, false, true);
        if (!editing()) return;
        s.option(74, 206, 68, 21, UiIcon.SETTINGS, tr("edit_selection"), SKY, !selected.isEmpty(), !selected.isEmpty());
        s.option(145, 206, 76, 21, UiIcon.RECIPE, tr("copy"), SKY, false, selected.size() == 1);
        boolean paste = clipboard != null && !selected.isEmpty();
        s.option(224, 206, 87, 21, UiIcon.QUEUE_ADD, tr("paste"), SKY, paste, paste);
    }

    private void drawRow(Row row, int i) {
        int y = TOP + i * HEIGHT;
        var link = row.link();
        if (i > 0) s.line(15, y, 289, BACKGROUND);
        if (checked(row)) s.g.fill(11, y + 1, 309, y + HEIGHT, mix(RECESS, BLUE, .22f));
        if (editing() && row.loaded() && link.remote() != null) {
            s.checkbox(12, y + 1, checked(row));
        } else s.icon(UiIcon.LOCKED, 13, y + 2, DISABLED);
        s.g.item(new ItemStack(BuiltInRegistries.BLOCK.getValue(link.block())), 32, y + 2);
        boolean labeled = !link.connectorName().isEmpty();
        s.text(deviceName(link), 51, y + (labeled ? 2 : 6), 107, row.loaded() ? TEXT : MUTED);
        if (labeled) s.text(Component.literal(link.connectorName()), 51, y + 11, 107, MUTED);
        int color = switch (link.mode()) { case INPUT -> IN; case OUTPUT -> OUT; case BIDIRECTIONAL -> SKY; };
        s.text(tr(link.mode().getSerializedName()), 164, y + 6, 73, row.loaded() ? color : MUTED);
        s.icon(row.loaded() ? UiIcon.NETWORK_ONLINE : UiIcon.NETWORK_OFFLINE, 243, y + 2, row.loaded() ? IN : DISABLED);
        s.right(tr(row.loaded() ? "online" : "offline"), 305, y + 6, 44, row.loaded() ? TEXT : MUTED);
    }

    void hint(List<Component> lines, int x, int y) {
        if (y >= 45 && y < 64 && x < 135) lines.add(tr("search_hint"));
        if (y < TOP) return;
        var row = row((y - TOP) / HEIGHT);
        if (row == null) return;
        var link = row.link();
        if (row.loaded()) describe(lines, link);
        else {
            lines.add(tr("device_name", deviceName(link)));
            if (!link.connectorName().isEmpty()) lines.add(tr("connector_name", Component.literal(link.connectorName())));
            lines.add(tr("offline_hint"));
        }
        if (!editing()) return;
        if (row.position() != null) lines.add(Component.literal(row.position().dimension().identifier().toString()
                + " · " + row.position().pos().toShortString()));
        if (link.remote() != null) {
            var cfg = link.remote();
            lines.add(tr("limit").copy().append(" · ").append(cfg.limit() > 0 ? rate(cfg.limit(), false) : tr("unlimited")));
            lines.add(tr("priority").copy().append(" · " + cfg.priority()).append(" · ").append(cfg.redstone().label()));
            lines.add(tr(selectable(row) ? "toggle_device" : "selection_full"));
        }
    }
}

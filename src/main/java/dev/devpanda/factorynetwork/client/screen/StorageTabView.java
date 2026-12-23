package dev.devpanda.factorynetwork.client.screen;

import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import dev.devpanda.factorynetwork.platform.client.Keys;
import dev.devpanda.factorynetwork.FactoryNetwork;
import dev.devpanda.factorynetwork.client.ClientStorageView;
import dev.devpanda.factorynetwork.client.FnClientConfig;
import dev.devpanda.factorynetwork.client.SearchMode;
import dev.devpanda.factorynetwork.client.StorageSort;
import dev.devpanda.factorynetwork.client.ExternalSearch;
import dev.devpanda.factorynetwork.network.packet.StorageActionPacket;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * The network's stock.
 *
 * <p>The cells look like slots and behave like slots, but are not: twenty
 * thousand types cannot be laid out as slots. Clicking therefore goes through
 * dedicated packets — and the server recomputes every time, because the
 * display can be a moment out of date.
 */
public class StorageTabView {

    private static final Identifier GRID = Identifier.fromNamespaceAndPath(
            FactoryNetwork.MOD_ID, "textures/gui/storage_grid.png");

    private static final int SLOT = 18;
    /**
     * Six rows, since the footer moved into the status line.
     *
     * <p>The room it freed up goes into fourteen more visible types — and not
     * into thin air.
     */

    private final TerminalScreen screen;
    private final Font font;
    private final int x;
    private final int y;
    private final int width;
    private final int height;
    /** Visible grid rows: nine, fewer on a small screen. */
    private final int rows;
    /** Visible grid columns: seventeen, fewer on a narrow screen. */
    private final int columns;

    private final StringBuilder search = new StringBuilder();
    private boolean searchFocused;
    /** Counts grid rows, not pixels. */
    private final PaneScroll scroll;
    /** JEI's text as last seen, to notice when someone edits it there. */
    private String lastJeiText;

    public StorageTabView(TerminalScreen screen, Font font, int x, int y, int width, int height) {
        this.screen = screen;
        this.font = font;
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
        // As many rows as the work area holds below the search row.
        this.rows = (height - 15) / SLOT;
        // As many columns as the work area holds beside the scrollbar.
        this.columns = dev.devpanda.factorynetwork.client.menu.TerminalLayout.GRID_COLUMNS
                - (dev.devpanda.factorynetwork.client.menu.TerminalLayout.WORK_W - width) / SLOT;
        this.scroll = new PaneScroll(gridX() + columns * SLOT + 2, gridY(), 12, this.rows * SLOT);
        SearchMode mode = FnClientConfig.searchMode();
        String start = FnClientConfig.rememberSearch() ? ClientStorageView.lastSearch() : "";
        if (mode.jeiSync() && ExternalSearch.available()) {
            String jei = ExternalSearch.text();
            if (jei != null && !jei.isEmpty()) {
                start = jei;
            }
            lastJeiText = jei;
        }
        search.append(start);
        searchFocused = mode.autoFocus();
        ClientStorageView.setQuery(start);
    }

    private int gridX() {
        return x + 2;
    }

    private int gridY() {
        return y + 14;
    }

    PaneScroll scroll() {
        return scroll;
    }

    private static boolean over(int left, int top, int size, double mouseX, double mouseY) {
        return mouseX >= left && mouseX < left + size && mouseY >= top && mouseY < top + 12;
    }

    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        drawSearch(graphics);
        // Someone typed in JEI's field while the terminal is open: follow it.
        if (FnClientConfig.searchMode().jeiSync() && ExternalSearch.available()) {
            String jei = ExternalSearch.text();
            if (jei != null && !jei.equals(lastJeiText)) {
                lastJeiText = jei;
                if (!jei.contentEquals(search)) {
                    search.setLength(0);
                    search.append(jei);
                    applySearch();
                }
            }
        }
        drawSortButtons(graphics, mouseX, mouseY);

        // Grid background, one tile per cell. The texture holds eight rows and
        // the grid has nine; drawn as one piece, the last row stayed empty.
        for (int row = 0; row < this.rows; row++) {
            for (int column = 0; column < columns; column++) {
                graphics.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, GRID,
                        gridX() + column * SLOT, gridY() + row * SLOT, 0, 0, SLOT, SLOT, 512, 512);
            }
        }

        List<ClientStorageView.Row> rows = ClientStorageView.rows();
        // Measured on every frame: the stock and the search change the number
        // of rows, and an offset past the end showed an empty grid.
        scroll.measure((rows.size() + columns - 1) / columns, this.rows);
        int first = scroll.offset() * columns;
        for (int index = 0; index < columns * this.rows; index++) {
            int position = first + index;
            if (position >= rows.size()) {
                break;
            }
            ClientStorageView.Row row = rows.get(position);
            int cellX = gridX() + (index % columns) * SLOT + 1;
            int cellY = gridY() + (index / columns) * SLOT + 1;

            graphics.item(row.stack(), cellX, cellY);
            // The amount is shown as text beside it, not as a stack count: a
            // network stock goes well beyond sixty-four.
            String amount = ClientStorageView.shortAmount(row.amount());
            if (row.isFluid()) {
                // So that nobody reads three buckets where three thousand
                // millibuckets stand.
                amount = amount + row.unit();
            }
            Widgets.cellAmount(graphics, font, amount, cellX, cellY);
            // Lit under the cursor, like a slot of the inventory below.
            if (mouseX >= cellX - 1 && mouseX < cellX + 17 && mouseY >= cellY - 1 && mouseY < cellY + 17) {
                graphics.fill(cellX, cellY, cellX + 16, cellY + 16, 0x40FFFFFF);
            }
        }
        if (rows.isEmpty() && !search.isEmpty()) {
            // An empty grid alone does not say whether the search or the
            // storage is to blame.
            Component none = Component.translatable("screen.factorynetwork.terminal.search.none");
            int middle = gridX() + columns * SLOT / 2;
            int line = gridY() + this.rows * SLOT / 2 - 4;
            int half = font.width(none) / 2;
            graphics.fill(middle - half - 4, line - 4, middle + half + 4, line + 12, TerminalScreen.PANE);
            graphics.text(font, none, middle - half, line, TerminalScreen.TEXT_DIM, false);
        }

        scroll.draw(graphics, mouseX, mouseY);
    }

    /** Wide enough for a letter and the arrow beside it. */
    private static final int SORT_BUTTON = 16;

    /** Where the three sort buttons sit — right next to the search field. */
    private int sortButtonX(int index) {
        return x + width - 4 - (StorageSort.values().length - index) * (SORT_BUTTON + 2);
    }

    private void drawSortButtons(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        for (StorageSort candidate : StorageSort.values()) {
            int bx = sortButtonX(candidate.ordinal());
            int by = y + 2;
            boolean active = ClientStorageView.sort() == candidate;
            drawSmallButton(graphics, bx, by, mouseX, mouseY);

            // A letter on the button, the direction beside it.
            graphics.text(font, candidate.badge(), bx + 3, by + 2,
                    active ? TerminalScreen.TEXT : TerminalScreen.TEXT_DIM, false);
            if (active) {
                graphics.text(font, ClientStorageView.isDescending() ? "▾" : "▴",
                        bx + 9, by + 2, TerminalScreen.ACCENT, false);
            }
        }

        // The search mode, left of the sort buttons. The letter says whether
        // the field takes the keyboard on opening, green whether JEI follows.
        // A second letter does not fit: at twelve pixels it ran into the first.
        SearchMode mode = FnClientConfig.searchMode();
        int mx = sortButtonX(-1);
        int my = y + 2;
        drawSmallButton(graphics, mx, my, mouseX, mouseY);
        graphics.text(font, mode.autoFocus() ? "F" : "S", mx + 5, my + 2,
                mode.jeiSync() ? TerminalScreen.ACCENT : TerminalScreen.TEXT, false);
    }

    /** Dark like the rest of the pane: on the light one the grey letters were unreadable. */
    private static void drawSmallButton(GuiGraphicsExtractor graphics, int left, int top,
                                        int mouseX, int mouseY) {
        graphics.fill(left, top, left + SORT_BUTTON, top + 12, TerminalScreen.PANE_BEVEL);
        graphics.fill(left + 1, top + 1, left + SORT_BUTTON - 1, top + 11,
                over(left, top, SORT_BUTTON, mouseX, mouseY)
                        ? TerminalScreen.BUTTON_HOVER : TerminalScreen.BUTTON);
    }

    private void drawSearch(GuiGraphicsExtractor graphics) {
        int fieldWidth = sortButtonX(-1) - x - 6;
        Widgets.stretched(graphics, x + 2, y + 2, fieldWidth, 12, 0, 32, 96, 2);
        String shown = search.isEmpty()
                ? Component.translatable("screen.factorynetwork.terminal.search").getString()
                : search.toString();
        // A selection the language does not understand stays red until it does.
        int colour = search.isEmpty() ? 0xFF6E7A70
                : ClientStorageView.queryInvalid() ? TerminalScreen.BAD : 0xFFA3D9A5;
        // Longer than the field: the end stays visible, that is where one types.
        String visible = font.plainSubstrByWidth(shown, fieldWidth - 8, !search.isEmpty());
        graphics.text(font, visible, x + 5, y + 4, colour, false);
        if (searchFocused && (System.currentTimeMillis() / 500) % 2 == 0) {
            int cursorX = x + 5 + (search.isEmpty() ? 0 : font.width(visible));
            graphics.fill(cursorX, y + 3, cursorX + 1, y + 12, 0xFFA3D9A5);
        }
    }

    /**
     * What the tab shows on the left of the status line.
     *
     * <p>This used to sit as its own footer below the grid. The status line
     * now exists for all tabs, and two lines on top of each other would be one
     * too many.
     */
    public Component statusText() {
        if (isFull()) {
            return Component.translatable("screen.factorynetwork.terminal.storage.no_room");
        }
        if (ClientStorageView.isTruncated()) {
            return Component.translatable("screen.factorynetwork.terminal.storage.truncated",
                    ClientStorageView.knownTypes(), ClientStorageView.totalTypes());
        }
        return Component.translatable("screen.factorynetwork.terminal.storage.summary",
                ClientStorageView.rows().size(),
                ClientStorageView.shortAmount(ClientStorageView.totalCount()));
    }

    /** No room for another type? */
    public boolean isFull() {
        return ClientStorageView.freeTypes() == 0 && ClientStorageView.freeFluidTypes() == 0;
    }

    /**
     * The free space, as an explanation on hover.
     *
     * <p>There is no room for it in the line itself — and as long as there is
     * still space, the number is not news either. When it gets tight, it
     * takes the place of the summary as a warning.
     */
    public Component roomHint() {
        return Component.translatable("screen.factorynetwork.terminal.storage.room",
                ClientStorageView.freeTypes(), ClientStorageView.freeFluidTypes());
    }

    // ---- Controls ---------------------------------------------------------

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // Sort buttons first — they lie within the area of the search field
        for (StorageSort candidate : StorageSort.values()) {
            int bx = sortButtonX(candidate.ordinal());
            if (over(bx, y + 2, SORT_BUTTON, mouseX, mouseY)) {
                ClientStorageView.setSort(candidate);
                scroll.setOffset(0);
                return true;
            }
        }
        int modeX = sortButtonX(-1);
        if (over(modeX, y + 2, SORT_BUTTON, mouseX, mouseY)) {
            SearchMode next = FnClientConfig.searchMode().next();
            FnClientConfig.setSearchMode(next);
            if (next.jeiSync() && ExternalSearch.available()) {
                ExternalSearch.setText(search.toString());
                lastJeiText = search.toString();
            }
            return true;
        }
        if (mouseX >= x + 2 && mouseX < modeX && mouseY >= y + 2 && mouseY < y + 14) {
            searchFocused = true;
            // Right-click empties the field, as in JEI's.
            if (button == 1 && !search.isEmpty()) {
                search.setLength(0);
                applySearch();
            }
            return true;
        }
        searchFocused = false;

        // Floor, not a cast: a cast rounds -0.5 to row 0, and so the strip
        // above the grid, where the sort buttons sit, counted as the first row.
        int column = (int) Math.floor((mouseX - gridX()) / SLOT);
        int row = (int) Math.floor((mouseY - gridY()) / SLOT);
        if (column < 0 || column >= columns || row < 0 || row >= this.rows) {
            return false;
        }
        int index = (scroll.offset() + row) * columns + column;
        List<ClientStorageView.Row> rows = ClientStorageView.rows();

        ItemStack carried = screen.getMenu().getCarried();
        if (!carried.isEmpty()) {
            // A full cursor deposits — right-click only one, as in the inventory.
            int amount = button == 1 ? 1 : carried.getCount();
            ClientPacketDistributor.sendToServer(new StorageActionPacket(
                    StorageActionPacket.Kind.INSERT, dev.devpanda.factorynetwork.storage.ItemKey.of(carried), amount));
            return true;
        }
        if (index >= rows.size()) {
            return false;
        }
        ClientStorageView.Row entry = rows.get(index);
        if (entry.isFluid()) {
            // A fluid cannot be picked up onto the mouse cursor. The bucket
            // here is only an image; taking it out would mean fetching an
            // item out of nothing.
            return true;
        }
        // Ctrl+click copies the selection for this exact stack, data
        // components included, ready to paste into a filter.
        if (Keys.control()) {
            String selection = dev.devpanda.factorynetwork.runtime.SelectionConditions
                    .selectionFor(entry.stack());
            net.minecraft.client.Minecraft.getInstance().keyboardHandler.setClipboard(selection);
            var player = net.minecraft.client.Minecraft.getInstance().player;
            if (player != null) {
                player.sendOverlayMessage(Component.translatable(
                        "screen.factorynetwork.terminal.storage.copied", selection));
            }
            return true;
        }
        // Familiar bindings: left a full stack, right a half one.
        int stack = entry.stack().getMaxStackSize();
        int wanted = button == 1 ? Math.max(1, stack / 2) : stack;
        // Shift: a full stack straight into the inventory, as in any container.
        StorageActionPacket.Kind kind = StorageActionPacket.Kind.EXTRACT;
        if (Keys.shift()) {
            wanted = stack;
            kind = StorageActionPacket.Kind.EXTRACT_TO_INVENTORY;
        }
        ClientPacketDistributor.sendToServer(new StorageActionPacket(
                kind, dev.devpanda.factorynetwork.storage.ItemKey.of(entry.stack()), wanted));
        return true;
    }

    /**
     * What lies under the cursor, with the exact amount.
     *
     * <p>Drawn after everything else, otherwise it disappears behind the grid.
     * For fluids it is more than a convenience: the grid shows a shortened
     * number, and the difference between three buckets and three thousand
     * millibuckets deserves to be said.
     */
    public void renderTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        // The sort buttons say what they do, not what lies beneath them.
        for (StorageSort candidate : StorageSort.values()) {
            int bx = sortButtonX(candidate.ordinal());
            if (over(bx, y + 2, SORT_BUTTON, mouseX, mouseY)) {
                graphics.setTooltipForNextFrame(font, List.of(candidate.title(),
                                Component.translatable("screen.factorynetwork.terminal.sort.hint")
                                        .withStyle(net.minecraft.ChatFormatting.GRAY)),
                        java.util.Optional.empty(), mouseX, mouseY);
                return;
            }
        }
        int modeX = sortButtonX(-1);
        if (over(modeX, y + 2, SORT_BUTTON, mouseX, mouseY)) {
            graphics.setTooltipForNextFrame(font, List.of(
                            Component.translatable("screen.factorynetwork.terminal.search_mode",
                                    FnClientConfig.searchMode().title()),
                            Component.translatable("screen.factorynetwork.terminal.search_mode.hint")
                                    .withStyle(net.minecraft.ChatFormatting.GRAY)),
                    java.util.Optional.empty(), mouseX, mouseY);
            return;
        }
        ClientStorageView.Row row = rowAt(mouseX, mouseY);
        if (row == null) {
            return;
        }
        String amount = String.format(java.util.Locale.GERMANY, "%,d", row.amount());
        net.minecraft.network.chat.Component stored = Component.translatable(
                        "screen.factorynetwork.terminal.stored", row.isFluid() ? amount + " mB" : amount)
                .withStyle(net.minecraft.ChatFormatting.GRAY);
        List<net.minecraft.network.chat.Component> lines = new java.util.ArrayList<>();
        if (row.isFluid()) {
            lines.add(row.stack().getHoverName());
        } else {
            // The item's own tooltip, as in any inventory: enchantments,
            // stored energy, the guide hint. The stock goes right below the name.
            lines.addAll(Screen.getTooltipFromItem(net.minecraft.client.Minecraft.getInstance(), row.stack()));
        }
        lines.add(Math.min(1, lines.size()), stored);
        // Which mod it comes from, unless another mod (JEI, say) already added it.
        String namespace = row.stack().getItem().builtInRegistryHolder().key().identifier().getNamespace();
        var container = net.neoforged.fml.ModList.get().getModContainerById(namespace);
        String modName = container.isPresent() ? container.get().getModInfo().getDisplayName() : namespace;
        boolean named = false;
        for (net.minecraft.network.chat.Component line : lines) {
            named |= line.getString().equals(modName);
        }
        if (!named) {
            lines.add(Component.literal(modName).withStyle(
                    net.minecraft.ChatFormatting.BLUE, net.minecraft.ChatFormatting.ITALIC));
        }
        graphics.setTooltipForNextFrame(font, lines, java.util.Optional.empty(), mouseX, mouseY);
    }

    /** The entry under the cursor, or {@code null}. */
    private ClientStorageView.Row rowAt(double mouseX, double mouseY) {
        // Floor, not a cast: a cast rounds -0.5 to row 0, and so the strip
        // above the grid, where the sort buttons sit, counted as the first row.
        int column = (int) Math.floor((mouseX - gridX()) / SLOT);
        int row = (int) Math.floor((mouseY - gridY()) / SLOT);
        if (column < 0 || column >= columns || row < 0 || row >= this.rows) {
            return null;
        }
        int index = (scroll.offset() + row) * columns + column;
        List<ClientStorageView.Row> rows = ClientStorageView.rows();
        return index >= 0 && index < rows.size() ? rows.get(index) : null;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX < x || mouseX > x + width || mouseY < y || mouseY > y + height) {
            return false;
        }
        scroll.wheel(delta, 1);
        return true;
    }

    /**
     * Keys for the search bar.
     *
     * <p><b>As long as it is focused for typing, all keys belong to it.</b>
     * Before, it handed back everything it did not need itself, and a window
     * with an inventory closes on the inventory key — so after the "e" in
     * "iron ore" you were standing in the world again. Escape releases the bar
     * instead of closing the window: the first Escape ends the search, the
     * second the terminal.
     */
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (!searchFocused) {
            return false;
        }
        if (key == 256) {
            searchFocused = false;
            return true;
        }
        if (key == 259 && search.length() > 0) {
            search.deleteCharAt(search.length() - 1);
            applySearch();
        }
        return true;
    }

    public boolean charTyped(char character, int modifiers) {
        if (!searchFocused || Character.isISOControl(character)) {
            return false;
        }
        search.append(character);
        applySearch();
        return true;
    }

    private void applySearch() {
        ClientStorageView.setQuery(search.toString());
        ClientStorageView.rememberSearch(search.toString());
        // JEI does not speak the language: a selection stays in the terminal.
        if (FnClientConfig.searchMode().jeiSync() && ExternalSearch.available()
                && !dev.devpanda.factorynetwork.client.StorageQuery.isLanguage(search.toString())) {
            ExternalSearch.setText(search.toString());
            lastJeiText = search.toString();
        }
        scroll.setOffset(0);
    }
}

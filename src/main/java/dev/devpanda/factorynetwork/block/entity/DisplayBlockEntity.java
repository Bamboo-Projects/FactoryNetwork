package dev.devpanda.factorynetwork.block.entity;

import dev.devpanda.factorynetwork.lang.Msg;
import dev.devpanda.factorynetwork.platform.Nbt;
import dev.devpanda.factorynetwork.lang.ast.Decl;
import dev.devpanda.factorynetwork.network.ControllerRegistry;
import dev.devpanda.factorynetwork.registry.FnBlockEntities;
import dev.devpanda.factorynetwork.runtime.DisplayValues;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * A display on the wall.
 *
 * <p>It holds its name and the most recently computed lines. Computing happens
 * on the server, drawing on the client — and between them go finished strings,
 * not expressions. That is intentional: the client should not need to know
 * what {@code storage.count} means.
 *
 * <p>Refreshed once a second, not on every tick. A wall soon carries thirty
 * displays, and no one reads faster.
 */
public class DisplayBlockEntity extends BlockEntity {

    /** Twenty ticks — once per second. */
    private static final int REFRESH_INTERVAL = 20;

    private static final String KEY_NAME = "DisplayName";
    private static final String KEY_LINES = "Lines";
    private static final String KEY_SHOWN = "Shown";
    private static final String KEY_SCALE = "TextScale";

    /**
     * The largest font that is allowed.
     *
     * <p>Eight times as large is, on a single panel, no more than one line of
     * a letter and a half. Whoever wants more builds wider — and that is the
     * whole point.
     */
    public static final int MAX_SCALE = 8;

    private String displayName = "";
    private List<DisplayLine> lines = List.of();

    /**
     * How large the font is; 1 is normal.
     *
     * <p><b>It lives here and not in the drawing code</b>, because it comes
     * from the program: {@code scale 4} in the display block. The client
     * receives it with the lines and need not know the language.
     */
    private int textScale = 1;
    /**
     * Set initially so that the first tick computes at once.
     *
     * <p>Not {@code Long.MIN_VALUE}: the difference from the game time would
     * then overflow and turn negative — the check would never fire.
     */
    private long lastRefresh = -REFRESH_INTERVAL;

    /** The wall last found, and when. */
    private dev.devpanda.factorynetwork.block.DisplayWall cachedWall;
    private long wallComputedAt;

    public DisplayBlockEntity(BlockPos pos, BlockState state) {
        super(FnBlockEntities.DISPLAY.get(), pos, state);
    }

    public String displayName() {
        return displayName;
    }

    public void setDisplayName(String name) {
        this.displayName = name == null ? "" : name.trim();
        lastRefresh = -REFRESH_INTERVAL;
        setChanged();
    }

    /** The text of the finished lines — what the panel says, without its icons. */
    public List<String> lines() {
        return lines.stream().map(DisplayLine::text).toList();
    }

    /** The finished lines with their icons and grids, as they are drawn. */
    public List<DisplayLine> shownLines() {
        return lines;
    }

    /** How large the font is; 1 is normal. */
    public int textScale() {
        return textScale;
    }

    public void serverTick() {
        if (level == null || level.getGameTime() - lastRefresh < REFRESH_INTERVAL) {
            return;
        }
        lastRefresh = level.getGameTime();

        Rendered fresh = compute();
        if (!fresh.lines().equals(lines) || fresh.scale() != textScale) {
            lines = fresh.lines();
            textScale = fresh.scale();
            setChanged();
            // Transmit only on change — a display whose numbers stand still
            // should produce no packets.
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    /**
     * Computes what stands on the display.
     *
     * <p>It looks for the controller whose network knows this display — and
     * within it the declaration with a matching name. If none is found, the
     * display says so itself; a blank surface would leave the player unsure
     * whether the network is down or the name is wrong.
     */
    /** What stands on the panel, and how large. */
    private record Rendered(List<DisplayLine> lines, int scale) {

        static Rendered of(String line) {
            return new Rendered(List.of(DisplayLine.text(line)), 1);
        }
    }

    /**
     * A right-click on the wall: the button line under the cursor is
     * pressed, by this player. Mirrors the renderer's layout — lines centred
     * on the wall, nine text units each. A wall with an item grid has lines
     * of other heights; there a click opens the name window as before.
     *
     * @return whether a button was hit
     */
    public boolean pressAt(net.minecraft.server.level.ServerPlayer player,
                           net.minecraft.world.phys.Vec3 hit) {
        if (level == null) {
            return false;
        }
        dev.devpanda.factorynetwork.block.DisplayWall wall = wall();
        String name = wallName(wall);
        if (name.isBlank()) {
            return false;
        }
        for (var controller : ControllerRegistry.allOwning(level, worldPosition)) {
            Decl.Display declaration = controller.program().declarations().stream()
                    .filter(Decl.Display.class::isInstance)
                    .map(Decl.Display.class::cast)
                    .filter(candidate -> candidate.name().equals(name))
                    .findFirst()
                    .orElse(null);
            if (declaration == null) {
                continue;
            }
            DisplayValues values = new DisplayValues(controller.graph(), controller.storage(),
                    controller.runtime(), controller.globals(), controller.getLevel())
                    .withStores(controller.stores());
            List<Integer> buttonOf = new ArrayList<>();
            for (DisplayValues.Evaluated entry : values.evaluateEntries(declaration)) {
                for (DisplayValues.Line line : entry.lines()) {
                    if (format(line).isGrid()) {
                        return false;
                    }
                    buttonOf.add(line.kind() == Decl.Display.Entry.Kind.BUTTON ? entry.entry() : -1);
                }
            }
            int scale = scaleOf(declaration);
            int room = Math.max(1, wall.rows() * LINES_PER_PANEL / scale);
            int shown = Math.min(buttonOf.size(), room);
            float top = -(shown * LINE_UNITS) / 2;
            double centreY = wall.members().stream().mapToInt(BlockPos::getY).average().orElse(0) + 0.5;
            double textY = -(hit.y - centreY) / (TEXT_SCALE * scale);
            int line = (int) Math.floor((textY - top) / LINE_UNITS);
            if (line < 0 || line >= shown || buttonOf.get(line) < 0) {
                return false;
            }
            controller.pressDisplayButton(name, buttonOf.get(line), player);
            return true;
        }
        return false;
    }

    /** The renderer's measures, needed to find the line under a click. */
    private static final int LINES_PER_PANEL = 12;
    private static final int LINE_UNITS = 9;
    private static final float TEXT_SCALE = 0.006F;

    /** A scale that can actually be drawn. */
    private static int clampScale(int wanted) {
        return Math.max(1, Math.min(MAX_SCALE, wanted));
    }

    private Rendered compute() {
        // Only the wall's writing panel computes. The others stay empty —
        // otherwise the same text would stand six times one below the other,
        // and that is exactly what a wall should not be.
        dev.devpanda.factorynetwork.block.DisplayWall wall = wall();
        if (!wall.isAnchor(worldPosition)) {
            return new Rendered(List.of(), 1);
        }
        String name = wallName(wall);
        if (name.isBlank()) {
            return Rendered.of(Msg.of("msg.factorynetwork.display_block_entity.unnamed"));
        }
        // Two controllers on one cable both own the wall; the one whose
        // program draws it is meant.
        var owners = ControllerRegistry.allOwning(level, worldPosition);
        if (owners.isEmpty()) {
            return Rendered.of(Msg.of("msg.factorynetwork.display_block_entity.not_any_network"));
        }
        var controller = owners.stream()
                .filter(candidate -> candidate.program().declarations().stream()
                        .anyMatch(decl -> decl instanceof Decl.Display display && display.name().equals(name)))
                .findFirst()
                .orElse(owners.get(0));
        Decl.Display declaration = controller.program().declarations().stream()
                .filter(Decl.Display.class::isInstance)
                .map(Decl.Display.class::cast)
                .filter(candidate -> candidate.name().equals(name))
                .findFirst()
                .orElse(null);
        if (declaration == null) {
            return Rendered.of(Msg.of("msg.factorynetwork.display_block_entity.no_display", name));
        }

        DisplayValues values = controller.displayValues();
        List<DisplayLine> rendered = new ArrayList<>();
        for (DisplayValues.Line line : values.evaluate(declaration)) {
            rendered.add(format(line));
        }
        return new Rendered(rendered, scaleOf(declaration));
    }

    /**
     * The scale the program names for this panel.
     *
     * <p>The <b>last</b> one wins if someone writes two — the same rule as for
     * any duplicate entry: what stands further down is what the writer meant
     * last.
     */
    private static int scaleOf(Decl.Display declaration) {
        int found = 1;
        for (Decl.Display.Entry entry : declaration.entries()) {
            if (entry.kind() == Decl.Display.Entry.Kind.SCALE
                    && entry.value() instanceof dev.devpanda.factorynetwork.lang.ast.Expr.IntLit
                            number) {
                found = clampScale((int) number.value());
            }
        }
        return found;
    }

    /**
     * The wall this panel belongs to — even if it stands alone.
     *
     * <p><b>Computed at most once a second.</b> The renderer asks for every
     * frame and for every panel, the empty ones included: without the cache,
     * a wall of twenty panels would run a breadth-first search with fresh
     * lists twenty times per frame — exactly the work the distance limit
     * exists to prevent.
     *
     * <p>A second of lag is the same cadence at which the panel recomputes
     * its text. The frame hangs on the block state and changes at once; only
     * the layout of the text lags briefly behind, and that goes unnoticed
     * precisely because the text does too.
     */
    public dev.devpanda.factorynetwork.block.DisplayWall wall() {
        long now = level == null ? 0L : level.getGameTime();
        if (cachedWall != null && now - wallComputedAt < REFRESH_INTERVAL) {
            return cachedWall;
        }
        wallComputedAt = now;
        cachedWall = dev.devpanda.factorynetwork.block.DisplayWall.around(level, worldPosition,
                getBlockState().getValue(
                        net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING));
        return cachedWall;
    }

    /**
     * What the wall is called.
     *
     * <p>The first name that turns up in reading order. <b>Not that of the
     * writing panel:</b> whoever builds a wall and then labels one of them
     * has labeled it — which one it was should not matter. The labeling gun
     * sets the name on all of them anyway; this only catches the cases where
     * it was not the gun.
     */
    public String wallName(dev.devpanda.factorynetwork.block.DisplayWall wall) {
        for (net.minecraft.core.BlockPos member : wall.members()) {
            if (level.getBlockEntity(member) instanceof DisplayBlockEntity panel
                    && !panel.displayName.isBlank()) {
                return panel.displayName;
            }
        }
        return "";
    }

    /**
     * Brings a line into the form in which it is drawn.
     *
     * <p>The formatting happens here and not in the drawing code: this way
     * what finally stands there goes over the wire, and the client need not
     * know the language.
     */
    public static DisplayLine format(DisplayValues.Line line) {
        return new DisplayLine(formatText(line), line.icon(), line.grid());
    }

    /** The text of a line, with the colour codes it is drawn in. */
    private static String formatText(DisplayValues.Line line) {
        return switch (line.kind()) {
            case TITLE -> "§f§n" + line.label();
            case ROW -> "§7" + line.label() + " §f" + line.value();
            case TEXT -> "§f" + line.value();
            case PROGRESS -> "§7" + line.label() + " §a" + bar(line.fraction())
                    + " §f" + line.value();
            case INDICATOR -> (line.flag() ? "§a● " : "§8● ") + "§7" + line.label();
            case LIST -> "§7" + line.label() + " §f" + line.value();
            case CHART -> "§7" + line.label() + " §a" + line.value();
            case BUTTON -> "§8[" + line.label() + "]";
            // What a grid says when it is not drawn as one: how many kinds,
            // or why there is nothing.
            case ITEMS -> (line.grid().isEmpty() ? "§8" : "§7") + line.value();
            // Never reaches here — scale produces no line.
            case SCALE -> "";
        };
    }

    /** A bar made of blocks — Minecraft's font has no finer means. */
    private static String bar(double fraction) {
        int filled = (int) Math.round(Math.max(0, Math.min(1, fraction)) * 10);
        return "█".repeat(filled) + "§8" + "█".repeat(10 - filled);
    }

    // ---- Saving and transmitting ------------------------------------------

    @Override
    protected void loadAdditional(net.minecraft.world.level.storage.ValueInput input) {
        super.loadAdditional(input);
        loadFrom(dev.devpanda.factorynetwork.platform.Nbt.whole(input),
                dev.devpanda.factorynetwork.platform.Nbt.registries(input));
    }

    /** What used to be the tag-based loading; the keys are unchanged. */
    private void loadFrom(CompoundTag tag, HolderLookup.Provider registries) {
        displayName = Nbt.getString(tag, KEY_NAME);
        // Default when unspecified: a world from yesterday does not have the
        // key, and a panel with a scale of zero would be invisible.
        textScale = tag.contains(KEY_SCALE) ? clampScale(Nbt.getInt(tag, KEY_SCALE)) : 1;
        List<DisplayLine> loaded = new ArrayList<>();
        if (tag.contains(KEY_SHOWN)) {
            ListTag shown = Nbt.getList(tag, KEY_SHOWN, Tag.TAG_COMPOUND);
            for (int i = 0; i < shown.size(); i++) {
                loaded.add(DisplayLine.load(Nbt.compoundAt(shown, i)));
            }
        } else {
            // A panel saved before icons existed: text only. It is computed
            // afresh within a second anyway; reading it keeps the first frame
            // from being blank.
            ListTag list = Nbt.getList(tag, KEY_LINES, Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                loaded.add(DisplayLine.text(Nbt.stringAt(list, i)));
            }
        }
        lines = List.copyOf(loaded);
    }

    @Override
    protected void saveAdditional(net.minecraft.world.level.storage.ValueOutput output) {
        super.saveAdditional(output);
        CompoundTag tag = new CompoundTag();
        saveTo(tag, dev.devpanda.factorynetwork.platform.Nbt.registries(level));
        output.store(tag);
    }

    /** What used to be the tag-based saving; the keys are unchanged. */
    private void saveTo(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putString(KEY_NAME, displayName);
        tag.putInt(KEY_SCALE, textScale);
        ListTag list = new ListTag();
        lines.forEach(line -> list.add(line.save()));
        tag.put(KEY_SHOWN, list);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getUpdateTag(registries);
        saveTo(tag, registries);
        return tag;
    }

    @Override
    public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}

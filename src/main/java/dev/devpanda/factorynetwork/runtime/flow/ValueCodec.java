package dev.devpanda.factorynetwork.runtime.flow;

import dev.devpanda.factorynetwork.lang.Msg;
import dev.devpanda.factorynetwork.platform.Nbt;
import dev.devpanda.factorynetwork.runtime.ScriptError;
import dev.devpanda.factorynetwork.runtime.Value;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.List;

/**
 * Writes values out and reads them back.
 *
 * <p>Needed for the variables of a waiting flow. Unlike the network storage,
 * <b>nothing is silently skipped</b> here: if the item behind a variable is
 * missing because a mod was removed from the pack, the flow fails with a
 * clear message. A stock inventory may lose an entry; a variable that further
 * computation depends on must not quietly turn into something else.
 */
public final class ValueCodec {

    private static final String KEY_TYPE = "t";
    private static final String KEY_VALUE = "v";
    private static final String KEY_AMOUNT = "a";
    private static final String KEY_ITEMS = "i";

    private ValueCodec() {
    }

    public static CompoundTag write(Value value) {
        CompoundTag tag = new CompoundTag();
        switch (value) {
            case Value.Int number -> {
                tag.putString(KEY_TYPE, "int");
                tag.putLong(KEY_VALUE, number.value());
            }
            case Value.Decimal number -> {
                tag.putString(KEY_TYPE, "dec");
                tag.putDouble(KEY_VALUE, number.value());
            }
            case Value.Bool flag -> {
                tag.putString(KEY_TYPE, "bool");
                tag.putBoolean(KEY_VALUE, flag.value());
            }
            case Value.Text text -> {
                tag.putString(KEY_TYPE, "text");
                tag.putString(KEY_VALUE, text.value());
            }
            case Value.Duration duration -> {
                tag.putString(KEY_TYPE, "dur");
                tag.putLong(KEY_VALUE, duration.ticks());
            }
            // All three kinds through one path — and yet the same names as
            // before end up on disk: a waiting flow from an old world has to
            // find its variables again. Which name belongs to which kind is
            // ResourceKind's business.
            case Value.Resource resource -> {
                tag.putString(KEY_TYPE, resource.kind().tag());
                tag.putString(KEY_VALUE, resource.kind().idOf(resource.key()));
            }
            case Value.Selection selection -> {
                tag.putString(KEY_TYPE, selection.kind().selectionTag());
                ListTag keys = new ListTag();
                selection.keys().forEach(key -> keys.add(
                        net.minecraft.nbt.StringTag.valueOf(selection.kind().idOf(key))));
                tag.put(KEY_ITEMS, keys);
                tag.putLong(KEY_AMOUNT, selection.amount());
                // Only when there are any: a selection without conditions is
                // written exactly as before.
                if (selection.hasConditions()) {
                    ListTag conditions = new ListTag();
                    for (Value.Condition condition : selection.conditions()) {
                        CompoundTag one = new CompoundTag();
                        one.putString("Kind", condition.kind());
                        if (condition.id() != null) {
                            one.putString("Id", condition.id());
                        }
                        if (condition.text() != null) {
                            one.putString("Text", condition.text());
                        }
                        if (condition.percent() != null) {
                            one.putDouble("Percent", condition.percent());
                        }
                        one.putBoolean("Above", condition.above());
                        conditions.add(one);
                    }
                    tag.put("Conditions", conditions);
                }
            }
            case Value.Request request -> {
                tag.putString(KEY_TYPE, "req");
                tag.putString(KEY_VALUE, request.selector());
                tag.putLong(KEY_AMOUNT, request.amount());
            }
            case Value.Device device -> {
                tag.putString(KEY_TYPE, "dev");
                tag.putString(KEY_VALUE, device.name());
            }
            // A group carries only its name, and that is exactly why it
            // survives the restart unharmed: who is in it today is decided
            // afresh by the network at the next look.
            case Value.Group group -> {
                tag.putString(KEY_TYPE, "grp");
                tag.putString(KEY_VALUE, group.name());
            }
            case Value.DeviceSlots view -> {
                tag.putString(KEY_TYPE, "slots");
                tag.putString(KEY_VALUE, view.device());
                tag.putIntArray(KEY_ITEMS,
                        view.slots().stream().mapToInt(Integer::intValue).toArray());
            }
            case Value.Builtin builtin -> {
                tag.putString(KEY_TYPE, "builtin");
                tag.putString(KEY_VALUE, builtin.name());
            }
            case Value.ValueList list -> {
                tag.putString(KEY_TYPE, "list");
                ListTag entries = new ListTag();
                list.entries().forEach(entry -> entries.add(write(entry)));
                tag.put(KEY_ITEMS, entries);
            }
            case Value.Nothing ignored -> tag.putString(KEY_TYPE, "nothing");
        }
        return tag;
    }

    public static Value read(CompoundTag tag) {
        String type = Nbt.getString(tag, KEY_TYPE);
        // Resources first: their names belong to the kind, and which kind
        // belongs to a name is known to the registry. Without this detour
        // every new kind would mean one more line in this codec.
        var kind = dev.devpanda.factorynetwork.runtime.ResourceKinds.byTag(type);
        if (kind != null) {
            return kind.tag().equals(type)
                    ? new Value.Resource(kind, kind.fromId(Nbt.getString(tag, KEY_VALUE)))
                    : readSelection(kind, tag);
        }
        return switch (type) {
            case "int" -> new Value.Int(Nbt.getLong(tag, KEY_VALUE));
            case "dec" -> new Value.Decimal(Nbt.getDouble(tag, KEY_VALUE));
            case "bool" -> new Value.Bool(Nbt.getBoolean(tag, KEY_VALUE));
            case "text" -> new Value.Text(Nbt.getString(tag, KEY_VALUE));
            case "dur" -> new Value.Duration(Nbt.getLong(tag, KEY_VALUE));
            case "req" -> new Value.Request(Nbt.getString(tag, KEY_VALUE), Nbt.getLong(tag, KEY_AMOUNT));
            case "dev" -> new Value.Device(Nbt.getString(tag, KEY_VALUE));
            case "grp" -> new Value.Group(Nbt.getString(tag, KEY_VALUE));
            case "slots" -> new Value.DeviceSlots(Nbt.getString(tag, KEY_VALUE),
                    java.util.Arrays.stream(Nbt.getIntArray(tag, KEY_ITEMS)).boxed().toList());
            case "builtin" -> new Value.Builtin(Nbt.getString(tag, KEY_VALUE));
            case "list" -> readList(tag);
            case "nothing" -> Value.Nothing.get();
            // A kind nobody knows any more. Since the registry became open,
            // this is the more likely case: it is not the codec that is
            // broken, but the mod that brought this kind is missing.
            default -> throw new ScriptError(
                    Msg.of("msg.factorynetwork.value_codec.nobody_here_knows_this_kind_value",
                            type),
                    Msg.of("msg.factorynetwork.value_codec.waiting_flow_was_holding_was_mod"));
        };
    }

    /**
     * A selection, entry by entry.
     *
     * <p>Whether an id is checked against a registry is decided by the kind —
     * and that is the only difference left over from the three readers. It
     * lives in {@code ResourceKind.fromId}.
     */
    private static Value readSelection(
            dev.devpanda.factorynetwork.runtime.ResourceKind kind, CompoundTag tag) {
        ListTag entries = Nbt.getList(tag, KEY_ITEMS, Tag.TAG_STRING);
        List<Object> resolved = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            resolved.add(kind.fromId(Nbt.stringAt(entries, i)));
        }
        List<Value.Condition> conditions = new ArrayList<>();
        ListTag written = Nbt.getList(tag, "Conditions", Tag.TAG_COMPOUND);
        for (int i = 0; i < written.size(); i++) {
            CompoundTag one = written.getCompoundOrEmpty(i);
            conditions.add(new Value.Condition(Nbt.getString(one, "Kind"),
                    one.contains("Id") ? Nbt.getString(one, "Id") : null,
                    one.contains("Text") ? Nbt.getString(one, "Text") : null,
                    one.contains("Percent") ? one.getDoubleOr("Percent", 0) : null,
                    one.getBooleanOr("Above", true)));
        }
        return new Value.Selection(kind, List.copyOf(resolved), Nbt.getLong(tag, KEY_AMOUNT), conditions);
    }

    private static Value readList(CompoundTag tag) {
        ListTag entries = Nbt.getList(tag, KEY_ITEMS, Tag.TAG_COMPOUND);
        List<Value> values = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            values.add(read(Nbt.compoundAt(entries, i)));
        }
        return new Value.ValueList(List.copyOf(values));
    }

}

package dev.devpanda.factorynetwork.runtime;

import dev.devpanda.factorynetwork.util.Texts;
import dev.devpanda.factorynetwork.lang.Msg;
import dev.devpanda.factorynetwork.lang.Span;
import dev.devpanda.factorynetwork.lang.ast.Expr;
import dev.devpanda.factorynetwork.network.FactoryGraph;
import dev.devpanda.factorynetwork.network.NetworkFluids;
import dev.devpanda.factorynetwork.network.NetworkStorage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Connects the interpreter to the world.
 *
 * <p>Everything the interpreter knows about Minecraft goes through this
 * class. That is why the language can be checked in ordinary tests: there, a
 * different implementation stands in this place.
 */
public final class WorldHost implements Interpreter.Host {

    private final Level level;
    private final FactoryGraph graph;
    private final NetworkStorage storage;
    private final NetworkFluids fluidStorage;

    /**
     * All stocks of the network, by kind.
     *
     * <p>The two named fields above point into it. It is consulted where
     * the kind is only known at runtime — with {@code count}, say, which is
     * the same question for items, fluids and chemicals.
     */
    private final dev.devpanda.factorynetwork.network.NetworkStores stores;

    /**
     * The network's power reserve; set by the controller.
     *
     * <p>Supplied later, like the chemical store. If it is missing, that is
     * not an empty network but no network at all — and then {@code
     * network.power} speaks up instead of inventing a zero.
     */
    private dev.devpanda.factorynetwork.network.NetworkPower power;

    public void setPower(dev.devpanda.factorynetwork.network.NetworkPower store) {
        this.power = store;
    }

    /**
     * The name under which the network shows up in other mods' logs.
     *
     * <p>Fixed, not random: claim mods recognise an actor by its id, and a
     * network that had a different name after every restart could never be
     * whitelisted in any protected zone.
     */
    private static final com.mojang.authlib.GameProfile CLICKER =
            new com.mojang.authlib.GameProfile(
                    java.util.UUID.fromString("f4c704e7-0000-4000-8000-000000000001"),
                    "[factorynetwork]");

    /**
     * {@code altar.click()} — a right-click on the machine.
     *
     * <p><b>Via the full path, not the shortcut.</b> Calling
     * {@code useWithoutItem} directly would be shorter, but it would not
     * fire {@code PlayerInteractEvent.RightClickBlock} — and that is exactly
     * what the protection mods hook into. This mod does not protect the
     * world itself ("that is what protection mods are for", says the label
     * gun); then it must at least leave the way open for those that do.
     *
     * <p><b>No window opens.</b> Clicking a block that would open a menu
     * yields {@code true} and shows nothing: for a player that does not
     * exist, {@code openMenu} has no effect. What an inventory holds is
     * fetched with {@code move}, not with a click.
     */
    @Override
    public boolean clickAt(String device) {
        var connector = connectorFor(device);
        if (connector == null
                || !(connector.level() instanceof net.minecraft.server.level.ServerLevel server)) {
            throw new ScriptError(Msg.of("msg.factorynetwork.network_check.nothing_network_called", device),
                    Msg.of("msg.factorynetwork.world_host.click_goes_device_that_network"));
        }
        var position = connector.pos();
        var facing = connector.facing();
        var target = position.relative(facing);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory
                .get(server, CLICKER);
        // Reach is checked since 1.21: a player at the origin clicks into
        // thin air, and the call would return without effect.
        player.setPos(position.getX() + 0.5, position.getY(), position.getZ() + 0.5);
        var hit = new net.minecraft.world.phys.BlockHitResult(
                net.minecraft.world.phys.Vec3.atCenterOf(target)
                        .relative(facing.getOpposite(), 0.5),
                facing.getOpposite(), target, false);
        var result = player.gameMode.useItemOn(player, server,
                net.minecraft.world.item.ItemStack.EMPTY,
                net.minecraft.world.InteractionHand.MAIN_HAND, hit);
        return result.consumesAction();
    }

    /** Where a world verb acts: the block in front of a connector, and the hand that does it. */
    private record Reach(net.minecraft.server.level.ServerLevel server,
                         net.minecraft.core.BlockPos target,
                         net.minecraft.core.Direction facing,
                         net.neoforged.neoforge.common.util.FakePlayer player,
                         dev.devpanda.factorynetwork.block.entity.ConnectorPart part,
                         String device) {

        /** The same hand, aimed at another block of the area. */
        Reach at(net.minecraft.core.BlockPos other) {
            return new Reach(server, other, facing, player, part, device);
        }

        /**
         * The blocks the work upgrade reaches: the one in front, or with
         * area upgrades a square of 3×3 or 5×5 in the plane facing the
         * connector.
         */
        java.util.List<net.minecraft.core.BlockPos> area() {
            int radius = Math.min(2, part.arm(dev.devpanda.factorynetwork.upgrade.Arm.AREA).getCount());
            if (radius == 0) {
                return java.util.List.of(target);
            }
            net.minecraft.core.Direction first;
            net.minecraft.core.Direction second;
            switch (facing.getAxis()) {
                case Y -> {
                    first = net.minecraft.core.Direction.EAST;
                    second = net.minecraft.core.Direction.SOUTH;
                }
                case X -> {
                    first = net.minecraft.core.Direction.SOUTH;
                    second = net.minecraft.core.Direction.UP;
                }
                default -> {
                    first = net.minecraft.core.Direction.EAST;
                    second = net.minecraft.core.Direction.UP;
                }
            }
            java.util.List<net.minecraft.core.BlockPos> blocks = new java.util.ArrayList<>();
            for (int a = -radius; a <= radius; a++) {
                for (int b = -radius; b <= radius; b++) {
                    blocks.add(target.relative(first, a).relative(second, b));
                }
            }
            return blocks;
        }

        /** The upgrade this verb needs; says so if it is missing. */
        ItemStack arm(dev.devpanda.factorynetwork.upgrade.Arm kind) {
            ItemStack found = part.arm(kind);
            if (found.isEmpty()) {
                throw new ScriptError(Msg.of("msg.factorynetwork.world_host.has_no", device,
                        kind == dev.devpanda.factorynetwork.upgrade.Arm.COMBAT
                                ? Msg.of("msg.factorynetwork.world_host.combat_upgrade") : Msg.of("msg.factorynetwork.world_host.work_upgrade")),
                        Msg.of("msg.factorynetwork.network_check.right_click_connector_with_upgrade_install"));
            }
            return found;
        }

        net.minecraft.world.phys.BlockHitResult hit() {
            return new net.minecraft.world.phys.BlockHitResult(
                    net.minecraft.world.phys.Vec3.atCenterOf(target)
                            .relative(facing.getOpposite(), 0.5),
                    facing.getOpposite(), target, false);
        }
    }

    /**
     * The same hand as {@link #clickAt}: the network's fake player, standing
     * on the connector, so that protection mods see every verb as theirs.
     */
    private Reach reach(String device) {
        var connector = connectorFor(device);
        if (connector == null
                || !(connector.level() instanceof net.minecraft.server.level.ServerLevel server)) {
            throw new ScriptError(Msg.of("msg.factorynetwork.network_check.nothing_network_called", device),
                    Msg.of("msg.factorynetwork.world_host.mining_placing_using_attacking_start_from"));
        }
        var position = connector.pos();
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(server, CLICKER);
        player.setPos(position.getX() + 0.5, position.getY(), position.getZ() + 0.5);
        return new Reach(server, position.relative(connector.facing()), connector.facing(), player,
                connector, device);
    }

    /** What one act of an arm costs the network, in FE. */
    public static final int ARM_COST = 100;

    /** Pays for one act; {@code false} if the network cannot. Without a network it is free. */
    private boolean pay(int amount) {
        if (power == null) {
            return true;
        }
        int taken = power.take(amount);
        if (taken < amount) {
            power.fill(taken);
            return false;
        }
        return true;
    }

    /**
     * The tool for a verb: the one the program names from the store, or
     * else the upgrade itself with its enchantments. {@code null} if the
     * store lacks what was named.
     */
    private ItemStack toolFor(Reach reach, dev.devpanda.factorynetwork.upgrade.Arm kind, Value named) {
        ItemStack upgrade = reach.arm(kind);
        if (named == null || named instanceof Value.Nothing) {
            return upgrade.copy();
        }
        return takeOne(named);
    }

    /** Empties the hand, giving back to the store only what came from it. */
    private void putAway(Reach reach, boolean fromUpgrade) {
        if (fromUpgrade) {
            reach.player().setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        emptyHands(reach);
    }

    /**
     * One of the selection out of the storage, or an empty hand for nothing.
     * {@code null} if the selection names something the storage lacks.
     */
    private ItemStack takeOne(Value selection) {
        if (selection == null || selection instanceof Value.Nothing) {
            return ItemStack.EMPTY;
        }
        var key = storage.firstPresent(itemsOf(selection), conditionOf(selection));
        if (key == null || storage.extract(key, 1) < 1) {
            return null;
        }
        return key.toStack(1);
    }

    /** Into the storage; what does not fit falls in front of the device. */
    private void store(Reach reach, ItemStack stack) {
        if (stack.isEmpty()) {
            return;
        }
        long left = storage.insert(stack);
        if (left > 0) {
            net.minecraft.world.level.block.Block.popResource(reach.server(), reach.target(),
                    stack.copyWithCount((int) left));
        }
    }

    /** Empties the hand and the pockets into the storage — the fake player keeps nothing. */
    private void emptyHands(Reach reach) {
        var inventory = reach.player().getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            store(reach, inventory.removeItemNoUpdate(slot));
        }
    }

    /**
     * {@code feld.mine()} — breaks the block in front of the connector.
     *
     * <p><b>The break event goes out first</b>, as for a player: a claim
     * that forbids it gets its say. The drops are those a player with this
     * tool would get — stone without a pickaxe yields nothing — and they go
     * into the storage instead of onto the ground.
     */
    @Override
    public boolean mineAt(String device, Value tool) {
        Reach reach = reach(device);
        reach.arm(dev.devpanda.factorynetwork.upgrade.Arm.WORK);
        boolean any = false;
        for (var block : reach.area()) {
            any |= mineOne(reach.at(block), tool);
        }
        return any;
    }

    private boolean mineOne(Reach reach, Value tool) {
        var server = reach.server();
        var state = server.getBlockState(reach.target());
        if (state.isAir() || state.getDestroySpeed(server, reach.target()) < 0) {
            return false;
        }
        boolean fromUpgrade = tool == null || tool instanceof Value.Nothing;
        ItemStack held = toolFor(reach, dev.devpanda.factorynetwork.upgrade.Arm.WORK, tool);
        if (held == null) {
            return false;
        }
        if (!pay(ARM_COST)) {
            store(reach, fromUpgrade ? ItemStack.EMPTY : held);
            return false;
        }
        var player = reach.player();
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, held);
        try {
            if (net.neoforged.neoforge.common.CommonHooks.fireBlockBreak(server,
                    net.minecraft.world.level.GameType.SURVIVAL, player, reach.target(), state)
                    .isCanceled()) {
                return false;
            }
            var entity = server.getBlockEntity(reach.target());
            var drops = net.minecraft.world.level.block.Block.getDrops(state, server,
                    reach.target(), entity, player, held);
            if (!server.destroyBlock(reach.target(), false, player)) {
                return false;
            }
            if (!held.isEmpty()) {
                held.mineBlock(server, state, reach.target(), player);
            }
            drops.forEach(drop -> store(reach, drop));
            return true;
        } finally {
            putAway(reach, fromUpgrade);
        }
    }

    /**
     * {@code feld.place(item:wheat_seeds)} — sets a block in front of the
     * connector, through the item's own placement: seeds want farmland, a
     * torch a wall, and the place event goes out for protection mods.
     */
    @Override
    public boolean placeAt(String device, Value block) {
        Reach reach = reach(device);
        reach.arm(dev.devpanda.factorynetwork.upgrade.Arm.WORK);
        boolean any = false;
        for (var spot : reach.area()) {
            any |= placeOne(reach.at(spot), block);
        }
        return any;
    }

    private boolean placeOne(Reach reach, Value block) {
        if (!reach.server().getBlockState(reach.target()).canBeReplaced()) {
            return false;
        }
        ItemStack held = takeOne(block);
        if (held == null || held.isEmpty()) {
            return false;
        }
        if (!pay(ARM_COST)) {
            store(reach, held);
            return false;
        }
        var player = reach.player();
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, held);
        try {
            return held.useOn(new net.minecraft.world.item.context.UseOnContext(player,
                    net.minecraft.world.InteractionHand.MAIN_HAND, reach.hit())).consumesAction();
        } finally {
            emptyHands(reach);
        }
    }

    /**
     * {@code feld.use(item:bone_meal)} — a right-click with something in
     * hand. What the hand holds after, a filled bucket for one, goes back.
     */
    @Override
    public boolean useAt(String device, Value item) {
        Reach reach = reach(device);
        reach.arm(dev.devpanda.factorynetwork.upgrade.Arm.WORK);
        boolean any = false;
        for (var spot : reach.area()) {
            any |= useOne(reach.at(spot), item);
        }
        return any;
    }

    private boolean useOne(Reach reach, Value item) {
        ItemStack held = takeOne(item);
        if (held == null) {
            return false;
        }
        if (!pay(ARM_COST)) {
            store(reach, held);
            return false;
        }
        var player = reach.player();
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, held);
        try {
            return player.gameMode.useItemOn(player, reach.server(), held,
                    net.minecraft.world.InteractionHand.MAIN_HAND, reach.hit()).consumesAction();
        } finally {
            emptyHands(reach);
        }
    }

    /**
     * {@code falle.attack(item:diamond_sword)} — hits every creature in the
     * block in front of the connector.
     *
     * <p><b>Never a player.</b> A program that hits whoever walks past
     * would be a trap against people, and that is not what this is for.
     *
     * <p>The damage is the weapon's, without the cooldown: a fake player
     * never ticks, and its swing would otherwise stay at the weakest. What
     * the creatures drop is collected into the storage.
     */
    @Override
    public long attackAt(String device, Value tool) {
        Reach reach = reach(device);
        reach.arm(dev.devpanda.factorynetwork.upgrade.Arm.COMBAT);
        boolean fromUpgrade = tool == null || tool instanceof Value.Nothing;
        ItemStack held = toolFor(reach, dev.devpanda.factorynetwork.upgrade.Arm.COMBAT, tool);
        if (held == null) {
            return 0;
        }
        if (!pay(ARM_COST)) {
            store(reach, fromUpgrade ? ItemStack.EMPTY : held);
            return 0;
        }
        var player = reach.player();
        var server = reach.server();
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, held);
        var box = new net.minecraft.world.phys.AABB(reach.target());
        long hit = 0;
        // Only what the hits bring forth: items already lying there belong
        // to someone else's farm.
        var lying = new java.util.HashSet<java.util.UUID>();
        server.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                box.inflate(1.0)).forEach(drop -> lying.add(drop.getUUID()));
        try {
            float damage = (float) held.getAttributeModifiers().compute(
                    net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE, 1.0,
                    net.minecraft.world.entity.EquipmentSlot.MAINHAND);
            for (var creature : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box,
                    entity -> entity.isAlive()
                            && !(entity instanceof net.minecraft.world.entity.player.Player))) {
                var source = server.damageSources().playerAttack(player);
                // Sharpness, smite and the like, as on a sword in a hand.
                float dealt = net.minecraft.world.item.enchantment.EnchantmentHelper
                        .modifyDamage(server, held, creature, source, damage);
                if (creature.hurtServer(server, source, dealt)) {
                    hit++;
                    // Fire aspect, knockback.
                    net.minecraft.world.item.enchantment.EnchantmentHelper
                            .doPostAttackEffects(server, creature, source);
                    if (!held.isEmpty()) {
                        held.hurtEnemy(creature, player);
                    }
                }
            }
            for (var drop : server.getEntitiesOfClass(
                    net.minecraft.world.entity.item.ItemEntity.class, box.inflate(1.0),
                    drop -> !lying.contains(drop.getUUID()))) {
                store(reach, drop.getItem().copy());
                drop.discard();
            }
            return hit;
        } finally {
            putAway(reach, fromUpgrade);
        }
    }

    @Override
    public long networkPower() {
        if (power == null) {
            return Interpreter.Host.super.networkPower();
        }
        return power.stored();
    }

    @Override
    public long networkCapacity() {
        if (power == null) {
            return Interpreter.Host.super.networkCapacity();
        }
        return power.capacity();
    }
    private final List<LogEntry> logs = new ArrayList<>();

    /**
     * Who is currently writing.
     *
     * <p>Set by the caller before executing: the flow engine per flow, the
     * worker runtime per worker, the terminal per call.
     */
    private String logSource = "";

    /**
     * Where the lines go, or {@code null}.
     *
     * <p><b>Pass on immediately instead of collecting.</b> There are several
     * hosts — one for the workers, one for the flow engine, one per call from
     * the terminal —, and whoever wants to collect from them has to remember
     * every single place. Exactly one of them was forgotten, and the flows'
     * messages never arrived.
     */
    private java.util.function.Consumer<LogEntry> logSink;

    /**
     * The network's global values, or {@code null}.
     *
     * <p>They live in the controller and not here: a host is built for one
     * run, the values outlive it. What is held here is the map itself, not a
     * copy — whoever writes, writes into the controller.
     *
     * <p>{@code null} for calls without a controller. Then there are no
     * global values, which is something other than "none declared": the
     * interpreter reports an unknown name, which is correct.
     */
    private final java.util.Map<String, Value> globals;

    /** What to do when a global value has changed. */
    private final Runnable onGlobalChanged;

    /**
     * The network's device groups, resolved.
     *
     * <p>The same ones the workers use — including their pointer for
     * {@code round_robin}. Two resolutions side by side would mean two
     * orderings: a {@code move to crushers} from a function and a worker on
     * the same group would then each rotate on their own, and both would
     * always hit the same device first.
     */
    private Map<String, DeviceGroup> groups = Map.of();

    /**
     * Whom to notify that the network has written into a device.
     *
     * <p>The controller then updates the baseline for
     * {@code device_output}. Without a receiver — in calls without a
     * controller — the inventories remain unchanged.
     */
    private java.util.function.Consumer<String> onDeviceFilled;

    /**
     * Who accepts a crafting request, or {@code null}.
     *
     * <p>The controller: the jobs live there. Without it — in calls without a
     * network — there is no crafting, and {@code craft} returns zero instead
     * of an id that belongs to nothing.
     */
    private java.util.function.ToLongBiFunction<Item, Integer> crafting;

    /** Set by the controller. */
    public void setCrafting(java.util.function.ToLongBiFunction<Item, Integer> accept) {
        this.crafting = accept;
    }

    /**
     * Where whatever found no home goes. Set by the controller.
     *
     * <p><b>Without this receiver the goods die with the error.</b> Taking
     * from a machine that does not take back leaves the remainder in hand —
     * and a thrown {@link ScriptError} takes it along.
     */
    public void setHoldBack(java.util.function.Consumer<ItemStack> sink) {
        this.holdBack = sink;
    }

    private java.util.function.Consumer<ItemStack> holdBack;

    public WorldHost(Level level, FactoryGraph graph,
            dev.devpanda.factorynetwork.network.NetworkStores stores,
            java.util.Map<String, Value> globals, Runnable onGlobalChanged) {
        this.level = level;
        this.graph = graph;
        this.stores = stores == null
                ? new dev.devpanda.factorynetwork.network.NetworkStores() : stores;
        this.storage = this.stores.items();
        this.fluidStorage = this.stores.fluids();
        this.globals = globals;
        this.onGlobalChanged = onGlobalChanged;
    }

    public WorldHost(Level level, FactoryGraph graph,
            dev.devpanda.factorynetwork.network.NetworkStores stores) {
        this(level, graph, stores, null, null);
    }

    @Override
    public Value global(String name) {
        return globals == null ? null : globals.get(name);
    }

    @Override
    public void setGlobal(String name, Value value) {
        if (globals == null) {
            return;
        }
        globals.put(name, value);
        // Without this the value would be lost on the next save: the
        // BlockEntity knows nothing about something having happened in its
        // map.
        if (onGlobalChanged != null) {
            onGlobalChanged.run();
        }
    }

    public List<LogEntry> logs() {
        return List.copyOf(logs);
    }

    /**
     * {@code crusher_1.insert(64 item:iron_ore)}
     *
     * <p><b>The same path as {@code move … from storage to gerät}</b>, just
     * written more briefly. That is no accident but the reason a single line
     * suffices here: the selection, the amount arithmetic, the distinction
     * between items and fluids — all of it is already in {@link #move}. A
     * second version alongside would drift apart.
     */
    @Override
    public long insertInto(String device, Value selection) {
        return move(selection, new Value.Builtin("storage"), new Value.Device(device));
    }

    /**
     * {@code storage.items()} — what is stored in the network.
     *
     * <p>The order is the storage's own, not a sorted one: anyone who wants
     * ordering needs {@code sort}, which does not exist yet. A silent sort
     * here would be a promise nobody asked for and one that would get in the
     * way later.
     */
    @Override
    public List<Value> storedItems() {
        List<Value> found = new ArrayList<>();
        storage.byItem().forEach((item, count) ->
                found.add(Value.Selection.ofItems(List.of(item), count)));
        return found;
    }

    /**
     * {@code crusher_1.items()}
     *
     * <p>What lies in the device, as a list of amounts. Empty slots are left
     * out — a chest with twenty-seven slots and three ingots in it should
     * yield three entries, not twenty-seven.
     *
     * <p>A device without an inventory yields an empty list and no error:
     * whether one exists is stated by the profile in the editor, and a
     * program that iterates over an empty device simply does nothing.
     */
    /**
     * {@code brecher_1.slots(1..5)} — what lies in particular slots.
     *
     * <p>Via the undivided inventory, not via the side: anyone who writes a
     * slot number knows the machine, and one connector per machine should
     * suffice.
     *
     * <p>Empty slots are left out, as with {@link #itemsIn} — a chest with
     * twenty-seven slots and three ingots should yield three entries. A
     * number that does not exist is skipped: the number of slots is up to
     * the foreign machine, and a range reaching beyond it is not a program
     * error.
     */
    @Override
    public List<Value> itemsInSlots(String device, List<Integer> slots) {
        dev.devpanda.factorynetwork.block.entity.ConnectorPart connector = connectorFor(device);
        if (connector == null) {
            return List.of();
        }
        IItemHandler handler = connector.machineInventoryAll();
        if (handler == null) {
            return List.of();
        }
        List<Value> found = new ArrayList<>();
        for (int slot : slots) {
            if (slot < 0 || slot >= handler.getSlots()) {
                continue;
            }
            ItemStack stack = handler.getStackInSlot(slot);
            if (!stack.isEmpty()) {
                found.add(Value.Selection.ofItems(
                        List.of(stack.getItem()), stack.getCount()));
            }
        }
        return List.copyOf(found);
    }

    @Override
    public List<Value> itemsIn(String device) {
        IItemHandler handler = handlerOf(new Value.Device(device));
        if (handler == null) {
            return List.of();
        }
        List<Value> found = new ArrayList<>();
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (!stack.isEmpty()) {
                found.add(Value.Selection.ofItems(
                        List.of(stack.getItem()), stack.getCount()));
            }
        }
        return found;
    }

    @Override
    public long move(Value amount, Value from, Value to) {
        // The kind first: water and stone take different paths, and a fluid
        // selector that ends up in item resolution matches nothing — which
        // there would be indistinguishable from "no filter".
        ResourceKind kind = ResourceKind.of(amount);
        if (kind == ResourceKinds.FLUID) {
            return moveFluid(amount, from, to);
        }
        // Every kind that is neither item nor fluid goes via the second axis,
        // which whoever brings the kind provides — chemicals included. Without
        // these lines it would run into item resolution — and what matches
        // nobody there would mean "no filter".
        if (kind != null && kind != ResourceKinds.ITEM) {
            return moveForeign(kind, amount, from, to);
        }
        List<Item> items = itemsOf(amount);
        long limit = amountOf(amount);
        java.util.function.Predicate<ItemStack> test = conditionOf(amount);

        IItemHandler source = from == null ? null : handlerOf(from);
        IItemHandler target = handlerOf(to);
        boolean fromStorage = isStorage(from);
        boolean toStorage = isStorage(to);

        if (fromStorage && toStorage) {
            return 0;
        }
        if (fromStorage) {
            if (items.isEmpty()) {
                // "all" is the one answer to this question: whoever writes
                // it has said what is to be moved — namely everything.
                // Without this branch the message below would confront a
                // program in which the selection is spelled out explicitly.
                if (isEverything(amount)) {
                    items = List.copyOf(storage.byItem().keySet());
                } else {
                    throw new ScriptError(Msg.of("msg.factorynetwork.world_host.from_storage_has_say_what_moved"),
                            Msg.of("msg.factorynetwork.world_host.for_example_move_64_item_iron"));
                }
            }
            long moved = 0;
            // Over the entries and not over the kinds: what is chosen here
            // goes into the machine as a stack. If only the id were used, a
            // named hoe would arrive as a bare one.
            for (var key : List.copyOf(storage.contents().keySet())) {
                if (moved >= limit) {
                    break;
                }
                if (!items.isEmpty() && !items.contains(key.item())) {
                    continue;
                }
                if (test != null && !test.test(key.toStack(1))) {
                    continue;
                }
                long available = Math.min(
                        Math.min(limit - moved, key.maxStackSize()), storage.count(key));
                if (available <= 0) {
                    continue;
                }
                ItemStack rest = Handoffs.insertInto(target, key.toStack((int) available));
                long accepted = available - rest.getCount();
                // The same case as with the worker: the stock shows what a
                // storage bus sees, and a foreign inventory may keep its
                // contents. What did not actually come out is already in the
                // target and has to come back out of there.
                long taken = storage.extract(key, accepted);
                if (taken < accepted) {
                    warnStranded(Handoffs.pullBack(target, key, accepted - taken));
                }
                moved += taken;
            }
            return moved;
        }
        if (toStorage) {
            return drainInto(source, items, limit, test);
        }
        return transfer(source, target, items, limit, test);
    }

    /**
     * What a stack must carry for this selection — enchanted, damaged,
     * named …; {@code null} for none. Only a resolved selection carries
     * conditions; a plain written selector never does.
     */
    private static java.util.function.Predicate<ItemStack> conditionOf(Value value) {
        return value instanceof Value.Selection selection && selection.hasConditions()
                ? SelectionConditions.of(selection.conditions()) : null;
    }

    /**
     * Moves a kind that a foreign mod brought along.
     *
     * <p><b>Via the network storage, even from device to device.</b> The
     * same restraint as with chemicals: without the intermediate stop there
     * would need to be a third path for the same operation, and whatever got
     * lost on the way would have gone uncounted. Whether that remains the
     * right answer is a product question and is discussed in
     * {@code maschinenzugriff.md}.
     */
    private long moveForeign(ResourceKind kind, Value amount, Value from, Value to) {
        var machine = kind.machine();
        if (machine == dev.devpanda.factorynetwork.network.MachineAccess.NONE) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.cannot_moved_at_any_machine",
                    kind.prefix()),
                    Msg.of("msg.factorynetwork.world_host.mod_that_adds_this_kind_has"));
        }
        List<?> keys = keysOf(kind, amount);
        long limit = amountOf(amount);
        var store = stores.of(kind);
        boolean fromStorage = isStorage(from);
        boolean toStorage = isStorage(to);
        if (fromStorage && toStorage) {
            return 0;
        }
        if (fromStorage) {
            var target = machineOf(to);
            return machine.fill(store, target.level(), target.pos(), target.side(), keys, limit);
        }
        if (toStorage) {
            var source = machineOf(from);
            return machine.drain(source.level(), source.pos(), source.side(), keys, store, limit);
        }
        var source = machineOf(from);
        var target = machineOf(to);
        long pulled = machine.drain(source.level(), source.pos(), source.side(), keys, store, limit);
        if (pulled <= 0) {
            return 0;
        }
        return machine.fill(store, target.level(), target.pos(), target.side(), keys, pulled);
    }

    /**
     * Does it explicitly say {@code all}?
     *
     * <p>Remains a question of its own: {@code all} is not a resource kind
     * but the declaration that there is no filter.
     */
    private static boolean isEverything(Value value) {
        return value instanceof Value.Request request
                && request.kind() == Value.Request.Kind.ALL;
    }

    /**
     * Where a machine stands and from which side the connector faces it —
     * and in which world: behind a bridge or a hall port that is not the
     * controller's.
     */
    private record Machine(Level level, BlockPos pos, net.minecraft.core.Direction side) {
    }

    private Machine machineOf(Value value) {
        if (value instanceof Value.Group group) {
            return machineOf(memberFor(group));
        }
        if (!(value instanceof Value.Device device)) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.move_missing_machine"),
                    Msg.of("msg.factorynetwork.world_host.for_example_move_1000_chemical_mekanism"));
        }
        var connector = connectorFor(device.name());
        if (connector == null) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.connector_cannot_reached",
                    device.name()),
                    Msg.of("msg.factorynetwork.world_host.perhaps_its_chunk_not_loaded_right"));
        }
        // The facing comes from the part and no longer from the BlockState:
        // up to six sit on one cable block, and each points somewhere else.
        net.minecraft.core.Direction facing = connector.facing();
        return new Machine(connector.level(), connector.pos().relative(facing), facing.getOpposite());
    }

    // ---- Fluids -----------------------------------------------------------

    /**
     * Moves fluid, in millibuckets.
     *
     * <p>The shape mirrors the item path: check first, then fill, then
     * actually extract. It could not work any other way — a tank that takes
     * half must not cause the other half to vanish.
     */
    private long moveFluid(Value amount, Value from, Value to) {
        List<Fluid> fluids = fluidsOf(amount);
        long limit = amountOf(amount);
        boolean fromStorage = isStorage(from);
        boolean toStorage = isStorage(to);
        if (fromStorage && toStorage) {
            return 0;
        }
        if (fromStorage) {
            return fillFromNetwork(fluids, limit, tankOf(to));
        }
        if (toStorage) {
            return drainIntoNetwork(tankOf(from), fluids, limit);
        }
        return transferFluid(tankOf(from), tankOf(to), fluids, limit);
    }

    private long fillFromNetwork(List<Fluid> fluids, long limit, IFluidHandler target) {
        long moved = 0;
        for (Fluid fluid : fluids) {
            if (moved >= limit) {
                break;
            }
            long available = Math.min(limit - moved, fluidStorage.count(fluid));
            if (available <= 0) {
                continue;
            }
            FluidStack offered = new FluidStack(fluid, (int) Math.min(available, Integer.MAX_VALUE));
            int accepted = target.fill(offered, IFluidHandler.FluidAction.EXECUTE);
            if (accepted <= 0) {
                continue;
            }
            fluidStorage.extract(fluid, accepted);
            moved += accepted;
        }
        return moved;
    }

    private long drainIntoNetwork(IFluidHandler source, List<Fluid> fluids, long limit) {
        source = dev.devpanda.factorynetwork.network.link.KeyedFluids.narrow(source, fluids);
        long moved = 0;
        for (int tank = 0; tank < source.getTanks() && moved < limit; tank++) {
            FluidStack inside = source.getFluidInTank(tank);
            if (inside.isEmpty() || !fluids.contains(inside.getFluid())) {
                continue;
            }
            // First ask how much the storage will take, only then drain — a
            // drained fluid cannot be put back.
            long asked = Math.min(limit - moved, inside.getAmount());
            long fits = fluidStorage.room(inside.getFluid(), asked);
            if (fits <= 0) {
                continue;
            }
            FluidStack wanted = new FluidStack(inside.getFluid(), (int) fits);
            FluidStack taken = source.drain(wanted, IFluidHandler.FluidAction.EXECUTE);
            if (taken.isEmpty()) {
                continue;
            }
            fluidStorage.insert(taken.getFluid(), taken.getAmount());
            moved += taken.getAmount();
        }
        return moved;
    }

    private long transferFluid(IFluidHandler source, IFluidHandler target,
                               List<Fluid> fluids, long limit) {
        source = dev.devpanda.factorynetwork.network.link.KeyedFluids.narrow(source, fluids);
        long moved = 0;
        for (int tank = 0; tank < source.getTanks() && moved < limit; tank++) {
            FluidStack inside = source.getFluidInTank(tank);
            if (inside.isEmpty() || !fluids.contains(inside.getFluid())) {
                continue;
            }
            FluidStack wanted = new FluidStack(inside.getFluid(),
                    (int) Math.min(limit - moved, inside.getAmount()));
            moved += Handoffs.fluid(source, target, wanted).moved();
        }
        return moved;
    }

    private IFluidHandler tankOf(Value value) {
        if (value instanceof Value.Group group) {
            return tankOf(memberFor(group));
        }
        if (!(value instanceof Value.Device device)) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.move_missing_tank"),
                    Msg.of("msg.factorynetwork.world_host.for_example_move_1000_fluid_water"));
        }
        var connector = connectorFor(device.name());
        if (connector == null) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.connector_cannot_reached",
                    device.name()),
                    Msg.of("msg.factorynetwork.world_host.perhaps_its_chunk_not_loaded_right"));
        }
        IFluidHandler tank = connector.machineTank();
        if (tank == null) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.nothing_that_holds_fluid_attached",
                    device.name()));
        }
        return NotifyingHandlers.fluids(tank, noticeFor(device.name()));
    }

    /** The fluid types of a fluid selection. */
    private List<Fluid> fluidsOf(Value value) {
        if (value instanceof Value.Selection selection
                && selection.kind() == ResourceKinds.FLUID) {
            return selection.fluids();
        }
        if (value instanceof Value.Resource resource
                && resource.kind() == ResourceKinds.FLUID) {
            return List.of(resource.fluid());
        }
        String written = value instanceof Value.Request request ? request.selector() : null;
        if (written == null) {
            return List.of();
        }
        Expr parsed = selectorCache.get(written);
        if (parsed == null) {
            parsed = parseSelector(written);
            selectorCache.put(written, parsed);
        }
        List<Fluid> fluids = FluidSelection.resolve(parsed);
        if (fluids.isEmpty()) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.selection_matches_no_fluid",
                    written),
                    Msg.of("msg.factorynetwork.world_host.does_exist_this_pack_flowing_water"));
        }
        return fluids;
    }

    private long drainInto(IItemHandler source, List<Item> items, long limit,
                           java.util.function.Predicate<ItemStack> test) {
        if (source == null) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.move_missing_its_source"),
                    Msg.of("msg.factorynetwork.world_host.for_example_move_item_iron_ore"));
        }
        source = dev.devpanda.factorynetwork.network.link.KeyedItems.narrow(source, items);
        long moved = 0;
        for (int slot = 0; slot < source.getSlots() && moved < limit; slot++) {
            ItemStack stack = source.getStackInSlot(slot);
            if (stack.isEmpty() || (!items.isEmpty() && !items.contains(stack.getItem()))
                    || !SelectionConditions.accepts(test, stack)) {
                continue;
            }
            int wanted = (int) Math.min(limit - moved, stack.getCount());
            // The same case as with the worker, and the same order: first
            // ask how much fits in, then take out that much. What a machine
            // gives up and does not take back would otherwise be gone even
            // before the error below is thrown.
            long fits = storage.room(
                    dev.devpanda.factorynetwork.storage.ItemKey.of(stack), wanted);
            if (fits <= 0) {
                throw new ScriptError(Msg.of("msg.factorynetwork.world_host.storage_full"),
                        Msg.of("msg.factorynetwork.world_host.drive_with_free_cell_makes_room"));
            }
            ItemStack taken = source.extractItem(slot, (int) Math.min(wanted, fits), false);
            long rest = storage.insert(taken);
            if (rest > 0) {
                ItemStack zurueck = Handoffs.insertInto(source, taken.copyWithCount((int) rest));
                if (!zurueck.isEmpty()) {
                    // Hand over to hold-back first, then throw. The other way
                    // round the error would take the goods with it — exactly
                    // the silent loss the hold-back is built against.
                    if (holdBack != null) {
                        holdBack.accept(zurueck);
                    }
                    throw new ScriptError(Msg.of("msg.factorynetwork.world_host.storage_full"),
                            Msg.of("msg.factorynetwork.world_host.drive_with_free_cell_makes_room"));
                }
            }
            moved += taken.getCount() - rest;
        }
        return moved;
    }

    private long transfer(IItemHandler source, IItemHandler target,
                          List<Item> items, long limit,
                          java.util.function.Predicate<ItemStack> test) {
        if (source == null) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.move_missing_its_source"));
        }
        Handoffs.Handoff done = Handoffs.items(source, target, items, limit, test);
        warnStranded(done.stranded());
        return done.moved();
    }

    /**
     * Tells the player that items stayed in a target without ever leaving
     * their source.
     *
     * <p>Those items exist twice now. Dropping the number silently would hide
     * the one place where a foreign inventory broke its own promise; the
     * worker reports the same case as a fault.
     */
    private void warnStranded(long stranded) {
        if (stranded > 0) {
            log(LogLevel.WARN, Msg.of("msg.factorynetwork.world_host.target_kept_items_that_source_did",
                    stranded));
        }
    }

    /**
     * {@code brecher.count(item:iron_ore)} — what lies in the device.
     *
     * <p>Inventory and tank, as everywhere on a device: which one is meant is
     * stated by the selection. Without a selection it adds everything up —
     * the question "how full is the machine", for which there is otherwise
     * no form.
     *
     * <p>A device without an inventory yields zero and no error. That none
     * exists is stated by the profile in the editor; a program that computes
     * over an empty device has an empty device, not a program error.
     */
    @Override
    public long countIn(String device, Value what) {
        dev.devpanda.factorynetwork.block.entity.ConnectorPart connector = connectorFor(device);
        if (connector == null) {
            return 0;
        }
        ResourceKind kind = ResourceKind.of(what);
        if (kind != null && kind != ResourceKinds.ITEM && kind != ResourceKinds.FLUID) {
            net.minecraft.core.Direction facing = connector.facing();
            return kind.machine().count(connector.level(),
                    connector.pos().relative(facing), facing.getOpposite(),
                    keysOf(kind, what));
        }
        if (kind == ResourceKinds.FLUID) {
            return countFluids(connector, fluidsOf(what));
        }
        List<Item> items = what instanceof Value.Nothing ? List.of() : itemsOf(what);
        return countItems(connector, items, conditionOf(what));
    }

    /**
     * Orders a crafting job.
     *
     * <p>The selection must mean <b>one</b> kind: a job for "some ore or
     * other" would have no answer to the question of what to build. A tag
     * with exactly one match goes through — then the question is answered.
     */
    @Override
    public long craft(Value what) {
        if (crafting == null) {
            return 0;
        }
        List<Item> items = itemsOf(what);
        if (items.size() != 1) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.craft_needs_exactly_one_kind"),
                    Msg.of("msg.factorynetwork.world_host.for_example_craft_64_item_chest"));
        }
        long amount = amountOf(what);
        return crafting.applyAsLong(items.get(0),
                (int) Math.max(1, Math.min(amount, 100_000)));
    }

    /** A player on this server by name, or {@code null}. */
    private net.minecraft.server.level.ServerPlayer playerNamed(String name) {
        if (level == null || level.getServer() == null) {
            return null;
        }
        return level.getServer().getPlayerList().getPlayerByName(name);
    }

    /**
     * {@code give(spieler, 64 item:bread)} — from the store into the
     * inventory; what does not fit falls at the player's feet. A player who
     * is not online gets nothing, and the goods stay in the store.
     */
    @Override
    public long giveTo(String name, Value what, int slot) {
        var player = playerNamed(name);
        if (player == null) {
            return 0;
        }
        List<Item> items = itemsOf(what);
        var test = conditionOf(what);
        long wanted = Math.max(1, amountOf(what));
        long given = 0;
        while (given < wanted) {
            var key = storage.firstPresent(items, test);
            if (key == null) {
                break;
            }
            long portion = Math.min(Math.min(wanted - given, key.maxStackSize()), storage.count(key));
            long taken = storage.extract(key, portion);
            if (taken <= 0) {
                break;
            }
            ItemStack stack = key.toStack((int) taken);
            // The named slot first: empty, or holding the same thing with room.
            if (slot >= 0) {
                var inventory = player.getInventory();
                ItemStack there = inventory.getItem(slot);
                if (there.isEmpty()) {
                    int fits = Math.min(stack.getCount(), stack.getMaxStackSize());
                    inventory.setItem(slot, stack.split(fits));
                } else if (ItemStack.isSameItemSameComponents(there, stack)) {
                    int fits = Math.min(stack.getCount(), there.getMaxStackSize() - there.getCount());
                    if (fits > 0) {
                        there.grow(fits);
                        stack.shrink(fits);
                    }
                }
            }
            if (!stack.isEmpty() && (!player.getInventory().add(stack) || !stack.isEmpty())) {
                player.drop(stack, false);
            }
            given += taken;
        }
        return given;
    }

    /** {@code notify(spieler, "Eisen knapp")} — a line above the hotbar. */
    @Override
    public boolean notifyPlayer(String name, String text) {
        var player = playerNamed(name);
        if (player == null) {
            return false;
        }
        player.sendOverlayMessage(Texts.component(text));
        return true;
    }

    /**
     * A machine's energy level.
     *
     * <p>Read undivided, not per side: anyone asking for a machine's energy
     * means the machine and not the side its connector is attached to.
     */
    @Override
    public long energyIn(String device) {
        dev.devpanda.factorynetwork.block.entity.ConnectorPart connector = connectorFor(device);
        if (connector == null) {
            return 0;
        }
        var storage = connector.machineEnergy();
        return storage == null ? 0 : storage.getEnergyStored();
    }

    @Override
    public double measureAt(String device, String what) {
        DeviceMeasures.Measure measure = DeviceMeasures.get(what);
        if (measure == null) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.nobody_measures", what),
                    DeviceMeasures.names().isEmpty()
                            ? Msg.of("msg.factorynetwork.world_host.no_mod_this_pack_offers_readings")
                            : Msg.of("msg.factorynetwork.world_host.known",
                                    String.join(", ", DeviceMeasures.names())));
        }
        dev.devpanda.factorynetwork.block.entity.ConnectorPart connector = connectorFor(device);
        if (connector == null) {
            return 0;
        }
        return measure.at(connector.level(), connector.pos().relative(connector.facing()));
    }

    /** Without a selection everything counts. */
    private static long countItems(dev.devpanda.factorynetwork.block.entity.ConnectorPart connector, List<Item> items,
                                   java.util.function.Predicate<ItemStack> test) {
        IItemHandler handler = connector.machineInventory();
        if (handler == null) {
            return 0;
        }
        handler = dev.devpanda.factorynetwork.network.link.KeyedItems.narrow(handler, items);
        long found = 0;
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (!stack.isEmpty() && (items.isEmpty() || items.contains(stack.getItem()))
                    && SelectionConditions.accepts(test, stack)) {
                found += stack.getCount();
            }
        }
        return found;
    }

    private static long countFluids(dev.devpanda.factorynetwork.block.entity.ConnectorPart connector, List<Fluid> fluids) {
        IFluidHandler tank = connector.machineTank();
        if (tank == null) {
            return 0;
        }
        tank = dev.devpanda.factorynetwork.network.link.KeyedFluids.narrow(tank, fluids);
        long found = 0;
        for (int index = 0; index < tank.getTanks(); index++) {
            FluidStack stack = tank.getFluidInTank(index);
            if (!stack.isEmpty() && (fluids.isEmpty() || fluids.contains(stack.getFluid()))) {
                found += stack.getAmount();
            }
        }
        return found;
    }

    /** The BlockEntity of a connector, or {@code null}. */
    private dev.devpanda.factorynetwork.block.entity.ConnectorPart connectorFor(
            String device) {
        // connectorPosition speaks up itself if the name is unknown or
        // assigned twice. What remains here is the loaded chunk.
        var where = connectorPosition(device);
        Level at = where.level(level);
        if (where.side() == null || at == null || !at.isLoaded(where.pos())) {
            return null;
        }
        // By position and side: a connector either sits alone in a connector
        // block or on one face of a cable — either way it looks in exactly
        // one direction.
        return dev.devpanda.factorynetwork.block.entity.Connectors.at(at, where.pos(), where.side());
    }

    @Override
    public long count(Value what) {
        // The same question for all three kinds, now that they stand behind
        // one interface: the only thing still different per kind is the
        // resolution of the selection.
        ResourceKind found = ResourceKind.of(what);
        ResourceKind kind = found == null ? ResourceKinds.ITEM : found;
        java.util.function.Predicate<ItemStack> test = conditionOf(what);
        if (kind == ResourceKinds.ITEM && test != null) {
            return itemsOf(what).stream().mapToLong(item -> storage.count(item, test)).sum();
        }
        var store = stores.of(kind);
        return keysOf(kind, what).stream().mapToLong(store::count).sum();
    }

    @Override
    public int redstone(String device) {
        // <b>Read at the block, not at the face.</b> Whoever places a lever
        // next to a connector means that connector — and the face it looks
        // into is occupied by the machine. If six connectors sit on one
        // cable block, all six read the same: what reaches the block reaches
        // every one of them.
        var where = connectorPosition(device);
        Level at = where.level(level);
        return at == null || !at.isLoaded(where.pos()) ? 0 : at.getBestNeighborSignal(where.pos());
    }

    @Override
    public void setRedstone(String device, int strength) {
        var connector = connectorFor(device);
        if (connector == null) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.connector_cannot_reached", device));
        }
        if (strength < 0 || strength > 15) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.redstone_goes_from_0_15_not",
                    strength));
        }
        connector.setEmittedRedstone(strength);
    }

    @Override
    public void log(String message) {
        log(LogLevel.INFO, message);
    }

    @Override
    public void log(LogLevel level, String message) {
        // The time is fixed right here and not only on collection: between
        // writing and picking up lies a whole tick with all the workers in
        // it.
        LogEntry entry = new LogEntry(level, System.currentTimeMillis(), logSource, message);
        if (logSink != null) {
            logSink.accept(entry);
            return;
        }
        logs.add(entry);
        if (logs.size() > 100) {
            logs.remove(0);
        }
    }

    /**
     * Notifies as soon as the network has written into a device.
     *
     * <p>Set by the controller. What depends on it is described at
     * {@link dev.devpanda.factorynetwork.runtime.NotifyingHandlers}.
     */
    public void setDeviceFilled(java.util.function.Consumer<String> listener) {
        this.onDeviceFilled = listener;
    }

    /** The notice for one device, or {@code null} without a receiver. */
    private Runnable noticeFor(String device) {
        return onDeviceFilled == null ? null : () -> onDeviceFilled.accept(device);
    }

    /** The network's resolved groups; set by the controller. */
    public void setGroups(Map<String, DeviceGroup> resolved) {
        this.groups = resolved == null ? Map.of() : resolved;
    }

    @Override
    public List<String> membersOf(String group) {
        DeviceGroup found = groups.get(group);
        return found == null ? List.of() : found.members();
    }

    /**
     * The device a group is currently distributing to.
     *
     * <p>The order comes from the group itself — round robin, the emptiest,
     * the first that can. The first member with something actually attached
     * is taken: a device whose chunk is not loaded right now must not stall
     * the distribution.
     */
    private Value.Device memberFor(Value.Group group) {
        DeviceGroup resolved = groups.get(group.name());
        if (resolved == null || resolved.isEmpty()) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.group_has_no_member_network",
                    group.name()),
                    Msg.of("msg.factorynetwork.world_host.program_its_devices_connected_network"));
        }
        for (String candidate : resolved.order(this::fillLevelOf, new java.util.Random())) {
            if (connectorFor(candidate) != null) {
                return new Value.Device(candidate);
            }
        }
        throw new ScriptError(Msg.of("msg.factorynetwork.world_host.no_device_group_can_reached",
                group.name()),
                Msg.of("msg.factorynetwork.world_host.perhaps_none_its_chunks_loaded_right"));
    }

    /** How full a device is — for distribution to the emptiest. */
    private long fillLevelOf(String device) {
        var connector = connectorFor(device);
        if (connector == null) {
            return Long.MAX_VALUE;
        }
        IItemHandler handler = connector.machineInventory();
        if (handler == null) {
            return Long.MAX_VALUE;
        }
        long found = 0;
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            found += handler.getStackInSlot(slot).getCount();
        }
        return found;
    }

    /** Sends every line there immediately instead of collecting it. */
    public void setLogSink(java.util.function.Consumer<LogEntry> sink) {
        this.logSink = sink;
    }

    @Override
    public void setLogSource(String source) {
        this.logSource = source == null ? "" : source;
    }

    @Override
    public boolean hasDevice(String name) {
        return graph.connector(name).isPresent();
    }

    @Override
    public String suggestDevice(String name) {
        return graph.closestName(name).orElse(null);
    }

    @Override
    public java.util.Collection<String> deviceNames() {
        return graph.connectors().keySet();
    }

    // ---- Resolving --------------------------------------------------------

    private dev.devpanda.factorynetwork.network.DevicePos connectorPosition(String name) {
        Optional<dev.devpanda.factorynetwork.network.DevicePos> position =
                graph.connector(name);
        if (position.isEmpty()) {
            if (graph.isAmbiguous(name)) {
                throw new ScriptError(Msg.of("msg.factorynetwork.world_host.name_used_times", name,
                        graph.positionsOf(name).size()),
                        Msg.of("msg.factorynetwork.world_host.while_two_connectors_have_same_name"));
            }
            String suggestion = suggestDevice(name);
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.unknown_connector", name),
                    suggestion == null ? null : Msg.of("msg.factorynetwork.interpreter.did_you_mean", suggestion));
        }
        return position.get();
    }

    private IItemHandler handlerOf(Value value) {
        if (isStorage(value)) {
            return null;
        }
        if (value instanceof Value.Group group) {
            return handlerOf(memberFor(group));
        }
        // Particular slots are a device with fewer slots — via the undivided
        // inventory, that is. That is exactly the handle with which a move
        // empties only the output.
        if (value instanceof Value.DeviceSlots view) {
            dev.devpanda.factorynetwork.block.entity.ConnectorPart connector = connectorFor(view.device());
            if (connector == null) {
                throw new ScriptError(Msg.of("msg.factorynetwork.world_host.connector_cannot_reached",
                        view.device()),
                        Msg.of("msg.factorynetwork.world_host.perhaps_its_chunk_not_loaded_right"));
            }
            IItemHandler all = connector.machineInventoryAll();
            if (all == null) {
                throw new ScriptError(Msg.of("msg.factorynetwork.world_host.no_machine_with_inventory_attached",
                        view.device()));
            }
            return NotifyingHandlers.items(SlotView.of(all, view.slots()),
                    noticeFor(view.device()));
        }
        if (!(value instanceof Value.Device device)) {
            throw new ScriptError(Msg.of("msg.factorynetwork.parser.device_expected_here_but_found",
                    value.describe()));
        }
        var connector = connectorFor(device.name());
        if (connector == null) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.connector_cannot_reached",
                    device.name()),
                    Msg.of("msg.factorynetwork.world_host.perhaps_its_chunk_not_loaded_right"));
        }
        IItemHandler handler = connector.machineInventory();
        if (handler == null) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.no_machine_with_inventory_attached",
                    device.name()));
        }
        return NotifyingHandlers.items(handler, noticeFor(device.name()));
    }

    /**
     * The resources behind a selection, in the form of their kind.
     *
     * <p>The three resolvers stay separate, and for a reason: they say
     * different things when nothing matches. An item is missing from the
     * pack, flowing water does not count as a fluid, and a chemical may be
     * missing only because Mekanism is. All that comes together here is the
     * question of which of them a call site needs.
     */
    private List<?> keysOf(ResourceKind kind, Value value) {
        if (kind == ResourceKinds.FLUID) {
            return fluidsOf(value);
        }
        // A foreign kind resolves its selection itself — it knows its
        // registry, and the core does not. An already resolved selection, by
        // contrast, already carries its keys: that is how it arrives from a
        // loop and from every it.
        if (kind != null && kind != ResourceKinds.ITEM) {
            if (value instanceof Value.Selection selection && selection.kind() == kind) {
                return selection.keys();
            }
            if (value instanceof Value.Resource resource && resource.kind() == kind) {
                return List.of(resource.key());
            }
            List<?> found = kind.resolve(selectorFor(value));
            if (found.isEmpty()) {
                // No match is an error, not an empty list: empty means
                // "everything" further down, and a typo would then move
                // whatever happens to be there. The wording is the kind's.
                ResourceKind.Problem problem = kind.noMatch(
                        value instanceof Value.Request request ? request.selector() : null);
                throw new ScriptError(problem.message(), problem.hint());
            }
            return found;
        }
        return itemsOf(value);
    }

    /**
     * The selector expression behind a value, for a foreign kind.
     *
     * <p>An already resolved selection already carries its keys; only written
     * text has to go through the parser once more. The same parsing as for
     * the built-in kinds, via {@code Selectors}.
     */
    private Expr selectorFor(Value value) {
        if (value instanceof Value.Request request) {
            Expr parsed = selectorCache.get(request.selector());
            if (parsed == null) {
                parsed = dev.devpanda.factorynetwork.lang.Selectors.parse(request.selector());
                if (parsed == null) {
                    throw new ScriptError(Msg.of("msg.factorynetwork.world_host.this_not_selection",
                            request.selector()));
                }
                selectorCache.put(request.selector(), parsed);
            }
            return parsed;
        }
        return null;
    }

    private static boolean isStorage(Value value) {
        return value instanceof Value.Builtin builtin && "storage".equals(builtin.name());
    }

    /**
     * Resolves a selector expression to item types.
     *
     * <p>Goes through {@link ItemSelection} so that tags, patterns and
     * {@code except} mean the same here as with the worker. Previously this
     * place understood only single items and let everything else fall
     * through silently — {@code move 64 tag:c/ores} would thereby have moved
     * everything instead of only ores. A wrong result without a message is
     * the worst case.
     */
    private List<Item> itemsOf(Value value) {
        if (value instanceof Value.Resource resource
                && resource.kind() == ResourceKinds.ITEM) {
            return List.of(resource.item());
        }
        // An already resolved selection — that is how every entry from
        // storage.items() and crusher_1.items() arrives. Without this line
        // every loop over a stock failed with "from storage it must say what
        // is to be moved", even though it did say so.
        //
        // The kind is still checked: the path here is fixed in move and
        // count, but reading a fluid selection as an item list would be an
        // error that only a crash reveals.
        if (value instanceof Value.Selection selection
                && selection.kind() == ResourceKinds.ITEM) {
            return selection.items();
        }
        // "all" selects nothing: an empty list means "no filter" here, and
        // that is exactly what is meant. Further down the resolution would
        // otherwise look for a type after a colon that does not exist.
        if (isEverything(value)) {
            return List.of();
        }
        String written = switch (value) {
            case Value.Request request -> request.selector();
            case Value.Text text -> text.value();
            default -> null;
        };
        if (written == null) {
            return List.of();
        }
        Expr parsed = selectorCache.get(written);
        if (parsed == null) {
            parsed = parseSelector(written);
            selectorCache.put(written, parsed);
        }
        List<Item> items = ItemSelection.resolve(parsed);
        if (items.isEmpty()) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.selection_matches_nothing",
                    written),
                    Msg.of("msg.factorynetwork.world_host.does_item_or_tag_exist_this"));
        }
        return items;
    }

    private final Map<String, Expr> selectorCache = new HashMap<>();

    /** Rebuilds a selector expression from its written form. */
    private static Expr parseSelector(String written) {
        // The parsing lives in Selectors — the editor needs the same one to
        // show what a pattern resolves to. What remains here are the
        // messages: here a program is running, there a cursor is hovering.
        if (written.indexOf(':') < 0) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.this_not_selection", written));
        }
        Expr.Selector parsed = dev.devpanda.factorynetwork.lang.Selectors.parse(written);
        if (parsed == null) {
            throw new ScriptError(Msg.of("msg.factorynetwork.world_host.unknown_kind", written));
        }
        // This path resolves items. A kind that is neither item nor fluid has
        // no business here; if its mod is missing, that is the better message.
        ResourceKind kind = ResourceKind.of(parsed);
        if (kind != null && kind != ResourceKinds.ITEM && kind != ResourceKinds.FLUID) {
            ResourceKind.Problem missing = kind.unavailable();
            throw missing != null
                    ? new ScriptError(missing.message(), missing.hint())
                    : new ScriptError(Msg.of("msg.factorynetwork.world_host.items_meant_here_not",
                            kind.plural()));
        }
        return parsed;
    }

    /** Without a leading amount, everything available is meant. */
    /**
     * How much is to be moved — everything if unspecified.
     *
     * <p><b>Also for already resolved selections.</b> With only
     * {@link Value.Request} here, {@code move 8 sorte} in a loop yielded
     * {@code Long.MAX_VALUE} — that is, everything. That looked like a
     * program doing what it says, and emptied the warehouse.
     */
    private static long amountOf(Value value) {
        return switch (value) {
            case Value.Request request when request.hasAmount() -> request.amount();
            case Value.Selection selection when selection.amount() > 0 -> selection.amount();
            default -> Long.MAX_VALUE;
        };
    }
}

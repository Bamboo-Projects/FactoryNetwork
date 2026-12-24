package dev.devpanda.factorynetwork.compat.mekanism;

import dev.devpanda.factorynetwork.lang.Msg;

/**
 * What this mod knows about Mekanism, as long as it can do nothing with it.
 *
 * <p>The notation {@code chemical:mekanism/hydrogen} has been settled since
 * the draft, the integration has not (point 1.4). Until then there is exactly
 * one task: <b>the right message.</b>
 *
 * <p>And that hinges on a question no one had asked before: is Mekanism
 * present at all? "Chemicals are not wired up yet" sounds like a construction
 * site in this mod — but in a pack without Mekanism the chemicals don't exist
 * at all, and the player looks for the fault in the wrong place. These are two
 * different pieces of information, and they live here in one place because
 * otherwise they would live in three: in the compiler, in the runtime, and in
 * the editor's resolution display.
 *
 * <p><b>With no mod list loaded, treat it as "not installed".</b> A unit test
 * loads no FML, and neither does a data generator — the same caution as with
 * {@code FnConfig}, and the same direction: the default is the one that
 * misleads no one.
 */
public final class FnMekanism {

    /** This is the mod's name in the mod list. */
    public static final String MOD_ID = "mekanism";

    private FnMekanism() {
    }

    /** Is Mekanism present in this pack? */
    public static boolean installed() {
        try {
            net.neoforged.fml.ModList list = net.neoforged.fml.ModList.get();
            return list != null && list.isLoaded(MOD_ID);
        } catch (Throwable outsideTheGame) {
            // No FML — then there's no Mekanism either.
            return false;
        }
    }

    private static ChemicalBridge bridge;
    private static boolean looked;

    /**
     * The Mekanism side, or {@code null}.
     *
     * <p>Null without the mod, and null where this build carries no Mekanism
     * side at all (26.1.2: Mekanism does not exist there). Looked up once;
     * the mod list does not change while the game runs.
     */
    public static ChemicalBridge bridge() {
        if (!looked) {
            looked = true;
            if (installed()) {
                bridge = java.util.ServiceLoader
                        .load(ChemicalBridge.class, FnMekanism.class.getClassLoader())
                        .findFirst().orElse(null);
            }
        }
        return bridge;
    }

    /** Why a chemical selection doesn't work right now. */
    public static String reason() {
        return installed()
                ? Msg.of("msg.factorynetwork.fn_mekanism.chemicals_not_connected_yet")
                : dev.devpanda.factorynetwork.lang.SelectorWords.CHEMICAL_NEEDS_ITS_MOD.message();
    }

    /** And what the player can do about it. */
    public static String hint() {
        return installed()
                ? Msg.of("msg.factorynetwork.fn_mekanism.syntax_place_mekanism_integration_progress")
                : dev.devpanda.factorynetwork.lang.SelectorWords.CHEMICAL_NEEDS_ITS_MOD.hint();
    }
}

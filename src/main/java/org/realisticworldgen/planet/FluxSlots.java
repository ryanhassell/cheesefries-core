package org.realisticworldgen.planet;

import net.minecraft.core.Direction;

/** NO-19. The blast furnace's two added slots, as pure statics the mixins and the menu call one to one (a unit test never
 *  runs a mixin, so every decision lives here and the tests read it).
 *
 *  Slot 0 input, 1 fuel, 2 result are vanilla's. Slot 3 takes fluorite only, from a SIDE hopper (beside the fuel slot);
 *  slot 4 is output only, taken from BELOW after 2 and 1. Menu slots are appended after vanilla's 3 + 36, so vanilla's
 *  3, 30 and 39 constants in {@code quickMoveStack} still hold; the new slots are menu indexes 39 and 40.
 *  A decision of {@code null} means vanilla decides. Only a container of exactly {@link #SIZE} slots is ever asked. */
public final class FluxSlots {
    private FluxSlots() {}
    public static final int VANILLA_SIZE=3;
    public static final int SIZE=5;
    public static final int FLUX=3;
    public static final int BYPRODUCT=4;
    /** After vanilla's 3 furnace slots and 36 inventory slots. */
    public static final int MENU_FLUX=VANILLA_SIZE+36;
    public static final int MENU_BYPRODUCT=MENU_FLUX+1;

    private static final int[] UP={0};
    private static final int[] DOWN={2,1,BYPRODUCT};
    private static final int[] SIDES={1,FLUX};

    /** The container is the five-slot blast furnace. The furnace and the smoker are three and never match. */
    public static boolean isFluxFurnace(int containerSize) { return containerSize==SIZE; }

    /** Vanilla's faces (UP {0}, DOWN {2,1}, SIDES {1}) with the by-product under the result and fuel, and the flux beside the fuel. */
    public static int[] slotsForFace(Direction face) {
        return (face==Direction.UP?UP:face==Direction.DOWN?DOWN:SIDES).clone();
    }

    /** {@code null}: vanilla's rule (slots 0 to 2). Flux slot: fluorite only. By-product slot: nothing goes in. */
    public static Boolean placeOverride(int slot,boolean fluorite) {
        return slot==FLUX?Boolean.valueOf(fluorite):slot==BYPRODUCT?Boolean.FALSE:null;
    }

    /** {@code null}: vanilla's rule. The flux is never taken by a hopper; the by-product only from below. */
    public static Boolean takeOverride(int slot,Direction face) {
        return slot==FLUX?Boolean.FALSE:slot==BYPRODUCT?Boolean.valueOf(face==Direction.DOWN):null;
    }

    /** Shift-click routing the vanilla menu cannot do: {from, toExclusive, reverse (1 or 0)}, or {@code null} for vanilla's own.
     *  The two new slots empty into the inventory (3 to 38 and the hotbar, reverse as vanilla's result slot); fluorite in the
     *  inventory goes to the flux slot first. */
    public static int[] route(int menuIndex,boolean fluorite) {
        if(menuIndex==MENU_FLUX||menuIndex==MENU_BYPRODUCT) return new int[]{VANILLA_SIZE,MENU_FLUX,1};
        if(fluorite&&menuIndex>=VANILLA_SIZE&&menuIndex<MENU_FLUX) return new int[]{MENU_FLUX,MENU_FLUX+1,0};
        return null;
    }
}

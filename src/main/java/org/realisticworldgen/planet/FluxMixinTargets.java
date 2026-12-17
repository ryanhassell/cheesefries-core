package org.realisticworldgen.planet;

import java.util.List;

/** NO-19. Every vanilla member the blast furnace mixins name, written ONCE as compile-time constants so the annotations
 *  use these very strings and {@code FluxMixinTargetsTests} can read each one off the 26.3 classes. The mixin config is
 *  {@code required: true} with {@code defaultRequire: 1}, so a wrong name here is a crash at launch, not a dead furnace.
 *  Lives outside the mixin package on purpose: Mixin refuses to load any class from a mixin package directly. */
public final class FluxMixinTargets {
    private FluxMixinTargets() {}
    public static final String BLAST="net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity";
    public static final String ABSTRACT="net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity";

    public static final String CTOR="<init>(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V";
    public static final String CREATE_MENU="createMenu(ILnet/minecraft/world/entity/player/Inventory;)Lnet/minecraft/world/inventory/AbstractContainerMenu;";
    public static final String SLOTS_FOR_FACE="getSlotsForFace(Lnet/minecraft/core/Direction;)[I";
    public static final String CAN_PLACE="canPlaceItem(ILnet/minecraft/world/item/ItemStack;)Z";
    /** NO-20: private static, no this, called once from serverTick; the three arguments are the furnace's items, the input and the result. */
    public static final String BURN="burn(Lnet/minecraft/core/NonNullList;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)V";
    public static final String CAN_TAKE="canTakeItemThroughFace(ILnet/minecraft/world/item/ItemStack;Lnet/minecraft/core/Direction;)Z";

    /** One row per injection: mixin class, vanilla owner, member (name and descriptor). */
    public record Target(String mixin,String owner,String member) {}
    public static final List<Target> ALL=List.of(
            new Target("org.realisticworldgen.mixin.BlastFurnaceBlockEntityMixin",BLAST,CTOR),
            new Target("org.realisticworldgen.mixin.BlastFurnaceBlockEntityMixin",BLAST,CREATE_MENU),
            new Target("org.realisticworldgen.mixin.AbstractFurnaceHopperMixin",ABSTRACT,SLOTS_FOR_FACE),
            new Target("org.realisticworldgen.mixin.AbstractFurnaceHopperMixin",ABSTRACT,CAN_PLACE),
            new Target("org.realisticworldgen.mixin.AbstractFurnaceHopperMixin",ABSTRACT,CAN_TAKE),
            new Target("org.realisticworldgen.mixin.BlastByproductMixin",ABSTRACT,BURN));
}

package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;
import org.realisticworldgen.planet.Lithology.Unit;
import static org.junit.jupiter.api.Assertions.*;
import static org.realisticworldgen.planet.Deposits.Ore.*;

class LandBoulderHostTests {
    @Test void everyEnabledBoulderOreHasABlockInTheDefaultPalette() {
        for (Unit u : Unit.values()) {
            if (!LandBoulderRock.forming(u)) continue;
            var ore = LandBoulderRock.host(u);
            if (ore == null) continue;
            String rock = switch (u) {
                case GNEISS, GREYWACKE -> HostOres.STONE;
                case BASALT -> "minecraft:smooth_basalt";
                case BRECCIA -> "minecraft:blackstone";
                case GRANITE, DIORITE, ANDESITE, DEEPSLATE, TUFF, RED_SANDSTONE -> "minecraft:" + u.name().toLowerCase(java.util.Locale.ROOT);
                case DOLERITE, PERIDOTITE, SERPENTINITE -> "realistic_worldgen:" + u.name().toLowerCase(java.util.Locale.ROOT);
                default -> throw new AssertionError("Check new boulder host " + u);
            };
            assertEquals(ore, HostOres.oreOf(HostOres.id(ore, rock)), u.name());
        }
    }

    @Test void retiredBlackstoneCopperCannotAdvertiseAnOreFace() {
        assertNull(HostOres.id(COPPER, "minecraft:blackstone"));
        assertNull(HostOres.id(COPPER, "realistic_worldgen:breccia"));
        assertNull(LandBoulderRock.host(Unit.BRECCIA));
        assertEquals("realistic_worldgen:blackstone_gold_ore", HostOres.id(GOLD, "minecraft:blackstone"));
        assertEquals("realistic_worldgen:blackstone_redstone_ore", HostOres.id(REDSTONE, "minecraft:blackstone"));
        assertEquals(COPPER, LandBoulderRock.host(Unit.GRANITE));
        assertEquals(COPPER, LandBoulderRock.host(Unit.RED_SANDSTONE));
        assertEquals(IRON, LandBoulderRock.host(Unit.DOLERITE));
        assertEquals(IRON, LandBoulderRock.host(Unit.GREYWACKE));
    }
}

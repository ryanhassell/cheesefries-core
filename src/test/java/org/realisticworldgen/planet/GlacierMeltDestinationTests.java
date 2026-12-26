package org.realisticworldgen.planet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.realisticworldgen.planet.Glaciers.Layout.meltDestination;

class GlacierMeltDestinationTests {
    @Test void channelWaterIsNotEvidenceOfALake() {
        // Medium 847, snout 33 (-18883,-17851), then the falling sheet at 99 (-21471,-2887).
        assertEquals("a river",meltDestination(63,107,.154457555904,107,-1));
        assertEquals("a river",meltDestination(63,239,.332144529131,239,-1));
    }

    @Test void theReceivingLakeKeepsItsName() {
        // Medium 847, snout 22 (-12367,-22505), lake 24.
        assertEquals("a lake",meltDestination(63,111,3.031664193786,111,24));
    }
}

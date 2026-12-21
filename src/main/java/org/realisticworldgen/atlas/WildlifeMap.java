package org.realisticworldgen.atlas;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Client-only exchange between the optional planet viewer and wildlife catalogue.
 * Defaults keep the same catalogue usable in the standalone wildlife distribution. */
public final class WildlifeMap {
    private WildlifeMap() {}
    public record Sighting(String species,String form,String dimension,int x,int z) {}
    private static List<Sighting> seen=List.of();
    private static BooleanSupplier available=()->false;
    private static Consumer<Sighting> open=mark->{};

    public static void install(BooleanSupplier ready,Consumer<Sighting> show) {
        available=ready;
        open=show;
    }
    public static void replace(List<Sighting> personal) {seen=List.copyOf(personal);}
    public static List<Sighting> sightings() {return seen;}
    public static boolean available() {return available.getAsBoolean();}
    public static void show(Sighting mark) {
        if(available()&&seen.contains(mark)) open.accept(mark);
    }
}

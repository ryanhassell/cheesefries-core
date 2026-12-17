package org.realisticworldgen.planet;

/** Shared recognized weather, sampled by the server; a visual event is not an extra source of water. */
public record WeatherEventState(Kind kind,double intensity,double hailDiameterMm,boolean thunder,
                                double windMetresPerSecond) {
    public enum Kind {
        CLEAR("Clear"),WIND("Strong wind"),RAIN("Rain"),SNOW("Snow"),STORM("Thunderstorm"),
        BLIZZARD("Blizzard"),THUNDERSNOW("Thundersnow"),HAIL("Hailstorm"),SANDSTORM("Sandstorm"),
        FREEZING_RAIN("Freezing rain");
        private final String label;
        Kind(String label){this.label=label;}
        public String label(){return label;}
    }
    public WeatherEventState {
        if(kind==null||!Double.isFinite(intensity)||intensity<0||intensity>1
                ||!Double.isFinite(hailDiameterMm)||hailDiameterMm<0||hailDiameterMm>60
                ||!Double.isFinite(windMetresPerSecond)||windMetresPerSecond<0||windMetresPerSecond>100
                ||(kind==Kind.HAIL?hailDiameterMm<2:hailDiameterMm!=0))
            throw new IllegalArgumentException("invalid recognized weather event");
    }
    public static WeatherEventState clear(double wind){return new WeatherEventState(Kind.CLEAR,0,0,false,wind);}
}

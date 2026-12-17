package org.realisticworldgen.planet;

/** Non-destructive daily response used only to time visible pollen and seed release from observed plants. */
public final class PlantWeatherResponse {
    private PlantWeatherResponse() {}
    public record Response(double pollen,double seed) {}

    /** Session-local recent-water memory. It is a visual cue, not persisted soil moisture or plant growth. */
    public static double moisture(double previous,double rain,double temperature,double wind) {
        double gain=Math.clamp(rain,0,1)*.0018;
        double drying=.000025+.000055*Math.clamp((temperature-.35)/.75,0,1)
                +.000045*Math.clamp((wind-.01)/.06,0,1);
        return Math.clamp(previous+gain-drying,0,1);
    }

    /** Pollen opens in a spring morning; mature dry seed releases on a summer afternoon breeze. */
    public static Response response(float season,int timeOfDay,double temperature,double rain,double wind,double moisture) {
        double warmth=smooth((temperature-.42)/.42);
        double hydrated=smooth((moisture-.08)/.48);
        double dryNow=1-smooth((rain-.02)/.16);
        double morning=window(timeOfDay,700,6200,9800);
        double afternoon=window(timeOfDay,4200,8600,12300);
        double pollen=Year.spring(season)*warmth*hydrated*dryNow*morning
                *(1-.45*smooth((wind-.035)/.035));
        double breeze=smooth((wind-.008)/.025)*(1-smooth((wind-.050)/.025));
        double seed=Year.summer(season)*warmth*hydrated*dryNow*afternoon*breeze;
        return new Response(Math.clamp(pollen,0,1),Math.clamp(seed,0,1));
    }

    private static double window(int time,int rise,int peak,int fall) {
        int t=Math.floorMod(time,24000);
        if(t<rise||t>fall)return 0;
        return t<=peak?smooth((t-rise)/(double)(peak-rise)):1-smooth((t-peak)/(double)(fall-peak));
    }
    private static double smooth(double value) {double t=Math.clamp(value,0,1);return t*t*(3-2*t);}
}

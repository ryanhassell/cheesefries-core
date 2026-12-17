package org.realisticworldgen.planet;


/** GOLD-PANNING 2.2: what one pan of a plain river bed block yields, as a pure rule over the placer rule's own {@link PlacerGold.Reading}.
 *
 *  <p>The pan reads the SAME richness the generator laid its gilded blocks by (so good spots are found by reading the river), scales
 *  it by the column's remaining stock ({@link PanStock}), and picks the loot tier with the generator's own {@link PlacerGold#tier}
 *  first-match rule. {@code rEff} below {@link #R_FLOOR} never finds anything. Off a gold river's own water the reading is null and
 *  nothing is ever found. Nothing here rolls a die: the caller passes the two uniform numbers {@code u} (does the pan show colour at
 *  all) and {@code pocketRoll} (the pocket gate), and the loot table does the rest.
 *
 *  <p>The five constants are the tuning: a retune needs no data bump. A gilded block is NOT handled here (it is consumed and gives its
 *  own brush find; see {@code GoldPanning}). */
public final class PanYield {
    private PanYield() {}

    /** Below this effective richness a pan shows nothing. */
    public static final double R_FLOOR=.02;
    /** The chance of colour: {@code min(SHOW_CAP, SHOW_BASE + SHOW_SLOPE * rEff)} from {@link #R_FLOOR} up. */
    public static final double SHOW_BASE=.08,SHOW_SLOPE=1.6,SHOW_CAP=.90;
    /** Colour thresholds of the action-bar line: a trace from {@link #R_FLOOR}, good from here, rich from there. */
    public static final double GOOD=.10,RICH=.30;
    /** "This spot is panned out": the stock is under this while the fresh richness would have read at least {@link #GOOD}. */
    public static final double PANNED_OUT_STOCK=.25;
    /** The pocket gate's share of the pan's pocket roll (the generator's {@code pocketRoll < .25}). */
    public static final double POCKET_SHARE=.25;

    /** The nugget-equivalents of one find of each pan table (flake 1/9, nugget 1, raw gold 9), 2.4. {@code PanLootTests} reads the JSON
     *  and holds these to within .02. */
    public static final double E_LEAN=.144,E_PAYSTREAK=.263,E_POCKET=1.196,E_BLACK_SAND=.167;

    /** The expected nugget-equivalents of one find of a tier's pan table. */
    @FunctionalInterface public interface TableValue {double of(PlacerTier tier);}
    /** The design values of the four tables. */
    public static final TableValue DESIGN=tier->switch(tier) {
        case LEAN->E_LEAN;case PAYSTREAK->E_PAYSTREAK;case POCKET->E_POCKET;case BLACK_SAND->E_BLACK_SAND;
    };

    /** The colour line a pan reports. */
    public enum Colour {NONE,TRACE,GOOD,RICH}

    /** One pan: the effective richness it saw, the colour line, whether to add "panned out", and the tier of the table it rolled (null
     *  when it found nothing). */
    public record Pan(double rEff,Colour colour,boolean pannedOut,PlacerTier found) {
        public boolean find() {return found!=null;}
    }

    /** The plain-host class of a bed block for the rule: black sand, loose sand (sand, red sand, the other sands) or coarse (gravel). */
    public static PlacerHost host(boolean blackSand,boolean sand) {
        return blackSand?PlacerHost.BLACK_SAND:sand?PlacerHost.SAND:PlacerHost.COARSE;
    }

    /** The effective richness: the host's richness at the column times its stock, 0 for no reading. */
    public static double rEff(PlacerGold.Reading r,PlacerHost host,double stock) {
        return r==null?0:r.richness(host)*stock;
    }

    /** The chance a pan shows colour at this effective richness. */
    public static double show(double rEff) {
        return rEff<R_FLOOR?0:Math.min(SHOW_CAP,SHOW_BASE+SHOW_SLOPE*rEff);
    }

    public static Colour colour(double rEff) {
        return rEff<R_FLOOR?Colour.NONE:rEff<GOOD?Colour.TRACE:rEff<RICH?Colour.GOOD:Colour.RICH;
    }

    /** Whether the line says the spot is panned out: it was worth panning when fresh and its stock has fallen. */
    public static boolean pannedOut(double stock,double freshR) {
        return stock<PANNED_OUT_STOCK&&freshR>=GOOD;
    }

    /** The loot tier of a find at this reading, host, stock and pocket roll: the generator's {@link PlacerGold#tier} with the richnesses
     *  scaled by the stock, so a depleted spot falls through the tiers by itself. Null for no reading. */
    public static PlacerTier tier(PlacerGold.Reading r,PlacerHost host,double stock,double pocketRoll) {
        if(r==null) return null;
        return PlacerGold.tier(host,r.fining(),r.trap(),r.rCoarse()*stock,r.rSand()*stock,r.k(),pocketRoll);
    }

    /** One pan. {@code u} (0..1) is the colour roll, {@code pocketRoll} (0..1) the pocket roll. */
    public static Pan pan(PlacerGold.Reading r,PlacerHost host,double stock,double u,double pocketRoll) {
        if(r==null) return new Pan(0,Colour.NONE,false,null);
        double rEff=rEff(r,host,stock);
        var found=u<show(rEff)?tier(r,host,stock,pocketRoll):null;
        return new Pan(rEff,colour(rEff),pannedOut(stock,r.richness(host)),found);
    }

    /** The expected nugget-equivalents of one pan: {@code show * E[table]}, where the pocket table counts only {@link #POCKET_SHARE} of
     *  the time and only where the generator's pocket gate holds at this stock. */
    public static double expected(PlacerGold.Reading r,PlacerHost host,double stock,TableValue tables) {
        if(r==null||stock<=0) return 0;
        double show=show(rEff(r,host,stock));
        if(show<=0) return 0;
        var open=tier(r,host,stock,1.0);      // the tier when the pocket roll fails
        var gated=tier(r,host,stock,0.0);     // the tier when the pocket roll passes
        double e=gated==PlacerTier.POCKET?POCKET_SHARE*tables.of(PlacerTier.POCKET)+(1-POCKET_SHARE)*tables.of(open):tables.of(open);
        return show*e;
    }
    public static double expected(PlacerGold.Reading r,PlacerHost host,double stock) {return expected(r,host,stock,DESIGN);}
}

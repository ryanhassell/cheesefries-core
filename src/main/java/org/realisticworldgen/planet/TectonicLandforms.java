package org.realisticworldgen.planet;

/** The named structural landforms that plate interactions and old cratons build at regional scale: foreland and
 *  back-arc basins, high plateaus behind collisions, accretionary thrust belts and volcanic arc chains over
 *  subduction, segmented rift valleys with shoulders and flanking tilted fault blocks, transform valleys with
 *  their scarps and shutter ridges, and on stable cratons eroded uplift domes ringed by hogbacks and flat or
 *  tilted tablelands.
 *
 *  Everything here is a COARSE-FIELD edit, applied to the mapped elevation before the regional relief, craters,
 *  breaching and drainage. That is the only order that makes the forms causal rather than decorative: drainage
 *  then routes along the foreland trough, ponds in the deeper graben segments, cuts canyons back into plateau
 *  edges, and the sampler interpolates each scarp as one continuous line rather than cutting it per column —
 *  per-feature lowering at sample time is what turns an argmin flip into a cliff.
 *
 *  Each boundary form is a function of the signed distance from its own pair's bisector, weighted by that
 *  pair's share of the local boundary products w_a*w_b. Deep inside a plate the share goes to the nearest
 *  boundary (the runner-up plate), at a triple junction it splits three ways, and nowhere does it switch, so
 *  no form can print a seam where ownership changes. */
public final class TectonicLandforms {
    public enum Form {NONE,FORELAND_BASIN,HIGH_PLATEAU,BACK_ARC_BASIN,ACCRETIONARY_BELT,VOLCANIC_ARC,RIFT_VALLEY,
        RIFT_SHOULDER,FAULT_BLOCKS,TRANSFORM_ZONE,UPLIFT_DOME,TABLELAND,TILTED_UPLAND,FOOTHILLS,TRANSFORM_VALLEY}
    /** {@code shift} is signed metres for the mapped coarse elevation; {@code fill} and {@code level} are the
     *  weight and target (metres above sea) of a plateau surface filled up to a level; {@code fold} scales the
     *  regional fold-ridge amplitude; {@code form} is the dominant named form here and {@code strength} its
     *  share, zero to one; {@code edge} indexes the plate boundary that built it, or -1 for a craton form. */
    public record Relief(double shift,double fill,double level,double fold,Form form,double strength,int edge) {}
    /** Fold amplitude left in a plate interior. The belt is full strength on the seam and fades through the
     *  foothill band to this, so an interior upland rolls instead of carrying fold ridges of the full height of
     *  a collision range that is tens of kilometres away. */
    static final double FOLD_FLOOR=.45;
    private final long seed;
    private final PlanetConfig config;
    private final PlateSystem plates;
    /** Metres per unit of ln(w_a/w_b), the scale every plate-boundary deformation band already has. */
    private final double unit;
    private final double cell,siteStep;
    TectonicLandforms(long seed,PlanetConfig config,PlateSystem plates) {
        this.seed=seed;this.config=config;this.plates=plates;unit=plates.seamMetres();cell=config.cellWidth();
        // Craton sites are spaced both in boundary units and in cells: the unit alone packs SMALL domes into
        // rings two cells wide that the coarse grid cannot hold.
        double metres=Math.max(5.5*unit,30*cell),step=metres/(config.side()/2.);
        siteStep=config.topology()==PlanetConfig.Topology.WRAPPED?2.0/Math.max(2,Math.round(2/step)):step;
    }
    /** A size in boundary units with a floor in cells: a band narrower than two cells is a band the coarse field
     *  cannot express, and it would come out as a one-cell notch after interpolation. */
    private double width(double units,double cells) {return Math.max(units*unit,cells*cell);}
    private static double bell(double t) {return Math.abs(t)>=1?0:(1-t*t)*(1-t*t);}
    private static double band(double t) {return Noise.smooth(Noise.clamp(t,0,1));}
    private double noise(long salt,int face,double u,double v,double wavelength) {
        return RegionalTerrain.field(seed+salt,config,face,u,v,wavelength);
    }
    Relief relief(Vec3 p,Vec3 origin,int face,double u,double v,int[] nearest,double[] w,double land,double age) {
        double s=unit,scale=config.relief(),shift=0,fill=0,level=0,suppress=0,near=0,products=0;
        double[] strength=new double[Form.values().length],credit=new double[strength.length];int[] builder=new int[strength.length];
        java.util.Arrays.fill(builder,-1);
        for(int i=0;i<4;i++) for(int j=i+1;j<4;j++) products+=w[nearest[i]]*w[nearest[j]];
        for(int i=0;i<4;i++) for(int j=i+1;j<4;j++) {
            int edgeIndex=plates.edge(nearest[i],nearest[j]);var e=plates.edges().get(edgeIndex);
            double wa=w[e.a()],wb=w[e.b()];near=Math.max(near,4*wa*wb);
            double share=products>0?wa*wb/products:0;
            if(share<1e-4) continue;
            var a=plates.plates().get(e.a());var b=plates.plates().get(e.b());
            // Signed metres from the pair's bisector, positive on a's side. ln(w_a/w_b) is linear across the
            // bisector, and dividing the difference of squared distances by twice the centre separation is that
            // same line measured in distance rather than in weight.
            double x=(plates.distanceSquared(p,b.center())-plates.distanceSquared(p,a.center()))
                    /(2*Math.sqrt(plates.distanceSquared(a.center(),b.center())))*config.side()/2;            double ax=Math.abs(x);
            double activity=Math.min(1,Math.abs(e.type()==PlateSystem.Boundary.TRANSFORM?e.shear():e.convergence()));
            double fold=FOLD_FLOOR+(1-FOLD_FLOOR)*(1-band((ax-.9*s)/(2.1*s)));
            switch(e.type()) {
                case CONVERGENT -> {
                    if(a.continental()&&b.continental()) {
                        // The thinner crust underthrusts. Its plate is flexed down under the load of the range
                        // into a moat beyond the foothills; the overriding plate is thickened into a plateau.
                        boolean aLower=a.thickness()<b.thickness()||a.thickness()==b.thickness()&&a.id()<b.id();
                        double toLower=aLower?x:-x;
                        // Foothills: the outer fold-and-thrust belt, a raised shelf of lower ridges either side
                        // of the range, so a range grades into its lowland instead of standing on it as a wall.
                        // Measured outward from LARGE collision crests (MountainFormTests) the first 2.4 km beyond
                        // the high-uplift zone still carries about 70% of the fall to the lowland: on LARGE the
                        // bell sits mostly inside that zone, and moving it outward runs it into the foreland.
                        // Raising it to 95 m lifted the crest as much as the foothills, so it was left at 70.
                        // Behind a strong collision the plateau takes that ground instead, so the overriding side
                        // only carries foothills where the collision is too weak to have built one.
                        double strong=band((activity-.35)/.3);
                        double foothills=bell((toLower-1.4*s)/width(1.4,4))+bell((-toLower-1.4*s)/width(1.4,4))*(1-strong);
                        shift+=share*foothills*70*activity*scale;
                        double pass=saddle(ax,1.4*s,face,u,v);
                        shift-=share*pass*65*activity*scale;fold*=1-.5*pass;
                        credit(strength,credit,builder,Form.FOOTHILLS,share*foothills*.8,edgeIndex);
                        double foreland=bell((toLower-3.4*s)/width(1.6,5))*(.8+.2*noise(601,face,u,v,14*s));
                        shift-=share*foreland*62*activity*scale;
                        fold*=1-.7*foreland;
                        credit(strength,credit,builder,Form.FORELAND_BASIN,share*foreland,edgeIndex);
                        if(strong>0) {
                            double behind=-toLower;
                            double plateau=strong*band((behind-.9*s)/(.7*s))*(1-band((behind-5.4*s)/width(.25,2)))
                                    *band((noise(607,face,u,v,10*s)+.3)/.5);
                            fill+=share*plateau;level+=share*plateau*(170+60*strong)*scale;
                            fold*=1-.85*plateau;
                            credit(strength,credit,builder,Form.HIGH_PLATEAU,share*plateau,edgeIndex);
                        }
                    } else if(a.continental()||b.continental()) {
                        double toArc=a.continental()?x:-x;
                        // Over the coastal range only; the volcanic front inland is a line of separate cones already.
                        double pass=saddle(Math.abs(toArc-.6*s),.7*s,face,u,v);
                        shift-=share*pass*65*activity*scale;fold*=1-.5*pass;
                        // Offscraped sediment stacks into trench-parallel thrust sheets between the trench and
                        // the arc: each rises steeply on its seaward toe and declines gently landward.
                        // VC-1: the arc massif now stands on the range, inside the wedge's reach; where it does, it (not the thrust belt)
                        // claims the ground in the form map.
                        double arcBell=bell((toArc-Volcanoes.ARC_CREST*s)/width(.7,3));
                        double wedge=band((toArc+.1*s)/width(.2,1.5))*(1-band((toArc-1.1*s)/width(.35,2)));
                        if(wedge>0) {
                            double sheets=toArc/width(.32,4)+.35*noise(611,face,u,v,3*s),t=sheets-Math.floor(sheets);
                            double sheet=t<.25?band(t/.25):1-band((t-.25)/.75);
                            double segment=band((noise(613,face,u,v,2.5*s)+.35)/.6);
                            shift+=share*wedge*segment*sheet*26*activity*scale;
                            fold*=1-.5*wedge;
                            double seaward=1-band((toArc-(Volcanoes.ARC_CREST-.2)*s)/(.4*s));
                            credit(strength,credit,builder,Form.ACCRETIONARY_BELT,share*wedge*.9*(1-.5*arcBell)*seaward,edgeIndex);
                        }
                        // The volcanic front stands ON the range (VC-1: Volcanoes.ARC_CREST, where the arc cones are measured to stand). R440: its edifices are built by
                        // Volcanoes, sited along this same axis, so the belt no longer raises noise blobs of its own:
                        // they were hot mountains with no volcano in them. What it keeps is the arc massif, the broad
                        // low swell of crust thickened by the intrusions that fed those volcanoes, highest where the
                        // slab melts fastest: a rise of a few tens of metres across the whole belt, not a ridge.
                        double arc=arcBell;
                        if(arc>0) {
                            shift+=share*arc*22*activity*scale;
                            credit(strength,credit,builder,Form.VOLCANIC_ARC,share*arc*.8,edgeIndex);
                        }
                        double backArc=bell((toArc-3.7*s)/width(1.3,5));
                        shift-=share*backArc*40*activity*scale;
                        fold*=1-.6*backArc;
                        credit(strength,credit,builder,Form.BACK_ARC_BASIN,share*backArc,edgeIndex);
                    } else {
                        // Island arcs stand on the younger plate, as PlateSystem places them; the basin opens
                        // behind the arc on the same side.
                        double toArc=a.age()<b.age()?x:-x;
                        double backArc=bell((toArc-3.2*s)/width(1.3,5));
                        shift-=share*backArc*35*activity*scale;
                        credit(strength,credit,builder,Form.BACK_ARC_BASIN,share*backArc,edgeIndex);
                    }
                }
                case DIVERGENT -> {
                    if(!(a.continental()&&b.continental())) break;
                    // A rift is a chain of half-grabens. The master fault changes side along strike, so the
                    // axis is offset toward it, and the floor is segmented into separate basins by transfer
                    // zones — the deeper segments are the ones drainage cannot breach, and they hold the lakes.
                    double floorHalf=width(.45,2.5),wall=width(.3,2),polarity=noise(621,face,u,v,6*s);
                    double xr=x-polarity*floorHalf*.35,axr=Math.abs(xr);
                    double segment=.55+.45*band((noise(623,face,u,v,7*s)+.35)/.7);
                    double floor=1-band((axr-floorHalf)/wall);
                    shift-=share*floor*(70+40*activity)*segment*scale;
                    fold*=1-.75*floor;
                    credit(strength,credit,builder,Form.RIFT_VALLEY,share*floor,edgeIndex);
                    // Flank uplift: the footwall rebounds as the floor drops, higher on the master-fault side.
                    // The sign term cannot step, because the shoulder band is zero wherever xr is near zero.
                    double shoulderAt=floorHalf+wall+width(.55,2.5),shoulderHalf=width(.6,2.5);
                    double shoulder=bell((axr-shoulderAt)/shoulderHalf)*(1+.4*Math.signum(xr)*polarity);
                    shift+=share*shoulder*(50+30*activity)*(.55+.45*band((noise(625,face,u,v,5*s)+.5)/1))*scale;
                    credit(strength,credit,builder,Form.RIFT_SHOULDER,share*Math.min(1,shoulder)*.9,edgeIndex);
                    // Beyond the shoulders the stretched crust breaks into tilted blocks: a narrow basin floor,
                    // a steep fault scarp facing the rift, then a long dip slope falling away from it. The
                    // phase wanders along strike so faults bend and relay instead of running as parallel rails.
                    double inner=shoulderAt+.6*shoulderHalf,outer=inner+4.5*s;
                    double province=band((axr-inner)/(.5*s))*(1-band((axr-(outer-1.2*s))/(1.2*s)))
                            *band((noise(627,face,u,v,4*s)+.35)/.6);
                    if(province>0) {
                        // The basin floor is kept narrow so the DIP SLOPE gets most of the cycle: what makes a
                        // half-graben read as one is the contrast between a short steep scarp and a long gentle
                        // back slope, and at .18 the steep side measured only 1.48 times the gentle one against
                        // a bar of 1.5. The scarp itself cannot be narrowed — its floor is set by what the
                        // coarse grid can resolve — so the lever is the length of the slope it faces. It is
                        // also the floor of every graben that ponds water: at .12 the tilt ratio reached 1.90
                        // but the fault-block basins holding lakes fell from 9 to 1, which the same test's
                        // other half requires, so .15 is where both hold.
                        double pitch=width(1.5,9),scarp=Noise.clamp(2.2*cell/pitch,.1,.3),basin=.15;
                        double phase=(axr-inner)/pitch+.45*noise(629,face,u,v,5*s),t=phase-Math.floor(phase);
                        double block=t<basin?0:t<basin+scarp?band((t-basin)/scarp):1-(t-basin-scarp)/(1-basin-scarp);
                        shift+=share*province*(block-.3)*(110+90*activity)*scale;
                        fold*=1-.6*province;
                        credit(strength,credit,builder,Form.FAULT_BLOCKS,share*province,edgeIndex);
                    }
                }
                case TRANSFORM -> {
                    if(!(a.continental()||b.continental())) break;
                    // Crushed rock along the trace erodes into a straight valley; the two walls stand at
                    // different heights, with the high side swapping along strike; shutter ridges and sag
                    // ponds break the zone either side. None of it builds relief of any size.
                    double zone=1-band((ax-1.2*s)/(.8*s));
                    double valley=bell(x/width(.45,3));
                    credit(strength,credit,builder,Form.TRANSFORM_VALLEY,share*valley*.9,edgeIndex);
                    shift-=share*valley*(25+20*activity)*scale;
                    double scarpWidth=width(.35,2);
                    double step=Math.signum(x)*band(ax/scarpWidth)*(1-band((ax-scarpWidth-s)/(1.5*s)));
                    shift+=share*step*Noise.clamp(noise(631,face,u,v,8*s)*2.5,-1,1)*(15+20*activity)*scale;
                    double pitch=width(.5,5);
                    double ridges=Math.cos(2*Math.PI*x/pitch+2.5*noise(637,face,u,v,3*pitch))*zone
                            *band((noise(641,face,u,v,2*pitch)+.2)/.5);
                    shift+=share*ridges*(8+8*activity)*scale;
                    credit(strength,credit,builder,Form.TRANSFORM_ZONE,share*zone*.7,edgeIndex);
                }
                case PASSIVE -> {}
            }
            suppress+=share*(1-fold);
        }
        // Stable old cratons, away from every active boundary.
        double interior=land*(1-band((near-.05)/.3))*band((age-.2)/.35);
        if(interior>1e-3) {
            var craton=craton(origin,face,u,v,interior,scale);
            shift+=craton[0];suppress+=craton[1];
            strength[Form.UPLIFT_DOME.ordinal()]+=craton[2];strength[Form.TABLELAND.ordinal()]+=craton[3];strength[Form.TILTED_UPLAND.ordinal()]+=craton[4];
        }
        int best=1;for(int k=2;k<strength.length;k++) if(strength[k]>strength[best]) best=k;
        return new Relief(shift,Math.min(1,fill),fill>1e-9?level/fill:0,Noise.clamp(1-suppress,.05,1),
                strength[best]>=.25?Form.values()[best]:Form.NONE,Math.min(1,strength[best]),builder[best]);
    }
    /** Sites on a jittered lattice, each a dome, a tableland or nothing. A radius under .54 of the step keeps a
     *  3x3 scan complete: a site two cells away is at least 1.25 steps off. The lattice step divides the torus
     *  exactly on a wrapped planet, so a site is the same site from either side of the wrap. */
    private double[] craton(Vec3 origin,int face,double u,double v,double interior,double scale) {
        // Neighbouring sites can overlap — a radius reaches .51 of the step and two sites can sit half a step
        // apart — and summed raises would stack one upland on another. The highest rise, the deepest sink and the
        // strongest suppression are kept instead, each a max or min of continuous functions and so continuous.
        double rise=0,sink=0,suppress=0,dome=0,table=0,tilted=0,step=siteStep;
        boolean cube=config.topology()==PlanetConfig.Topology.CUBE;
        int wrap=config.topology()==PlanetConfig.Topology.WRAPPED?(int)Math.round(2/step):0;
        int cx=(int)Math.floor((origin.x()+1)/step),cy=cube?(int)Math.floor((origin.y()+1)/step):0,cz=(int)Math.floor((origin.z()+1)/step);
        for(int dy=cube?-1:0;dy<=(cube?1:0);dy++) for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            int ix=cx+dx,iy=cy+dy,iz=cz+dz;
            long h=Noise.mix(seed+7919L*(wrap>0?Math.floorMod(ix,wrap):ix)+104_729L*(wrap>0?Math.floorMod(iz,wrap):iz)+15_485_863L*iy+811);
            if(Noise.unit(h)>=.5) continue;
            Vec3 centre=new Vec3(-1+(ix+.25+.5*Noise.unit(h+1))*step,cube?-1+(iy+.25+.5*Noise.unit(h+2))*step:0,
                    -1+(iz+.25+.5*Noise.unit(h+3))*step);
            double radius=step*(.3+.12*Noise.unit(h+4)),d2=plates.distanceSquared(origin,centre);
            if(d2>=radius*radius*1.5) continue;
            double r=Math.sqrt(d2)/radius,metres=radius*config.side()/2;
            if(Noise.unit(h+5)<.45) {
                if(r>=1) continue;
                // An uplift dome whose crest has been stripped: the resistant beds survive as hogback rings,
                // steep toward the eroded core and dipping away from it, around a lowland where the crest was.
                double swell=(1-r*r)*(1-r*r),core=1-band(r/.55);
                double inner=Math.max(.05,1.5*cell/metres),outer=1.7*inner;
                double rings=.9*hogback(r,.42,inner,outer)+.75*hogback(r,.72,inner,outer);
                double form=interior*(90+50*Noise.unit(h+6))*scale*(swell-.9*core+.6*rings);
                rise=Math.max(rise,form);sink=Math.min(sink,form);
                suppress=Math.max(suppress,interior*.75*swell);dome=Math.max(dome,interior*swell);
            } else {
                // A tableland: caprock held up above the plain with a steep, lobate rim. The rim radius varies
                // with position rather than with angle, so there is no undefined bearing at the centre.
                double lobe=1+.2*RegionalTerrain.field(seed+653+(h&1023),config,face,u,v,metres*.9);
                double edge=Noise.clamp(1.8*cell/metres,.08,.3),top=1-band((r/lobe-(1-edge))/edge);
                if(top<=0) continue;
                double tilt=1;boolean tilts=Noise.unit(h+7)<.4;
                if(tilts) {
                    // A tilted upland: the same caprock dipping one way, a high scarp on one side and a dip
                    // slope running down almost to the plain on the other.
                    double bearing=2*Math.PI*Noise.unit(h+8);
                    double along=(plates.delta(origin.x()-centre.x())*Math.cos(bearing)+plates.delta(origin.z()-centre.z())*Math.sin(bearing)
                            +(origin.y()-centre.y())*Math.sin(bearing)*.5)/radius;
                    // The gradient across the form, and it is what makes the kind read as TILTED rather than as
                    // a tableland that happens to lean: at .6 the rim-drop asymmetry of these uplands separated
                    // from a flat tableland's by 0.20 against a bar of 0.20, and at .85 by 0.17, because the
                    // tablelands moved too. 1.05 puts the separation where the kinds are actually distinct.
                    tilt=Noise.clamp(.5+1.05*along,0,1);
                }
                // A tilt has to beat the relief the top inherits from the ground beneath it — the potential's
                // margin noise alone leaves 10-20 m per km across a flat tableland on LARGE — so the tilted kind
                // stands higher on its scarp side than a flat tableland stands anywhere.
                rise=Math.max(rise,interior*(tilts?140+60*Noise.unit(h+6):65+60*Noise.unit(h+6))*scale*top*tilt);
                suppress=Math.max(suppress,interior*.85*top);
                if(tilts) tilted=Math.max(tilted,interior*top); else table=Math.max(table,interior*top);
            }
        }
        return new double[]{rise+sink,suppress,dome,table,tilted};
    }
    /** Passes: saddles where a range's whole axial zone stands lower, pedestal and fold ridges together. Crag noise
     *  alone breaks a crest into horns and cols, but a parallel ridge a few kilometres across the belt kept the
     *  crossing high, so on LARGE fewer than half of the long ranges had any way over well below the crest.
     *  Isotropic noise blobs a few kilometres wide lower the zone across its full width, spaced along strike. */
    private double saddle(double fromAxis,double reach,int face,double u,double v) {
        // Blobs wider than the axial zone they cross: a saddle narrower than the belt only notches one ridge of it.
        return band((noise(643,face,u,v,width(4.5,20))-.15)/.3)*(1-band((fromAxis-reach)/(.8*unit)));
    }
    /** Accumulates a form's strength and remembers the boundary that contributed most of it. */
    private static void credit(double[] strength,double[] credit,int[] builder,Form form,double value,int edge) {
        int k=form.ordinal();strength[k]+=value;
        if(value>credit[k]) {credit[k]=value;builder[k]=edge;}
    }
    private static double hogback(double r,double at,double inner,double outer) {
        return r<at?band((r-(at-inner))/inner):1-band((r-at)/outer);
    }
    /** The relief applied to a mapped coarse elevation {@code h}, absolute Y. Raises act only on land, so no form
     *  builds an island out of the sea. Under water, lowering fades in from the shore so the branches meet at the
     *  waterline.
     *
     *  On land a basin must stay above a floor — a sunken inland cell would print as a disconnected sea — and the
     *  floor must never be reached. A clamp was tried first and printed dead-straight channels: every cell it
     *  caught sat at exactly the same height, and routing across a perfectly level plain follows the grid axes.
     *  So the height above the floor is compressed instead, to room^2/(room+depth): the exact shift where there is
     *  room for it, and where there is not, ground that keeps a third of its variation. An exponential was tried
     *  as well and flattened almost as badly as the clamp, keeping 4% of the variation of a 20 m bank under a
     *  100 m rift. The plateau fill likewise leaves a sixth of the original relief under its level. */
    static double apply(double h,double shift,double fill,double level,int sea) {
        double land=band((h-sea-4)/26),surface=h+fill*land*.85*Math.max(0,sea+level-h);
        if(shift>=0) return surface+shift*land;
        double floor=sea+8,room=surface-floor;
        if(room>0) return floor+room*room/(room-shift);
        return h>sea?surface:surface+shift*band((sea-h)/20);
    }
}

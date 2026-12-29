package org.realisticworldgen.atlas;

import org.realisticworldgen.planet.*;
import java.util.EnumSet;

/** The map's viewpoint, independent of any screen, so it can be tested.
 *
 *  The two explicit views share one centre: a freely rotatable globe and a north-up 2D map. Each may zoom without
 *  silently changing presentation. Both descriptions stay in step, so switching keeps the viewed place instead of
 *  jumping to the player or an arbitrary location. Every motion eases toward a target unless animation is off. */
public final class MapCamera {
    public enum Mode {GLOBE,REGION}
    public enum Action {RECENTER,CLOSE,NEXT_LAYER,TOGGLE_VIEW,PREVIOUS_FACE,NEXT_FACE,SETTINGS,ADD_WAYPOINT}
    /** Fraction of the texture occupied by the globe radius at zoom 1; shared with the rasterizer. */
    public static final double GLOBE_SCALE=.27;
    /** Compatibility scale linking the globe zoom to the ground-span transition into the detailed 2D map. */
    public static final double SPAN_AT_UNIT_ZOOM=1/(8*GLOBE_SCALE);
    public static final double MIN_GLOBE_ZOOM=.6, SWITCH_ZOOM=2.2, MIN_SPAN=64, EASE_RATE=11;
    public static final double DEADZONE=.18;
    private final int side;
    private final boolean wraps;
    private final MapProjection.Surface surface;
    private Mode mode=Mode.GLOBE,targetMode=Mode.GLOBE;
    private double yaw,pitch,span,centerX,centerZ;
    private int zoomStartLevel;
    private double targetYaw,targetPitch,targetSpan,targetX,targetZ;
    public MapCamera(MapProjection.Surface surface) {
        this.surface=surface;side=surface.side();wraps=surface.wrapsX();
        span=targetSpan=SPAN_AT_UNIT_ZOOM*side;
        lookAt(0,0,false);
    }
    public int side() {return side;}
    public MapProjection.Surface surface() {return surface;}
    public double yaw() {return yaw;}
    public double pitch() {return pitch;}
    public double span() {return span;}
    public double targetSpan() {return targetSpan;}
    public double targetYaw() {return targetYaw;}
    public double centerX() {return centerX;}
    public double centerZ() {return centerZ;}
    public double switchSpan() {return SPAN_AT_UNIT_ZOOM*side/SWITCH_ZOOM;}
    public double maxSpan() {return targetMode==Mode.REGION?side:SPAN_AT_UNIT_ZOOM*side/MIN_GLOBE_ZOOM;}
    // A smaller span cannot enlarge the globe, but would keep producing identical
    // frames and make the player unwind the hidden zoom before seeing any change.
    private double clampSpan(double blocks) {
        return Math.clamp(blocks,targetMode==Mode.GLOBE?switchSpan():MIN_SPAN,maxSpan());
    }
    public Mode mode() {return mode;}
    public Mode targetMode() {return targetMode;}
    public double globeZoom() {return Math.clamp(SPAN_AT_UNIT_ZOOM*side/span,MIN_GLOBE_ZOOM,SWITCH_ZOOM);}
    /** True while any eased quantity is still travelling toward its target. */
    public boolean moving() {
        if(Math.abs(Math.log(span/targetSpan))>1e-3) return true;
        // Each mode eases its own description; the other is derived from it, and at a pole the derived one is degenerate.
        if(mode()==Mode.GLOBE) return Math.abs(angle(targetYaw-yaw))>1e-4||Math.abs(angle(targetPitch-pitch))>1e-4;
        double tolerance=.05*Math.max(1,span/256);
        return Math.abs(wraps?wrap(targetX-centerX):targetX-centerX)>tolerance||Math.abs(surface.wrapsZ()?wrap(targetZ-centerZ):targetZ-centerZ)>tolerance;
    }
    /** Advances easing by the elapsed time; with animation off every target is reached at once. */
    public void update(double seconds,boolean animate) {
        double alpha=animate?1-Math.exp(-EASE_RATE*Math.max(0,seconds)):1;
        double previousSpan=span;
        span=Math.exp(Math.log(span)+(Math.log(targetSpan)-Math.log(span))*alpha);
        if(Math.abs(Math.log(span/targetSpan))<1e-3) span=targetSpan;
        if(mode()==Mode.GLOBE) {
            yaw+=angle(targetYaw-yaw)*alpha;pitch+=angle(targetPitch-pitch)*alpha;
            if(Math.abs(angle(targetYaw-yaw))<1e-4) yaw=targetYaw;
            if(Math.abs(angle(targetPitch-pitch))<1e-4) pitch=targetPitch;
            syncCenter();
        } else {
            double dx=wraps?wrap(targetX-centerX):targetX-centerX;
            // Keep the pointer anchored while span eases logarithmically, including a second
            // wheel event before the previous zoom finishes. A plain pan still uses time easing.
            double progress=previousSpan==targetSpan?alpha:(span-previousSpan)/(targetSpan-previousSpan);
            double dz=surface.wrapsZ()?wrap(targetZ-centerZ):targetZ-centerZ;
            centerX=fold(centerX+dx*progress);centerZ=fold(centerZ+dz*progress,false);
            if(progress==1||previousSpan==targetSpan&&Math.abs(dx)<.05) centerX=targetX;
            if(progress==1||previousSpan==targetSpan&&Math.abs(dz)<.05) centerZ=targetZ;
            syncOrientation();
        }
    }
    /** Centres the view on a block position, globe and region alike. */
    public void lookAt(double x,double z,boolean animate) {
        targetX=fold(x);targetZ=fold(z,false);
        var d=surface.direction(targetX,targetZ);
        targetYaw=yaw+angle(-Math.atan2(d.x(),d.z())-yaw);targetPitch=Math.asin(Math.clamp(d.y(),-1,1));
        // Past a pole the same ray has an inverted pose. Use it when both axes
        // travel less, so centring an already centred point cannot flip the globe.
        if(mode==Mode.GLOBE&&Math.cos(pitch)<0&&Math.abs(targetYaw-yaw)>Math.PI/2) {
            targetYaw-=Math.copySign(Math.PI,targetYaw-yaw);
            targetPitch=angle(Math.PI-targetPitch);
        }
        if(!animate) snap();
    }
    /** Turns the globe to show one display face whole, and leaves the regional view if it was in one. */
    public void selectFace(int face,boolean animate) {
        mode=targetMode=Mode.GLOBE;
        span=clampSpan(span);
        var n=MapProjection.faceNormal(face);
        if(Math.abs(n.y())<.5) targetYaw=yaw+angle(-Math.atan2(n.x(),n.z())-yaw);
        targetPitch=Math.clamp(Math.asin(Math.clamp(n.y(),-1,1)),-Math.PI/2,Math.PI/2);
        targetSpan=SPAN_AT_UNIT_ZOOM*side/1.35;
        // At a pole the bare face normal drops the longitude retained by the camera.
        // Use the actual target ray, including its choice of side on the closing meridian.
        syncTargetCenter(surface.latitudeLongitude()?viewDirection(targetYaw,targetPitch):n);
        if(!animate) snap();
    }
    /** The display face nearest the centre of the view. */
    public int viewFace() {return CubeProjection.project(viewDirection(yaw,pitch)).face();}
    public void zoom(double steps,double sensitivity,boolean animate) {zoomAt(steps,sensitivity,.5,.5,animate);}
    /** Zooms by wheel steps. In the regional view the ground under the pointer (given as a fraction of the view) stays put. */
    public void zoomAt(double steps,double sensitivity,double fx,double fy,boolean animate) {
        zoomStartLevel=atlasLevel();
        targetSpan=clampSpan(targetSpan*Math.exp(-steps*.22*sensitivity));
        if(targetMode()==Mode.REGION&&mode()==Mode.REGION) {
            // Rounding accumulates over a trackpad gesture and its inverse. Limit the
            // correction to a relative error below a billionth of a pixel at 512 px.
            double whole=Math.rint(targetSpan);
            if(Math.abs(targetSpan-whole)<=1e-13*targetSpan) targetSpan=whole;
            targetX=fold(centerX+(fx-.5)*(span-targetSpan));
            targetZ=fold(centerZ+(fy-.5)*(span-targetSpan),false);
            orientTargetToCenter();
        }
        if(!animate) snap();
    }
    /** Eases to a given width of ground across the view, keeping the current centre. */
    public void zoomTo(double blocks,boolean animate) {
        zoomStartLevel=atlasLevel();
        targetSpan=clampSpan(blocks);
        if(!animate) snap();
    }
    public void toggleView(boolean animate) {
        setMode(targetMode==Mode.GLOBE?Mode.REGION:Mode.GLOBE,animate);
    }
    /** Selects an explicit presentation without making a caller reason about an in-flight toggle. */
    public void setMode(Mode mode,boolean animate) {
        if(targetMode!=mode) {
            this.mode=targetMode=mode;
            if(mode==Mode.REGION) {targetSpan=side;zoomStartLevel=levelFor(side);}
            else {span=clampSpan(span);targetSpan=SPAN_AT_UNIT_ZOOM*side;orientTargetToCenter();}
        }
        if(!animate) snap();
    }
    /** Mouse drag in texture pixels over a view {@code pixels} wide. Tracks the pointer immediately. */
    public void drag(double dx,double dy,double pixels,double sensitivity) {
        if(mode()==Mode.GLOBE) {
            yaw+=dx*.012*sensitivity;pitch=angle(pitch+dy*.012*sensitivity);
            targetYaw=yaw;targetPitch=pitch;syncCenter();targetX=centerX;targetZ=centerZ;
        } else {
            centerX=fold(centerX-dx/pixels*span);centerZ=fold(centerZ-dy/pixels*span,false);
            targetX=centerX;targetZ=centerZ;syncOrientation();targetYaw=yaw;targetPitch=pitch;
        }
    }
    /** One keyboard step; the sensitivity preference scales keys as well as the mouse. */
    public void nudge(double dx,double dz,double sensitivity,boolean animate) {
        if(targetMode()==Mode.GLOBE) {targetYaw-=dx*.14*sensitivity;targetPitch=angle(targetPitch-dz*.14*sensitivity);syncTargetCenter();}
        else {targetX=fold(targetX+dx*targetSpan*.1*sensitivity);targetZ=fold(targetZ+dz*targetSpan*.1*sensitivity,false);orientTargetToCenter();}
        if(!animate) snap();
    }
    /** Continuous controller navigation using GLFW's standard gamepad layout (axes: left X/Y, right X/Y, left and
     *  right trigger; buttons: A B X Y, LB RB, back, start, guide, thumbs, d-pad up right down left). Returns the
     *  buttons newly pressed since {@code previous}, mapped to discrete actions. */
    public EnumSet<Action> gamepad(float[] axes,byte[] buttons,byte[] previous,double seconds,double sensitivity) {
        var actions=EnumSet.noneOf(Action.class);
        if(axes==null||buttons==null||axes.length<6||buttons.length<15) return actions;
        double lx=dead(axes[0]),ly=dead(axes[1]),ry=dead(axes[3]);
        double dpadX=(pressed(buttons,12)?1:0)-(pressed(buttons,14)?1:0),dpadY=(pressed(buttons,13)?1:0)-(pressed(buttons,11)?1:0);
        double moveX=Math.clamp(lx+dpadX,-1,1),moveY=Math.clamp(ly+dpadY,-1,1);
        double zoomIn=-ry+Math.max(0,(axes[5]+1)/2-DEADZONE)-Math.max(0,(axes[4]+1)/2-DEADZONE);
        double dt=Math.clamp(seconds,0,.25);
        if(moveX!=0||moveY!=0) {
            if(mode()==Mode.GLOBE) {
                yaw-=moveX*2.2*dt*sensitivity;pitch=angle(pitch-moveY*1.6*dt*sensitivity);
                targetYaw=yaw;targetPitch=pitch;syncCenter();targetX=centerX;targetZ=centerZ;
            } else {
                centerX=fold(centerX+moveX*span*.9*dt*sensitivity);centerZ=fold(centerZ+moveY*span*.9*dt*sensitivity,false);
                targetX=centerX;targetZ=centerZ;syncOrientation();targetYaw=yaw;targetPitch=pitch;
            }
        }
        if(zoomIn!=0) {span=clampSpan(span*Math.exp(-zoomIn*1.8*dt*sensitivity));targetSpan=span;}
        int[] map={0,1,2,3,4,5,7,6};Action[] meaning={Action.RECENTER,Action.CLOSE,Action.NEXT_LAYER,Action.TOGGLE_VIEW,Action.PREVIOUS_FACE,Action.NEXT_FACE,Action.SETTINGS,Action.ADD_WAYPOINT};
        for(int i=0;i<map.length;i++) if(pressed(buttons,map[i])&&(previous==null||previous.length<=map[i]||previous[map[i]]==0)) actions.add(meaning[i]);
        return actions;
    }
    /** Atlas LOD whose 64-cell window covers what is visible: one chunk per cell at 1 km, doubling beyond. */
    public int atlasLevel() {
        int needed=levelFor(requestSpan());
        // Skip transient survey resolutions during a multi-level wheel gesture. Never request
        // a finer window than covers the visible span. At rest always use the finest fit.
        if(mode==Mode.REGION&&span!=targetSpan) {
            int goal=levelFor(targetSpan);
            if(span>targetSpan&&needed>goal) return Math.max(needed,zoomStartLevel);
            if(span<targetSpan) return needed>zoomStartLevel?goal:Math.min(zoomStartLevel,goal);
        }
        return needed;
    }
    public static int levelFor(double span) {return Math.clamp((int)Math.ceil(Math.log(span/1024)/Math.log(2)-1e-9),0,16);}
    /** Width of ground a request must cover: the whole planet for a whole-globe view, otherwise the visible part. */
    public double requestSpan() {return mode()==Mode.GLOBE?side:span;}
    public boolean requestsWholePlanet() {return requestSpan()>=side;}
    /** Block position under a point of the regional view, given as fractions of its width and height. */
    public double[] regionalWorld(double fx,double fy) {return new double[]{centerX+(fx-.5)*span,centerZ+(fy-.5)*span};}
    public static Vec3 viewDirection(double yaw,double pitch) {
        return new Vec3(-Math.sin(yaw)*Math.cos(pitch),Math.sin(pitch),Math.cos(yaw)*Math.cos(pitch));
    }
    /** World-to-camera rotation used by the rasterizer; the camera looks down -z with +y up. */
    public static Vec3 rotate(Vec3 p,double yaw,double pitch) {
        double cs=Math.cos(yaw),sn=Math.sin(yaw),cp=Math.cos(pitch),sp=Math.sin(pitch);
        double x=p.x()*cs+p.z()*sn,z=-p.x()*sn+p.z()*cs,y=p.y()*cp-z*sp;
        return new Vec3(x,y,p.y()*sp+z*cp);
    }
    public static Vec3 unrotate(Vec3 p,double yaw,double pitch) {
        double cs=Math.cos(yaw),sn=Math.sin(yaw),cp=Math.cos(pitch),sp=Math.sin(pitch);
        double y=p.y()*cp+p.z()*sp,z=-p.y()*sp+p.z()*cp;
        return new Vec3(p.x()*cs-z*sn,y,p.x()*sn+z*cs);
    }
    private void snap() {
        span=targetSpan;
        if(targetMode()==Mode.GLOBE) {yaw=targetYaw;pitch=targetPitch;syncCenter();targetX=centerX;targetZ=centerZ;}
        else {centerX=targetX;centerZ=targetZ;syncOrientation();targetYaw=yaw;targetPitch=pitch;}
    }
    private void syncCenter() {
        var world=surface.world(viewDirection(yaw,pitch));
        if(world!=null) {centerX=globeFold(world[0],true);centerZ=globeFold(world[1],false);}
    }
    private void syncTargetCenter() {
        syncTargetCenter(viewDirection(targetYaw,targetPitch));
    }
    private void syncTargetCenter(Vec3 direction) {
        var world=surface.world(direction);
        if(world!=null) {targetX=globeFold(world[0],true);targetZ=globeFold(world[1],false);}
    }
    private double globeFold(double value,boolean xAxis) {
        // Match globe picking. Only longitude wraps here. The south pole and the
        // positive bounded rim belong to the final playable row or column.
        if(surface.latitudeLongitude()&&(!xAxis||!wraps))
            return Math.clamp(value,-side*.5,Math.nextDown(side*.5));
        return fold(value,xAxis);
    }
    private void syncOrientation() {
        var d=surface.direction(centerX,centerZ);
        yaw=yaw+angle(-Math.atan2(d.x(),d.z())-yaw);pitch=Math.asin(Math.clamp(d.y(),-1,1));
    }
    private void orientTargetToCenter() {
        var d=surface.direction(targetX,targetZ);
        targetYaw=yaw+angle(-Math.atan2(d.x(),d.z())-yaw);targetPitch=Math.asin(Math.clamp(d.y(),-1,1));
    }
    /** A wrapped planet folds positions across its seams; a bounded one stops at its edge. */
    private double fold(double value) {return fold(value,true);}
    private double fold(double value,boolean xAxis) {
        double half=side/2.0;
        // Adding half to nextDown(half) can round up to a full period.
        if(value>=-half&&value<half&&surface.latitudeLongitude()) return value;
        if(wraps&&(xAxis||surface.wrapsZ())) return value-side*Math.floor((value+half)/side);
        return Math.clamp(value,-half,half);
    }
    private double wrap(double delta) {return delta-side*Math.rint(delta/side);}
    private static double angle(double radians) {return radians-2*Math.PI*Math.rint(radians/(2*Math.PI));}
    private static double dead(float value) {return Math.abs(value)<DEADZONE?0:(value-Math.signum(value)*DEADZONE)/(1-DEADZONE);}
    private static boolean pressed(byte[] buttons,int index) {return index<buttons.length&&buttons[index]!=0;}
}

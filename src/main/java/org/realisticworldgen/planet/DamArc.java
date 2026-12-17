package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.List;

public final class DamArc {
    private DamArc() {}

    /** The deepest bow a side takes from the crown, in blocks (before skew and wobble). */
    public static final int DMAX=4;
    /** The most columns a side ever has from the keystone. */
    public static final int WIDE=9;
    /** S3's constants: the two bows, the share of crest cells that get a cap, spillway notches, and the longest cap
     *  cluster. */
    public static final int C_DEEP=3,C_SHALLOW=6,NOTCHES=1,CLUSTER_MAX=3;
    public static final double CAP_SHARE=.33,WOBBLE=.2;

    /** The shape of one dam. {@code cNeg}/{@code cPos} are the bow divisors of the {@code s<0}/{@code s>0} sides (smaller
     *  = deeper bow), {@code skew} the lean in -2..2, {@code seed} the 24-bit seed of the wobble, the notch and the
     *  caps. A negative seed switches the wobble off (the straight regression shape). */
    public record DamShape(int cNeg,int cPos,int skew,long seed) {
        /** Today's straight dam: no bow, no lean, no wobble. Packs as a flag. */
        public static final DamShape STRAIGHT=new DamShape(1<<20,1<<20,0,-1);

        /** The seeded default for a dam nobody has measured a stream for (skew 0): S3, a 3 on one side and a 6 on the
         *  other, which way round from the keystone's hash. */
        public static DamShape of(int kx,int kz) {
            long h=mix(((long)kx<<32)^(kz&0xffffffffL)^0x6D616C6C6F77L);
            boolean flip=(h&1)!=0;
            return new DamShape(flip?C_SHALLOW:C_DEEP,flip?C_DEEP:C_SHALLOW,0,(h>>>8)&0xFFFFFFL);
        }
        public DamShape withSkew(int skew) {
            return this==STRAIGHT?this:new DamShape(cNeg,cPos,Math.max(-2,Math.min(2,skew)),seed);
        }
        /** Packed in an int for saving. Never 0. */
        public int pack() {
            if(seed<0) {
                if(!equals(STRAIGHT)) throw new IllegalStateException("only STRAIGHT has a negative seed, and only it packs without one");
                return 1<<31;
            }
            return (cNeg-3)&3|((cPos-3)&3)<<2|(skew+2)<<4|(int)(seed&0xFFFFFF)<<7;
        }
        public static DamShape unpack(int packed) {
            if(packed==1<<31) return STRAIGHT;
            return new DamShape((packed&3)+3,((packed>>2)&3)+3,((packed>>4)&7)-2,(packed>>>7)&0xFFFFFFL);
        }
    }

    /** One cell of a course: {@code s} along the dam, {@code v} downstream of the keystone's line. */
    public record Cell(int s,int v) {}

    // ---------------------------------------------------------------- world coordinates

    /** World x of the cell {@code (s,v)} for keystone x {@code kx} and upstream unit {@code (tx,tz)}. */
    public static int x(int kx,int tx,int tz,int s,int v) {return kx-tz*s-tx*v;}
    /** World z of the cell {@code (s,v)} for keystone z {@code kz}. */
    public static int z(int kz,int tx,int tz,int s,int v) {return kz+tx*s-tz*v;}
    /** The {@code s} of a world column. */
    public static int sOf(int dx,int dz,int tx,int tz) {return -dx*tz+dz*tx;}
    /** The {@code v} of a world column. */
    public static int vOf(int dx,int dz,int tx,int tz) {return -(dx*tx+dz*tz);}

    // ---------------------------------------------------------------- row 0

    /** How far downstream of the keystone's line the upstream face stands at column {@code s}. */
    public static int d(DamShape sh,int s) {
        if(s==0) return 0;
        int a=Math.abs(s),c=s>0?sh.cPos():sh.cNeg();
        int r=Math.max(0,a-1);
        int bow=(int)Math.min(DMAX,(long)r*r/Math.max(1,c));
        int wob=a>=2&&sh.seed()>=0&&unit(mix(sh.seed()*31L+s))<WOBBLE?1:0;
        return bow+Math.floorDiv(s*sh.skew(),4)+wob;
    }
    /** The first {@code v} of column {@code s}'s run: where the previous column's run ended. */
    public static int runFrom(DamShape sh,int s) {return s==0?0:d(sh,s-Integer.signum(s));}
    /** The last {@code v} of column {@code s}'s run: its own {@code D}. */
    public static int runTo(DamShape sh,int s) {return d(sh,s);}
    /** The upstream face of column {@code s}: the smallest {@code v} of its run. */
    public static int face(DamShape sh,int s) {return Math.min(runFrom(sh,s),runTo(sh,s));}
    /** The deepest (most downstream) {@code v} of column {@code s}'s run. */
    public static int back(DamShape sh,int s) {return Math.max(runFrom(sh,s),runTo(sh,s));}

    /** Whether a world column at {@code (s,v)} is on the POND side of the dam: at or upstream of the face. Beyond the
     *  span the nearest end column's face rules, so the pond is bounded only by its banks. */
    public static boolean pondSide(DamShape sh,int s,int v) {
        return v<=face(sh,Math.max(-WIDE,Math.min(WIDE,s)));
    }

    // ---------------------------------------------------------------- the course

    /** What a cell is: {@link #OPEN} where the dam is missing, {@link #DAM} where it stands, {@link #BANK} where the
     *  ground stops the course on that side. */
    public static final int OPEN=0,DAM=1,BANK=2;
    @FunctionalInterface public interface Classify {int at(int s,int v);}

    /** THE ORDERED CELLS of the course, outward from the keystone: s = 0, then each side by turns, each column's run from
     *  the end touching the previous column. A side stops at its BANK (the first cell the classifier calls
     *  {@link #BANK}) and at {@code wide} columns. Null where the keystone's own cell is bank: no course here. */
    public static List<Cell> course(DamShape sh,int wide,Classify cl) {
        var out=new ArrayList<Cell>();
        return walk(sh,wide,cl,out,false)==KEYBANK?null:out;
    }
    /** THE NEXT CELL THAT IS MISSING, in course order, or null where the course is finished (or has no keystone cell).
     *  This is the building AND the repair. */
    public static Cell nextOpen(DamShape sh,int wide,Classify cl) {
        var found=walk(sh,wide,cl,null,true);
        return found==KEYBANK||found==null?null:found;
    }
    private static final Cell KEYBANK=new Cell(Integer.MIN_VALUE,Integer.MIN_VALUE);

    private static Cell walk(DamShape sh,int wide,Classify cl,List<Cell> out,boolean stopAtOpen) {
        boolean[] banked=new boolean[2];
        for(int i=0;i<=wide;i++) {
            for(int side=0;side<(i==0?1:2);side++) {
                if(banked[side]) continue;
                int s=i==0?0:side==0?i:-i;
                int from=runFrom(sh,s),to=runTo(sh,s),step=to>=from?1:-1;
                for(int v=from;;v+=step) {
                    int kind=cl.at(s,v);
                    if(kind==BANK) {
                        if(i==0) return KEYBANK;
                        banked[side]=true;break;
                    }
                    if(kind==OPEN&&stopAtOpen) return new Cell(s,v);
                    if(out!=null) out.add(new Cell(s,v));
                    if(v==to) break;
                }
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- foot

    /** The two foot layers of column {@code s}: the first stands at {@code v = back+1} and tops out at {@code crest-1}, the
     *  second at {@code back+2} and tops out at {@code crest-2} (only where that top stands over the ground; the
     *  caller checks). A stepped downstream face two to three blocks thick at the bed. */
    public static int[] footV(DamShape sh,int s) {int b=back(sh,s);return new int[]{b+1,b+2};}

    // ---------------------------------------------------------------- lodge spot, notches, caps

    /** The column of the dam-lodge: the first {@code s_L} in a seeded order of {+1,-1,+2,-2} whose face is level with its
     *  neighbours ({@code |D(s_L +- 1) - D(s_L)| <= 1}) and whose plunge column is deep enough. {@code depthAt} gives
     *  the water depth at a plunge cell. {@link Integer#MIN_VALUE} where none qualifies. */
    public static int lodgeSpot(DamShape sh,java.util.function.BiFunction<Integer,Integer,Integer> depthAt) {
        int[][] orders={{1,-1,2,-2},{-1,1,-2,2},{1,-1,-2,2},{-1,1,2,-2}};
        var order=orders[(int)((sh.seed()<0?0:sh.seed())&3)];
        for(int sl:order) {
            if(Math.abs(d(sh,sl+1)-d(sh,sl))>1||Math.abs(d(sh,sl-1)-d(sh,sl))>1) continue;
            var p=plunge(sh,sl);
            if(depthAt.apply(p.s(),p.v())>=2) return sl;
        }
        return Integer.MIN_VALUE;
    }
    /** The plunge column of a lodge at {@code sL}: one cell downstream of the face, inside the dam foot. */
    public static Cell plunge(DamShape sh,int sL) {return new Cell(sL,face(sh,sL)+1);}

    /** The columns of the spillway notches: {@link #NOTCHES} of them, inside the stream's own width (|s| of 1 or 2), off
     *  centre, seeded. They never get a cap, so the crest dips there. */
    public static int[] notches(DamShape sh) {
        long h=mix(Math.max(0,sh.seed())^0x4E4F544348L);
        int mag=1+(int)(h&1),sign=(h&2)!=0?1:-1;
        return new int[]{sign*mag};
    }
    public static boolean isNotch(DamShape sh,int s) {
        for(int n:notches(sh)) if(n==s) return true;
        return false;
    }

    /** WHICH CELLS OF A COURSE GET A CAP (the bundle of sticks on the crest): clusters of 1 to {@link #CLUSTER_MAX} along
     *  each side's own walk, each cluster capped with probability {@link #CAP_SHARE}, so about a third of the crest
     *  cells carry one. Notch columns never do and break a cluster. Indexed like {@code cells}. The count along a side
     *  does not depend on the other side's bank. */
    public static boolean[] caps(DamShape sh,List<Cell> cells) {
        boolean[] out=new boolean[cells.size()];
        int[] seen=new int[2];       // cells walked so far on the + and - side (s = 0 counts for +)
        long seed=Math.max(0,sh.seed());
        for(int i=0;i<out.length;i++) {
            int s=cells.get(i).s(),side=s<0?1:0;
            int j=seen[side]++;
            if(isNotch(sh,s)) continue;
            // the cluster holding cell j of this side: clusters tile the walk in lengths 1..CLUSTER_MAX
            int start=0,k=0;long cluster;
            while(true) {
                cluster=mix(seed*131L+side*7919L+k);
                int len=1+(int)((cluster>>>8)%CLUSTER_MAX);
                if(j<start+len) break;
                start+=len;k++;
            }
            out[i]=unit(cluster)<CAP_SHARE;
        }
        return out;
    }
    /** The cells that end a side of the course (its abutments), by index into {@code cells}. */
    public static List<Integer> abutments(List<Cell> cells) {
        var out=new ArrayList<Integer>();
        int lastPos=-1,lastNeg=-1;
        for(int i=0;i<cells.size();i++) {if(cells.get(i).s()<0) lastNeg=i;else lastPos=i;}
        if(lastPos>0) out.add(lastPos);
        if(lastNeg>=0) out.add(lastNeg);
        return out;
    }

    // ---------------------------------------------------------------- hash

    private static long mix(long z) {
        z+=0x9E3779B97F4A7C15L;
        z=(z^(z>>>30))*0xBF58476D1CE4E5B9L;
        z=(z^(z>>>27))*0x94D049BB133111EBL;
        return z^(z>>>31);
    }
    /** A hash as a number in [0,1). */
    private static double unit(long h) {return (h>>>11)*0x1.0p-53;}
}

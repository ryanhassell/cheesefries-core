package org.realisticworldgen.atlas;

/** The map's icons, drawn exactly as vanilla draws its map decorations: 8 by 8 sprites in four tones, scaled by a whole number
 *  with no smoothing. The pixel rows below are the vanilla textures (assets/minecraft/textures/map/decorations/player.png,
 *  target_x.png, target_point.png, red_marker.png, white_banner.png) read as an index: {@code a} is the black outline and
 *  {@code b}, {@code c}, {@code d} are the dark, middle and bright tones, which vanilla's own marker colours follow at
 *  about 74, 88 and 100 per cent of the bright one, so any colour gets the same shading the vanilla icons have. */
public final class MapIcons {
    private MapIcons() {}
    public record Sprite(String name,String[] rows,double anchorX,double anchorY) {
        public char at(int x,int y) {
            return y<0||y>=rows.length||x<0||x>=rows[y].length()?'.':rows[y].charAt(x);
        }
    }
    /** The vanilla player arrow (points up; the map turns it to the way the player faces). */
    public static final Sprite PLAYER=new Sprite("player",new String[]{"....a...","...aba..","...aca..","..acdca.","..addda.","..acdca.","..abcba.","...aaa.."},4,4);
    /** The vanilla target cross, which marks the start the game picks for you. */
    public static final Sprite TARGET_X=new Sprite("target_x",new String[]{"........",".aaa.aaa",".abcacba",".acdcdca","..acdca.",".acdcdca",".abcacba",".aaa.aaa"},4,4.5);
    /** The vanilla target pin, whose point is the place: the world spawn. */
    public static final Sprite POINT=new Sprite("target_point",new String[]{".aaaaaaa",".abcccba",".accddba","..acdca.","..acdba.","...aba..","...aba..","....a..."},4.5,8);
    /** The vanilla map marker, a diamond: an offered start, or another player. */
    public static final Sprite PIN=new Sprite("marker",new String[]{"....a...","...aba..","..abcba.","..acdca.","..acdca.","..abcba.","...aaa..","........"},4,3.5);
    /** The vanilla banner, planted at its foot: a waypoint. */
    public static final Sprite BANNER=new Sprite("banner",new String[]{".aaaaaa.","..abba..","..abba..","..abba..","..abba..","..abba..","...aa...","...aa..."},4,8);
    public static final int OUTLINE=0xff000000;
    /** A colour at {@code of}/255 of its brightness, rounded: 188 and 224 turn vanilla's marker red ff2119 into its bc1812 and e01d16. */
    private static int scaled(int color,int of) {
        return 0xff000000|Math.round(((color>>16)&255)*of/255f)<<16|Math.round(((color>>8)&255)*of/255f)<<8|Math.round((color&255)*of/255f);
    }
    /** The colour of one sprite pixel for a bright tone, or 0 where the sprite is empty. */
    public static int tone(char code,int bright) {
        return switch(code) {
            case 'a' -> OUTLINE;
            case 'b' -> scaled(bright,188);
            case 'c' -> scaled(bright,224);
            case 'd' -> bright|0xff000000;
            default -> 0;
        };
    }
}

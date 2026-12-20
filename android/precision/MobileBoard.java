package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.PlayerTeam;
import com.corrodinggames.rts.game.map.MapTile;
import com.corrodinggames.rts.game.map.TileMap;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.util.*;

/** Public starts, map tiles and lobby alliances. No live unit lookup. */
final class MobileBoard {
    static final int CHOICE = 739;
    private static MapPreview previous;
    private static int generation;
    private static final Map<Integer,float[]> inputs=new HashMap<>();
    private static final Map<Integer,Integer> rivals=new HashMap<>();

    static boolean enabled(int id) {
        return id>=0 && !"off".equals(MobilePolicy.mode(id));
    }

    static void enter() {
        GameEngine game=GameEngine.getInstance();
        if (game==null || game.tileMap==null) return;
        TileMap map=game.tileMap;
        MapPreview preview=map.crimsonPreview;
        if (preview==previous && generation==preview.generation()) return;
        WaveCoordinator.reset();
        Specialty.desks.clear();
        Formation.channels.clear();
        Burst.net.clear();
        inputs.clear();
        rivals.clear();
        previous=preview;
        generation=preview.generation();
        if (game.isMenuBackgroundMap) return;
        TreeMap<Integer,Integer> teams=new TreeMap<>();
        for (PlayerTeam seat:PlayerTeam.getTeams()) if (seat.teamId>=0)
            teams.put(seat.teamId,seat.teamColorId);
        if (teams.size()<2 || teams.size()>24) return;
        List<PointF> mines=preview.publicMines();
        int n=teams.size();
        int[] ids=new int[n],colors=new int[n];
        PointF[] starts=new PointF[n];int i=0;
        for(var entry:teams.entrySet()) {
            ids[i]=entry.getKey();colors[i]=entry.getValue();starts[i]=preview.seat(ids[i]);
            if (starts[i]==null) return;
            i++;
        }
        int w=map.tileCountX,h=map.tileCountY;
        long count=(long)w*h;
        if(w<=0 || h<=0 || count>650000 || count*n>5000000 || mines.size()>2048 ||
                map.groundLayer==null || map.tileWorldSizeX<=0) return;
        boolean[] blocked=new boolean[(int)count];
        int water=0;
        IdentityHashMap<MapTile,Integer> cached=new IdentityHashMap<>();
        for(int y=0;y<h;y++) for(int x=0;x<w;x++){
            MapTile tile=map.groundLayer.getTileAt(x,y);
            if(tile==null){blocked[x+y*w]=true;continue;}
            Integer flags=cached.get(tile);
            if(flags==null){
                boolean obstacle=tile.isWater||tile.isWaterBridge||tile.isLava||tile.isCliff||tile.movementBlockLevel<0;
                boolean sea=tile.isWater;
                if(tile.tileset!=null){
                    String source=tile.tileset.tilesetSource;
                    if(source!=null)sea=source.toLowerCase(Locale.ROOT).contains("water");
                    Properties props=tile.tileset.getPropertiesByTileId(tile.tileset.firstGid+tile.tilesetLocalIndex);
                    if(props!=null) {
                        obstacle=false;
                        for(String key:new String[]{"water","water-bridge","waterres","water-deep","deepwater",
                                "lava","lava-cliff","cliff","large-cliff","block-land","block-buildings-land"})
                            if(props.containsKey(key)){obstacle=true;break;}
                    }
                }
                flags=(obstacle?1:0)+(sea?2:0);cached.put(tile,flags);
            }
            blocked[x+y*w]=(flags&1)!=0;
            if((flags&2)!=0)water++;
        }
        compute(ids,colors,starts,mines,blocked,w,h,map.tileWorldSizeX,
                (double)water/count,game.networkEngine.roomSettings.incomeMultiplier);
    }

    private static int at(PointF q,int width,int tile){
        return (int)(q.y/tile)*width+(int)(q.x/tile);
    }
    private static double gap(PointF a,PointF b){return Math.hypot(a.x-b.x,a.y-b.y);}
    private static int cost(int[] d,int at,int width) {
        int best=99999;
        for(int offset:new int[]{0,1,-1,width,-width}) {
            int p=at+offset;
            if(p>=0&&p<d.length)best=Math.min(best,d[p]);
        }
        return best;
    }
    // Training used four-connected paths on the static ground layer. Reuse the scratch
    // space across seats, retaining only the 19 features per seat after initialization.
    static void compute(int[] ids,int[] color,PointF[] start,List<PointF> mineral,boolean[] block,
                        int w,int h,int tile,double water,double income) {
        int n=ids.length;
        Map<Long,PointF> distinct=new LinkedHashMap<>();
        for(PointF q:mineral)distinct.put(((long)Math.round(q.x)<<32) ^ (Math.round(q.y)&0xffffffffL),q);
        PointF[] mine=distinct.values().toArray(new PointF[0]);
        int m=mine.length;
        int[][] dist=new int[n][m];
        int[] route=new int[n],steps=new int[w*h],queue=new int[w*h];
        int[] adj={-w,w,-1,1};
        double[] front=new double[n];
        for(int i=0;i<n;i++){
            int index=at(start[i],w,tile);
            if(index<0||index>=steps.length)return;
            Arrays.fill(steps,99999);steps[index]=0;
            int a=0,b=1;queue[0]=index;
            while(a<b){
                int k=queue[a++];
                for(int offset:adj){
                    int j=k+offset;
                    if(j<0 || j>=steps.length || steps[j]<99999 || block[j] || Math.abs(j%w-k%w)>1)continue;
                    steps[j]=steps[k]+tile;
                    if(steps[j]<99999)queue[b++]=j;
                }
            }
            for(int k=0;k<m;k++)dist[i][k]=cost(steps,at(mine[k],w,tile),w);
            route[i]=99999;front[i]=Double.POSITIVE_INFINITY;
            int rival=-1;
            for(int j=0;j<n;j++)if(color[i]!=color[j]){
                double d=gap(start[i],start[j]);
                if(d<front[i]){front[i]=d;rival=ids[j];}
                route[i]=Math.min(route[i],cost(steps,at(start[j],w,tile),w));
            }
            if(rival<0)return;
            rivals.put(ids[i],rival);
        }
        for(int i=0;i<n;i++){
            int allies=0,eu=0,pathRank=0,local=0,share=0,close=0,safe=0,reach=0,exposed=0,first=99999,hot=9000;
            double nearest=Double.POSITIVE_INFINITY,peer=Double.POSITIVE_INFINITY;
            for(int j=0;j<n;j++)if(color[i]==color[j]){
                allies++;
                eu+=front[j]>front[i]+15?1:front[j]<front[i]-15?-1:0;
                pathRank+=route[j]>route[i]+50?1:route[j]<route[i]-50?-1:0;
                if(j!=i)peer=Math.min(peer,gap(start[i],start[j]));
            }
            for(int k=0;k<m;k++){
                double d=gap(start[i],mine[k]);nearest=Math.min(nearest,d);if(d<550)local++;
                double other=Double.POSITIVE_INFINITY;boolean mineable=true;int remote=99999;
                for(int j=0;j<n;j++){
                    double x=gap(start[j],mine[k]);
                    if(color[i]==color[j]){if(d>x+12)mineable=false;}
                    else{other=Math.min(other,x);remote=Math.min(remote,dist[j][k]);}
                }
                if(mineable){share++;if(d<1350 && Math.abs(d-other)<520)close++;if(d+350<other)safe++;}
                int step=dist[i][k],delta=Math.abs(step-remote);first=Math.min(first,step);
                if(step<5000){reach++;if(delta<700)hot=Math.min(hot,step);}
                if(step<1500 && delta<550)exposed++;
            }
            int denom=Math.max(1,allies-1);
            double[] raw={income/3.,allies/5.,(n-allies)/5.,front[i]/3000.,(double)eu/denom,water,
                m==0?0:nearest/800.,local/6.,share/8.,close/3.,safe/6.,allies<=1?0:peer/1400.,
                Math.min(2,route[i]/3000.),(double)pathRank/denom,route[i]<99999?1:0,(double)reach/Math.max(1,m),
                Math.min(2,hot/1600.),exposed/4.,Math.min(2,first/700.)};
            float[] x=new float[19];
            for(int k=0;k<x.length;k++)x[k]=(float)(Math.rint(raw[k]*1.e6)/1.e6);
            inputs.put(ids[i],x);
        }
    }

    static float[] features(int team) {
        enter();
        float[] f=inputs.get(team);
        if(f!=null)return f;
        float[] fallback=new float[19];fallback[0]=GameEngine.getInstance().networkEngine.roomSettings.incomeMultiplier/3f;
        fallback[14]=1;fallback[15]=1;return fallback;
    }
    static int rival(int own){enter();return rivals.getOrDefault(own,-1);}
    static int first(float[] geo){
        if(geo[1]>.21f || geo[2]>.21f)return -1;
        int[] indices={0,3,5,6,7,8,9,10,12,14,15,16,17,18};
        outer:for(int[] key:OpeningBook.ROWS){
            for(int i=0;i<indices.length;i++)if(Math.abs(geo[indices[i]]*10000d-key[i])>.51)continue outer;
            return key[indices.length];
        }
        return -1;
    }
}

package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.ai.custom.util.AiMapGraph;
import com.corrodinggames.rts.game.map.TileMap;
import com.corrodinggames.rts.game.units.UnitMovementType;
import io.github.rwx.geometry.PointF;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Built before simulation from the public TMX layer definitions, not the spawned actors.
 * Includes every possible starting site even when the corresponding seat is empty.
 * Static lobby slot labels are used only to locate publicly occupied starts.
 * Stores no runtime unit references, occupancy data or dynamic path costs.
 */
public final class MapPreview {
    private record Site(float x, float y) {
        double distance(float ax, float ay) { return Math.hypot(x - ax, y - ay); }
    }

    private final List<Site> startingPoints = new ArrayList<>();
    private final java.util.Map<Integer,Site> labels = new java.util.HashMap<>();
    private final java.util.Set<Integer> ambiguous = new java.util.HashSet<>();
    private final List<Site> resources = new ArrayList<>();
    private int[][] travel = new int[0][];
    private int tileSize;
    private boolean ready;

    public void clear() {
        startingPoints.clear();
        labels.clear();
        ambiguous.clear();
        resources.clear();
        ready = false;
        travel = new int[0][];
    }

    public void marker(String unit, String custom, String slot, float x, float y) {
        if (ready || slot == null || slot.startsWith("-") || slot.equalsIgnoreCase("none")) return;
        if (!"commandCenter".equalsIgnoreCase(unit) && !"commandCenter".equalsIgnoreCase(custom)) return;
        if (!Float.isFinite(x) || !Float.isFinite(y)) return;
        try {
            int number = Integer.parseInt(slot);
            Site earlier = labels.putIfAbsent(number, new Site(x, y));
            if (earlier != null && earlier.distance(x, y) >= 1) ambiguous.add(number);
        } catch (NumberFormatException ignored) { /* unnumbered map marker */ }
        for (Site other : startingPoints) if (other.distance(x, y) < 1) return;
        startingPoints.add(new Site(x,y));
    }

    PointF publicRival(int own, int rival, PointF home) {
        Site a = labels.get(own), b = labels.get(rival);
        if (own == rival || a == null || b == null || ambiguous.contains(own)
                || ambiguous.contains(rival) || a.distance(home.x, home.y) > 48
                || a.distance(b.x, b.y) < 1) return null;
        return new PointF(b.x,b.y);
    }

    public void prepare(TileMap map) {
        if (ready) return;
        tileSize = map.tileWorldSizeX;
        startingPoints.sort(Comparator.comparingDouble(Site::x).thenComparingDouble(Site::y));
        for (var tile : map.unitObjects) {
            resources.add(new Site(tile.worldX * map.tileWorldSizeX + map.halfTileWorldSizeX,
                    tile.worldY * map.tileWorldSizeY + map.halfTileWorldSizeY));
        }
        AiMapGraph graph = AiMapGraph.of(UnitMovementType.LAND);
        long cells = (long)map.tileCountX * map.tileCountY;
        // Large custom maps fall back to geometric distances. Each BFS scratch field is transient.
        if (graph != null && tileSize > 0 && startingPoints.size() >= 2 && startingPoints.size() <= 24
                && cells <= 650000 && cells * startingPoints.size() <= 5000000
                && resources.size() <= 2048 && !resources.isEmpty()) {
            travel = new int[startingPoints.size()][resources.size()];
            for (int i = 0; i < startingPoints.size(); i++) {
                Site origin = startingPoints.get(i);
                var field = graph.distanceFieldFrom(origin.x, origin.y);
                for (int j = 0; j < resources.size(); j++) {
                    Site q = resources.get(j);
                    int col = AiMapGraph.worldToTileX(q.x), row = AiMapGraph.worldToTileY(q.y);
                    int best = Integer.MAX_VALUE;
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            int cost = field.distanceAt(col + dx, row + dy);
                            if (cost >= 0) best = Math.min(best, cost);
                        }
                    }
                    travel[i][j] = best == Integer.MAX_VALUE ? -1 : best * tileSize;
                }
            }
        }
        ready = true;
        System.out.printf("TIDE_PREVIEW starts=%d mines=%d routes=%d%n",
                startingPoints.size(), resources.size(), travel.length);
    }

    public record Opening(List<PointF> candidates, List<PointF> deposits, float[] adjustments) {
        float mineCost(PointF at) {
            for (int i = 0; i < adjustments.length; i++) {
                PointF site = deposits.get(i);
                if (site.x == at.x && site.y == at.y) return adjustments[i];
            }
            return 0f;
        }
    }

    /** Select the nearest own start, retaining all other sites in a geometry-only scouting order. */
    Opening opening(PointF home, List<PointF> pools) {
        int own = -1;
        double smallest = Math.max(100, tileSize * 4);
        for (int i = 0; i < startingPoints.size(); i++) {
            double d = startingPoints.get(i).distance(home.x,home.y);
            if (d < smallest) { own = i; smallest = d; }
        }
        if (!ready || own < 0 || startingPoints.size() < 2) return new Opening(List.of(),pools,new float[0]);
        List<PointF> prospects = new ArrayList<>();
        for (int i = 0; i < startingPoints.size(); i++) {
            if (i != own) {
                Site s = startingPoints.get(i);
                prospects.add(new PointF(s.x,s.y));
            }
        }
        prospects.sort(Comparator.comparingDouble(p -> Math.hypot(p.x-home.x,p.y-home.y)));
        float[] adjustment = new float[pools.size()];
        if (pools.size() == resources.size() && travel.length>0) {
            for (int k = 0; k < pools.size(); k++) {
                PointF q = pools.get(k);
                if (resources.get(k).distance(q.x,q.y)>1) continue;
                int ours=travel[own][k];
                if (ours<0) continue;
                int theirs=Integer.MAX_VALUE;
                for (int i=0; i<travel.length; i++) {
                    if (i!=own && travel[i][k]>=0) theirs=Math.min(theirs,travel[i][k]);
                }
                double direct=Math.hypot(home.x-q.x,home.y-q.y);
                // Prefer a nearby race over a deep incursion. Penalize long static detours.
                double delta=Math.min(125, Math.max(0,ours-direct*1.36)*.25);
                if (theirs!=Integer.MAX_VALUE) {
                    if (Math.abs(ours-theirs)<Math.max(180,ours*.24)) delta-=70;
                    if (theirs<460 && ours>theirs*1.75) delta+=130;
                }
                adjustment[k]=(float)delta;
            }
        }
        return new Opening(List.copyOf(prospects),pools,adjustment);
    }
}

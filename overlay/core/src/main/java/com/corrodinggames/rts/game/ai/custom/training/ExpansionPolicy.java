package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.units.BaseUnit;
import com.corrodinggames.rts.game.units.OrderableUnit;
import com.corrodinggames.rts.gameFramework.GameEngine;
import io.github.rwx.geometry.PointF;
import java.io.*;
import java.util.*;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.distance;
import static com.corrodinggames.rts.game.ai.custom.training.MechPlaybook.point;

/** CT3 experiment. Only acts at idle worker dispatch events. Each team owns its RNG and state. */
final class ExpansionPolicy<T> {
    record Choice<T>(OrderableUnit worker, T site, PointF at, float[] input) {}
    private final List<Choice<T>> choices = new ArrayList<>();
    private final TidePlan plan;
    private final PointF rival;
    private final int team;
    private final String mode;
    private final Random rng;
    private final Weights net;
    private double[] logits;
    private double logp;
    private int teacher, picked;
    private long nanos;
    private int previous;
    private final int horizon;
    private final boolean preflight;

    static <T> ExpansionPolicy<T> open(int team, TidePlan p) {
        String mode = OfflineActor.MOBILE ? "greedy" : System.getProperty("ct3.mode."+team,"off");
        if ("off".equals(mode)) return null;
        try {
            return new ExpansionPolicy<>(team, p, mode);
        } catch (IOException | RuntimeException e) {
            System.out.println("CT3_FALLBACK " + team + " " + e);
            return null;
        }
    }

    private ExpansionPolicy(int team, TidePlan plan, String mode) throws IOException {
        this.team = team;
        this.plan = plan;
        this.mode = mode;
        preflight = "greedy".equals(mode) && Boolean.getBoolean("ct3.route."+team);
        horizon = Math.max(1,Integer.getInteger("ct3.seconds",1800))*60;
        int other = Integer.getInteger("ct3.rival."+team, -1);
        rival = plan.third ? plan.rival :
                GameEngine.getInstance().tileMap.crimsonPreview.publicRival(team, other, plan.home);
        rng = new Random(Long.getLong("ct3.seed", 0) ^ (team * 1000003L));
        net = switch (mode) {
            case "shadow" -> null;
            case "sample","greedy" -> new Weights(OfflineActor.MOBILE ? null : System.getProperty("ct3.weights."+team));
            default -> throw new IllegalArgumentException(mode);
        };
        System.out.println("CT3_START "+team+" "+mode+" "+(rival == null ? "unknown" : "public"));
    }

    void reset() { choices.clear(); }
    boolean checkRoute() { return preflight && previous != 0; }
    private static float bit(boolean b) { return b ? 1 : 0; }
    private static float scale(float v, float divisor) { return Math.min(4f, v/divisor); }

    int add(OrderableUnit worker, T site, PointF at, int now, float cash, int crew, int mines,
            int claims, int army, boolean alarm, boolean visible, boolean explorer, int neighbors,
            boolean claimedNearby, List<BaseUnit> seen) {
        PointF pos = point(worker);
        float depth = distance(at, plan.home);
        float closest = 2000;
        for (BaseUnit unit : seen) closest = Math.min(closest, distance(at,point(unit)));
        float[] x = {
            scale(distance(pos,at),1000), scale(depth,1000), bit(visible), scale(distance(at,plan.center),1000),
            scale(distance(pos,plan.home),1000), bit(explorer), bit(plan.recentlyLost(at)), bit(claimedNearby),
            scale(neighbors,3), closest/2000, bit(rival!=null), rival==null?0:scale(distance(at,rival),1600),
            scale(depth, Math.max(distance(plan.home,plan.center),1)), bit(alarm), scale(now,9000),
            scale(cash,4000), scale(crew,6), scale(mines,6), scale(claims,3), scale(army,10),
            bit(plan.islands), bit(plan.maritime), bit(plan.remoteFields), bit(plan.cluster),
            bit(plan.rich), scale(plan.airCount,5), scale(plan.pools.size(),32), scale(plan.nearby,5),
            previous, Math.max(0,1f-now/(float)horizon)
        };
        choices.add(new Choice<>(worker, site, at, x));
        return choices.size()-1;
    }

    Choice<T> choose(int label) {
        long start = System.nanoTime();
        teacher = picked = label;
        logits = new double[choices.size()];
        logp = 0;
        // Keep the first dispatch identical across all arms. Never score it as an RL action.
        if (net != null && previous != 0) {
            double best = Double.NEGATIVE_INFINITY;
            for (int i=0; i<logits.length; i++) {
                logits[i] = net.score(choices.get(i).input());
                if (logits[i] > best) { best = logits[i]; picked = i; }
            }
            double sum = 0;
            for (double l : logits) sum += Math.exp(l-best);
            if (mode.equals("sample")) {
                double draw = rng.nextDouble()*sum;
                for (int i=0; i<logits.length; i++) {
                    draw -= Math.exp(logits[i]-best);
                    if (draw <= 0) { picked = i; break; }
                }
            }
            logp = logits[picked] - best - Math.log(sum);
        }
        nanos = System.nanoTime()-start;
        return choices.get(picked);
    }

    // Only plain data leaves this tick. IDs and teacher decisions are for auditing, never network inputs.
    void trace(int tick, boolean assigned) {
        previous = assigned ? 1 : -1;
        if (OfflineActor.MOBILE) {
            System.out.println("CT3_PICK "+team+" "+tick+" "+choices.size()+" "+teacher+" "+picked+" "+assigned+" "+nanos);
            reset();
            return;
        }
        StringBuilder s = new StringBuilder("CT3 [").append(team).append(',').append(tick).append(',')
                .append(teacher).append(',').append(picked).append(',').append(assigned).append(',')
                .append(logp).append(',').append(nanos).append(",[");
        for (int i=0; i<choices.size(); i++) {
            Choice<T> a = choices.get(i);
            if (i>0) s.append(',');
            s.append('[').append(a.worker().objectId).append(',').append(a.at().x).append(',')
                    .append(a.at().y).append(',').append(logits[i]).append(',')
                    .append(Arrays.toString(a.input())).append(']');
        }
        System.out.println(s.append("]]"));
        reset();
    }

    // FP32 one-hidden-layer scorer. No file reads or Python RPC during a decision.
    static final class Weights {
        private static final int DIM = 30;
        private final float[][] w;
        private final float[] bias, head;

        Weights(String file) throws IOException {
            InputStream source=file==null || file.equals("embedded") ? new ByteArrayInputStream(OfflineActor.read()) : new FileInputStream(file);
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(source))) {
                if (in.readInt()!=0x43543301 || in.readInt()!=DIM) throw new IOException("bad CT3 schema");
                int h = in.readInt();
                if (h < 1 || h > 256) throw new IOException("bad hidden size");
                w = new float[h][DIM];
                for (float[] row : w) read(in, row);
                read(in, bias = new float[h]);
                read(in, head = new float[h]);
                if (in.read()!=-1) throw new IOException("trailing bytes");
            }
        }
        private static void read(DataInputStream in, float[] a) throws IOException {
            for (int i=0; i<a.length; i++) {
                float v = in.readFloat();
                if (!Float.isFinite(v) || Math.abs(v)>100) throw new IOException("invalid coefficient");
                a[i] = v;
            }
        }
        double score(float[] x) {
            double total=0;
            for (int i=0; i<w.length; i++) {
                double z=bias[i];
                for (int j=0; j<DIM; j++) z+=w[i][j]*x[j];
                total+=Math.tanh(z)*head[i];
            }
            return total;
        }
    }
}

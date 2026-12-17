package io.github.rwx.watch;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import com.corrodinggames.rts.gameFramework.RecordStatus;

/** A separate process indexes completed recordings; the active match never reads these rows. */
final class Timeline {
    static final int STEP=60, MAGIC=0x43545334;
    final int[] slots;
    final int[][][] numbers;
    final String[][] mixes;
    final int[] hitX,hitY;
    final int errors;
    Timeline(DataInputStream in,Tape t)throws IOException{
        if(in.readInt()!=MAGIC||!in.readUTF().equals(t.sha)||in.readInt()!=t.ticks)throw new IOException("数据索引不符");
        int size=in.readInt();
        if(size<1||size>64)throw new IOException("阵营数量无效");
        slots=new int[size];
        for(int i=0;i<size;i++)slots[i]=in.readInt();
        int count=t.ticks/STEP+1;
        if((long)count*size>500000)throw new IOException("录像过长");
        numbers=new int[count][size][Stats.F];
        mixes=new String[count][size];
        hitX=new int[count];hitY=new int[count];
        for(int i=0;i<count;i++){
            for(int s=0;s<size;s++){
                for(int j=0;j<Stats.F;j++)numbers[i][s][j]=in.readInt();
                mixes[i][s]=in.readUTF();
            }
            hitX[i]=in.readInt();hitY[i]=in.readInt();
        }
        errors=in.readInt();
    }
    int side(int id){
        for(int k=0;k<slots.length;k++)if(slots[k]==id)return k;
        return -1;
    }
    static String mix(Stats.Force f){
        var s=new StringJoiner(" / ");
        f.mix.forEach((name,n)->s.add(name+"×"+n));
        return s.toString();
    }
    static Timeline get(Tape t){
        if(!Files.exists(t.cache()))return null;
        try(var in=new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(t.cache()))))){
            return new Timeline(in,t);
        }catch(Exception bad){return null;}
    }
    static void make(Render r,Tape t)throws Exception{
        Files.createDirectories(t.cache().getParent());
        r.load(t.path.toFile());
        Take.entered();
        var g=r.getGame();
        var ids=Take.sides();
        Path tmp=Files.createTempFile(t.cache().getParent(),"tmp-",".part");
        long time=System.nanoTime();
        try{
            try(var out=new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp))))){
                out.writeInt(MAGIC);out.writeUTF(t.sha);out.writeInt(t.ticks);
                out.writeInt(ids.length);for(int i:ids)out.writeInt(i);
                for(int tick=0;tick<=t.ticks;tick+=STEP){
                    while(g.currentTick<tick && !RecordStatus.ended(g.replayEngine))r.advance();
                    if(g.currentTick<tick)throw new IOException("录像在结尾前中止");
                    var data=new Stats(g,t,false);
                    for(int id:ids){
                        var f=data.forces.get(id);
                        if(f==null)throw new IOException("录像变更了阵营");
                        for(int n:f.n)out.writeInt(n);
                        out.writeUTF(mix(f));
                    }
                    out.writeInt(data.combat==null?-1:Math.round(data.combat.x()));
                    out.writeInt(data.combat==null?-1:Math.round(data.combat.y()));
                }
                while(g.currentTick<t.ticks && !RecordStatus.ended(g.replayEngine))r.advance();
                if(g.currentTick<t.ticks-1)throw new IOException("录像时长不符");
                out.writeInt(RecordStatus.errors(g.replayEngine));
            }
            Files.move(tmp,t.cache(),StandardCopyOption.REPLACE_EXISTING);
            System.err.printf(Locale.ROOT,"INDEX %s ticks=%d drift=%d hash=%d time=%.3f%n",t.path.getFileName(),g.currentTick,RecordStatus.errors(g.replayEngine),g.replayEngine.f(),(System.nanoTime()-time)/1e9);
        }finally{Files.deleteIfExists(tmp);}
    }
    static String quoted(String v){
        if(!v.isEmpty()&&"=-+@\t\r".indexOf(v.charAt(0))>=0)v="'"+v;
        return "\""+v.replace("\"","\"\"")+"\"";
    }
    void export(Tape t,Path dest)throws IOException{
        try(var out=Files.newBufferedWriter(dest,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW)){
            out.write("\ufeff游戏计时,训练计时,录像帧,座位,阵营,"+String.join(",",Stats.NAMES)+",兵种构成\r\n");
            for(int i=0;i<numbers.length;i++)for(int j=0;j<slots.length;j++){
                out.write(t.clockAt(i*STEP,false)+","+t.clockAt(i*STEP,true)+","+i*STEP+","+(slots[j]+1)+","+quoted(t.name(slots[j])));
                for(int v:numbers[i][j])out.write(","+v);
                out.write(","+quoted(mixes[i][j])+"\r\n");
            }
        }
    }
    public static void main(String[] args){
        System.setOut(new PrintStream(OutputStream.nullOutputStream()));
        int failures=0;
        try{
            Render r=new Render();
            System.setOut(new PrintStream(OutputStream.nullOutputStream()));
            for(String arg:args)try{
                Tape t=new Tape(Path.of(arg));
                if(get(t)==null)make(r,t);
            }catch(Throwable ex){ex.printStackTrace();failures++;}
        }catch(Throwable ex){ex.printStackTrace();failures++;}
        System.exit(failures>0?1:0);
    }
}

package com.corrodinggames.rts.gameFramework;
import java.io.*;
import java.nio.file.*;
import com.corrodinggames.rts.gameFramework.network.GameOutputStream;

/** Package access to native reader status, without changing the engine. */
public final class RecordStatus {
    public static int errors(ReplayEngine replay){return replay.desyncCount;}
    public static boolean ended(ReplayEngine replay){return replay.isStopped || !replay.isReplaying();}
    public static void restore(com.corrodinggames.rts.game.GameLogic g,byte[] state)throws IOException{
        var tape=g.replayEngine;
        var in=new com.corrodinggames.rts.gameFramework.network.GameInputStream(state);
        in.setProtocolVersion(96);
        g.stopAndReset();g.networkEngine.q();
        tape.P=true;tape.isReplaying=true;tape.N=true;tape.isStopped=false;
        try{
            if(!g.gameSaver.readSaveFromStream(in,false,false,false))throw new IOException("无法恢复接管快照");
        }finally{tape.N=false;tape.e();}
    }

    /** Record the exact byte sequence that was loaded into the live match. No second serialization. */
    public static void begin(ReplayEngine r,Path part,byte[] state,int seed,int cap,int human,int tick,int millis,int inherited,
                             String original,String map,int ai) throws IOException {
        var e=GameEngine.getInstance();
        if(r.P||r.replayWriter!=null)throw new IllegalStateException("当前回放尚未结束");
        r.e();
        r.fileOutput=Files.newOutputStream(part,StandardOpenOption.CREATE_NEW);
        try {
            r.bufferedOutput=new BufferedOutputStream(r.fileOutput);
            r.dataOutputStream=new DataOutputStream(r.bufferedOutput);
            var out=r.gameOutputStream=new GameOutputStream(r.dataOutputStream);
            out.writeStringUTF("rustedWarfareReplay");
            out.writeInt(e.getVersionCode(true));out.writeInt(96);
            out.writeStringUTF(e.getVersionString());out.writeBoolean(e.isDemo);
            out.startBlock("seed");out.writeInt(seed);out.writeInt(0x43544350);out.writeInt(cap);
            // Optional provenance in the length-delimited seed block. Older readers skip it.
            out.writeInt(0x43544231);out.writeInt(human);out.writeInt(tick);out.writeInt(millis);
            out.writeInt(inherited);out.writeStringUTF(original);out.writeStringUTF(map);out.writeInt(ai);
            out.endBlock("seed");
            out.startBlock("gamesave");out.writeBytesRaw(state);out.endBlock("gamesave");
            out.flushAllBuffers();
            r.isStopped=false;r.P=true;r.isReplaying=false;r.replayFilePath=part.getFileName().toString();
            r.replayWriter=new ReplayWriter(r);
            r.writerThread=new Thread(r.replayWriter,"takeover-writer");
            r.writerThread.start();
        } catch(Exception err){r.e();throw err;}
    }
    public static void finish(ReplayEngine r,Path part,Path file)throws IOException{
        var writer=r.replayWriter;
        if(writer==null)throw new IOException("录像没有开始写入");
        r.e();
        if(!writer.complete || !Files.exists(part))throw new IOException("录像写入未完成，已保留临时文件");
        Files.move(part,file);
    }
}

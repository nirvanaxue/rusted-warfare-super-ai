package io.github.rwx.watch;
import com.corrodinggames.rts.gameFramework.Command;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/** Only the controlled side's actual issued commands, in an optional local sidecar. */
public final class Lesson {
    private static BufferedWriter stream;
    private static int human=-1,issued;
    private static boolean problem;
    static String quote(String value){
        StringBuilder b=new StringBuilder("\"");
        for(char c:value.toCharArray())switch(c){
            case '"' -> b.append("\\\"");
            case '\\' -> b.append("\\\\");
            default -> {if(c>=32)b.append(c);else b.append(' ');}
        }
        return b.append('"').toString();
    }
    public static void open(Path target,int seat,int tick,int ms,int age,String digest,String map,int difficulty){
        end();problem=false;issued=0;human=seat;
        try{
            stream=Files.newBufferedWriter(target,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
            stream.write("{\"format\":\"crimson-controls-1\",\"parent_sha256\":"+quote(digest)+",\"source_tick\":"+tick+
                ",\"source_game_ms\":"+ms+",\"age_ticks\":"+age+",\"seat_zero_based\":"+seat+",\"map\":"+quote(map)+
                ",\"opponent_code\":"+difficulty+"}\n");
            stream.flush();
        }catch(IOException ex){problem=true;end();}
    }
    public static void note(Command cmd,int tick){
        if(stream==null || cmd.team==null || cmd.team.teamId!=human || cmd.isReplayCommand || cmd.isSystemAction)return;
        try{
            var u=cmd.unitCommand;
            String s="{\"tick\":"+tick+",\"team\":"+human+",\"units\":"+cmd.getUnitIds()+
                ",\"queued\":"+cmd.isQueued+",\"stop\":"+cmd.stopCurrentAction+
                ",\"action\":"+quote(cmd.actionId==null?"-1":cmd.actionId.getId());
            if(u!=null){
                s+=",\"order\":"+quote(String.valueOf(u.getCommandType()))+
                   ",\"x\":"+(Float.isFinite(u.getTargetX())?u.getTargetX():"null")+
                   ",\"y\":"+(Float.isFinite(u.getTargetY())?u.getTargetY():"null");
                if(u.getBuildUnitType()!=null)s+=",\"build\":"+quote(u.getBuildUnitType().v());
                if(u.getTargetUnit()!=null)s+=",\"target\":"+u.getTargetUnit().objectId;
            }
            stream.write(s+"}\n");issued++;
            if(issued%16==1)stream.flush();
        }catch(Exception err){problem=true;end();}
    }
    public static int count(){return issued;}
    public static boolean failed(){return problem;}
    public static void end(){
        if(stream!=null)try{stream.close();}catch(IOException e){problem=true;}
        stream=null;human=-1;
    }
}

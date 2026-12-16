package com.corrodinggames.rts.game.ai.custom.training;

import com.corrodinggames.rts.game.PlayerTeam;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;

/** Offline model bytes are immutable. Every seat creates fresh inference state. */
final class MobilePolicy {
    static final String MODE = "@ARM@";
    private static final Map<String,byte[]> DATA = load();
    private static Map<String,byte[]> load() {
        try {
            Map<String,byte[]> result=new HashMap<>();
            for (String name:new String[]{"@NAMES@"}) {
                String hash=switch(name) {
                    case "net0" -> "@net0@";
                    case "seaM0" -> "@seaM0@";
                    /*@RANK@*/
                    default -> "@look0@";
                };
                byte[] bytes;
                try (InputStream in=MobilePolicy.class.getResourceAsStream("/ct3/"+name+".bin")) {
                    if(in==null)throw new IOException("missing "+name);
                    ByteArrayOutputStream buf=new ByteArrayOutputStream();
                    byte[] block=new byte[4096];
                    for(int n;(n=in.read(block))!=-1;){
                        if(buf.size()+n>65536)throw new IOException("unexpected model size");
                        buf.write(block,0,n);
                    }
                    bytes=buf.toByteArray();
                }
                byte[] digest=MessageDigest.getInstance("SHA-256").digest(bytes);
                for (int i=0;i<digest.length;i++)
                    if ((digest[i]&255)!=Integer.parseInt(hash.substring(i*2,i*2+2),16))
                        throw new IOException("checksum "+name);
                result.put(name,bytes);
            }
            System.out.println("CT3_MODELS_OK "+MODE);
            return Collections.unmodifiableMap(result);
        } catch (Exception e) {
            System.err.println("CT3_FALLBACK "+e);
            return Collections.emptyMap();
        }
    }
    static String mode(int team) {
        if(DATA.size()!=0/*@COUNT@*/ || com.corrodinggames.rts.gameFramework.GameEngine.getInstance().isMenuBackgroundMap)
            return "off";
        PlayerTeam own=PlayerTeam.k(team);
        int code=own==null?-1:own.getTeamColorId();
        return code==TrainingStrategy.TOWN || code==TrainingStrategy.TOWN_PLUS ? MODE :
                 "net0+seaPier+seaM0+seaScale+seaMass+watchdog+seaStable";
    }
    static InputStream open(String name) throws IOException {
        byte[] bytes=DATA.get(name);
        if(bytes==null)throw new IOException("unknown model "+name);
        return new ByteArrayInputStream(bytes);
    }
    static int rival(int own) {
        // Use the occupied lobby slot only in a two-seat game. Never read enemy positions.
        int other=-1;
        boolean found=false;
        // getTeams() already excludes spectator colors. The legacy isTeamSpectator
        // flag is also set for AIController, so testing it here removes our own seat.
        for(PlayerTeam seat:PlayerTeam.getTeams()){
            if(seat.teamId<0)continue;
            if(seat.teamId==own){found=true;continue;}
            if(other!=-1)return -1;
            other=seat.teamId;
        }
        return found?other:-1;
    }
}

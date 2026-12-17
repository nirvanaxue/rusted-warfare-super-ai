package io.github.rwx.watch;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;

final class Tape {
    final Path path;
    final int ticks, millis, commands, cap, seat, parentTick, parentMs, inherited, difficulty;
    final String sha,parent,title,tag,mapHint;
    final int focus;
    final SortedMap<Integer,String> markers;
    static final Path HOME=Path.of(System.getProperty("ct.home",".")).toAbsolutePath().normalize();
    static final Path DATA=Path.of(System.getProperty("launch.dir")).toAbsolutePath().normalize();
    static final Path TAKES=HOME.resolve("接管录像");
    static final Path LIBRARY=HOME.resolve("精彩对局");
    static final Path EXPORT=HOME.resolve("数据导出");
    static final Path CACHE=DATA.resolve("曲线");
    static final int[] MINUTES={1,5,10,20,30,40,50,60};
    static final Pattern NEW=Pattern.compile("^CT_III_(100|150)_Take_.*");
    static String shortName(Path p){
        return p.getFileName().toString().replaceFirst("(?i)\\.replay$","");
    }
    static String sha256(Path f)throws IOException{
        try{
            var md=MessageDigest.getInstance("SHA-256");
            try(var in=Files.newInputStream(f)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}
            return HexFormat.of().formatHex(md.digest());
        }catch(NoSuchAlgorithmException ex){throw new AssertionError(ex);}
    }
    static String clean(String map) {
        if(map==null)return "自定义地图";
        return map.replace('\\','/').replaceAll("^.*/","").replaceAll("(?i)\\.tmx$","").replaceAll("^\\[[^]]+\\]","")
            .replaceAll("(?i)[ (]*\\(?[0-9]+p\\)?.*$","").replace('_',' ').strip();
    }
    static Properties info(Path p){
        Properties a=new Properties();
        if(p.toAbsolutePath().normalize().getParent().equals(LIBRARY)){
            Path q=LIBRARY.resolve("目录.txt");
            if(Files.exists(q))try(var r=Files.newBufferedReader(q)){a.load(r);}catch(IOException|IllegalArgumentException ignored){}
        }
        return a;
    }
    static String[] meta(Path p){return info(p).getProperty(shortName(p),"").split("\\|",-1);}
    static int[] footer(Path f)throws IOException{
        try(var r=new RandomAccessFile(f.toFile(),"r")){
            long size=r.length();
            if(size<72 || size>2L*1024*1024*1024)throw new IOException("录像大小异常，或文件尚未保存完。");
            if(!"rustedWarfareReplay".equals(r.readUTF()))throw new IOException("文件不是铁锈战争录像。");
            r.readInt();
            if(r.readInt()!=96)throw new IOException("仅支持铁锈战争 1.15 的回放协议 96。");
            int len=(int)Math.min(size,4096);
            r.seek(size-len);
            byte[] last=new byte[len];r.readFully(last);
            String name="endReplayMetaData";int end=new String(last,StandardCharsets.ISO_8859_1).lastIndexOf(name);
            if(end<10 || end+name.length()+21>len || last[end-1]!=name.length())
                throw new IOException("录像缺少结尾，请在对局结束并保存后重新导入。");
            r.seek(size-len+end+name.length());
            if(r.readInt()!=len-end-name.length()-4 || r.readUnsignedByte()!=0)throw new IOException("录像结尾已损坏。");
            int t=r.readInt(),m=r.readInt(),n=r.readInt();
            if(t<1 || t>30*3600*60 || n<0)throw new IOException("录像时长异常或没有记录到有效帧。");
            return new int[]{t,m,n};
        }catch(EOFException e){throw new IOException("录像文件不完整。",e);}
    }
    Tape(Path file)throws IOException{
        path=file.toAbsolutePath().normalize();
        if(!Files.isRegularFile(path) || !path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".replay"))
            throw new IOException("请选择完整的 .replay 文件。");
        int[] f=footer(path);ticks=f[0];commands=f[2];sha=sha256(path);
        int limit=1000,who=-1,origin=-1,when=0,age=0,level=0;String hash="",hint="";
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))){
            in.readUTF();in.readInt();in.readInt();in.readUTF();in.readBoolean();
            if(in.readUTF().equals("seed")){
                int len=in.readInt();if(len<4||len>65536)throw new IOException("无法识别的种子块。");
                var seed=new DataInputStream(new ByteArrayInputStream(in.readNBytes(len)));
                seed.readInt();
                if(len>=12 && seed.readInt()==0x43544350){
                    limit=seed.readInt();
                    if(len>32 && seed.readInt()==0x43544231){
                        who=seed.readInt();origin=seed.readInt();when=seed.readInt();age=seed.readInt();
                        hash=seed.readUTF();hint=seed.readUTF();level=seed.readInt();
                        if(age<0 || age>20000000 || who<0 || who>99 || when<0 || origin<0 || hint.length()>200 || hash.length()>128)
                            throw new IOException("接管标记无效。");
                    }
                }
            }
        }
        cap=limit;seat=who;parent=hash;parentTick=origin;parentMs=when;difficulty=level;mapHint=hint;
        int duration=f[1]-when;
        millis=duration>0&&Math.abs(duration-16L*ticks)<1000?duration:16*ticks;
        String[] a=meta(path);
        title=seat>=0?"接管 · "+hint+" · "+(who+1)+" 号位":a.length>1?a[0]:shortName(path);
        tag=seat>=0?"从 "+clock((int)(when/1000.0))+" 接管":a.length>1?a[1]:"本地回放";
        focus=who>=0?who:a.length>2?Integer.parseInt(a[2]):-1;
        inherited=who>=0?age:a.length>3?Integer.parseInt(a[3])*60:0;
        markers=new TreeMap<>();
        if(a.length>4)for(String pair:a[4].split(";")){
            int k=pair.indexOf(':');if(k<0)continue;
            int t=Integer.parseInt(pair.substring(0,k));
            if(t>=0&&t<ticks)markers.put(t,pair.substring(k+1));
        }
    }
    String name(int id){
        if(seat>=0)return id==seat?"我接管的一方":"赤潮";
        if(focus>=0)return id==focus?"赤潮":tag.contains("接手")?"录像陪练":"对手";
        return "P"+(id+1);
    }
    static String clock(long s){
        s=Math.max(0,s);
        return s>=3600?String.format(Locale.ROOT,"%d:%02d:%02d",s/3600,s/60%60,s%60)
                    :String.format(Locale.ROOT,"%02d:%02d",s/60,s%60);
    }
    double seconds(int tick,boolean training){return training?tick/60d:tick*.016;}
    int frames(double s,boolean training){return (int)Math.min(ticks,Math.round(Math.max(0,s)*(training?60:62.5)));}
    String clockAt(int tick,boolean training){return clock((long)seconds(tick,training));}
    static int parse(String value){
        String[] split=value.trim().replace('：',':').split(":",-1);
        if(split.length>3)throw new IllegalArgumentException();
        int t=0;
        for(int i=0;i<split.length;i++){
            String item=split[i];if(!item.matches("[0-9]{1,6}"))throw new IllegalArgumentException();
            int n=Integer.parseInt(item);
            if(i>0 && n>=60)throw new IllegalArgumentException();
            t=t*60+n;
            if(t>108000)throw new IllegalArgumentException();
        }
        return t;
    }
    Path cache(){return Path.of(System.getProperty("ct.cache",CACHE.toString())).resolve("r5-"+sha+".bin");}
}

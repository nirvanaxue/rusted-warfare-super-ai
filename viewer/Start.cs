using System;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Windows.Forms;
using System.Reflection;
[assembly: AssemblyTitle("赤潮回放")]
[assembly: AssemblyProduct("赤潮回放")]
[assembly: AssemblyDescription("铁锈战争本地回放与接管")]
class Start {
    static string Quoted(string path) {
        if (path.Contains("\"")) throw new ArgumentException("路径无效");
        return "\"" + path.TrimEnd('\\') + "\"";
    }
    [STAThread]
    static int Main(string[] args){
        try {
            string root=AppDomain.CurrentDomain.BaseDirectory.TrimEnd('\\');
            string app=Path.Combine(root,"程序");
            string data=Path.Combine(root,"数据");
            string java=Path.Combine(app,@"runtime\bin\javaw.exe");
            string battle=Path.Combine(app,"battle.jar");
            if(!File.Exists(java)|| !File.Exists(battle))
                throw new IOException("请将整个赤潮回放文件夹保存在一起，再打开播放器。");
            Directory.CreateDirectory(data);
            string cp=battle+";"+Path.Combine(app,@"lib\*");
            string cli=@"-Xms128m -Xmx2304m -XX:ActiveProcessorCount=5 -Dfile.encoding=UTF-8 -Dsun.java2d.d3d=false --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow "
                +Quoted("-Dct.home="+root)+" "+Quoted("-Dlaunch.dir="+data)+" "+Quoted("-Drwx.assetsDir="+Path.Combine(app,"assets"))
                +" -cp "+Quoted(cp)+" io.github.rwx.watch.Viewer";
            if(args.Length>0){
                string file=Path.GetFullPath(args[0]);
                if(!File.Exists(file)||!String.Equals(Path.GetExtension(file),".replay",StringComparison.OrdinalIgnoreCase))
                    throw new IOException("请选择完整的 .replay 录像。");
                cli+=" "+Quoted(file);
            }
            var proc=new ProcessStartInfo(java,cli);
            proc.UseShellExecute=false;proc.CreateNoWindow=true;proc.WorkingDirectory=data;
            using(var child=Process.Start(proc)){
                if(child.WaitForExit(3500)&&child.ExitCode!=0)throw new IOException("未能启动回放引擎，请检查程序目录和数据目录。");
            }
            return 0;
        }catch(Exception ex){MessageBox.Show(ex.Message,"赤潮回放",MessageBoxButtons.OK,MessageBoxIcon.Error);return 1;}
    }
}

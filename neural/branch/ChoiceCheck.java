package com.corrodinggames.rts.game.ai.custom.training;
import java.io.*;
import java.nio.file.*;
final class ChoiceCheck {
    public static void main(String[] args)throws Exception{
        MoveNet model=new MoveNet();
        try(var input=Files.newBufferedReader(Path.of(args[0]));var output=Files.newBufferedWriter(Path.of(args[1]))){
            for(String line;(line=input.readLine())!=null;){
                String[] s=line.split(" ");
                float[] x=new float[Engagement.DIM];
                for(int i=0;i<x.length;i++)x[i]=Float.parseFloat(s[i+1]);
                var y=model.score(x);
                output.write(Integer.toString(model.choose(y,Integer.parseInt(s[0]),model.floor)));
                for(int i=1;i<y.length;i++)output.write(" "+y[i]);
                output.newLine();
            }
        }
    }
}

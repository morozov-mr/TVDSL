package org.example;

import java.util.*;

public class IRInterpreter {
    private final Map<String,IR.Program> functions=new HashMap<>();
    private static final int STEP_LIMIT=1_000_000;

    public IRInterpreter(List<IR.Program> programs) {
        for(IR.Program p:programs) functions.put(p.name,p);
    }

    public long run(String function, long... args) {
        return invoke(function,args,0);
    }

    private long invoke(String name,long[] args,int depth) {
        if(depth>128) throw new IllegalStateException("Слишком глубокая рекурсия: "+name);
        IR.Program p=functions.get(name);
        if(p==null) throw new IllegalStateException("Неизвестная функция: "+name);
        Map<String,Long> vars=new HashMap<>();
        for(int i=0;i<p.paramNames.size();i++)
            vars.put(p.paramNames.get(i),i<args.length?args[i]:0L);
        Map<String,Integer> labels=new HashMap<>();
        for(int i=0;i<p.code.size();i++)
            if(p.code.get(i).op==IR.Op.LABEL) labels.put(p.code.get(i).label,i);
        List<Long> pendingParams=new ArrayList<>();
        int pc=0,steps=0;
        while(pc<p.code.size()) {
            if(++steps>STEP_LIMIT) throw new IllegalStateException("Превышен лимит шагов в "+name);
            IR.Instr in=p.code.get(pc);
            long a=value(vars,in.a), b=value(vars,in.b), result=0;
            switch(in.op) {
                case LABEL: pc++; break;
                case CONST: vars.put(in.dst,in.iconst); pc++; break;
                case COPY: vars.put(in.dst,a); pc++; break;
                case ADD: vars.put(in.dst,a+b); pc++; break;
                case SUB: vars.put(in.dst,a-b); pc++; break;
                case MUL: vars.put(in.dst,a*b); pc++; break;
                case DIV: if(b==0) throw new ArithmeticException("Деление на ноль"); vars.put(in.dst,a/b); pc++; break;
                case NEG: vars.put(in.dst,-a); pc++; break;
                case NOT: vars.put(in.dst,a==0?1L:0L); pc++; break;
                case EQ: result=a==b?1:0; vars.put(in.dst,result); pc++; break;
                case NE: result=a!=b?1:0; vars.put(in.dst,result); pc++; break;
                case LT: result=a<b?1:0; vars.put(in.dst,result); pc++; break;
                case LE: result=a<=b?1:0; vars.put(in.dst,result); pc++; break;
                case GT: result=a>b?1:0; vars.put(in.dst,result); pc++; break;
                case GE: result=a>=b?1:0; vars.put(in.dst,result); pc++; break;
                case AND: vars.put(in.dst,(a!=0&&b!=0)?1L:0L); pc++; break;
                case OR: vars.put(in.dst,(a!=0||b!=0)?1L:0L); pc++; break;
                case IMPLIES: vars.put(in.dst,(a==0||b!=0)?1L:0L); pc++; break;
                case BRANCH:
                    // Funny's generated conditional jump is a jump-on-false.
                    pc=(a==0?target(labels,in.label):pc+1); break;
                case JUMP: pc=target(labels,in.label); break;
                case PARAM: pendingParams.add(a); pc++; break;
                case CALL:
                    long[] callArgs=new long[pendingParams.size()];
                    for(int i=0;i<callArgs.length;i++) callArgs[i]=pendingParams.get(i);
                    pendingParams.clear();
                    vars.put(in.dst,invoke(in.callName,callArgs,depth+1)); pc++; break;
                case RET: return in.a==null?0:value(vars,in.a);
                case ASSERT: if(a==0) throw new AssertionError("IR assert failed"); pc++; break;
                case ASSUME: pc++; break;
                case ARRAY_GET: case ARRAY_SET: case LENGTH:
                    throw new UnsupportedOperationException("Интерпретатор пока не поддерживает массивы");
                default: throw new IllegalStateException("Неизвестная инструкция: "+in.op);
            }
        }
        return p.returnName==null?0:value(vars,p.returnName);
    }

    private int target(Map<String,Integer> labels,String label) {
        Integer target=labels.get(label);
        if(target==null) throw new IllegalStateException("Неизвестная метка: "+label);
        return target;
    }
    private long value(Map<String,Long> vars,String name) {
        if(name==null) return 0;
        return vars.getOrDefault(name,0L);
    }
}

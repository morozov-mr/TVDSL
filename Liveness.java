package org.example;

import java.util.*;

public class Liveness {
    public Map<CFG.Block, Set<String>> liveIn = new HashMap<>();
    public Map<CFG.Block, Set<String>> liveOut = new HashMap<>();
    public Map<CFG.Block, Set<String>> use = new HashMap<>();
    public Map<CFG.Block, Set<String>> def = new HashMap<>();

    public void compute(CFG cfg) {
        liveIn.clear(); liveOut.clear(); use.clear(); def.clear();
        for (CFG.Block b : cfg.blocks) {
            Set<String> u=new HashSet<>(), d=new HashSet<>();
            for (IR.Instr in : b.instrs) {
                for (String operand : operands(in))
                    if (!d.contains(operand)) u.add(operand);
                if (in.op == IR.Op.ARRAY_SET && in.dst != null && !d.contains(in.dst))
                    u.add(in.dst);
                if (definesDestination(in)) d.add(in.dst);
            }
            use.put(b,u); def.put(b,d);
            liveIn.put(b,new HashSet<>()); liveOut.put(b,new HashSet<>());
        }
        boolean changed;
        do {
            changed=false;
            for (int i=cfg.blocks.size()-1;i>=0;i--) {
                CFG.Block b=cfg.blocks.get(i);
                Set<String> out=new HashSet<>();
                for (CFG.Block successor:b.succ) out.addAll(liveIn.get(successor));
                Set<String> in=new HashSet<>(out); in.removeAll(def.get(b)); in.addAll(use.get(b));
                if (!out.equals(liveOut.get(b)) || !in.equals(liveIn.get(b))) {
                    liveOut.put(b,out); liveIn.put(b,in); changed=true;
                }
            }
        } while(changed);
    }

    private List<String> operands(IR.Instr in) {
        List<String> result=new ArrayList<>();
        if (in.a!=null) result.add(in.a);
        if (in.b!=null) result.add(in.b);
        return result;
    }
    private boolean definesDestination(IR.Instr in) {
        return in.dst!=null && in.op!=IR.Op.ARRAY_SET;
    }

    public Map<String, Set<String>> conflictGraph(CFG cfg) {
        Map<String,Set<String>> graph=new HashMap<>();
        for (CFG.Block block:cfg.blocks) {
            Set<String> live=new HashSet<>(liveOut.getOrDefault(block,Collections.emptySet()));
            for (int i=block.instrs.size()-1;i>=0;i--) {
                IR.Instr in=block.instrs.get(i);
                if (definesDestination(in)) {
                    if (in.dst.startsWith("$t")) graph.computeIfAbsent(in.dst,k->new HashSet<>());
                    for (String v:live) if (!v.equals(in.dst)) addEdge(graph,in.dst,v);
                    live.remove(in.dst);
                }
                live.addAll(operands(in));
                if (in.op == IR.Op.ARRAY_SET && in.dst != null) live.add(in.dst);
            }
        }
        return graph;
    }
    private void addEdge(Map<String,Set<String>> g,String a,String b) {
        g.computeIfAbsent(a,k->new HashSet<>()).add(b);
        g.computeIfAbsent(b,k->new HashSet<>()).add(a);
    }
    public String graphToDot(Map<String,Set<String>> g) {
        StringBuilder sb=new StringBuilder("graph Conflicts {\n");
        for (Map.Entry<String,Set<String>> e:g.entrySet()) {
            if (e.getValue().isEmpty()) sb.append("  \"").append(e.getKey()).append("\";\n");
            for (String n:e.getValue()) if(e.getKey().compareTo(n)<0)
                sb.append("  \"").append(e.getKey()).append("\" -- \"").append(n).append("\";\n");
        }
        return sb.append("}\n").toString();
    }
}

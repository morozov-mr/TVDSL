package org.example;

import java.util.*;

public class GraphColoring {
    public Map<String,Integer> color=new HashMap<>();
    public int colors=0;

    public void greedy(Map<String,Set<String>> graph) {
        color.clear(); colors=0;
        List<String> nodes=new ArrayList<>(graph.keySet());
        nodes.sort((a,b)->{
            int byDegree=Integer.compare(graph.getOrDefault(b,Collections.emptySet()).size(),
                    graph.getOrDefault(a,Collections.emptySet()).size());
            return byDegree!=0?byDegree:a.compareTo(b);
        });
        for(String node:nodes) {
            Set<Integer> used=new HashSet<>();
            for(String neighbor:graph.getOrDefault(node,Collections.emptySet()))
                if(color.containsKey(neighbor)) used.add(color.get(neighbor));
            int c=0; while(used.contains(c)) c++;
            color.put(node,c); colors=Math.max(colors,c+1);
        }
    }
    public String report() {
        StringBuilder sb=new StringBuilder();
        sb.append("Временные и цвета регистров (").append(colors).append(" цветов):\n");
        List<String> keys=new ArrayList<>(color.keySet()); Collections.sort(keys);
        for(String k:keys) sb.append("  ").append(k).append(" -> r").append(color.get(k)).append("\n");
        return sb.toString();
    }
}

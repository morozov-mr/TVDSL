package org.example;

import java.util.*;

public class Main {
    public static void main(String[] args) {
        String[] tests = {
            "main() returns r:int { x = 10; y = x + 5; r = y * 2; }",
            "main() returns r:int { x = 3; y = 4; r = x * y + 0; assert r >= 12; }",
            "add(a:int, b:int) returns r:int { r = a + b; } main() returns r:int { r = add(1, 2); }",
            "loop(n:int) returns r:int { i = 0; s = 0; while (i < n) invariant true { s = s + i; i = i + 1; } r = s; }",
            "f(a:int) returns r:int uses x:int { x = 2; x = a; r = x + 1; }"
        };
        long[][] sampleArgs={{},{},{3,3},{3},{10}};
        for(int ti=0;ti<tests.length;ti++) {
            System.out.println("\n"+"=".repeat(60));
            System.out.println("=== HW4 regression test "+(ti+1)+" ===");
            FunnyLexerGenerator.DFAState lexer=FunnyLexerGenerator.buildMinimizedDFA();
            FunnyParser parser=new FunnyParser(FunnyLexerGenerator.tokenizeToList(tests[ti],lexer));
            Map<String,Object> ast=parser.parseProgram();
            if(!parser.errors.isEmpty()) { System.out.println("Parse errors: "+parser.errors); continue; }

            List<IR.Program> programs=new IRGenerator().generate(ast);
            Map<String,Integer> beforeInstr=new HashMap<>(),beforeTemps=new HashMap<>();
            Map<String,Long> beforeResults=new HashMap<>();
            Map<String,Optimizer> optimizers=new HashMap<>();
            Map<String,CFG> optimizedCfgs=new HashMap<>();

            for(IR.Program p:programs) {
                beforeInstr.put(p.name,p.code.size());
                beforeTemps.put(p.name,countTemps(p.code));
                System.out.println("\n--- "+p.name+" ---\nIR before optimization:");
                printCode(p.code);
            }
            IRInterpreter originalInterpreter=new IRInterpreter(programs);
            for(IR.Program p:programs) {
                try { beforeResults.put(p.name,originalInterpreter.run(p.name,sampleArgs[ti])); }
                catch(UnsupportedOperationException ex) { /* array IR is outside this interpreter */ }
            }

            for(IR.Program p:programs) {
                CFG cfg=CFG.build(p);
                Optimizer optimizer=new Optimizer();
                optimizer.optimize(p,cfg);
                optimizers.put(p.name,optimizer);
                optimizedCfgs.put(p.name,CFG.build(p));
            }
            IRInterpreter optimizedInterpreter=new IRInterpreter(programs);

            for(IR.Program p:programs) {
                Optimizer optimizer=optimizers.get(p.name);
                CFG cfg=optimizedCfgs.get(p.name);
                System.out.println("\n--- "+p.name+" ---\nIR after optimization:");
                printCode(p.code);
                if(beforeResults.containsKey(p.name)) {
                    try {
                        long after=optimizedInterpreter.run(p.name,sampleArgs[ti]);
                        long before=beforeResults.get(p.name);
                        System.out.println("Execution equivalence: "+before+" -> "+after+
                                (before==after?" [OK]":" [ERROR]"));
                    } catch(Exception ex) {
                        System.out.println("Execution after optimization failed: "+ex);
                    }
                } else System.out.println("Execution comparison skipped (array operation unsupported).");

                Liveness lv=new Liveness(); lv.compute(cfg);
                Map<String,Set<String>> graph=lv.conflictGraph(cfg);
                GraphColoring coloring=new GraphColoring(); coloring.greedy(graph);
                System.out.println("CFG (DOT):\n"+cfg.toDot());
                System.out.println("Conflict graph (DOT):\n"+lv.graphToDot(graph));
                System.out.println(coloring.report());
                System.out.println("Metrics:");
                System.out.println("  Instructions: "+beforeInstr.get(p.name)+" -> "+p.code.size());
                System.out.println("  Temporaries: "+beforeTemps.get(p.name)+" -> "+countTemps(p.code));
                System.out.println("  Constant folds: "+optimizer.constFolded);
                System.out.println("  Simplifications: "+optimizer.simplified);
                System.out.println("  Removed temporaries: "+optimizer.eliminated);
                System.out.println("  CSE replacements: "+optimizer.cseReplaced);
                System.out.println("  Register colors: "+coloring.colors);
            }
        }
    }

    private static int countTemps(List<IR.Instr> code) {
        Set<String> temps=new HashSet<>();
        for(IR.Instr in:code) {
            if(in.dst!=null&&in.dst.startsWith("$t")) temps.add(in.dst);
            if(in.a!=null&&in.a.startsWith("$t")) temps.add(in.a);
            if(in.b!=null&&in.b.startsWith("$t")) temps.add(in.b);
        }
        return temps.size();
    }
    private static void printCode(List<IR.Instr> code) {
        for(IR.Instr in:code) System.out.println("  "+in);
    }
}

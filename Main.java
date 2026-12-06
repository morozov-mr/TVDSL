package org.example;

import java.util.*;
import java.util.function.BiConsumer;

public class Main {
    public static void main(String[] args) {
        checkResults("arithmetic", "main() returns r:int { x = 10; y = x + 5; r = y * 2; }",
                new long[]{}, Map.of("main", List.of(30L)));
        checkResults("assertion", "main() returns r:int { x = 3; y = 4; r = x * y + 0; assert r >= 12; }",
                new long[]{}, Map.of("main", List.of(12L)));
        checkResults("scalar call", "add(a:int, b:int) returns r:int { r = a + b; } "
                        + "main() returns r:int { r = add(1, 2); }",
                new long[]{3, 3}, Map.of("add", List.of(6L), "main", List.of(3L)));
        checkResults("loop", "loop(n:int) returns r:int { i = 0; s = 0; "
                        + "while (i < n) invariant true { s = s + i; i = i + 1; } r = s; }",
                new long[]{3}, Map.of("loop", List.of(3L)));
        checkResults("reassignment", "f(a:int) returns r:int uses x:int { x = 2; x = a; r = x + 1; }",
                new long[]{10}, Map.of("f", List.of(11L)));
        checkResults("multiple results", """
                pair() returns a:int, b:int { a = 1; b = 2; }
                f() returns r:int uses x:int, y:int { x,y = pair(); r = x + y; }
                reversed() returns a:int, b:int { b,a = pair(); }
                """, new long[]{}, Map.of("pair", List.of(1L, 2L), "f", List.of(3L),
                "reversed", List.of(2L, 1L)));

        String division = "f(z:int) returns r:int { r = (1/z)*0; }";
        checkResults("nonzero divisor", division, new long[]{2}, Map.of("f", List.of(0L)));
        runRegression("zero divisor from parameter", division,
                (interpreter, phase) -> expectDivisionByZero(interpreter, phase, 0));
        runRegression("literal zero divisor", "f() returns r:int { r = (7/0)*0; }",
                Main::expectDivisionByZero);
        System.out.println("\nAll HW4 regression tests passed.");
    }

    private static void checkResults(String name, String source, long[] args,
                                     Map<String, List<Long>> expected) {
        runRegression(name, source, (interpreter, phase) -> {
            for (var entry : expected.entrySet()) {
                String function = entry.getKey();
                List<Long> actual = interpreter.runResults(function, args);
                if (!entry.getValue().equals(actual)) {
                    throw new AssertionError(function + " " + phase + ": expected "
                            + entry.getValue() + ", got " + actual);
                }
                System.out.println(function + " " + phase + ": " + actual + " [OK]");
            }
        });
    }

    private static void expectDivisionByZero(IRInterpreter interpreter, String phase, long... args) {
        try {
            interpreter.runResults("f", args);
        } catch (ArithmeticException expected) {
            System.out.println("f " + phase + ": ArithmeticException [OK]");
            return;
        }
        throw new AssertionError("f " + phase + ": expected ArithmeticException");
    }

    private static void runRegression(String name, String source, BiConsumer<IRInterpreter, String> verify) {
        System.out.println("\n" + "=".repeat(60));
        System.out.println("=== HW4 regression test: " + name + " ===");
        FunnyLexerGenerator.DFAState lexer = FunnyLexerGenerator.buildMinimizedDFA();
        FunnyParser parser = new FunnyParser(FunnyLexerGenerator.tokenizeToList(source, lexer));
        Map<String, Object> ast = parser.parseProgram();
        if (!parser.errors.isEmpty()) {
            throw new AssertionError("Parse errors: " + parser.errors);
        }
        new TypeChecker(parser.errors).check(ast);
        if (!parser.errors.isEmpty()) {
            throw new AssertionError("Type errors: " + parser.errors);
        }

        List<IR.Program> programs = new IRGenerator().generate(ast);
        for (IR.Program program : programs) {
            System.out.println("\n--- " + program.name + " ---\nIR before optimization:");
            printCode(program.code);
        }
        verify.accept(new IRInterpreter(programs), "before optimization");

        Map<String, Integer> beforeInstr = new HashMap<>(), beforeTemps = new HashMap<>();
        Map<String, Optimizer> optimizers = new HashMap<>();
        for (IR.Program program : programs) {
            beforeInstr.put(program.name, program.code.size());
            beforeTemps.put(program.name, countTemps(program.code));
            Optimizer optimizer = new Optimizer();
            optimizer.optimize(program, CFG.build(program));
            optimizers.put(program.name, optimizer);
        }
        for (IR.Program program : programs) {
            System.out.println("\n--- " + program.name + " ---\nIR after optimization:");
            printCode(program.code);
        }
        verify.accept(new IRInterpreter(programs), "after optimization");

        for (IR.Program program : programs) {
            Optimizer optimizer = optimizers.get(program.name);
            CFG cfg = CFG.build(program);
            Liveness lv = new Liveness();
            lv.compute(cfg);
            Map<String, Set<String>> graph = lv.conflictGraph(cfg);
            GraphColoring coloring = new GraphColoring();
            coloring.greedy(graph);
            System.out.println("CFG (DOT):\n" + cfg.toDot());
            System.out.println("Conflict graph (DOT):\n" + lv.graphToDot(graph));
            System.out.println(coloring.report());
            System.out.println("Metrics for " + program.name + ":");
            System.out.println("  Instructions: " + beforeInstr.get(program.name) + " -> " + program.code.size());
            System.out.println("  Temporaries: " + beforeTemps.get(program.name) + " -> " + countTemps(program.code));
            System.out.println("  Constant folds: " + optimizer.constFolded);
            System.out.println("  Simplifications: " + optimizer.simplified);
            System.out.println("  Removed temporaries: " + optimizer.eliminated);
            System.out.println("  CSE replacements: " + optimizer.cseReplaced);
            System.out.println("  Register colors: " + coloring.colors);
        }
    }

    private static int countTemps(List<IR.Instr> code) {
        Set<String> temps = new HashSet<>();
        for (IR.Instr in : code) {
            if (in.dst != null && in.dst.startsWith("$t")) temps.add(in.dst);
            for (String operand : in.operands())
                if (operand.startsWith("$t")) temps.add(operand);
        }
        return temps.size();
    }

    private static void printCode(List<IR.Instr> code) {
        for (IR.Instr in : code) System.out.println("  " + in);
    }
}

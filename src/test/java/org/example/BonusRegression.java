package org.example;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Checks for bonus features: runtime assert/assume (--runtime-asserts) and record results (--record-results). */
public final class BonusRegression {
    private static final JvmBackend.Options PLAIN = JvmBackend.Options.DEFAULT;
    private static final JvmBackend.Options RUNTIME = new JvmBackend.Options(true, false);
    private static final JvmBackend.Options RECORDS = new JvmBackend.Options(false, true);

    public static void main(String[] args) throws Exception {
        Path examples = Path.of(args[0]);
        String runtimeChecks = Files.readString(examples.resolve("RuntimeChecks.funny"));
        String recordResults = Files.readString(examples.resolve("RecordResults.funny"));

        testRuntimeAssertsOff(runtimeChecks);
        testRuntimeAssertsOn(runtimeChecks);
        testRuntimeAssertsRejectNonExecutable();
        testRecordResults(recordResults);
        testRecordDiagnostics();
        System.out.println("Bonus checks passed: runtime assert/assume flag, record results.");
    }

    private static void testRuntimeAssertsOff(String source) throws Exception {
        Map<String, byte[]> classes = FunnyCompiler.compile(source, "RuntimeChecks", PLAIN);
        equal("4", format(classes, "checked", "3"));
        equal("2", format(classes, "assumed", "1"));
        System.out.println("runtime asserts off: assertions are not compiled [OK]");
    }

    private static void testRuntimeAssertsOn(String source) throws Exception {
        Map<String, byte[]> plain = FunnyCompiler.compile(source, "RuntimeChecks", PLAIN);
        Map<String, byte[]> checked = FunnyCompiler.compile(source, "RuntimeChecks", RUNTIME);
        equal(true, checked.get("RuntimeChecks").length > plain.get("RuntimeChecks").length);

        equal("21", format(checked, "checked", "20"));
        expectAssertion(checked, "checked", "3", "assert нарушен");
        expectAssertion(checked, "assumed", "1", "assume нарушен");
        equal("[2, 9]", format(checked, "order", "9", "2"));
        System.out.println("runtime asserts on: violations throw AssertionError [OK]");
    }

    private static void testRuntimeAssertsRejectNonExecutable() {
        String source = "f(a:int) returns r:int { r = a; assert forall (x:int | x > 0); }";
        rejected(source, RUNTIME, "нельзя проверить во время выполнения");
        rejected("p(x:int) => x > 0; f(a:int) returns r:int { r = a; assert p(a); }",
                RUNTIME, "нельзя проверить во время выполнения");
        try {
            FunnyCompiler.compile(source, "Plain", PLAIN);
        } catch (IllegalArgumentException error) {
            throw new AssertionError("Without the flag the predicate must be accepted", error);
        }
        System.out.println("runtime asserts: quantifier predicates are reported when checks are enabled [OK]");
    }

    private static void testRecordResults(String source) throws Exception {
        Map<String, byte[]> classes = FunnyCompiler.compile(source, "RecordResults", RECORDS);
        equal(true, classes.containsKey("RecordResults$order"));
        equal(true, classes.containsKey("RecordResults$split"));
        equal(true, classes.containsKey("RecordResults$report"));
        equal("[2, 9]", format(classes, "order", "9", "2"));
        equal("[5, 6, 7]", format(classes, "split", "5"));
        equal("[2, 9, [2, 9]]", format(classes, "report", "9", "2"));
        System.out.println("record results: POJO fields are unpacked and printed in order [OK]");
    }

    private static void testRecordDiagnostics() {
        Map<String, byte[]> plain = FunnyCompiler.compile(
                "order(a:int, b:int) returns lo:int, hi:int { lo = a; hi = b; }", "Plain", PLAIN);
        equal(1, plain.size());
        rejected("f() returns a:int, b:int[] { a = 1; }", PLAIN,
                "JVM ABI поддерживает множественный возврат только для результатов типа int");
        System.out.println("record results off: int[] ABI and its diagnostics are unchanged [OK]");
    }

    private static String format(Map<String, byte[]> classes, String function, String... arguments)
            throws Exception {
        String module = classes.keySet().stream().filter(name -> !name.contains("$")).findFirst().orElseThrow();
        return FunnyRunner.format(FunnyRunner.invoke(module, classes, function, List.of(arguments)));
    }

    private static void expectAssertion(Map<String, byte[]> classes, String function, String argument,
                                        String message) throws Exception {
        try {
            FunnyRunner.invoke("RuntimeChecks", classes, function, List.of(argument));
        } catch (FunnyRunner.ExecutionException error) {
            Throwable cause = error.getCause();
            equal(true, cause instanceof AssertionError);
            equal(true, cause.getMessage().contains(message));
            return;
        }
        throw new AssertionError("Expected AssertionError from " + function + "(" + argument + ")");
    }

    private static void rejected(String source, JvmBackend.Options options, String diagnostic) {
        try {
            FunnyCompiler.compile(source, "Rejected", options);
        } catch (IllegalArgumentException error) {
            if (error.getMessage().contains(diagnostic)
                    && error.getMessage().matches("(?s).*\\d+:\\d+:?.*")) return;
            throw new AssertionError("Expected positioned diagnostic: " + diagnostic, error);
        }
        throw new AssertionError("Accepted invalid input: " + source);
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual))
            throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}

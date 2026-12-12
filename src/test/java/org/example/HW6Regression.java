package org.example;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/** Bounded execution checks for HW6; the formal wp proofs are in ReportHW6.md. */
public final class HW6Regression {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path source = Path.of(args.length == 0 ? "hw6/Examples.funny" : args[0]);
        byte[] bytecode = FunnyCompiler.compile(Files.readString(source), "HW6Examples");
        Class<?> module = new ClassLoader(HW6Regression.class.getClassLoader()) {
            Class<?> define() {
                return defineClass("HW6Examples", bytecode, 0, bytecode.length);
            }
        }.define();

        Method max = module.getMethod("max", int.class, int.class);
        Method sum = module.getMethod("sum", int.class);
        Method multiply = module.getMethod("multiply", int.class, int.class);
        Method divmod = module.getMethod("divmod", int.class, int.class);

        for (int a = -5; a <= 5; a++) {
            for (int b = -5; b <= 5; b++) {
                int r = (Integer) max.invoke(null, a, b);
                equal(true, r == Math.max(a, b));
                equal(true, (r == a || r == b) && r >= a && r >= b);
                checks++;
            }
        }
        for (int n = 0; n <= 20; n++) {
            int r = (Integer) sum.invoke(null, n);
            equal(n * (n - 1) / 2, r);
            equal(n * (n - 1), 2 * r);
            checks++;
        }
        for (int a = -5; a <= 5; a++) {
            for (int b = 0; b <= 8; b++) {
                int r = (Integer) multiply.invoke(null, a, b);
                equal(a * b, r);
                checks++;
            }
        }
        for (int a = 0; a <= 50; a++) {
            for (int b = 1; b <= 7; b++) {
                int[] result = (int[]) divmod.invoke(null, a, b);
                equal(2, result.length);
                equal(a / b, result[0]);
                equal(a % b, result[1]);
                equal(true, a == result[0] * b + result[1]
                        && 0 <= result[1] && result[1] < b);
                checks++;
            }
        }
        equal(598, checks);
        System.out.println("HW6 execution checks passed: " + checks + " cases.");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual))
            throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}

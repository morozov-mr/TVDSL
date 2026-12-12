package org.example;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** End-to-end final-project checks: Funny source -> JVM class -> invocation. */
public final class FinalRegression {
    private static final String SOURCE = """
            minmax(a:int[]) requires length(a) > 0 returns mn:int, mx:int {
                mn = a[0]; mx = a[0]; i = 1;
                while (i < length(a)) {
                    if (a[i] < mn) mn = a[i];
                    if (a[i] > mx) mx = a[i];
                    i = i + 1;
                }
            }
            normalize(a:int[]) requires length(a) >= 2 returns b:int[] {
                b = a;
                mn, mx = minmax(b);
                if (mx != mn) { b[0] = mn; b[1] = mx; }
            }
            range(n:int) returns r:int {
                i = 0; r = 0;
                while (i < n) { r = r + i; i = i + 1; }
            }
            fact(n:int) requires n >= 0 returns r:int {
                if (n == 0) r = 1; else r = n * fact(n - 1);
            }
            nested(n:int) returns r:int { r = fact(n) + range(n); }
            checked(n:int) requires n >= 0 returns r:int ensures r >= 0 uses i {
                assume n >= 0;
                i = 0; r = 0;
                while (i < n) invariant 0 <= i and i <= n and r == i {
                    r = r + 1; i = i + 1;
                }
                assert r == n;
            }
            growarray() returns a:int[] { a[0] = 42; a[3] = 17; }
            empty() returns a:int[] { }
            emptyLocal() returns r:int uses a { r = length(a); }
            preserve() returns a:int[] { a[0] = 1; b = a; b[1] = 2; }
            implicitGrowth() returns r:int { a[0] = 8; r = length(a); }
            copy(a:int[]) returns b:int[] { b = a; b[1] = 99; }
            consume(a:int[]) returns r:int {
                mn, mx = minmax(a); r = mx - mn;
            }
            divide(x:int, y:int) returns r:int { r = x / y; }
            read(a:int[], i:int) returns r:int { r = a[i]; }
            negativeWrite() returns a:int[] { a[0 - 1] = 1; }
            """;

    public static void main(String[] args) throws Exception {
        byte[] bytecode = FunnyCompiler.compile(SOURCE, "FinalSample");
        Class<?> module = load("FinalSample", bytecode);
        Class<?> arrayType = Class.forName("ImmutableIntArray");

        testScalars(module);
        testArrays(module, arrayType);
        testRuntimeExceptions(module, arrayType);
        testRunner(bytecode);
        testDiagnostics();
        System.out.println("FIN regression tests passed.");
    }

    private static void testScalars(Class<?> module) throws Exception {
        equal(45, invoke(module.getMethod("range", int.class), 10));
        equal(120, invoke(module.getMethod("fact", int.class), 5));
        equal(130, invoke(module.getMethod("nested", int.class), 5));
        equal(5, invoke(module.getMethod("checked", int.class), 5));
        equal(1, invoke(module.getMethod("implicitGrowth")));
        equal(7, invoke(module.getMethod("divide", int.class, int.class), 22, 3));
    }

    private static void testArrays(Class<?> module, Class<?> arrayType) throws Exception {
        Object input = array(arrayType, 5, 1, 8, 3);
        Object minmax = invoke(module.getMethod("minmax", arrayType), input);
        equal(true, Arrays.equals(new int[]{1, 8}, (int[]) minmax));

        Object normalized = invoke(module.getMethod("normalize", arrayType), input);
        arrayEqual(new int[]{1, 8, 8, 3}, normalized);
        arrayEqual(new int[]{5, 1, 8, 3}, input);

        arrayEqual(new int[]{42, 0, 0, 17}, invoke(module.getMethod("growarray")));
        arrayEqual(new int[0], invoke(module.getMethod("empty")));
        equal(0, invoke(module.getMethod("emptyLocal")));
        arrayEqual(new int[]{1}, invoke(module.getMethod("preserve")));

        Object original = array(arrayType, 5, 6);
        Object copy = invoke(module.getMethod("copy", arrayType), original);
        arrayEqual(new int[]{5, 99}, copy);
        arrayEqual(new int[]{5, 6}, original);
        equal(7, invoke(module.getMethod("consume", arrayType), input));
    }

    private static void testRuntimeExceptions(Class<?> module, Class<?> arrayType) throws Exception {
        Method divide = module.getMethod("divide", int.class, int.class);
        expectCause(ArithmeticException.class, () -> invoke(divide, 1, 0));

        Method read = module.getMethod("read", arrayType, int.class);
        Object array = array(arrayType, 4, 5, 6);
        expectCause(IndexOutOfBoundsException.class, () -> invoke(read, array, 3));
        expectCause(IndexOutOfBoundsException.class, () -> invoke(read, array, -1));
        expectCause(ArrayIndexOutOfBoundsException.class,
                () -> invoke(module.getMethod("negativeWrite")));
    }

    private static void testRunner(byte[] bytecode) throws Exception {
        Object tuple = FunnyRunner.invoke("FinalSample", bytecode, "minmax", List.of("[4, 2, 9]"));
        equal("[2, 9]", FunnyRunner.format(tuple));
        Object array = FunnyRunner.invoke("FinalSample", bytecode, "growarray", List.of());
        equal("[42, 0, 0, 17]", FunnyRunner.format(array));
        Object empty = FunnyRunner.invoke("FinalSample", bytecode, "empty", List.of());
        equal("[]", FunnyRunner.format(empty));
        Object scalar = FunnyRunner.invoke("FinalSample", bytecode, "range", List.of("10"));
        equal("45", FunnyRunner.format(scalar));

        expectCause(IllegalArgumentException.class,
                () -> FunnyRunner.invoke("FinalSample", bytecode, "range", List.of("not-an-int")));
        expectCause(IllegalArgumentException.class,
                () -> FunnyRunner.invoke("FinalSample", bytecode, "range", List.of()));
        expectCause(IllegalArgumentException.class,
                () -> FunnyRunner.invoke("FinalSample", bytecode, "minmax", List.of("1")));
        expectCause(IllegalArgumentException.class,
                () -> FunnyRunner.invoke("FinalSample", bytecode, "missing", List.of()));
        try {
            FunnyRunner.invoke("FinalSample", bytecode, "divide", List.of("1", "0"));
            throw new AssertionError("Expected CLI execution failure");
        } catch (FunnyRunner.ExecutionException error) {
            equal(true, error.getCause() instanceof ArithmeticException);
        }
    }

    private static void testDiagnostics() {
        rejected("f(a:int[]) returns r:int { a[0] = 1; r = 0; }", "Запись в параметр");
        rejected("f(a:int) returns r:int { r = a[0]; }", "Ожидается int[]");
        rejected("f(a:int[]) returns r:int { r = length(a, a); }", "Ожидалось ')'");
        rejected("pair() returns a:int,b:int { a=1; b=2; } "
                + "f() returns r:int { r = pair(); }", "Множественный возврат");
        rejected("pair() returns a:int,b:int { a=1; b=2; } "
                + "f() returns r:int uses x { x = pair(); r=x; }", "Множественный возврат");
        rejected("pair() returns a:int,b:int { a=1; b=2; } "
                + "f() returns r:int uses x { x,x,x = pair(); r=x; }", "Число результатов");
        rejected("f() returns a:int, b:int[] { a = 1; }", "множественный возврат только");
        rejected("f() returns r:int { r = unknown(); }", "Неопределённая функция");
        rejected("f() returns r:int { r = true; }", "Логическая константа");
        rejected("f(a:int[]) returns r:int { r = a[false]; }", "Логическая константа");
        rejected("f(a:int[]) returns r:int { r = length(false); }", "Логическая константа");
        rejected("f() returns r:int { r = true + 1; }", "Логическая константа");
        rejected("f() returns r:int { r = length(missing); }", "Необъявленная переменная");
        rejected("f() returns r:int { r = 1 }", "Ожидалась ';'");
    }

    private static Class<?> load(String name, byte[] bytecode) {
        return new ClassLoader(FinalRegression.class.getClassLoader()) {
            Class<?> define() {
                return defineClass(name, bytecode, 0, bytecode.length);
            }
        }.define();
    }

    private static Object array(Class<?> arrayType, int... values) throws ReflectiveOperationException {
        return arrayType.getMethod("of", int[].class).invoke(null, (Object) values);
    }

    private static Object invoke(Method method, Object... arguments) throws Exception {
        try {
            return method.invoke(null, arguments);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof Exception exception) throw exception;
            if (cause instanceof Error jvmError) throw jvmError;
            throw error;
        }
    }

    private static void arrayEqual(int[] expected, Object actual) throws ReflectiveOperationException {
        int length = (Integer) actual.getClass().getMethod("length").invoke(actual);
        int[] values = new int[length];
        Method get = actual.getClass().getMethod("get", int.class);
        for (int i = 0; i < length; i++) values[i] = (Integer) get.invoke(actual, i);
        if (!Arrays.equals(expected, values))
            throw new AssertionError("Expected " + Arrays.toString(expected) + ", got " + Arrays.toString(values));
    }

    private static void rejected(String source, String diagnostic) {
        try {
            FunnyCompiler.compile(source, "Rejected");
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

    private interface Invocation {
        void run() throws Exception;
    }

    private static void expectCause(Class<? extends Throwable> expected, Invocation operation) throws Exception {
        try {
            operation.run();
        } catch (Throwable error) {
            if (expected.isInstance(error)) return;
            throw new AssertionError("Expected " + expected.getSimpleName(), error);
        }
        throw new AssertionError("Expected " + expected.getSimpleName());
    }
}

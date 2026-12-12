package org.example;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.example.Ast.*;

/** Standalone T0/T1 checks. Run with the supplied Funny runtime on the classpath. */
public final class ProjectRegression {
    public static void main(String[] args) throws ReflectiveOperationException {
        testTokensAndAst();
        testDiagnostics();
        testBytecode();
        System.out.println("T0/T1 regression tests passed.");
    }

    private static void testTokensAndAst() {
        var tokens = FunnyCompiler.tokens("// комментарий\nif ifx <= < -> →");
        equal(List.of(TokenType.KW_IF, TokenType.IDENT, TokenType.LESS_EQ, TokenType.LESS,
                TokenType.IMPLIES, TokenType.IMPLIES, TokenType.EOF), tokens.stream().map(t -> t.type).toList());
        equal(List.of(1, 4, 8, 11, 13, 16, 17), tokens.stream().map(t -> t.col).toList());
        equal(true, tokens.stream().allMatch(t -> t.line == 2));
        equal("ifx", tokens.get(1).lexeme);
        String crSource = "// comment\rf() returns r:int { r = 1; }";
        Token crFunction = FunnyCompiler.tokens(crSource).stream()
                .filter(token -> token.lexeme.equals("f")).findFirst().orElseThrow();
        equal(2, crFunction.line);
        equal(1, crFunction.col);
        equal(2, FunnyCompiler.tokens(crSource.replace("\r", "\r\n")).stream()
                .filter(token -> token.lexeme.equals("f")).findFirst().orElseThrow().line);
        equal(1, children(FunnyCompiler.analyze(crSource), "functions").size());

        var module = FunnyCompiler.analyze("""
                nonnegative(a:int[], i:int) => a[i] >= 0;
                f(a:int[]) requires length(a) > 0 returns r:int[] ensures length(r) == length(a) uses copy {
                    copy = a;
                    copy[0] = 1 + 2 * 3;
                    assert not false and nonnegative(copy, 0);
                    r = copy;
                }
                """);
        var function = children(module, "functions").getFirst();
        equal(Map.of("a", "int[]", "r", "int[]", "copy", "int[]"), function.get("variableTypes"));
        equal("int[]", children(function, "uses").getFirst().get("resolvedType"));
        var assignment = children(child(function, "body"), "statements").get(1);
        equal("copy", children(assignment, "targets").getFirst().get("name"));
        var update = child(assignment, "value");
        equal("ArrayUpdate", update.get("type"));
        equal("copy", child(update, "array").get("name"));
        equal("int[]", update.get("resolvedType"));
        equal("+", child(update, "value").get("operator"));
        equal("*", child(child(update, "value"), "right").get("operator"));
        var program = new IRGenerator().generate(module).getFirst();
        new Optimizer().optimize(program, CFG.build(program));
        equal(true, program.code.stream().anyMatch(instruction -> instruction.op == IR.Op.ARRAY_SET));
    }

    private static void testDiagnostics() {
        rejected("f() returns r:int { r = 1 }", "Ожидалась ';'");
        rejected("f() returns r:int { r = @; }", "Неизвестный символ");
        rejected("f() returns r:int { r = foo_bar; }", "Неизвестный символ");
        rejected("f(a:int[]) returns r:int { a[0] = 1; r = 0; }", "Запись в параметр");
        rejected("f(x:int) returns r:int { x = 1; r = x; }", "Запись в параметр");
        rejected("f(x:int) returns x:int { x = 1; }", "Повторное объявление");
        rejected("f() returns r:int ensures tmp > 0 uses tmp:int { tmp = 1; r = tmp; }",
                "Необъявленная переменная");
        rejected("f(a:int[]) returns r:int { r = a[a]; }", "Ожидается int, получено int[]");
        rejected("f(a:int[]) returns r:int uses x { x = 1; x = a; r = 1; }", "Ожидается int, получено int[]");
        rejected("f() returns r:int uses x { r = 1; }", "Невозможно вывести тип");
        rejected("f() returns r:int { r = f(1); }", "Число аргументов");
        rejected("f() returns r:int { r = 1; assert true and missing(r); }", "Неопределённая формула");
        rejected("p(x:int) => missing > x;", "Необъявленная переменная");
        rejected("p(x:int) => forall (x:int | x > 0);", "Повторное объявление");
        rejected("pair() returns a:int,b:int { a = 1; b = 2; } f() returns r:int { r = pair(); }",
                "Множественный возврат");
        rejected("f() returns a:int, b:int[] { a = 1; }", "JVM ABI");
    }

    private static void rejected(String source, String diagnostic) {
        try {
            FunnyCompiler.compile(source, "Rejected");
        } catch (IllegalArgumentException ex) {
            if (ex.getMessage().contains(diagnostic) && ex.getMessage().matches("(?s).*\\d+:\\d+:?.*"))
                return;
            throw new AssertionError("Expected positioned diagnostic: " + diagnostic, ex);
        }
        throw new AssertionError("Accepted invalid input: " + source);
    }

    private static void testBytecode() throws ReflectiveOperationException {
        byte[] binary = FunnyCompiler.compile("""
                // Recursive and forward calls, conditions, and signed 32-bit arithmetic.
                class(n:int) returns r:int uses i {
                    i = 0; r = 0;
                    while (i < n) {
                        if ((i + 1) < n and not (i == 0)) r = r + fact(i);
                        else r = r + i;
                        i = i + 1;
                    }
                }
                fact(n:int) returns r:int {
                    if (n <= 1) r = 1; else r = n * fact(n - 1);
                }
                pair() returns a:int, b:int { a = 1; b = 2; }
                swap() returns a:int, b:int { b, a = pair(); }
                overflow() returns r:int { r = 2147483647 + 1; }
                divide(z:int) returns r:int { r = (7 / z) * 0; }
                copy(a:int[]) returns r:int[] { r = a; r[1] = r[0] + length(a); }
                read(a:int[], i:int) returns r:int { r = a[i]; }
                """, "Sample");
        Class<?> module = new ClassLoader() {
            Class<?> loadModule() {
                return defineClass("Sample", binary, 0, binary.length);
            }
        }.loadModule();

        equal(true, Modifier.isPublic(module.getModifiers()) && Modifier.isFinal(module.getModifiers()));
        var entry = module.getMethod("class", int.class);
        equal(true, Modifier.isStatic(entry.getModifiers()));
        equal(13, entry.invoke(null, 5));
        equal(120, module.getMethod("fact", int.class).invoke(null, 5));
        equal(List.of(2, 1), Arrays.stream((int[]) module.getMethod("swap").invoke(null)).boxed().toList());
        equal(Integer.MIN_VALUE, module.getMethod("overflow").invoke(null));
        equal(0, module.getMethod("divide", int.class).invoke(null, 2));
        expectCause(ArithmeticException.class, () -> module.getMethod("divide", int.class).invoke(null, 0));

        Class<?> arrayType = Class.forName("ImmutableIntArray");
        Object array = arrayType.getMethod("of", int[].class).invoke(null, (Object) new int[]{5, 6, 7});
        Object copy = module.getMethod("copy", arrayType).invoke(null, array);
        var read = module.getMethod("read", arrayType, int.class);
        equal(6, read.invoke(null, array, 1));
        equal(8, read.invoke(null, copy, 1));
        expectCause(IndexOutOfBoundsException.class, () -> read.invoke(null, array, 3));
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual))
            throw new AssertionError("Expected " + expected + ", got " + actual);
    }

    private interface Invocation {
        void run() throws ReflectiveOperationException;
    }

    private static void expectCause(Class<? extends Throwable> expected, Invocation operation)
            throws ReflectiveOperationException {
        try {
            operation.run();
        } catch (InvocationTargetException ex) {
            if (expected.isInstance(ex.getCause())) return;
            throw new AssertionError("Expected " + expected.getSimpleName(), ex);
        }
        throw new AssertionError("Expected " + expected.getSimpleName());
    }
}

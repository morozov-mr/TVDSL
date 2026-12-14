package org.example;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class FunnyCompiler {
    private static final FunnyLexerGenerator.DFAState LEXER = FunnyLexerGenerator.buildMinimizedDFA();
    private static final Set<String> FLAGS = Set.of("--runtime-asserts", "--record-results");

    private FunnyCompiler() {}

    public static List<Token> tokens(String source) {
        List<Token> tokens = FunnyLexerGenerator.tokenizeToList(source, LEXER);
        List<String> errors = tokens.stream().filter(token -> token.type == TokenType.ERROR)
                .map(token -> token.line + ":" + token.col + ": Неизвестный символ '" + token.lexeme + "'")
                .toList();
        failOnErrors(errors);
        return tokens;
    }

    public static Map<String, Object> analyze(String source) {
        FunnyParser parser = new FunnyParser(tokens(source));
        Map<String, Object> module = parser.parseProgram();
        failOnErrors(parser.errors);
        new TypeChecker(parser.errors).check(module);
        failOnErrors(parser.errors);
        return module;
    }

    public static byte[] compile(String source, String className) {
        return compile(source, className, JvmBackend.Options.DEFAULT).get(className);
    }

    /** Returns class bytes by binary name; record classes for --record-results come with the module class. */
    public static Map<String, byte[]> compile(String source, String className, JvmBackend.Options options) {
        return new JvmBackend(className, options).emit(analyze(source));
    }

    private static void failOnErrors(List<String> errors) {
        if (!errors.isEmpty())
            throw new IllegalArgumentException(String.join(System.lineSeparator(), errors));
    }

    public static void main(String[] args) {
        try {
            Set<String> flags = Arrays.stream(args).filter(arg -> arg.startsWith("--"))
                    .collect(Collectors.toSet());
            if (!FLAGS.containsAll(flags)) throw usage();
            String[] positional = Arrays.stream(args).filter(arg -> !arg.startsWith("--")).toArray(String[]::new);
            var options = new JvmBackend.Options(flags.contains("--runtime-asserts"),
                    flags.contains("--record-results"));

            if (positional.length == 2) {
                String source = Files.readString(Path.of(positional[1]));
                switch (positional[0]) {
                    case "tokens" -> tokens(source).forEach(System.out::println);
                    case "ast" -> System.out.println(FunnyParser.toJson(analyze(source)));
                    case "ir" -> {
                        for (var program : new IRGenerator().generate(analyze(source))) {
                            new Optimizer().optimize(program, CFG.build(program));
                            System.out.println(program.name + ":");
                            program.code.forEach(instruction -> System.out.println("  " + instruction));
                            System.out.print(CFG.build(program).toDot());
                        }
                    }
                    default -> throw usage();
                }
            } else if (positional.length == 4 && positional[0].equals("compile")) {
                var classes = compile(Files.readString(Path.of(positional[1])), positional[2], options);
                System.out.println(writeClasses(classes, positional[3]));
            } else if (positional.length >= 5 && positional[0].equals("run")) {
                var classes = compile(Files.readString(Path.of(positional[1])), positional[2], options);
                writeClasses(classes, positional[3]);
                Object result = FunnyRunner.invoke(positional[2], classes, positional[4],
                        Arrays.asList(positional).subList(5, positional.length));
                System.out.println(FunnyRunner.format(result));
            } else {
                throw usage();
            }
        } catch (FunnyRunner.ExecutionException error) {
            Throwable cause = error.getCause();
            System.err.println(cause.getClass().getSimpleName()
                    + (cause.getMessage() == null ? "" : ": " + cause.getMessage()));
            System.exit(2);
        } catch (IllegalArgumentException | IOException | ReflectiveOperationException error) {
            System.err.println(error.getMessage());
            System.exit(1);
        }
    }

    private static Path writeClasses(Map<String, byte[]> classes, String outputDirectory) throws IOException {
        Path directory = Files.createDirectories(Path.of(outputDirectory));
        Path main = null;
        for (var entry : classes.entrySet()) {
            Path output = Files.write(directory.resolve(entry.getKey() + ".class"), entry.getValue());
            if (main == null) main = output;
        }
        return main;
    }

    private static IllegalArgumentException usage() {
        return new IllegalArgumentException("FunnyCompiler tokens|ast|ir FILE.funny\n"
                + "FunnyCompiler compile [--runtime-asserts] [--record-results] FILE.funny CLASS_NAME OUTPUT_DIRECTORY\n"
                + "FunnyCompiler run [--runtime-asserts] [--record-results] FILE.funny CLASS_NAME OUTPUT_DIRECTORY FUNCTION [INT|[INT,...] ...]");
    }
}

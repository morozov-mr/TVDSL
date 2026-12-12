package org.example;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class FunnyCompiler {
    private static final FunnyLexerGenerator.DFAState LEXER = FunnyLexerGenerator.buildMinimizedDFA();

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
        return new JvmBackend(className).emit(analyze(source));
    }

    private static void failOnErrors(List<String> errors) {
        if (!errors.isEmpty())
            throw new IllegalArgumentException(String.join(System.lineSeparator(), errors));
    }

    public static void main(String[] args) {
        try {
            if (args.length == 2) {
                String source = Files.readString(Path.of(args[1]));
                switch (args[0]) {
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
            } else if (args.length == 4 && args[0].equals("compile")) {
                byte[] bytecode = compile(Files.readString(Path.of(args[1])), args[2]);
                System.out.println(writeClass(bytecode, args[2], args[3]));
            } else if (args.length >= 5 && args[0].equals("run")) {
                byte[] bytecode = compile(Files.readString(Path.of(args[1])), args[2]);
                writeClass(bytecode, args[2], args[3]);
                Object result = FunnyRunner.invoke(args[2], bytecode, args[4],
                        Arrays.asList(args).subList(5, args.length));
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

    private static Path writeClass(byte[] bytecode, String className, String outputDirectory) throws IOException {
        Path output = Files.createDirectories(Path.of(outputDirectory)).resolve(className + ".class");
        return Files.write(output, bytecode);
    }

    private static IllegalArgumentException usage() {
        return new IllegalArgumentException("FunnyCompiler tokens|ast|ir FILE.funny\n"
                + "FunnyCompiler compile FILE.funny CLASS_NAME OUTPUT_DIRECTORY\n"
                + "FunnyCompiler run FILE.funny CLASS_NAME OUTPUT_DIRECTORY FUNCTION [INT|[INT,...] ...]");
    }
}

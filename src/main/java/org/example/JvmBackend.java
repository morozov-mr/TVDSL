package org.example;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static java.lang.constant.ConstantDescs.CD_Object;
import static java.lang.constant.ConstantDescs.CD_int;
import static java.lang.constant.ConstantDescs.CD_void;
import static org.example.Ast.*;

/** Emits JVM classes directly from the typed AST. */
final class JvmBackend {
    /**
     * Optional bonus features. {@code runtimeAsserts} inserts checks for assert/assume;
     * {@code recordResults} returns multiple results as a generated POJO instead of {@code int[]}.
     */
    record Options(boolean runtimeAsserts, boolean recordResults) {
        static final Options DEFAULT = new Options(false, false);
    }

    private static final ClassDesc ARRAY = ClassDesc.of("ImmutableIntArray");
    private static final ClassDesc TUPLE = CD_int.arrayType();
    private static final ClassDesc ASSERTION_ERROR = ClassDesc.of("java.lang.AssertionError");
    private static final MethodTypeDesc GET = MethodTypeDesc.of(CD_int, CD_int);
    private static final MethodTypeDesc WITH = MethodTypeDesc.of(ARRAY, CD_int, CD_int);
    private static final MethodTypeDesc LENGTH = MethodTypeDesc.of(CD_int);
    private static final MethodTypeDesc OF = MethodTypeDesc.of(ARRAY, TUPLE);
    private static final MethodTypeDesc ERROR_INIT = MethodTypeDesc.of(CD_void, CD_Object);

    private final String className;
    private final ClassDesc owner;
    private final Options options;
    private final Map<String, MethodTypeDesc> methods = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> declarations = new HashMap<>();
    private final Map<String, ClassDesc> resultRecords = new LinkedHashMap<>();

    JvmBackend(String className) {
        this(className, Options.DEFAULT);
    }

    JvmBackend(String className, Options options) {
        if (!className.matches("[A-Za-z_$][A-Za-z0-9_$]*") || className.equals("ImmutableIntArray"))
            throw new IllegalArgumentException("Недопустимое имя класса: " + className);
        this.className = className;
        this.owner = ClassDesc.of(className);
        this.options = options;
    }

    /** Returns binary class name to class bytes; the module class comes first. */
    Map<String, byte[]> emit(Map<String, Object> module) {
        var functions = children(module, "functions");
        for (var function : functions) {
            String name = text(function, "name");
            declarations.put(name, function);
            if (usesRecord(function))
                resultRecords.put(name, ClassDesc.of(className + "$" + name));
        }
        for (var function : functions)
            methods.put(text(function, "name"), descriptor(function));

        Map<String, byte[]> classes = new LinkedHashMap<>();
        classes.put(className, ClassFile.of().build(owner, klass -> {
            klass.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);
            for (var function : functions) {
                String name = text(function, "name");
                klass.withMethodBody(name, methods.get(name), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                        code -> new MethodBody(code, function).emit(function));
            }
        }));
        for (var function : functions) {
            if (usesRecord(function))
                classes.put(className + "$" + text(function, "name"), recordClass(function));
        }
        return classes;
    }

    private boolean usesRecord(Map<String, Object> function) {
        return options.recordResults() && children(function, "returns").size() > 1;
    }

    private MethodTypeDesc descriptor(Map<String, Object> function) {
        var results = children(function, "returns");
        ClassDesc resultType;
        if (resultRecords.containsKey(text(function, "name"))) {
            resultType = resultRecords.get(text(function, "name"));
        } else if (results.size() == 1) {
            resultType = jvmType(text(results.getFirst(), "varType"));
        } else {
            for (var result : results) {
                if (!"int".equals(text(result, "varType")))
                    throw new IllegalArgumentException(result.get("line") + ":" + result.get("col")
                            + ": JVM ABI поддерживает множественный возврат только для результатов типа int"
                            + " (используйте --record-results)");
            }
            resultType = TUPLE;
        }
        var parameters = children(function, "params").stream()
                .map(param -> jvmType(text(param, "varType"))).toList();
        return MethodTypeDesc.of(resultType, parameters);
    }

    private byte[] recordClass(Map<String, Object> function) {
        ClassDesc record = resultRecords.get(text(function, "name"));
        var results = children(function, "returns");
        var types = results.stream().map(result -> jvmType(text(result, "varType"))).toList();
        var constructor = MethodTypeDesc.of(CD_void, types);
        return ClassFile.of().build(record, klass -> {
            klass.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);
            for (int i = 0; i < results.size(); i++)
                klass.withField(text(results.get(i), "name"), types.get(i), ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL);
            klass.withMethodBody(ConstantDescs.INIT_NAME, constructor, ClassFile.ACC_PUBLIC, code -> {
                code.aload(0).invokespecial(CD_Object, ConstantDescs.INIT_NAME, MethodTypeDesc.of(CD_void));
                for (int i = 0; i < results.size(); i++) {
                    code.aload(0).loadLocal(kindOf(types.get(i)), i + 1)
                            .putfield(record, text(results.get(i), "name"), types.get(i));
                }
                code.return_();
            });
        });
    }

    private static ClassDesc jvmType(String funnyType) {
        return switch (funnyType) {
            case "int" -> CD_int;
            case "int[]" -> ARRAY;
            default -> throw new IllegalArgumentException("Неизвестный тип Funny: " + funnyType);
        };
    }

    private static TypeKind kindOf(ClassDesc jvmType) {
        return jvmType.equals(CD_int) ? TypeKind.INT : TypeKind.REFERENCE;
    }

    private static boolean executable(Object node) {
        if (node instanceof Map<?, ?> map) {
            if ("Quantifier".equals(map.get("type")) || "FormulaRef".equals(map.get("type"))) return false;
            return map.values().stream().allMatch(JvmBackend::executable);
        }
        if (node instanceof List<?> list) return list.stream().allMatch(JvmBackend::executable);
        return true;
    }

    private record Slot(int index, TypeKind kind) {}

    private final class MethodBody {
        private final CodeBuilder code;
        private final Map<String, Slot> slots = new LinkedHashMap<>();

        @SuppressWarnings("unchecked")
        MethodBody(CodeBuilder code, Map<String, Object> function) {
            this.code = code;
            // The type checker records parameters first, in declaration order.
            var types = (Map<String, String>) function.get("variableTypes");
            types.forEach((name, type) -> slots.put(name,
                    new Slot(slots.size(), kindOf(jvmType(type)))));
        }

        void emit(Map<String, Object> function) {
            int parameterCount = children(function, "params").size();
            for (Slot slot : slots.values()) {
                if (slot.index < parameterCount) continue;
                if (slot.kind == TypeKind.INT) {
                    code.iconst_0();
                } else {
                    code.iconst_0().newarray(TypeKind.INT).invokestatic(ARRAY, "of", OF);
                }
                code.storeLocal(slot.kind, slot.index);
            }

            statement(child(function, "body"));
            var results = children(function, "returns");
            if (results.size() == 1) {
                Slot result = slots.get(text(results.getFirst(), "name"));
                code.loadLocal(result.kind, result.index).return_(result.kind);
            } else if (resultRecords.containsKey(text(function, "name"))) {
                ClassDesc record = resultRecords.get(text(function, "name"));
                code.new_(record).dup();
                for (var result : results) load(text(result, "name"));
                code.invokespecial(record, ConstantDescs.INIT_NAME, recordConstructor(results));
                code.areturn();
            } else {
                code.loadConstant(results.size()).newarray(TypeKind.INT);
                for (int i = 0; i < results.size(); i++) {
                    code.dup().loadConstant(i);
                    load(text(results.get(i), "name"));
                    code.iastore();
                }
                code.areturn();
            }
        }

        private void statement(Map<String, Object> statement) {
            switch (text(statement, "type")) {
                case "Block" -> children(statement, "statements").forEach(this::statement);
                case "Assignment" -> assignment(children(statement, "targets"), child(statement, "value"));
                case "If" -> {
                    var otherwise = code.newLabel();
                    var end = code.newLabel();
                    expression(child(statement, "condition"));
                    code.ifeq(otherwise);
                    statement(child(statement, "then"));
                    code.goto_(end).labelBinding(otherwise);
                    var elseBranch = child(statement, "else");
                    if (elseBranch != null) statement(elseBranch);
                    code.labelBinding(end);
                }
                case "While" -> {
                    var head = code.newLabel();
                    var end = code.newLabel();
                    code.labelBinding(head);
                    expression(child(statement, "condition"));
                    code.ifeq(end);
                    statement(child(statement, "body"));
                    code.goto_(head).labelBinding(end);
                }
                case "Assert", "Assume" -> {
                    if (options.runtimeAsserts()) runtimeCheck(statement);
                }
                default -> throw new IllegalStateException("Неизвестный оператор " + statement);
            }
        }

        /** Throws AssertionError when the predicate is false; compiled only with --runtime-asserts. */
        private void runtimeCheck(Map<String, Object> statement) {
            var predicate = child(statement, "predicate");
            if (!executable(predicate))
                throw new IllegalArgumentException(statement.get("line") + ":" + statement.get("col")
                        + ": предикат с формулами или кванторами нельзя проверить во время выполнения");
            String kind = "Assert".equals(text(statement, "type")) ? "assert" : "assume";
            var holds = code.newLabel();
            expression(predicate);
            code.ifne(holds)
                    .new_(ASSERTION_ERROR).dup()
                    .ldc(kind + " нарушен на " + statement.get("line") + ":" + statement.get("col"))
                    .invokespecial(ASSERTION_ERROR, ConstantDescs.INIT_NAME, ERROR_INIT)
                    .athrow()
                    .labelBinding(holds);
        }

        private void assignment(List<Map<String, Object>> targets, Map<String, Object> value) {
            expression(value);
            if (targets.size() == 1) {
                store(text(targets.getFirst(), "name"));
                return;
            }
            String callee = text(value, "function");
            if (resultRecords.containsKey(callee)) {
                ClassDesc record = resultRecords.get(callee);
                var results = children(declarations.get(callee), "returns");
                for (int i = 0; i < targets.size(); i++) {
                    var type = jvmType(text(results.get(i), "varType"));
                    code.dup().getfield(record, text(results.get(i), "name"), type);
                    store(text(targets.get(i), "name"));
                }
            } else {
                for (int i = 0; i < targets.size(); i++) {
                    code.dup().loadConstant(i).iaload();
                    store(text(targets.get(i), "name"));
                }
            }
            code.pop();
        }

        private void expression(Map<String, Object> expression) {
            switch (text(expression, "type")) {
                case "IntLiteral" -> code.loadConstant(((Number) expression.get("value")).intValue());
                case "BoolLiteral" -> code.loadConstant(Boolean.TRUE.equals(expression.get("value")) ? 1 : 0);
                case "Variable" -> load(text(expression, "name"));
                case "UnaryOp" -> {
                    expression(child(expression, "operand"));
                    if ("not".equals(text(expression, "operator")))
                        code.iconst_1().ixor();
                    else
                        code.ineg();
                }
                case "BinaryOp" -> binary(expression);
                case "FunctionCall" -> {
                    children(expression, "arguments").forEach(this::expression);
                    String name = text(expression, "function");
                    code.invokestatic(owner, name, methods.get(name));
                }
                case "Length" -> {
                    expression(child(expression, "expression"));
                    code.invokevirtual(ARRAY, "length", LENGTH);
                }
                case "ArrayAccess" -> {
                    expression(child(expression, "array"));
                    expression(child(expression, "index"));
                    code.invokevirtual(ARRAY, "get", GET);
                }
                case "ArrayUpdate" -> {
                    expression(child(expression, "array"));
                    expression(child(expression, "index"));
                    expression(child(expression, "value"));
                    code.invokevirtual(ARRAY, "with", WITH);
                }
                default -> throw new IllegalStateException("Неизвестное выражение " + expression);
            }
        }

        private void binary(Map<String, Object> expression) {
            String operator = text(expression, "operator");
            expression(child(expression, "left"));
            if (operator.equals("->")) code.iconst_1().ixor();
            expression(child(expression, "right"));
            switch (operator) {
                case "+" -> code.iadd();
                case "-" -> code.isub();
                case "*" -> code.imul();
                case "/" -> code.idiv();
                case "and" -> code.iand();
                case "or", "->" -> code.ior();
                case "==" -> comparison(Opcode.IF_ICMPEQ);
                case "!=" -> comparison(Opcode.IF_ICMPNE);
                case "<" -> comparison(Opcode.IF_ICMPLT);
                case "<=" -> comparison(Opcode.IF_ICMPLE);
                case ">" -> comparison(Opcode.IF_ICMPGT);
                case ">=" -> comparison(Opcode.IF_ICMPGE);
                default -> throw new IllegalStateException("Неизвестная операция " + operator);
            }
        }

        private void comparison(Opcode condition) {
            var yes = code.newLabel();
            var end = code.newLabel();
            code.branch(condition, yes).iconst_0().goto_(end)
                    .labelBinding(yes).iconst_1().labelBinding(end);
        }

        private void load(String name) {
            Slot slot = slots.get(name);
            code.loadLocal(slot.kind, slot.index);
        }

        private void store(String name) {
            Slot slot = slots.get(name);
            code.storeLocal(slot.kind, slot.index);
        }
    }

    private MethodTypeDesc recordConstructor(List<Map<String, Object>> results) {
        return MethodTypeDesc.of(CD_void, results.stream()
                .map(result -> jvmType(text(result, "varType"))).toList());
    }
}

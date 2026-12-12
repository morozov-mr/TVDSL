package org.example;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static java.lang.constant.ConstantDescs.CD_int;
import static org.example.Ast.*;

/** Emits a JVM class directly from the typed AST. */
final class JvmBackend {
    private static final ClassDesc ARRAY = ClassDesc.of("ImmutableIntArray");
    private static final ClassDesc TUPLE = CD_int.arrayType();
    private static final MethodTypeDesc GET = MethodTypeDesc.of(CD_int, CD_int);
    private static final MethodTypeDesc WITH = MethodTypeDesc.of(ARRAY, CD_int, CD_int);
    private static final MethodTypeDesc LENGTH = MethodTypeDesc.of(CD_int);
    private static final MethodTypeDesc OF = MethodTypeDesc.of(ARRAY, TUPLE);

    private final ClassDesc owner;
    private final Map<String, MethodTypeDesc> methods = new LinkedHashMap<>();

    JvmBackend(String className) {
        if (!className.matches("[A-Za-z_$][A-Za-z0-9_$]*") || className.equals("ImmutableIntArray"))
            throw new IllegalArgumentException("Недопустимое имя класса: " + className);
        owner = ClassDesc.of(className);
    }

    byte[] emit(Map<String, Object> module) {
        var functions = children(module, "functions");
        for (var function : functions)
            methods.put(text(function, "name"), descriptor(function));

        return ClassFile.of().build(owner, klass -> {
            klass.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);
            for (var function : functions) {
                String name = text(function, "name");
                klass.withMethodBody(name, methods.get(name), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                        code -> new MethodBody(code, function).emit(function));
            }
        });
    }

    private static MethodTypeDesc descriptor(Map<String, Object> function) {
        var results = children(function, "returns");
        ClassDesc resultType;
        if (results.size() == 1) {
            resultType = jvmType(text(results.getFirst(), "varType"));
        } else {
            for (var result : results) {
                if (!"int".equals(text(result, "varType")))
                    throw new IllegalArgumentException(result.get("line") + ":" + result.get("col")
                            + ": JVM ABI поддерживает множественный возврат только для результатов типа int");
            }
            resultType = TUPLE;
        }
        var parameters = children(function, "params").stream()
                .map(param -> jvmType(text(param, "varType"))).toList();
        return MethodTypeDesc.of(resultType, parameters);
    }

    private static ClassDesc jvmType(String funnyType) {
        return switch (funnyType) {
            case "int" -> CD_int;
            case "int[]" -> ARRAY;
            default -> throw new IllegalArgumentException("Неизвестный тип Funny: " + funnyType);
        };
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
                    new Slot(slots.size(), jvmType(type).equals(CD_int) ? TypeKind.INT : TypeKind.REFERENCE)));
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
                case "Assert", "Assume" -> { /* Verification annotations are checked by the front end. */ }
                default -> throw new IllegalStateException("Неизвестный оператор " + statement);
            }
        }

        private void assignment(List<Map<String, Object>> targets, Map<String, Object> value) {
            expression(value);
            if (targets.size() == 1) {
                store(text(targets.getFirst(), "name"));
                return;
            }
            for (int i = 0; i < targets.size(); i++) {
                code.dup().loadConstant(i).iaload();
                store(text(targets.get(i), "name"));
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
}

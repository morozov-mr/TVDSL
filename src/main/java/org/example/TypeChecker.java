package org.example;

import java.util.*;

import static org.example.Ast.*;

public class TypeChecker {
    private static final String INT = "int";
    private static final String ARRAY = "int[]";
    private static final String BOOL = "bool";
    private static final String ERROR = "error";

    private record Signature(List<String> parameters, List<String> results) {}

    private static final class Symbol {
        String type;
        final boolean readOnly;

        Symbol(String type, boolean readOnly) {
            this.type = type;
            this.readOnly = readOnly;
        }
    }

    private final List<String> errors;
    private final Map<String, Signature> signatures = new HashMap<>();

    public TypeChecker(List<String> errors) {
        this.errors = errors;
    }

    public void check(Map<String, Object> ast) {
        signatures.clear();
        var functions = children(ast, "functions");
        var formulas = children(ast, "formulas");
        for (var function : functions)
            register(function, types(children(function, "returns")));
        for (var formula : formulas)
            register(formula, List.of(BOOL));
        for (var formula : formulas)
            checkLogic(child(formula, "body"), parameterScope(formula), true);
        for (var function : functions)
            checkFunction(function);
    }

    private void register(Map<String, Object> declaration, List<String> resultTypes) {
        String name = text(declaration, "name");
        var signature = new Signature(types(children(declaration, "params")), resultTypes);
        if (signatures.putIfAbsent(name, signature) != null)
            error(declaration, "Дубликат имени '" + name + "'");
    }

    private List<String> types(List<Map<String, Object>> declarations) {
        return declarations.stream().map(declaration -> text(declaration, "varType")).toList();
    }

    private Map<String, Symbol> parameterScope(Map<String, Object> declaration) {
        Map<String, Symbol> scope = new LinkedHashMap<>();
        for (var parameter : children(declaration, "params"))
            declare(parameter, scope, true);
        return scope;
    }

    private void checkFunction(Map<String, Object> function) {
        var scope = parameterScope(function);
        checkLogic(child(function, "requires"), scope, true);
        for (var result : children(function, "returns"))
            declare(result, scope, false);
        checkLogic(child(function, "ensures"), scope, true);

        var locals = children(function, "uses");
        for (var local : locals)
            declare(local, scope, false);
        checkStatement(child(function, "body"), scope);
        for (var local : locals) {
            String name = text(local, "name");
            String type = scope.get(name).type;
            if (type == null)
                error(local, "Невозможно вывести тип для '" + name + "'");
            else
                local.put("resolvedType", type);
        }
        Map<String, String> variableTypes = new LinkedHashMap<>();
        scope.forEach((name, symbol) -> variableTypes.put(name, symbol.type));
        function.put("variableTypes", variableTypes);
    }

    private void declare(Map<String, Object> declaration, Map<String, Symbol> scope, boolean readOnly) {
        String name = text(declaration, "name");
        if (scope.putIfAbsent(name, new Symbol(text(declaration, "varType"), readOnly)) != null)
            error(declaration, "Повторное объявление переменной '" + name + "'");
    }

    private void checkStatement(Map<String, Object> statement, Map<String, Symbol> scope) {
        if (statement == null) return;
        switch (text(statement, "type")) {
            case "Block" -> {
                for (var nested : children(statement, "statements"))
                    checkStatement(nested, scope);
            }
            case "If" -> {
                checkLogic(child(statement, "condition"), scope, false);
                checkStatement(child(statement, "then"), scope);
                checkStatement(child(statement, "else"), scope);
            }
            case "While" -> {
                checkLogic(child(statement, "condition"), scope, false);
                checkLogic(child(statement, "invariant"), scope, true);
                checkStatement(child(statement, "body"), scope);
            }
            case "Assert", "Assume" -> checkLogic(child(statement, "predicate"), scope, true);
            case "Assignment" -> checkAssignment(statement, scope);
            default -> throw new IllegalStateException("Неизвестный оператор " + statement);
        }
    }

    private void checkAssignment(Map<String, Object> statement, Map<String, Symbol> scope) {
        var targets = children(statement, "targets");
        var value = child(statement, "value");
        if (targets.size() == 1) {
            if ("ArrayUpdate".equals(text(value, "type"))) {
                String name = text(targets.getFirst(), "name");
                scope.computeIfAbsent(name, ignored -> new Symbol(null, false));
            }
            assign(targets.getFirst(), checkExpression(value, scope), scope);
            return;
        }
        var signature = checkCall(value, scope, false);
        if (signature == null) return;
        if (signature.results.size() != targets.size()) {
            error(value, "Число результатов: ожидается " + targets.size() + ", получено " + signature.results.size());
            return;
        }
        for (int i = 0; i < targets.size(); i++)
            assign(targets.get(i), signature.results.get(i), scope);
    }

    private void assign(Map<String, Object> target, String type, Map<String, Symbol> scope) {
        String name = text(target, "name");
        Symbol symbol = scope.computeIfAbsent(name, ignored -> new Symbol(null, false));
        if (symbol.readOnly)
            error(target, "Запись в параметр '" + name + "'");
        if (!ERROR.equals(type)) {
            if (symbol.type == null)
                symbol.type = type;
            else
                requireType(target, symbol.type, type);
        }
        target.put("resolvedType", symbol.type == null ? ERROR : symbol.type);
    }

    private String checkExpression(Map<String, Object> expression, Map<String, Symbol> scope) {
        String type = switch (text(expression, "type")) {
            case "IntLiteral" -> INT;
            case "BoolLiteral" -> {
                error(expression, "Логическая константа допустима только в условии или предикате");
                yield ERROR;
            }
            case "Variable" -> variableType(expression, scope);
            case "UnaryOp" -> {
                checkType(child(expression, "operand"), INT, scope);
                yield INT;
            }
            case "BinaryOp" -> {
                checkType(child(expression, "left"), INT, scope);
                checkType(child(expression, "right"), INT, scope);
                yield INT;
            }
            case "Length" -> {
                checkType(child(expression, "expression"), ARRAY, scope);
                yield INT;
            }
            case "ArrayAccess" -> {
                checkType(child(expression, "array"), ARRAY, scope);
                checkType(child(expression, "index"), INT, scope);
                yield INT;
            }
            case "ArrayUpdate" -> {
                checkType(child(expression, "array"), ARRAY, scope);
                checkType(child(expression, "index"), INT, scope);
                checkType(child(expression, "value"), INT, scope);
                yield ARRAY;
            }
            case "FunctionCall" -> {
                Signature signature = checkCall(expression, scope, false);
                if (signature == null) yield ERROR;
                if (signature.results.size() != 1) {
                    error(expression, "Множественный возврат требует кортежного присваивания");
                    yield ERROR;
                }
                yield signature.results.getFirst();
            }
            default -> throw new IllegalStateException("Неизвестное выражение " + expression);
        };
        expression.put("resolvedType", type);
        return type;
    }

    private String variableType(Map<String, Object> expression, Map<String, Symbol> scope) {
        String name = text(expression, "name");
        Symbol symbol = scope.get(name);
        if (symbol == null)
            error(expression, "Необъявленная переменная '" + name + "'");
        else if (symbol.type == null)
            error(expression, "Не выведен тип переменной '" + name + "'");
        else
            return symbol.type;
        return ERROR;
    }

    private void checkType(Map<String, Object> expression, String expected, Map<String, Symbol> scope) {
        if (ARRAY.equals(expected) && "Variable".equals(text(expression, "type"))) {
            Symbol symbol = scope.get(text(expression, "name"));
            if (symbol != null && symbol.type == null)
                symbol.type = ARRAY;
        }
        requireType(expression, expected, checkExpression(expression, scope));
    }

    private void requireType(Map<String, Object> node, String expected, String actual) {
        if (!ERROR.equals(actual) && !expected.equals(actual))
            error(node, "Ожидается " + expected + ", получено " + actual);
    }

    private Signature checkCall(Map<String, Object> call, Map<String, Symbol> scope, boolean formula) {
        String name = text(call, "function");
        Signature signature = signatures.get(name);
        if (signature == null || formula != signature.results.equals(List.of(BOOL))) {
            error(call, (formula ? "Неопределённая формула '" : "Неопределённая функция '") + name + "'");
            return null;
        }
        var arguments = children(call, "arguments");
        if (arguments.size() != signature.parameters.size()) {
            error(call, "Число аргументов: ожидается " + signature.parameters.size() + ", получено " + arguments.size());
            return null;
        }
        for (int i = 0; i < arguments.size(); i++)
            checkType(arguments.get(i), signature.parameters.get(i), scope);
        return signature;
    }

    private void checkLogic(Map<String, Object> expression, Map<String, Symbol> scope, boolean predicate) {
        if (expression == null) return;
        switch (text(expression, "type")) {
            case "BoolLiteral" -> {}
            case "BinaryOp" -> {
                var left = child(expression, "left");
                var right = child(expression, "right");
                switch (text(expression, "operator")) {
                    case "and", "or", "->" -> {
                        checkLogic(left, scope, predicate);
                        checkLogic(right, scope, predicate);
                    }
                    default -> {
                        checkType(left, INT, scope);
                        checkType(right, INT, scope);
                    }
                }
            }
            case "UnaryOp" -> checkLogic(child(expression, "operand"), scope, predicate);
            case "Quantifier" -> {
                var nested = new LinkedHashMap<>(scope);
                declare(child(expression, "param"), nested, true);
                checkLogic(child(expression, "body"), nested, true);
            }
            case "FormulaRef" -> checkCall(expression, scope, true);
            default -> error(expression, predicate ? "Ожидался предикат" : "Ожидалось условие");
        }
        expression.put("resolvedType", BOOL);
    }

    private void error(Map<String, Object> node, String message) {
        errors.add(node.get("line") + ":" + node.get("col") + ": " + message);
    }
}

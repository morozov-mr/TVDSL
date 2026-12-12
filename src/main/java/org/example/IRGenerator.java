package org.example;

import java.util.*;

@SuppressWarnings("unchecked")
public class IRGenerator {
    private IR.Program prog;

    public List<IR.Program> generate(Map<String, Object> ast) {
        List<IR.Program> out = new ArrayList<>();
        List<Map<String, Object>> funcs = (List<Map<String, Object>>) ast.get("functions");
        if (funcs != null)
            for (Map<String, Object> f : funcs)
                out.add(genFunction(f));
        return out;
    }

    private IR.Program genFunction(Map<String, Object> f) {
        prog = new IR.Program();
        prog.name = (String) f.get("name");
        List<Map<String, Object>> returns = (List<Map<String, Object>>) f.get("returns");
        List<Map<String, Object>> params = (List<Map<String, Object>>) f.get("params");
        if (params != null)
            for (Map<String, Object> p : params)
                prog.paramNames.add((String) p.get("name"));
        if (returns != null)
            for (Map<String, Object> r : returns)
                prog.returnNames.add((String) r.get("name"));
        genStmt((Map<String, Object>) f.get("body"));
        prog.code.add(IR.Instr.ret(prog.returnNames));
        return prog;
    }

    private String genExpr(Map<String, Object> e) {
        if (e == null)
            return null;
        String t = (String) e.get("type");
        switch (t) {
            case "IntLiteral": {
                String d = prog.newTmp();
                prog.code.add(IR.Instr.constInt(d, ((Number) e.get("value")).intValue()));
                return d;
            }
            case "BoolLiteral": {
                String d = prog.newTmp();
                prog.code.add(IR.Instr.constBool(d, (Boolean) e.get("value")));
                return d;
            }
            case "Variable":
                return (String) e.get("name");
            case "UnaryOp": {
                String a = genExpr((Map<String, Object>) e.get("operand"));
                String op = (String) e.get("operator");
                String d = prog.newTmp();
                IR.Op irOp = op.equals("not") ? IR.Op.NOT : IR.Op.NEG;
                prog.code.add(IR.Instr.un(irOp, d, a));
                return d;
            }
            case "BinaryOp": {
                String a = genExpr((Map<String, Object>) e.get("left"));
                String b = genExpr((Map<String, Object>) e.get("right"));
                String op = (String) e.get("operator");
                IR.Op irOp = mapBin(op);
                String d = prog.newTmp();
                prog.code.add(IR.Instr.bin(irOp, d, a, b));
                return d;
            }
            case "ArrayAccess": {
                String arr = genExpr((Map<String, Object>) e.get("array"));
                String idx = genExpr((Map<String, Object>) e.get("index"));
                String d = prog.newTmp();
                IR.Instr i = new IR.Instr(IR.Op.ARRAY_GET);
                i.dst = d;
                i.a = arr;
                i.b = idx;
                prog.code.add(i);
                return d;
            }
            case "Length": {
                String a = genExpr((Map<String, Object>) e.get("expression"));
                String d = prog.newTmp();
                prog.code.add(IR.Instr.un(IR.Op.LENGTH, d, a));
                return d;
            }
            case "FunctionCall": {
                return genCallResult(genCall(e), 0);
            }
        }
        return null;
    }

    private String genCall(Map<String, Object> call) {
        List<Map<String, Object>> args = (List<Map<String, Object>>) call.get("arguments");
        List<String> argVals = new ArrayList<>();
        if (args != null)
            for (Map<String, Object> arg : args)
                argVals.add(genExpr(arg));
        for (String value : argVals) {
            prog.code.add(IR.Instr.un(IR.Op.PARAM, null, value));
        }
        String tuple = prog.newTmp();
        prog.code.add(IR.Instr.call(tuple, (String) call.get("function"), argVals.size()));
        return tuple;
    }

    private String genCallResult(String tuple, int index) {
        String result = prog.newTmp();
        prog.code.add(IR.Instr.callResult(result, tuple, index));
        return result;
    }

    private IR.Op mapBin(String op) {
        return switch (op) {
            case "-" -> IR.Op.SUB;
            case "*" -> IR.Op.MUL;
            case "/" -> IR.Op.DIV;
            case "==" -> IR.Op.EQ;
            case "!=" -> IR.Op.NE;
            case "<" -> IR.Op.LT;
            case "<=" -> IR.Op.LE;
            case ">" -> IR.Op.GT;
            case ">=" -> IR.Op.GE;
            case "and" -> IR.Op.AND;
            case "or" -> IR.Op.OR;
            case "->" -> IR.Op.IMPLIES;
            default -> IR.Op.ADD;
        };
    }

    private void genStmt(Map<String, Object> s) {
        if (s == null)
            return;
        String t = (String) s.get("type");
        switch (t) {
            case "Block": {
                List<Map<String, Object>> stmts = (List<Map<String, Object>>) s.get("statements");
                if (stmts != null)
                    for (Map<String, Object> st : stmts)
                        genStmt(st);
                break;
            }
            case "Assignment": {
                List<Map<String, Object>> targets = (List<Map<String, Object>>) s.get("targets");
                Map<String, Object> val = (Map<String, Object>) s.get("value");
                if (targets.size() == 1) {
                    if ("ArrayUpdate".equals(val.get("type"))) {
                        String array = (String) targets.getFirst().get("name");
                        String index = genExpr(Ast.child(val, "index"));
                        String element = genExpr(Ast.child(val, "value"));
                        prog.code.add(IR.Instr.bin(IR.Op.ARRAY_SET, array, index, element));
                    } else {
                        genAssignTarget(targets.getFirst(), genExpr(val));
                    }
                } else {
                    String tuple = genCall(val);
                    for (int i = 0; i < targets.size(); i++)
                        genAssignTarget(targets.get(i), genCallResult(tuple, i));
                }
                break;
            }
            case "If": {
                String cond = genExpr((Map<String, Object>) s.get("condition"));
                String elseL = prog.newLabel();
                String endL = prog.newLabel();
                prog.code.add(IR.Instr.branch(cond, elseL));
                genStmt((Map<String, Object>) s.get("then"));
                prog.code.add(IR.Instr.jump(endL));
                prog.code.add(IR.Instr.label(elseL));
                if (s.get("else") != null)
                    genStmt((Map<String, Object>) s.get("else"));
                prog.code.add(IR.Instr.label(endL));
                break;
            }
            case "While": {
                String startL = prog.newLabel();
                String endL = prog.newLabel();
                prog.code.add(IR.Instr.label(startL));
                String cond = genExpr((Map<String, Object>) s.get("condition"));
                prog.code.add(IR.Instr.branch(cond, endL));
                genStmt((Map<String, Object>) s.get("body"));
                prog.code.add(IR.Instr.jump(startL));
                prog.code.add(IR.Instr.label(endL));
                break;
            }
            case "Assert": case "Assume": {
                Map<String, Object> predicate = Ast.child(s, "predicate");
                if (!isExecutablePredicate(predicate)) break;
                String a = genExpr(predicate);
                IR.Instr i = new IR.Instr(t.equals("Assert") ? IR.Op.ASSERT : IR.Op.ASSUME);
                i.a = a;
                prog.code.add(i);
                break;
            }
        }
    }

    private boolean isExecutablePredicate(Map<String, Object> expr) {
        return switch (Ast.text(expr, "type")) {
            case "FormulaRef", "Quantifier" -> false;
            case "BinaryOp" -> isExecutablePredicate(Ast.child(expr, "left"))
                    && isExecutablePredicate(Ast.child(expr, "right"));
            case "UnaryOp" -> isExecutablePredicate(Ast.child(expr, "operand"));
            default -> true;
        };
    }

    private void genAssignTarget(Map<String, Object> target, String v) {
        prog.code.add(IR.Instr.un(IR.Op.COPY, (String) target.get("name"), v));
    }
}

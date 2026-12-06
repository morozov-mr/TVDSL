package org.example;

import java.util.*;

public class Optimizer {
    public boolean constantPropagation = true;
    public boolean algebraicSimplify = true;
    public boolean deadCodeElimination = true;
    public boolean cse = true;
    public int constFolded = 0, simplified = 0, eliminated = 0, cseReplaced = 0;

    public IR.Program optimize(IR.Program p, CFG cfg) {
        for (CFG.Block b : cfg.blocks) {
            if (constantPropagation || algebraicSimplify) optimizeConstants(b);
            if (cse) localCSE(b);
        }
        if (deadCodeElimination) globalTempDCE(cfg);
        p.code = cfg.toCode();
        return p;
    }

    private static final class Constant {
        final long value;
        final boolean bool;
        Constant(long value, boolean bool) { this.value = value; this.bool = bool; }
    }

    private void optimizeConstants(CFG.Block block) {
        Map<String, Constant> constants = new HashMap<>();
        for (int i = 0; i < block.instrs.size(); i++) {
            IR.Instr in = block.instrs.get(i);
            if (in.op == IR.Op.LABEL) continue;
            Constant ca = constants.get(in.a), cb = constants.get(in.b);
            IR.Instr replacement = null;

            if (in.op == IR.Op.CONST) {
                constants.put(in.dst, new Constant(in.iconst, in.bconst));
                continue;
            }

            if (in.op == IR.Op.COPY) {
                if (constantPropagation && ca != null) replacement = makeConst(in.dst, ca);
                constants.remove(in.dst);
                if (ca != null) constants.put(in.dst, ca);
            } else if (constantPropagation && in.dst != null) {
                Constant folded = evaluate(in, ca, cb);
                if (folded != null) {
                    replacement = makeConst(in.dst, folded);
                    constants.put(in.dst, folded);
                    constFolded++;
                } else {
                    constants.remove(in.dst);
                }
            } else if (in.dst != null) {
                constants.remove(in.dst);
            }

            if (replacement != null) {
                block.instrs.set(i, replacement);
                continue;
            }

            if (algebraicSimplify && in.dst != null) {
                IR.Instr simp = simplify(in, ca, cb);
                if (simp != null) {
                    block.instrs.set(i, simp);
                    simplified++;
                    Constant value = simp.op == IR.Op.CONST
                            ? new Constant(simp.iconst, simp.bconst) : null;
                    constants.remove(in.dst);
                    if (value != null) constants.put(in.dst, value);
                }
            }
        }
    }

    private IR.Instr makeConst(String dst, Constant c) {
        return c.bool ? IR.Instr.constBool(dst, c.value != 0) : IR.Instr.constInt(dst, c.value);
    }

    private Constant evaluate(IR.Instr in, Constant a, Constant b) {
        if (a == null) return null;
        long x = a.value, y = b == null ? 0 : b.value, z;
        switch (in.op) {
            case NEG: return a.bool ? null : new Constant((int) (-x), false);
            case NOT: return new Constant(x == 0 ? 1 : 0, true);
            default: break;
        }
        if (b == null) return null;
        switch (in.op) {
            case ADD: z=x+y; break; case SUB: z=x-y; break; case MUL: z=x*y; break;
            case DIV: if (y == 0) return null; z=x/y; break;
            case EQ: z=x==y?1:0; return new Constant(z,true);
            case NE: z=x!=y?1:0; return new Constant(z,true);
            case LT: z=x<y?1:0; return new Constant(z,true);
            case LE: z=x<=y?1:0; return new Constant(z,true);
            case GT: z=x>y?1:0; return new Constant(z,true);
            case GE: z=x>=y?1:0; return new Constant(z,true);
            case AND: z=(x!=0 && y!=0)?1:0; return new Constant(z,true);
            case OR: z=(x!=0 || y!=0)?1:0; return new Constant(z,true);
            case IMPLIES: z=(x==0 || y!=0)?1:0; return new Constant(z,true);
            default: return null;
        }
        return new Constant((int) z, false);
    }

    private IR.Instr simplify(IR.Instr in, Constant a, Constant b) {
        String src = null;
        if ((in.op == IR.Op.ADD || in.op == IR.Op.SUB) && b != null && !b.bool && b.value == 0)
            src = in.a;
        else if (in.op == IR.Op.ADD && a != null && !a.bool && a.value == 0)
            src = in.b;
        else if (in.op == IR.Op.MUL && b != null && !b.bool && b.value == 1)
            src = in.a;
        else if (in.op == IR.Op.MUL && a != null && !a.bool && a.value == 1)
            src = in.b;
        else if (in.op == IR.Op.MUL && ((a != null && a.value == 0) || (b != null && b.value == 0)))
            return IR.Instr.constInt(in.dst, 0);
        else if (in.op == IR.Op.SUB && Objects.equals(in.a, in.b))
            return IR.Instr.constInt(in.dst, 0);
        else if (in.op == IR.Op.AND && ((a != null && a.value == 0) || (b != null && b.value == 0)))
            return IR.Instr.constBool(in.dst, false);
        else if (in.op == IR.Op.OR && ((a != null && a.value != 0) || (b != null && b.value != 0)))
            return IR.Instr.constBool(in.dst, true);
        else if (in.op == IR.Op.AND && a != null && a.value != 0) src = in.b;
        else if (in.op == IR.Op.AND && b != null && b.value != 0) src = in.a;
        else if (in.op == IR.Op.OR && a != null && a.value == 0) src = in.b;
        else if (in.op == IR.Op.OR && b != null && b.value == 0) src = in.a;
        if (src == null) return null;
        IR.Instr copy = new IR.Instr(IR.Op.COPY); copy.dst = in.dst; copy.a = src;
        return copy;
    }

    private void localCSE(CFG.Block block) {
        Map<String,String> expressions = new HashMap<>();
        for (int i=0; i<block.instrs.size(); i++) {
            IR.Instr in=block.instrs.get(i);
            if (in.op == IR.Op.LABEL || in.op == IR.Op.JUMP || in.op == IR.Op.BRANCH || in.op == IR.Op.RET)
                continue;
            if (in.op == IR.Op.COPY || in.op == IR.Op.CONST || in.op == IR.Op.CALL ||
                    in.op == IR.Op.CALL_RESULT || in.op == IR.Op.ARRAY_GET ||
                    in.op == IR.Op.ARRAY_SET || in.op == IR.Op.PARAM) {
                expressions.clear();
                continue;
            }
            if (in.dst == null || in.a == null) continue;
            String a=in.a, operandB=in.b;
            boolean commutative = in.op == IR.Op.ADD || in.op == IR.Op.MUL ||
                    in.op == IR.Op.EQ || in.op == IR.Op.NE ||
                    in.op == IR.Op.AND || in.op == IR.Op.OR;
            if (commutative && operandB != null && a.compareTo(operandB)>0) {
                String t=a; a=operandB; operandB=t;
            }
            String key=in.op+"|"+a+"|"+operandB;
            String previous=expressions.get(key);
            if (previous != null) {
                IR.Instr cp=new IR.Instr(IR.Op.COPY); cp.dst=in.dst; cp.a=previous;
                block.instrs.set(i, cp);
                cseReplaced++;
            } else expressions.put(key,in.dst);
        }
    }

    private void globalTempDCE(CFG cfg) {
        boolean changed;
        do {
            Set<String> used = new HashSet<>();
            for (CFG.Block b : cfg.blocks) for (IR.Instr in : b.instrs) {
                used.addAll(in.operands());
            }
            changed=false;
            for (CFG.Block b : cfg.blocks) {
                for (int i=b.instrs.size()-1; i>=0; i--) {
                    IR.Instr in=b.instrs.get(i);
                    if (in.dst != null && in.dst.startsWith("$t") && !used.contains(in.dst)
                            && !mustExecute(in)) {
                        b.instrs.remove(i); eliminated++; changed=true;
                    }
                }
            }
        } while(changed);
    }

    private boolean mustExecute(IR.Instr in) {
        switch(in.op) {
            case CALL: case RET: case ARRAY_SET: case ASSERT: case ASSUME:
            // These operations can fail even when their result is unused.
            case DIV: case ARRAY_GET: case LENGTH:
            case JUMP: case BRANCH: case LABEL: case PARAM: return true;
            default: return false;
        }
    }
}

package org.example;

import java.util.*;

public class CFG {
    public static class Block {
        public String label;
        public List<IR.Instr> instrs = new ArrayList<>();
        public List<Block> succ = new ArrayList<>();
        public List<Block> pred = new ArrayList<>();
        Block(String label) { this.label = label; }
        @Override public String toString() {
            StringBuilder sb = new StringBuilder(label + ":\n");
            for (IR.Instr i : instrs) sb.append("  ").append(i).append("\n");
            if (!succ.isEmpty()) {
                sb.append("  -> ");
                for (Block b : succ) sb.append(b.label).append(" ");
                sb.append("\n");
            }
            return sb.toString();
        }
    }

    public List<Block> blocks = new ArrayList<>();
    public Block entry;

    public static CFG build(IR.Program p) {
        CFG cfg = new CFG();
        Block current = null;
        int synthetic = 0;
        Map<String, Block> labels = new LinkedHashMap<>();

        for (IR.Instr in : p.code) {
            if (in.op == IR.Op.LABEL) {
                if (current == null || !endsBlock(current)) {
                    // A label starts a new block; an unterminated predecessor falls through.
                }
                current = new Block(in.label);
                cfg.blocks.add(current);
                labels.put(in.label, current);
                current.instrs.add(in);
            } else {
                if (current == null || endsBlock(current)) {
                    current = new Block("B" + synthetic++);
                    cfg.blocks.add(current);
                }
                current.instrs.add(in);
            }
        }
        if (cfg.blocks.isEmpty()) {
            current = new Block("B0");
            cfg.blocks.add(current);
        }
        cfg.entry = cfg.blocks.get(0);

        for (int i = 0; i < cfg.blocks.size(); i++) {
            Block b = cfg.blocks.get(i);
            IR.Instr last = lastExecutable(b);
            if (last != null && last.op == IR.Op.JUMP) {
                Block target = labels.get(last.label);
                if (target != null) cfg.addEdge(b, target);
            } else if (last != null && last.op == IR.Op.BRANCH) {
                Block target = labels.get(last.label);
                if (target != null) cfg.addEdge(b, target);
                if (i + 1 < cfg.blocks.size()) cfg.addEdge(b, cfg.blocks.get(i + 1));
            } else if (last == null || last.op != IR.Op.RET) {
                if (i + 1 < cfg.blocks.size()) cfg.addEdge(b, cfg.blocks.get(i + 1));
            }
        }
        return cfg;
    }

    private static boolean endsBlock(Block b) {
        IR.Instr last = lastExecutable(b);
        return last != null && (last.op == IR.Op.JUMP || last.op == IR.Op.BRANCH || last.op == IR.Op.RET);
    }

    private static IR.Instr lastExecutable(Block b) {
        for (int i = b.instrs.size() - 1; i >= 0; i--)
            if (b.instrs.get(i).op != IR.Op.LABEL) return b.instrs.get(i);
        return null;
    }

    private void addEdge(Block from, Block to) {
        if (!from.succ.contains(to)) from.succ.add(to);
        if (!to.pred.contains(from)) to.pred.add(from);
    }

    public List<IR.Instr> toCode() {
        List<IR.Instr> result = new ArrayList<>();
        for (Block b : blocks) result.addAll(b.instrs);
        return result;
    }

    public String toDot() {
        StringBuilder sb = new StringBuilder("digraph CFG {\n");
        for (Block b : blocks) {
            sb.append("  \"").append(b.label).append("\" [label=\"").append(b.label).append("\\n");
            for (int i = 0; i < Math.min(b.instrs.size(), 6); i++)
                sb.append(b.instrs.get(i).toString().replace("\"", "'")).append("\\l");
            sb.append("\"];\n");
        }
        for (Block b : blocks) for (Block s : b.succ)
            sb.append("  \"").append(b.label).append("\" -> \"").append(s.label).append("\";\n");
        return sb.append("}\n").toString();
    }
}

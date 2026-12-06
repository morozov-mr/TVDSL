package org.example;

import java.util.List;
import java.util.Map;

final class Ast {
    private Ast() {}

    static String text(Map<String, Object> node, String key) {
        return (String) node.get(key);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> child(Map<String, Object> node, String key) {
        return (Map<String, Object>) node.get(key);
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> children(Map<String, Object> node, String key) {
        return (List<Map<String, Object>>) node.getOrDefault(key, List.of());
    }
}

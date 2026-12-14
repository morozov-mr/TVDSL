package org.example;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Loads a generated module and invokes one exported Funny function. */
final class FunnyRunner {
    private FunnyRunner() {}

    static final class ExecutionException extends Exception {
        ExecutionException(Throwable cause) {
            super(cause);
        }
    }

    static Object invoke(String className, byte[] bytecode, String functionName, List<String> arguments)
            throws ReflectiveOperationException, ExecutionException {
        return invoke(className, Map.of(className, bytecode), functionName, arguments);
    }

    static Object invoke(String className, Map<String, byte[]> classes, String functionName, List<String> arguments)
            throws ReflectiveOperationException, ExecutionException {
        ClassLoader loader = new ClassLoader(FunnyRunner.class.getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                byte[] bytecode = classes.get(name);
                if (bytecode != null) return defineClass(name, bytecode, 0, bytecode.length);
                return super.findClass(name);
            }
        };
        Class<?> module = Class.forName(className, true, loader);
        Method function = Arrays.stream(module.getMethods())
                .filter(method -> method.getName().equals(functionName))
                .filter(method -> Modifier.isStatic(method.getModifiers()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Функция '" + functionName + "' не найдена в классе " + className));
        if (function.getParameterCount() != arguments.size()) {
            throw new IllegalArgumentException("Число аргументов: ожидается "
                    + function.getParameterCount() + ", получено " + arguments.size());
        }

        Class<?>[] parameterTypes = function.getParameterTypes();
        Object[] values = new Object[arguments.size()];
        for (int i = 0; i < values.length; i++)
            values[i] = parseArgument(arguments.get(i), parameterTypes[i], i + 1);
        try {
            return function.invoke(null, values);
        } catch (InvocationTargetException error) {
            throw new ExecutionException(error.getCause());
        }
    }

    static String format(Object value) throws ReflectiveOperationException {
        if (value instanceof Integer) return value.toString();
        if (value instanceof int[] tuple)
            return Arrays.stream(tuple).mapToObj(String::valueOf)
                    .collect(Collectors.joining(", ", "[", "]"));
        if (value != null && value.getClass().getName().equals("ImmutableIntArray")) {
            int length = (Integer) value.getClass().getMethod("length").invoke(value);
            Method get = value.getClass().getMethod("get", int.class);
            List<String> elements = new ArrayList<>(length);
            for (int i = 0; i < length; i++) elements.add(get.invoke(value, i).toString());
            return "[" + String.join(", ", elements) + "]";
        }
        if (value != null && Modifier.isPublic(value.getClass().getModifiers())
                && value.getClass().getFields().length > 0) {
            List<String> fields = new ArrayList<>();
            for (Field field : value.getClass().getFields()) fields.add(format(field.get(value)));
            return "[" + String.join(", ", fields) + "]";
        }
        throw new IllegalArgumentException("Неподдерживаемый результат JVM: " + value);
    }

    private static Object parseArgument(String text, Class<?> type, int position)
            throws ReflectiveOperationException {
        if (type == int.class) {
            try {
                return Integer.parseInt(text);
            } catch (NumberFormatException error) {
                throw new IllegalArgumentException("Аргумент " + position + ": ожидался int, получено '" + text + "'");
            }
        }
        if (type.getName().equals("ImmutableIntArray")) {
            int[] elements = parseArray(text, position);
            try {
                return type.getMethod("of", int[].class).invoke(null, (Object) elements);
            } catch (InvocationTargetException error) {
                throw new IllegalArgumentException("Не удалось создать массив для аргумента " + position, error);
            }
        }
        throw new IllegalArgumentException("Неподдерживаемый тип аргумента " + position + ": " + type.getTypeName());
    }

    private static int[] parseArray(String text, int position) {
        String value = text.trim();
        if (!value.startsWith("[") || !value.endsWith("]"))
            throw new IllegalArgumentException("Аргумент " + position
                    + ": ожидался массив в формате [1,2,3], получено '" + text + "'");
        String body = value.substring(1, value.length() - 1).trim();
        if (body.isEmpty()) return new int[0];
        String[] items = body.split(",", -1);
        int[] result = new int[items.length];
        for (int i = 0; i < items.length; i++) {
            try {
                result[i] = Integer.parseInt(items[i].trim());
            } catch (NumberFormatException error) {
                throw new IllegalArgumentException("Аргумент " + position + ": неверный элемент массива '"
                        + items[i].trim() + "'");
            }
        }
        return result;
    }
}

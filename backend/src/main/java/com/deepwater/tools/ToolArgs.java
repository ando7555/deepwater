package com.deepwater.tools;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Builds JSON Schemas for tool arguments and reads the arguments a model sent. Models are lenient with types
 * (small ones send numbers as text), so readers accept both forms; a missing required value is a 400 the model can
 * read and correct.
 */
public final class ToolArgs {
    private ToolArgs() {}

    public static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    public static Map<String, Object> prop(String type, String description) {
        return Map.of("type", type, "description", description);
    }

    public static String text(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (!(value instanceof String s) || s.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "\"" + name + "\" is required.");
        return s;
    }

    public static String optional(Map<String, Object> args, String name) {
        return args.get(name) instanceof String s && !s.isBlank() ? s : null;
    }

    public static List<String> strings(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (!(value instanceof List<?> list))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, name + " must be a list of strings.");
        return list.stream().map(String::valueOf).toList();
    }

    public static Integer integer(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value instanceof Number n) return n.intValue();
        if (value instanceof String text && text.strip().matches("-?\\d{1,9}")) return Integer.valueOf(text.strip());
        return null; // small local models sometimes send numbers as text
    }

    public static Boolean bool(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value instanceof Boolean b) return b;
        if (value instanceof String text && (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")))
            return Boolean.valueOf(text);
        return null;
    }
}

package com.agentfun.core;

import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolUnion;

import java.io.File;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * The agent's tools: what the model may ask for, and the Java code that answers.
 * To add a tool: describe it in {@link #definitions()} and handle its name in {@link #execute}.
 */
final class Tools {

    record Result(String text, boolean isError) {
    }

    private final Path workspace;

    /** @param workspace the only folder {@code list_directory_files} may look into */
    Tools(Path workspace) {
        this.workspace = workspace;
    }

    List<ToolUnion> definitions() {
        Tool calculator = Tool.builder()
                .name("calculate")
                .description("Perform a mathematical calculation. Input should be a simple math expression like 'sqrt(50176) + 42' or '15 * 8'.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("expression", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "The mathematical expression to evaluate")))
                                .build())
                        .required(List.of("expression"))
                        .build())
                .build();

        Tool time = Tool.builder()
                .name("get_current_time")
                .description("Get current local date and time.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder().build())
                        .build())
                .build();

        Tool listFiles = Tool.builder()
                .name("list_directory_files")
                .description("List files in a specified directory path relative to current workspace.")
                .inputSchema(Tool.InputSchema.builder()
                        .properties(Tool.InputSchema.Properties.builder()
                                .putAdditionalProperty("relative_path", JsonValue.from(Map.of(
                                        "type", "string",
                                        "description", "Relative directory path (e.g. '.' or 'src') - strictly bounded to current directory.")))
                                .build())
                        .required(List.of("relative_path"))
                        .build())
                .build();

        return List.of(ToolUnion.ofTool(calculator), ToolUnion.ofTool(time), ToolUnion.ofTool(listFiles));
    }

    // JsonValue extends the SDK's JsonField as a raw type, so its accessors return a raw
    // Optional; the casts below restore the types the SDK documents.
    @SuppressWarnings("unchecked")
    Result execute(String name, JsonValue input) {
        Map<String, JsonValue> args = (Map<String, JsonValue>) input.asObject().orElse(Map.of());
        try {
            return switch (name) {
                case "get_current_time" ->
                        ok(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
                case "calculate" -> ok(evaluateMath(text(args, "expression", "")));
                case "list_directory_files" -> listSafeFiles(text(args, "relative_path", "."));
                default -> error("Unknown tool name '" + name + "'");
            };
        } catch (Exception e) {
            return error("Error executing tool " + name + ": " + e.getMessage());
        }
    }

    private static String text(Map<String, JsonValue> args, String key, String fallback) {
        JsonValue value = args.get(key);
        return value == null ? fallback : (String) value.asString().orElse(fallback);
    }

    private static Result ok(String text) {
        return new Result(text, false);
    }

    private static Result error(String text) {
        return new Result(text, true);
    }

    /** Handles sqrt(...), + and * only. Anything else fails and is reported as a tool error. */
    private static String evaluateMath(String expr) {
        expr = expr.replaceAll("\\s+", "").toLowerCase();
        if (expr.startsWith("sqrt(") && expr.endsWith(")")) {
            double inner = Double.parseDouble(expr.substring(5, expr.length() - 1));
            return String.valueOf(Math.sqrt(inner));
        } else if (expr.contains("+")) {
            String[] parts = expr.split("\\+", 2);
            return String.valueOf(Double.parseDouble(evaluateMath(parts[0])) + Double.parseDouble(evaluateMath(parts[1])));
        } else if (expr.contains("*")) {
            String[] parts = expr.split("\\*", 2);
            return String.valueOf(Double.parseDouble(evaluateMath(parts[0])) * Double.parseDouble(evaluateMath(parts[1])));
        }
        return String.valueOf(Double.parseDouble(expr));
    }

    /** Lists a folder, refusing any path that leads outside the workspace (no ../../ escapes). */
    private Result listSafeFiles(String relPath) {
        try {
            Path base = workspace.toRealPath();
            Path target = base.resolve(relPath).normalize().toRealPath();
            if (!target.startsWith(base)) {
                return error("Security Error: Access denied outside workspace root.");
            }
            File[] files = target.toFile().listFiles();
            if (files == null) {
                return error("Directory empty or inaccessible.");
            }
            Arrays.sort(files, Comparator.comparing(File::getName));
            List<String> names = new ArrayList<>();
            for (File f : files) {
                names.add((f.isDirectory() ? "[DIR] " : "[FILE] ") + f.getName());
            }
            return ok(String.join(", ", names));
        } catch (Exception e) {
            return error("Error reading directory: " + e.getMessage());
        }
    }
}

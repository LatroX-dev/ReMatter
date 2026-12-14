package dev.latrox.rematter.client.ui;

import dev.latrox.rematter.client.UiIcon;
import dev.latrox.rematter.content.PipeDistributionMode;
import dev.latrox.rematter.content.PipeSideOverride;
import dev.latrox.rematter.content.RedstoneMode;
import dev.latrox.rematter.content.SecurityMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Regression guard: every DarkButton across all client screens must supply a non-blank name, description, and >=16px bounds. */
class DarkButtonTest {
    private static final Pattern CALL = Pattern.compile("DarkButton\\.(create|icon|labelIcon)\\s*\\(");
    private static final Pattern INT_LITERAL = Pattern.compile("\\d+");

    @Test void rejectsEmptyLabelOrTinyBoundsAndAcceptsPipeConnectorInitialLabels() {
        assertThrows(IllegalArgumentException.class, () ->
                DarkButton.labelIcon(UiIcon.EXCHANGE, Component.empty(), Component.literal("Hint"), 0, 0, 104, 18, b -> {}));
        assertThrows(IllegalArgumentException.class, () ->
                DarkButton.create(Component.literal("Label"), Component.empty(), 0, 0, 104, 18, b -> {}));
        assertThrows(IllegalArgumentException.class, () ->
                DarkButton.icon(UiIcon.SEARCH, Component.literal("Find"), Component.literal("Hint"), 0, 0, 15, 16, b -> {}));

        for (PipeSideOverride ov : PipeSideOverride.values()) {
            assertNotNull(DarkButton.labelIcon(UiIcon.EXCHANGE,
                    Component.translatable("port.rematter.pipe_mode." + ov.getSerializedName()),
                    Component.translatable("screen.rematter.pipe_connector.mode_hint"),
                    0, 0, 104, 18, b -> {}));
        }
        for (PipeDistributionMode dist : PipeDistributionMode.values()) {
            assertNotNull(DarkButton.labelIcon(UiIcon.LOOP, dist.label(),
                    Component.translatable("screen.rematter.pipe_connector.dist_hint"),
                    0, 0, 104, 18, b -> {}));
        }
        for (RedstoneMode rs : RedstoneMode.values()) {
            assertNotNull(DarkButton.labelIcon(UiIcon.REDSTONE,
                    Component.translatable("screen.rematter.redstone." + rs.getSerializedName()),
                    Component.translatable("screen.rematter.pipe_connector.redstone_hint"),
                    0, 0, 104, 18, b -> {}));
        }
        assertNotNull(DarkButton.labelIcon(UiIcon.SEARCH,
                Component.translatable("screen.rematter.pipe_connector.edit_filter", 0),
                Component.translatable("screen.rematter.pipe_connector.tab_filter_hint"),
                0, 0, 70, 18, b -> {}));
        assertNotNull(DarkButton.labelIcon(UiIcon.CLEAR,
                Component.translatable("screen.rematter.matter_void.blacklist"),
                Component.translatable("screen.rematter.pipe_connector.filter_mode_hint"),
                0, 0, 134, 16, b -> {}));
        for (SecurityMode sec : SecurityMode.values()) {
            assertNotNull(DarkButton.labelIcon(UiIcon.LOCKED,
                    Component.translatable("screen.rematter.security." + sec.getSerializedName()),
                    Component.translatable("screen.rematter.security_hint." + sec.getSerializedName()),
                    0, 0, 212, 18, b -> {}));
        }
    }

    @Test void noClientScreenPassesEmptyComponentOrUndersizedBoundsToDarkButton() throws IOException {
        Path clientRoot = Path.of("src/main/java/dev/latrox/rematter/client");
        List<String> failures = new ArrayList<>();
        int checked = 0;
        try (var stream = Files.walk(clientRoot)) {
            for (Path file : stream.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                String src = Files.readString(file);
                var m = CALL.matcher(src);
                while (m.find()) {
                    checked++;
                    String kind = m.group(1);
                    List<String> args = splitCallArgs(src, m.end() - 1);
                    int nameIdx = "create".equals(kind) ? 0 : 1;
                    int descIdx = nameIdx + 1;
                    int widthIdx = descIdx + 3;
                    int heightIdx = descIdx + 4;
                    int line = 1 + (int) src.substring(0, m.start()).chars().filter(c -> c == '\n').count();
                    if (args.size() <= heightIdx) {
                        failures.add(file.getFileName() + ":" + line + " could not parse DarkButton." + kind);
                        continue;
                    }
                    String name = args.get(nameIdx);
                    String desc = args.get(descIdx);
                    if (isEmptyComponentExpr(name)) {
                        failures.add(file.getFileName() + ":" + line + " DarkButton." + kind + " empty name: " + name);
                    }
                    if (isEmptyComponentExpr(desc)) {
                        failures.add(file.getFileName() + ":" + line + " DarkButton." + kind + " empty description: " + desc);
                    }
                    checkLiteralMinSize(file, line, kind, "width", args.get(widthIdx), failures);
                    checkLiteralMinSize(file, line, kind, "height", args.get(heightIdx), failures);
                }
            }
        }
        assertTrue(checked >= 150, "Expected to audit all client DarkButton calls, got " + checked);
        assertEquals(List.of(), failures, "Invalid DarkButton factory invocations");
    }

    private static boolean isEmptyComponentExpr(String expr) {
        String compact = expr.replaceAll("\\s+", "");
        return compact.equals("Component.empty()")
                || compact.equals("Component.literal(\"\")")
                || compact.equals("\"\"");
    }

    private static void checkLiteralMinSize(Path file, int line, String kind, String axis, String arg, List<String> failures) {
        String trimmed = arg.trim();
        if (INT_LITERAL.matcher(trimmed).matches() && Integer.parseInt(trimmed) < 16) {
            failures.add(file.getFileName() + ":" + line + " DarkButton." + kind + " " + axis + "=" + trimmed + " < 16");
        }
    }

    private static List<String> splitCallArgs(String src, int openParenIdx) {
        List<String> args = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int depth = 0;
        boolean inStr = false;
        boolean esc = false;
        for (int i = openParenIdx; i < src.length(); i++) {
            char ch = src.charAt(i);
            if (inStr) {
                cur.append(ch);
                if (esc) esc = false;
                else if (ch == '\\') esc = true;
                else if (ch == '"') inStr = false;
                continue;
            }
            if (ch == '"') {
                inStr = true;
                cur.append(ch);
            } else if (ch == '(') {
                depth++;
                if (depth > 1) cur.append(ch);
            } else if (ch == ')') {
                depth--;
                if (depth == 0) {
                    args.add(cur.toString().trim());
                    return args;
                }
                cur.append(ch);
            } else if (ch == ',' && depth == 1) {
                args.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        return args;
    }
}

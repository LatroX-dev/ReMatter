package dev.latrox.rematter.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Ensures device screens never auto-focus text inputs on open or typing;
 * input fields only take focus when the player clicks into them.
 */
class TextInputFocusTest {
    private static final Path CLIENT_DIR = Path.of("src/main/java/dev/latrox/rematter/client");
    private static final Pattern INITIAL_FOCUS_ARG = Pattern.compile("\\bsetInitialFocus\\s*\\(\\s*[^)\\s]");
    private static final Pattern NON_NULL_SET_FOCUSED = Pattern.compile("\\bsetFocused\\s*\\(\\s*(?!null\\s*\\))[^)\\s]");
    private static final Pattern OVERRIDES_NO_ARG_INITIAL_FOCUS = Pattern.compile("\\bprotected\\s+void\\s+setInitialFocus\\s*\\(\\s*\\)");

    @Test void noScreenAutoFocusesTextInputs() throws IOException {
        List<String> problems = new ArrayList<>();
        try (var files = Files.walk(CLIENT_DIR)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                String name = file.getFileName().toString();
                if (name.equals("TextInputFocus.java")) continue;
                String source = Files.readString(file);
                if (INITIAL_FOCUS_ARG.matcher(source).find()) {
                    problems.add(name + ": calls setInitialFocus(target)");
                }
                if (name.endsWith("Screen.java") && NON_NULL_SET_FOCUSED.matcher(source).find()) {
                    problems.add(name + ": calls setFocused(nonNull) directly");
                }
                boolean hostsTextInput = name.endsWith("Screen.java")
                        && (source.contains("new EditBox(")
                        || source.contains("new DeviceGeneralPanel(")
                        || source.contains("new MachineSettingsPanel("));
                if (hostsTextInput) {
                    boolean suppressesInitFocus = OVERRIDES_NO_ARG_INITIAL_FOCUS.matcher(source).find()
                            || source.contains("extends SubstanceScreenLayer");
                    if (!suppressesInitFocus) {
                        problems.add(name + ": missing setInitialFocus() override");
                    }
                    if (!source.contains("TextInputFocus.beforeMouseClick(")) {
                        problems.add(name + ": missing TextInputFocus.beforeMouseClick(...)");
                    }
                }
            }
        }
        assertEquals(List.of(), problems);
    }

    @Test void searchScreensSupportRightClickClear() throws IOException {
        List<String> searchScreens = List.of(
                "CellTransferScreen.java",
                "MachineScreen.java",
                "MatterCableRelayScreen.java",
                "MatterLevelEmitterScreen.java",
                "NetworkReservesScreen.java",
                "PrimalTargetScreen.java",
                "ProcessSelectionScreen.java",
                "TerminalRequestScreen.java"
        );
        List<String> missing = new ArrayList<>();
        for (String name : searchScreens) {
            String source = Files.readString(CLIENT_DIR.resolve(name));
            if (!source.contains("TextInputFocus.clickSearchInset(")) {
                missing.add(name);
            }
        }
        assertEquals(List.of(), missing);
    }
}

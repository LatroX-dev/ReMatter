package dev.latrox.rematter.client;

import dev.latrox.rematter.content.NetworkStockRulesSavedData.BatchPreset;
import dev.latrox.rematter.content.NetworkStockRulesSavedData.StandingRule;
import java.util.List;

/** Client-side cache of the active terminal owner's central Standing Rules and saved Batch Presets. */
public final class ClientNetworkStockRules {
    private static List<StandingRule> rules = List.of();
    private static List<BatchPreset> presets = List.of();
    private static int revision;

    private ClientNetworkStockRules() {}

    public static void acceptServerSync(List<StandingRule> nextRules, List<BatchPreset> nextPresets) {
        rules = List.copyOf(nextRules);
        presets = List.copyOf(nextPresets);
        revision++;
    }

    public static void clear() {
        rules = List.of();
        presets = List.of();
        revision++;
    }

    public static List<StandingRule> rules() { return rules; }
    public static List<BatchPreset> presets() { return presets; }
    public static int revision() { return revision; }
}

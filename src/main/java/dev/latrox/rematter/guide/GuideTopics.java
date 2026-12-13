package dev.latrox.rematter.guide;

/** The same teaching topics in the dependency-free book and the GuideME chapter tree. */
public enum GuideTopics {
    RESEARCH(29, "analyzer.md"), PRIMAL_ORES(52, "primal.md"), PRIMAL_CELLS(54, "primal.md"), CONVERTER(56, "primal.md"),
    DISCOVERY(58, "discovery.md"), HARDWARE(61, "hardware.md"), THROUGHPUT(64, "throughput.md"), GENERATORS(66, "generation.md"), ENTANGLED_LINK(68, "links.md"), ENERGY_STORAGE(70,"energy.md"), CELL_TRANSFERS(72,"automation.md"), CELL_PARTITIONS(73,"automation.md"),
    INDUSTRIAL_PROCESSING(77, "industrial.md"), AUTO_EJECT(78, "automation.md"), WIRELESS_AND_CURIOS(79, "automation.md"),
    MATTER_ATLAS(80, "analyzer.md"), CATALYTIC_CHEMISTRY(81, "industrial.md"),
    TELEMETRY_AND_TANKS(82, "automation.md"), STANDING_RULES(83, "automation.md");
    public static final int PAGE_COUNT = 83;
    private final int bookPage;
    private final String chapter;
    GuideTopics(int bookPage, String chapter) { this.bookPage = bookPage; this.chapter = chapter; }
    public int bookPage() { return bookPage; }
    public String chapter() { return chapter; }
}

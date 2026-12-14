package dev.latrox.rematter.content;

import net.minecraft.util.StringRepresentable;

/** Visual and functional connection state of one face of a Transport Pipe block. */
public enum PipeConnectionMode implements StringRepresentable {
    NONE("none"),
    PIPE("pipe"),
    NORMAL("normal"),
    EXTRACT("extract"),
    INSERT("insert"),
    CONFIGURED("configured");

    private final String id;

    PipeConnectionMode(String id) { this.id = id; }

    @Override public String getSerializedName() { return id; }
    public boolean isConnected() { return this != NONE; }
    public boolean isEndpoint() { return this == NORMAL || this == EXTRACT || this == INSERT || this == CONFIGURED; }
    public boolean allowsInsert() { return this == NORMAL || this == INSERT || this == CONFIGURED; }
    public boolean allowsExtract() { return this == EXTRACT; }
}

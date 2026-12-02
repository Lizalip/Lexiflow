package app.lexiflow.data;

/** Separate application IDs give demo and guest independent stores and permissions. */
public enum AppEdition {
    STANDARD, RESEARCH, DEMO, GUEST;

    public static AppEdition fromPackage(String id,boolean debug) {
        if (!debug) return STANDARD;
        return switch (id) {
            case "app.lexiflow.research", "app.lexiflow.researchcheck", "app.lexiflow.languagecheck" -> RESEARCH;
            case "app.lexiflow.stage2demo" -> DEMO;
            case "app.lexiflow.stage2guest" -> GUEST;
            default -> STANDARD;
        };
    }

    public boolean researchDictionary() { return this != STANDARD; }
    public boolean mockEntitlements() { return this == RESEARCH || this == DEMO; }
}

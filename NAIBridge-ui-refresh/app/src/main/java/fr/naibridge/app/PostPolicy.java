package fr.naibridge.app;

/** Modification exception applies only to the uploaders returned by the API. */
final class PostPolicy {
    static boolean allowModified(String owner) {
        return "RedGod69".equalsIgnoreCase(owner) || "minchillarmy".equalsIgnoreCase(owner);
    }

    static boolean acceptMetadata(boolean hasPrompt, boolean edited, boolean allowModified) {
        return hasPrompt && (!edited || allowModified);
    }

    static String searchTags(String source, String medium) {
        String base = "redgod69".equals(source) ? "user:RedGod69"
                : "minchillarmy".equals(source) ? "user:minchillarmy"
                : "novelai";
        return base + medium + " -loli -shota -young -child";
    }
}

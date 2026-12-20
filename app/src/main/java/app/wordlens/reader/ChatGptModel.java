package app.wordlens.reader;

import java.util.Locale;

/** Hints and effort apply only to the ChatGPT plan's Responses endpoint. */
enum ChatGptModel {
    TERRA(R.string.chat_hint_terra, "none"),
    SOL(R.string.chat_hint_sol, "low"),
    LUNA(R.string.chat_hint_luna, "none"),
    ASTRA(R.string.chat_hint_astra, "low"),
    LOW_ONLY(0, "low"),
    DEFAULT(0, null);

    final int hint;
    private final String minimum;

    ChatGptModel(int hint, String minimum) {
        this.hint = hint;
        this.minimum = minimum;
    }

    static ChatGptModel forSlug(String slug) {
        // Recognize dated snapshots, but don't assume variants (e.g. Pro) support the same settings.
        String id = slug.toLowerCase(Locale.ROOT).replaceFirst("-[0-9]{4}-[0-9]{2}-[0-9]{2}$", "");
        switch (id) {
            case "gpt-6.1-terra": return TERRA;
            case "gpt-6.2-sol": return SOL;
            case "gpt-6-luna": return LUNA;
            case "gpt-6.3-astra": return ASTRA;
            case "gpt-6-astra":
            case "gpt-6.2-astra":
            case "gpt-6.1-sol": return LOW_ONLY;
            default: return DEFAULT;
        }
    }

    String effort(boolean studyOrSelection) {
        if (minimum == null) return null;
        return studyOrSelection ? "low" : minimum;
    }
}

package app.wordlens.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class TranslationPreference {
    enum Style {
        NATURAL(R.string.preference_natural, "按目标语言的自然表达翻译，语气贴近原文。"),
        LITERAL(R.string.preference_literal, "尽量对应原文的用词和语序，必要时调整以符合目标语言语法。"),
        TERMS(R.string.preference_terms, "保留原文的专业术语或使用明确指定的术语译名，全文保持一致。");

        final int label;
        final String instruction;

        Style(int label, String instruction) {
            this.label = label;
            this.instruction = instruction;
        }
    }

    static final int MAX_LENGTH = 200;
    static final TranslationPreference DEFAULT = new TranslationPreference(Style.NATURAL, "");
    private static final String STYLE = "translation_style";
    private static final String CUSTOM = "translation_preference";
    final Style style;
    final String custom;
    final String cacheSuffix;

    TranslationPreference(Style style, String custom) {
        this.style = style;
        this.custom = custom.substring(0, Math.min(custom.length(), MAX_LENGTH)).trim();
        this.cacheSuffix = isDefault() ? "" : "/pref1-" + hash(style.name() + "\n" + this.custom);
    }

    boolean isDefault() {
        return style == Style.NATURAL && custom.isEmpty();
    }

    static TranslationPreference load(Context context) {
        SharedPreferences prefs = Account.prefs(context);
        Style selected = Style.NATURAL;
        String saved = prefs.getString(STYLE, selected.name());
        for (Style style : Style.values()) {
            if (style.name().equals(saved)) selected = style;
        }
        String custom = prefs.getString(CUSTOM, "");
        if (selected == Style.NATURAL && custom.isEmpty()) return DEFAULT;
        return new TranslationPreference(selected, custom);
    }

    void save(Context context) {
        Account.prefs(context).edit().putString(STYLE, style.name()).putString(CUSTOM, custom).apply();
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(digest, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

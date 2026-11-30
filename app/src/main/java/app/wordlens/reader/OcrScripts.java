package app.wordlens.reader;

import android.content.Context;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

enum OcrScripts {
    LATIN(R.string.ocr_latin), CHINESE(R.string.ocr_chinese), JAPANESE(R.string.ocr_japanese), KOREAN(R.string.ocr_korean);

    final int label;
    OcrScripts(int label) { this.label = label; }

    static OcrScripts selected(Context context) {
        String saved = Account.prefs(context).getString("ocr_script", "");
        for (OcrScripts script : values()) if (script.name().equals(saved)) return script;
        switch (TranslationLanguages.load(context).source) {
            case "zh": return CHINESE;
            case "ja": return JAPANESE;
            case "ko": return KOREAN;
            default: return LATIN;
        }
    }

    TextRecognizer recognizer() {
        switch (this) {
            case CHINESE: return TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
            case JAPANESE: return TextRecognition.getClient(new JapaneseTextRecognizerOptions.Builder().build());
            case KOREAN: return TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());
            default: return TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        }
    }
}

package app.lexiflow.ui;

import java.text.Normalizer;
import java.util.List;

final class MissingLetters {
    private MissingLetters() {}

    static String answer(String mask,List<String> slots) {
        var result = new StringBuilder();
        int slot = 0;
        for (int glyph : mask.codePoints().toArray()) {
            if (glyph != '_') {
                result.appendCodePoint(glyph);
                continue;
            }
            if (slot >= slots.size()) return "";
            String letter = Normalizer.normalize(slots.get(slot++).trim(),Normalizer.Form.NFC);
            if (letter.codePointCount(0,letter.length()) != 1 || !Character.isLetter(letter.codePointAt(0))) return "";
            result.append(letter);
        }
        return slot == slots.size() ? result.toString() : "";
    }
}

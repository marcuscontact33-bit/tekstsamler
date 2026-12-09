package dk.tekstsamler;

import java.util.Locale;

/**
 * Små teksthjælpere uden regex. På Android køres regex i systemkode (ICU), og når et mønster oversættes
 * igen og igen fra mange tråde (String.replaceAll, String.matches …), kan appen gå ned i systemkoden.
 * Derfor bruges simple løkker i de steder, der køres for hver linje på hver side.
 */
final class Txt {
    private Txt() {}

    static boolean isSpace(char c) {
        return Character.isWhitespace(c) || c == ' ' || c == ' ' || c == ' ';
    }

    /** Erstatter alle mellemrum/tabulatorer/linjeskift (også hårde mellemrum) med ét mellemrum og trimmer. */
    static String collapseSpaces(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        boolean space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isSpace(c)) {
                space = true;
            } else {
                if (space && sb.length() > 0) sb.append(' ');
                space = false;
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Fjerner de angivne tegn (og mellemrum) i begge ender. */
    static String trimChars(String s, String chars) {
        int a = 0, b = s.length();
        while (a < b && (isSpace(s.charAt(a)) || chars.indexOf(s.charAt(a)) >= 0)) a++;
        while (b > a && (isSpace(s.charAt(b - 1)) || chars.indexOf(s.charAt(b - 1)) >= 0)) b--;
        return s.substring(a, b);
    }

    /** Fjerner afsluttende skråstreger: "/a/b//" → "/a/b". */
    static String stripTrailingSlashes(String s) {
        int b = s.length();
        while (b > 0 && s.charAt(b - 1) == '/') b--;
        return s.substring(0, b);
    }

    static boolean hasLetter(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) return true;
        return false;
    }

    /** Antal ord med bogstaver. */
    static int letterWords(String s) {
        int n = 0;
        boolean inWord = false, letter = false;
        for (int i = 0; i <= s.length(); i++) {
            char c = i < s.length() ? s.charAt(i) : ' ';
            if (c == ' ') {
                if (inWord && letter) n++;
                inWord = letter = false;
            } else {
                inWord = true;
                if (Character.isLetter(c)) letter = true;
            }
        }
        return n;
    }

    /** Erstatter tal (også 1.000 og 3,5) med '#'. */
    static String digitsToHash(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isDigit(c)) {
                sb.append('#');
                while (i < s.length() && (Character.isDigit(s.charAt(i))
                        || ((s.charAt(i) == '.' || s.charAt(i) == ',') && i + 1 < s.length() && Character.isDigit(s.charAt(i + 1))))) i++;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    /** Indeholder s nogen af ordene (simpel delstreng, små bogstaver)? */
    static boolean containsAny(String s, String... parts) {
        for (String p : parts) if (s.contains(p)) return true;
        return false;
    }

    private static boolean wordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** Erstatter hele forekomster af ordet (uden hensyn til store/små bogstaver) med erstatningen. */
    static String replaceWord(String text, String word, String replacement) {
        if (word.isEmpty()) return text;
        String lt = text.toLowerCase(Locale.ROOT), lw = word.toLowerCase(Locale.ROOT);
        if (lt.length() != text.length()) return text; // sjældne tegn der skifter længde – spring over
        StringBuilder sb = null;
        int from = 0, i;
        while ((i = lt.indexOf(lw, from)) >= 0) {
            int end = i + lw.length();
            boolean okStart = i == 0 || !wordChar(text.charAt(i - 1));
            boolean okEnd = end >= text.length() || !wordChar(text.charAt(end));
            if (okStart && okEnd) {
                if (sb == null) sb = new StringBuilder(text.length());
                sb.append(text, from, i).append(replacement);
            } else {
                if (sb == null) sb = new StringBuilder(text.length());
                sb.append(text, from, end);
            }
            from = end;
        }
        if (sb == null) return text;
        sb.append(text, from, text.length());
        return sb.toString();
    }
}

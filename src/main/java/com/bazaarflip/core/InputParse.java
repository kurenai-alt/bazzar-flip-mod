package com.bazaarflip.core;

import java.util.Locale;

/** キーボードやコマンドで入力された文字列を数値にする。 */
public final class InputParse {
    private InputParse() {
    }

    /**
     * 期間を「日」で返す。"30m" = 30分、"12h" = 12時間、"3d" または "3" = 3日。
     * 読めなければ null。
     */
    public static Double days(String raw) {
        if (raw == null) return null;
        String v = clean(raw);
        double factor = 1.0;
        if (v.endsWith("m")) { factor = 1.0 / (24 * 60); v = cut(v); }
        else if (v.endsWith("h")) { factor = 1.0 / 24.0; v = cut(v); }
        else if (v.endsWith("d")) { v = cut(v); }
        Double n = number(v);
        return n == null ? null : n * factor;
    }

    /** コイン額。"500k"、"10m"、"1.5b"、"1,000,000" に対応。読めなければ null。 */
    public static Double coins(String raw) {
        if (raw == null) return null;
        String v = clean(raw);
        double factor = 1.0;
        if (v.endsWith("k")) { factor = 1e3; v = cut(v); }
        else if (v.endsWith("m")) { factor = 1e6; v = cut(v); }
        else if (v.endsWith("b")) { factor = 1e9; v = cut(v); }
        Double n = number(v);
        return n == null ? null : n * factor;
    }

    /** ただの数値（末尾の % は無視）。読めなければ null。 */
    public static Double plain(String raw) {
        if (raw == null) return null;
        String v = clean(raw);
        if (v.endsWith("%")) v = cut(v);
        return number(v);
    }

    private static String clean(String raw) {
        return raw.trim().toLowerCase(Locale.ROOT).replace(",", "").replace("_", "");
    }

    private static String cut(String v) {
        return v.substring(0, v.length() - 1).trim();
    }

    private static Double number(String v) {
        if (v.isEmpty() || !v.matches("[-+]?\\d*\\.?\\d+")) return null;
        try {
            double n = Double.parseDouble(v);
            return Double.isFinite(n) ? n : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

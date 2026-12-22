package com.bazaarflip.core;

/**
 * チャットや画面の文字から、書式の記号（§ と、その次の1文字）を取り除く。
 * Hypixel の文字には § の書式がそのまま入っていることがあり（例: "§6[Bazaar] §eYour §aBuy Order"）、
 * そのままでは「約定」や注文の名前の一致が外れる。
 */
public final class PlainText {
    private PlainText() {
    }

    public static String strip(String s) {
        if (s == null || s.indexOf('\u00A7') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u00A7') {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }
}

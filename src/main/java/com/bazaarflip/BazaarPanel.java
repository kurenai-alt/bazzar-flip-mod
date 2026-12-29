package com.bazaarflip;

import com.bazaarflip.core.Crafts;
import com.bazaarflip.core.FlipResult;
import com.bazaarflip.core.PlainText;
import com.bazaarflip.core.Product;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

import java.lang.reflect.Field;
import java.util.List;

/**
 * /bz（Bazaar の画面）の横に、フリップの上位（Bazaar と Craft）を出す。
 * 表示だけで、クリックや注文の操作は一切しない。
 * 画面の位置は protected なので、読み取り用に一度だけ取り出す（書き換えはしない）。取り出せなければ描かない。
 */
public final class BazaarPanel {
    private static final int BG = 0xE0141414;
    private static final int HEADER_BG = 0xFF23232C;
    private static final int TITLE = 0xFFFFAA00;
    private static final int NAME = 0xFFFFFFFF;
    private static final int DIM = 0xFFAAAAAA;
    private static final int GOOD = 0xFF55FF55;

    private static final int WIDTH = 184;
    private static final int PAD = 4;
    private static final int LINE_H = 11;
    private static final int ROWS = 6;
    private static final int GAP = 6;
    private static final int MAX_NAME = 14;
    private static final int DEFAULT_IMAGE_WIDTH = 176;

    private static final Field LEFT_POS = field("leftPos");
    private static final Field TOP_POS = field("topPos");
    private static final Field IMAGE_WIDTH = field("imageWidth");

    private final FlipConfig config;
    private final FlipTracker tracker;

    /** 一覧は1秒に1回だけ作り直す（描画のたびに並べ直さないように）。 */
    private long cachedSecond = -1;
    private List<FlipResult> bazaarRows = List.of();
    private List<Crafts.Result> craftRows = List.of();

    public BazaarPanel(FlipConfig config, FlipTracker tracker) {
        this.config = config;
        this.tracker = tracker;
    }

    /** Bazaar の画面（タイトルが「Bazaar」で始まるもの）を開いたら、描く処理を付ける。 */
    public void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof AbstractContainerScreen<?> cs && isBazaar(cs)) {
                ScreenEvents.afterExtract(screen).register((s, g) -> draw(s, g));
            }
        });
    }

    static boolean isBazaar(AbstractContainerScreen<?> cs) {
        return PlainText.strip(cs.getTitle().getString()).startsWith("Bazaar");
    }

    private static Field field(String name) {
        try {
            Field f = AbstractContainerScreen.class.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private void refresh() {
        long now = System.currentTimeMillis();
        if (now / 1000 == cachedSecond) return;
        cachedSecond = now / 1000;
        bazaarRows = tracker.top(ROWS);
        List<Crafts.Result> crafts = tracker.crafts();
        craftRows = crafts.size() > ROWS ? crafts.subList(0, ROWS) : crafts;
    }

    private void draw(Screen s, GuiGraphicsExtractor g) {
        if (!config.bazaarPanelEnabled || !(s instanceof AbstractContainerScreen<?> cs) || !isBazaar(cs)) return;
        if (LEFT_POS == null || TOP_POS == null) return;
        int left;
        int top;
        int imageWidth = DEFAULT_IMAGE_WIDTH;
        try {
            left = LEFT_POS.getInt(cs);
            top = TOP_POS.getInt(cs);
            if (IMAGE_WIDTH != null) imageWidth = IMAGE_WIDTH.getInt(cs);
        } catch (IllegalAccessException e) {
            return;
        }
        refresh();

        Font font = Minecraft.getInstance().font;
        int x = left + imageWidth + GAP;
        int y = top;
        int height = (2 + ROWS + 1 + ROWS) * LINE_H + PAD * 2 + LINE_H;
        g.fill(x, y, x + WIDTH, y + height, BG);

        int line = y + PAD;
        g.text(font, "フリップ一覧", x + PAD, line, TITLE);
        line += LINE_H;

        // Bazaar（1時間の利益）
        g.fill(x + 1, line - 1, x + WIDTH - 1, line + LINE_H - 2, HEADER_BG);
        g.text(font, "Bazaar（/時）", x + PAD, line, DIM);
        line += LINE_H;
        if (bazaarRows.isEmpty()) {
            g.text(font, tracker.hasData() ? "条件に合う品目なし" : "取得中…", x + PAD, line, DIM);
            line += LINE_H;
        }
        for (int i = 0; i < bazaarRows.size(); i++) {
            FlipResult r = bazaarRows.get(i);
            String name = (i + 1) + " " + clip(BazaarFlipClient.shortName(r.product().displayName()));
            String value = "+" + FlipResult.coins(r.profitPerHour()) + " " + String.format("%.1f%%", r.marginPercent());
            row(g, font, x, line, name, value);
            line += LINE_H;
        }
        for (int i = bazaarRows.size(); i < ROWS; i++) line += LINE_H;

        // Craft（1回の利益と、1時間の利益）
        g.fill(x + 1, line - 1, x + WIDTH - 1, line + LINE_H - 2, HEADER_BG);
        g.text(font, "Craft（1段）", x + PAD, line, DIM);
        line += LINE_H;
        if (craftRows.isEmpty()) {
            g.text(font, tracker.hasData() ? "条件に合うクラフトなし" : "取得中…", x + PAD, line, DIM);
            line += LINE_H;
        }
        for (int i = 0; i < craftRows.size(); i++) {
            Crafts.Result r = craftRows.get(i);
            String name = (i + 1) + " " + clip(displayName(r.recipe().output));
            String value = "+" + FlipResult.coins(r.profitPerHour()) + " " + String.format("%.1f%%", r.marginPercent());
            row(g, font, x, line, name, value);
            line += LINE_H;
        }
    }

    /** 1行の左に名前、右に値を寄せて描く。 */
    private static void row(GuiGraphicsExtractor g, Font font, int x, int y, String name, String value) {
        g.text(font, name, x + PAD, y, NAME);
        g.text(font, value, x + WIDTH - PAD - font.width(value), y, GOOD);
    }

    private String displayName(String id) {
        Product p = tracker.product(id);
        return BazaarFlipClient.shortName(p == null ? id : p.displayName());
    }

    private static String clip(String s) {
        return s.length() > MAX_NAME ? s.substring(0, MAX_NAME - 1) + "…" : s;
    }
}

package com.bazaarflip;

import com.bazaarflip.core.FlipResult;
import com.bazaarflip.core.MyOrder;
import com.bazaarflip.core.OrderLimit;
import com.bazaarflip.core.Product;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/**
 * 画面左上にフリップ上位と自分の注文の状態を表示する HUD。
 * 列の幅は表示する文字の長さから計算するので、列どうしが重ならない。
 */
public final class FlipHud implements HudElement {
    private static final int BG = 0xA0000000;
    private static final int HEADER_BG = 0xFF23232C;
    private static final int ROW_LINE = 0x30FFFFFF;
    private static final int TITLE = 0xFFFFAA00;
    private static final int NAME = 0xFFFFFFFF;
    private static final int PROFIT = 0xFF55FF55;
    private static final int DIM = 0xFFAAAAAA;
    private static final int ERROR = 0xFFFF5555;
    private static final int BACKLOG = 0xFFFF55FF;
    private static final int BUDGET = 0xFFFFAA00;
    private static final int GOOD = 0xFF55FF55;
    private static final int MID = 0xFFFFFF55;
    private static final int BAD = 0xFFFF5555;

    private static final int PAD = 4;
    private static final int GAP = 10;
    private static final int MAX_ORDER_LINES = 6;
    private static final int LINE_H = 11;

    private final FlipConfig config;
    private final FlipTracker tracker;
    /** 直前に描いたときの幅（設定画面の枠に使う）。 */
    private int lastWidth = 300;

    public FlipHud(FlipConfig config, FlipTracker tracker) {
        this.config = config;
        this.tracker = tracker;
    }

    /** HUD の幅（直前に描いたときの値）。 */
    public int width() {
        return lastWidth;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        // 設定画面を開いている間は、設定画面側が移動用の枠つきで描く
        if (!config.hudEnabled || ConfigScreen.isOpen()) return;
        draw(graphics, config.hudX, config.hudY);
    }

    /** 自分の注文の行数（見出し含む）。注文がなければ 0。 */
    private int orderBlockLines() {
        if (config.myOrders.isEmpty()) return 0;
        return 1 + Math.min(MAX_ORDER_LINES, config.myOrders.size());
    }

    /** HUDの外枠の高さ（背景を含む）。 */
    public int height() {
        int lines = 2 + (config.showOrderLimit ? 1 : 0) + Math.max(1, tracker.top(config.hudLines).size()) + orderBlockLines();
        return lines * LINE_H + PAD * 2;
    }

    /** 同値の先行の埋まる時間。長いほど競争が激しい（赤）。 */
    private static int competitionColor(double hours) {
        if (hours >= 6) return BAD;
        if (hours >= 1) return MID;
        return GOOD;
    }

    /** 列ごとの文字（行）。名前の前に おすすめ度 [n] を付ける。 */
    private static String[] cells(FlipResult r, int stars) {
        String name = BazaarFlipClient.shortName(r.product().displayName());
        if (name.length() > 20) name = name.substring(0, 19) + "…";
        return new String[]{
                "[" + stars + "] " + name,
                FlipResult.coins(r.buyPrice()) + "→" + r.sellLabel(),
                r.backlogLabel(),
                FlipResult.coins(r.budgetQty()),
                "+" + FlipResult.coins(r.budgetProfit()),
                FlipResult.backlog(r.buyFillDays()),
                FlipResult.backlog(r.queueHours() / 24),
        };
    }

    private static final String[] HEADERS = {"商品", "買→売", "売残", "個数", "予算利益", "買埋", "先行"};

    /** (left, top) を背景の左上として描く。 */
    public void draw(GuiGraphicsExtractor graphics, int left, int top) {
        Font font = Minecraft.getInstance().font;
        List<FlipResult> rows = tracker.top(config.hudLines);

        // 列の幅 = 見出しと全行の文字の最大幅
        int cols = HEADERS.length;
        int[] widths = new int[cols];
        for (int i = 0; i < cols; i++) widths[i] = font.width(HEADERS[i]);
        String[][] cellText = new String[rows.size()][];
        boolean[] warned = new boolean[rows.size()];
        for (int r = 0; r < rows.size(); r++) {
            cellText[r] = cells(rows.get(r), tracker.stars(rows.get(r)));
            warned[r] = !tracker.warningsFor(rows.get(r).product().id()).isEmpty();
            if (warned[r]) cellText[r][0] = "⚠" + cellText[r][0];
            for (int i = 0; i < cols; i++) widths[i] = Math.max(widths[i], font.width(cellText[r][i]));
        }
        int[] xs = new int[cols];
        int x = PAD;
        for (int i = 0; i < cols; i++) {
            xs[i] = x;
            x += widths[i] + GAP;
        }
        int width = Math.max(x - GAP + PAD, 200);
        lastWidth = width;
        int height = height();

        graphics.fill(left, top, left + width, top + height, BG);
        int y = top + PAD;

        long age = tracker.secondsSinceUpdate();
        String title = translateKey(BazaarFlipClient.modeKey(config.calc.mode))
                + (age >= 0 ? "  (" + age + "s)" : "");
        graphics.text(font, title, left + PAD, y, TITLE);
        y += LINE_H;

        if (config.showOrderLimit) {
            double used = OrderLimit.usage(config.orderLog, System.currentTimeMillis());
            double pct = OrderLimit.percent(used, config.orderLimit);
            int color = pct >= 100 ? ERROR : pct >= 80 ? MID : DIM;
            graphics.text(font, "注文上限(推定) " + FlipResult.coins(used) + " / " + FlipResult.coins(config.orderLimit)
                    + " (" + String.format("%.0f%%", pct) + ")", left + PAD, y, color);
            y += LINE_H;
        }

        // 見出し行
        graphics.fill(left + 1, y - 1, left + width - 1, y + LINE_H - 2, HEADER_BG);
        for (int i = 0; i < cols; i++) graphics.text(font, HEADERS[i], left + xs[i], y, DIM);
        y += LINE_H;

        if (rows.isEmpty()) {
            String msg = tracker.lastError() != null ? "取得失敗: " + tracker.lastError()
                    : tracker.hasData() ? "条件に合う品目なし" : "取得中…";
            graphics.text(font, msg, left + PAD, y, tracker.lastError() != null ? ERROR : DIM);
            y += LINE_H;
        }
        int[] colors = {NAME, DIM, BACKLOG, NAME, BUDGET, 0, 0};
        for (int r = 0; r < rows.size(); r++) {
            for (int i = 0; i < cols; i++) {
                int color = i == 5 ? fillColor(rows.get(r).buyFillDays())
                        : i == 6 ? competitionColor(rows.get(r).queueHours())
                        : (i == 0 && warned[r] ? MID : colors[i]);
                graphics.text(font, cellText[r][i], left + xs[i], y, color);
            }
            graphics.fill(left + PAD, y + LINE_H - 1, left + width - PAD, y + LINE_H, ROW_LINE);
            y += LINE_H;
        }

        if (orderBlockLines() == 0) return;
        y += 2;
        graphics.text(font, "自分の注文", left + PAD, y, TITLE);
        y += LINE_H;
        int shown = 0;
        for (MyOrder o : config.myOrders) {
            if (shown++ >= MAX_ORDER_LINES) break;
            Product p = tracker.product(o.id);
            MyOrder.Status st = o.status(p);
            String name = p == null ? o.id : BazaarFlipClient.shortName(p.displayName());
            if (name.length() > 20) name = name.substring(0, 19) + "…";
            graphics.text(font, name, left + xs[0], y, NAME);
            graphics.text(font, o.sell ? "売" : "買", left + xs[1], y, DIM);
            graphics.text(font, FlipResult.coins(o.price), left + xs[2], y, DIM);
            graphics.text(font, o.statusText(p), left + xs[3], y, orderColor(st));
            y += LINE_H;
        }
    }

    private static String translateKey(String key) {
        return net.minecraft.network.chat.Component.translatable(key).getString();
    }

    private static int orderColor(MyOrder.Status st) {
        return switch (st) {
            case FIRST -> GOOD;
            case TIED -> MID;
            case BEHIND -> BAD;
            case NONE -> DIM;
        };
    }

    /** 買い注文が埋まる目安の色: 1時間以内=緑、12時間以内=黄、1日以内=橙、それ以上=赤。 */
    static int fillColor(double days) {
        double h = days * 24;
        if (h <= 1) return 0xFF55FF55;
        if (h <= 12) return 0xFFFFFF55;
        if (h <= 24) return 0xFFFFAA00;
        return 0xFFFF5555;
    }
}

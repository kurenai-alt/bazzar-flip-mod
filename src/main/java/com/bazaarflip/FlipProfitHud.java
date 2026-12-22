package com.bazaarflip;

import com.bazaarflip.core.FlipResult;
import com.bazaarflip.core.Ledger;
import com.bazaarflip.core.Product;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 今日の受け取り（売り・買い）を商品ごとに出す、2個目の HUD。
 * 金額は現金の増減の目安で、利益そのものではない（/bzflip profit と同じ考え方）。
 * 位置は主の HUD の下（自動）か、設定画面でドラッグした位置。
 */
public final class FlipProfitHud implements HudElement {
    private static final int BG = 0xA0000000;
    private static final int HEADER_BG = 0xFF23232C;
    private static final int ROW_LINE = 0x30FFFFFF;
    private static final int NAME = 0xFFFFFFFF;
    private static final int DIM = 0xFFAAAAAA;
    private static final int GOOD = 0xFF55FF55;
    private static final int BAD = 0xFFFF5555;

    private static final int PAD = 4;
    private static final int GAP = 10;
    private static final int LINE_H = 11;
    private static final int MIN_WIDTH = 160;
    /** 主の HUD との間隔（自動配置のとき）。主の HUD の「ドラッグで移動」の文字の分も空ける。 */
    private static final int AUTO_GAP = 14;
    private static final int MAX_NAME = 20;
    private static final String[] HEADERS = {"商品", "売", "買", "差"};
    private static final String NOTE = "※ 利益ではなく現金の増減の目安";

    private record Row(String name, double sales, double cost) {
        double net() {
            return sales - cost;
        }
    }

    private final FlipConfig config;
    private final FlipTracker tracker;
    private final FlipHud main;
    /** 直前に描いたときの幅（設定画面の枠に使う）。 */
    private int lastWidth = MIN_WIDTH;

    /** 集計は1秒に1回だけ作り直す（描画のたびに全件を数えないように）。 */
    private long cachedSecond = -1;
    private List<Row> rows = List.of();
    private double totalSales;
    private double totalCost;

    public FlipProfitHud(FlipConfig config, FlipTracker tracker, FlipHud main) {
        this.config = config;
        this.tracker = tracker;
        this.main = main;
    }

    /** HUD の幅（直前に描いたときの値）。 */
    public int width() {
        return lastWidth;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        // 設定画面を開いている間は、設定画面側が移動用の枠つきで描く
        if (!config.profitHudEnabled || ConfigScreen.isOpen()) return;
        int[] p = position();
        draw(graphics, p[0], p[1]);
    }

    /** 位置（GUI座標）。未設定（-1）のときは、主の HUD の下に置く。 */
    public int[] position() {
        if (config.profitHudX >= 0 && config.profitHudY >= 0) {
            return new int[]{config.profitHudX, config.profitHudY};
        }
        int y = config.hudY + (config.hudEnabled ? main.height() + AUTO_GAP : 0);
        return new int[]{config.hudX, y};
    }

    /** HUD の高さ（背景を含む）。見出し・合計・注記の分と、商品の行（最低1行）。 */
    public int height() {
        refresh();
        int body = Math.max(1, Math.min(config.profitHudLines, rows.size()));
        int lines = 1 + 1 + body + 1 + 1;
        return lines * LINE_H + PAD * 2;
    }

    /** 今日の受け取りを集計し直す（1秒に1回）。 */
    private void refresh() {
        long now = System.currentTimeMillis();
        if (now / 1000 == cachedSecond) return;
        cachedSecond = now / 1000;
        Ledger.Summary s = Ledger.summary(config.ledger, Ledger.dayStart(now), now + 1);
        List<Row> list = new ArrayList<>();
        for (Map.Entry<String, double[]> e : s.byProduct.entrySet()) {
            double[] p = e.getValue();
            list.add(new Row(displayName(e.getKey()), p[0], p[1]));
        }
        list.sort((a, b) -> Double.compare(b.net(), a.net()));
        rows = list;
        totalSales = s.sales;
        totalCost = s.cost;
    }

    /** 商品IDを表示名にする（Enchanted は E X）。見つからなければIDのまま。 */
    private String displayName(String id) {
        String name = id;
        for (Product p : tracker.products()) {
            if (p.id().equals(id)) {
                name = p.displayName();
                break;
            }
        }
        return BazaarFlipClient.shortName(name);
    }

    /** (left, top) を背景の左上として描く。 */
    public void draw(GuiGraphicsExtractor graphics, int left, int top) {
        refresh();
        Font font = Minecraft.getInstance().font;
        double net = totalSales - totalCost;
        String title = "今日の収支 " + BazaarFlipClient.signedCoins(net);
        int shown = Math.min(config.profitHudLines, rows.size());

        // 表示する文字（商品の行と合計）
        String[][] cellText = new String[shown + 1][];
        for (int r = 0; r < shown; r++) {
            Row row = rows.get(r);
            String name = row.name();
            if (name.length() > MAX_NAME) name = name.substring(0, MAX_NAME - 1) + "…";
            cellText[r] = new String[]{name, FlipResult.coins(row.sales()), FlipResult.coins(row.cost()),
                    BazaarFlipClient.signedCoins(row.net())};
        }
        cellText[shown] = new String[]{"合計", FlipResult.coins(totalSales), FlipResult.coins(totalCost),
                BazaarFlipClient.signedCoins(net)};

        // 列の幅 = 見出しと全行の文字の最大幅
        int cols = HEADERS.length;
        int[] widths = new int[cols];
        for (int i = 0; i < cols; i++) widths[i] = font.width(HEADERS[i]);
        for (String[] line : cellText) {
            for (int i = 0; i < cols; i++) widths[i] = Math.max(widths[i], font.width(line[i]));
        }
        int[] xs = new int[cols];
        int x = PAD;
        for (int i = 0; i < cols; i++) {
            xs[i] = x;
            x += widths[i] + GAP;
        }
        int width = Math.max(x - GAP + PAD, Math.max(font.width(title), font.width(NOTE)) + PAD * 2);
        width = Math.max(width, MIN_WIDTH);
        lastWidth = width;
        int height = height();

        graphics.fill(left, top, left + width, top + height, BG);
        int y = top + PAD;
        graphics.text(font, title, left + PAD, y, net >= 0 ? GOOD : BAD);
        y += LINE_H;

        // 見出し行
        graphics.fill(left + 1, y - 1, left + width - 1, y + LINE_H - 2, HEADER_BG);
        for (int i = 0; i < cols; i++) graphics.text(font, HEADERS[i], left + xs[i], y, DIM);
        y += LINE_H;

        if (rows.isEmpty()) {
            graphics.text(font, "今日の受け取りの記録はまだありません", left + PAD, y, DIM);
            y += LINE_H;
        }
        for (int r = 0; r < shown; r++) {
            int netColor = rows.get(r).net() >= 0 ? GOOD : BAD;
            for (int i = 0; i < cols; i++) {
                int color = i == 0 ? NAME : i == 3 ? netColor : DIM;
                graphics.text(font, cellText[r][i], left + xs[i], y, color);
            }
            graphics.fill(left + PAD, y + LINE_H - 1, left + width - PAD, y + LINE_H, ROW_LINE);
            y += LINE_H;
        }

        // 合計行
        int totalColor = net >= 0 ? GOOD : BAD;
        for (int i = 0; i < cols; i++) {
            int color = i == 0 ? NAME : i == 3 ? totalColor : DIM;
            graphics.text(font, cellText[shown][i], left + xs[i], y, color);
        }
        y += LINE_H;
        graphics.text(font, NOTE, left + PAD, y, DIM);
    }
}

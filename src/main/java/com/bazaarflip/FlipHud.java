package com.bazaarflip;

import com.bazaarflip.core.FlipResult;
import com.bazaarflip.core.MyOrder;
import com.bazaarflip.core.Product;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.List;

/** 画面左上にフリップ上位と自分の注文の状態を表示する HUD。 */
public final class FlipHud implements HudElement {
    private static final int BG = 0x90000000;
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

    private static final int MAX_ORDER_LINES = 6;

    private final FlipConfig config;
    private final FlipTracker tracker;

    public FlipHud(FlipConfig config, FlipTracker tracker) {
        this.config = config;
        this.tracker = tracker;
    }

    public static final int WIDTH = 392;
    private static final int LINE_H = 10;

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
        int lines = 2 + Math.max(1, tracker.top(config.hudLines).size()) + orderBlockLines();
        return lines * LINE_H + 3;
    }

    /** (left, top) を背景の左上として描く。 */
    public void draw(GuiGraphicsExtractor graphics, int left, int top) {
        Font font = Minecraft.getInstance().font;
        List<FlipResult> rows = tracker.top(config.hudLines);
        int x = left + 2, y = top + 2;
        graphics.fill(left, top, left + WIDTH, top + height(), BG);

        long age = tracker.secondsSinceUpdate();
        String title = Component.translatable(BazaarFlipClient.modeKey(config.calc.mode)).getString()
                + (age >= 0 ? "  (" + age + "s)" : "");
        graphics.text(font, title, x, y, TITLE);
        y += LINE_H;
        graphics.text(font, Component.translatable("bazaarflip.hud.header").getString(), x, y, DIM);
        y += LINE_H;

        if (rows.isEmpty()) {
            String msg = tracker.lastError() != null ? "取得失敗: " + tracker.lastError()
                    : tracker.hasData() ? "条件に合う品目なし" : "取得中…";
            graphics.text(font, msg, x, y, tracker.lastError() != null ? ERROR : DIM);
            y += LINE_H;
        }
        for (FlipResult r : rows) {
            String name = r.product().displayName();
            if (name.length() > 17) name = name.substring(0, 16) + "…";
            graphics.text(font, name, x, y, NAME);
            graphics.text(font, FlipResult.coins(r.buyPrice()) + "→" + r.sellLabel(), x + 110, y, DIM);
            graphics.text(font, "+" + FlipResult.coins(r.profitPerHour()), x + 180, y, PROFIT);
            graphics.text(font, r.backlogLabel(), x + 228, y, BACKLOG);
            graphics.text(font, FlipResult.coins(r.budgetQty()), x + 262, y, NAME);
            graphics.text(font, "+" + FlipResult.coins(r.budgetProfit()), x + 304, y, BUDGET);
            graphics.text(font, FlipResult.backlog(r.buyFillDays()), x + 352, y, fillColor(r.buyFillDays()));
            y += LINE_H;
        }

        if (orderBlockLines() == 0) return;
        graphics.text(font, "自分の注文（買/売・価格・状態）", x, y, TITLE);
        y += LINE_H;
        int shown = 0;
        for (MyOrder o : config.myOrders) {
            if (shown++ >= MAX_ORDER_LINES) break;
            Product p = tracker.product(o.id);
            MyOrder.Status st = o.status(p);
            String name = p == null ? o.id : p.displayName();
            if (name.length() > 17) name = name.substring(0, 16) + "…";
            graphics.text(font, name, x, y, NAME);
            graphics.text(font, o.sell ? "売" : "買", x + 110, y, DIM);
            graphics.text(font, FlipResult.coins(o.price), x + 130, y, DIM);
            graphics.text(font, o.statusText(p), x + 180, y, orderColor(st));
            y += LINE_H;
        }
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

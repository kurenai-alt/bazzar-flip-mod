package com.bazaarflip;

import com.bazaarflip.core.FlipResult;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.List;

/** 画面左上にフリップ上位を表示する HUD。 */
public final class FlipHud implements HudElement {
    private static final int BG = 0x90000000;
    private static final int TITLE = 0xFFFFAA00;
    private static final int NAME = 0xFFFFFFFF;
    private static final int PROFIT = 0xFF55FF55;
    private static final int DIM = 0xFFAAAAAA;
    private static final int ERROR = 0xFFFF5555;
    private static final int BACKLOG = 0xFFFF55FF;
    private static final int BUDGET = 0xFFFFAA00;

    private final FlipConfig config;
    private final FlipTracker tracker;

    public FlipHud(FlipConfig config, FlipTracker tracker) {
        this.config = config;
        this.tracker = tracker;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        Minecraft mc = Minecraft.getInstance();
        if (!config.hudEnabled) return;
        Font font = mc.font;

        List<FlipResult> rows = tracker.top(config.hudLines);
        int x = 4, y = 4, lineH = 10;
        int width = 352;
        int lines = 2 + Math.max(1, rows.size());
        graphics.fill(x - 2, y - 2, x + width, y + lines * lineH + 1, BG);

        long age = tracker.secondsSinceUpdate();
        String title = "Bazaar Flip" + (age >= 0 ? "  (" + age + "秒前)" : "");
        graphics.text(font, title, x, y, TITLE);
        y += lineH;
        graphics.text(font, Component.translatable("bazaarflip.hud.header").getString(), x, y, DIM);
        y += lineH;

        if (rows.isEmpty()) {
            String msg = tracker.lastError() != null ? "取得失敗: " + tracker.lastError()
                    : tracker.hasData() ? "条件に合う品目なし" : "取得中…";
            graphics.text(font, msg, x, y, tracker.lastError() != null ? ERROR : DIM);
            return;
        }
        for (FlipResult r : rows) {
            String name = r.product().displayName();
            if (name.length() > 18) name = name.substring(0, 17) + "…";
            graphics.text(font, name, x, y, NAME);
            graphics.text(font, FlipResult.coins(r.buyPrice()) + "→" + FlipResult.coins(r.sellPrice()), x + 110, y, DIM);
            graphics.text(font, "+" + FlipResult.coins(r.profitPerHour()), x + 180, y, PROFIT);
            graphics.text(font, FlipResult.backlog(r.backlogDays()), x + 228, y, BACKLOG);
            graphics.text(font, FlipResult.coins(r.budgetQty()), x + 262, y, NAME);
            graphics.text(font, "+" + FlipResult.coins(r.budgetProfit()), x + 304, y, BUDGET);
            y += lineH;
        }
    }
}

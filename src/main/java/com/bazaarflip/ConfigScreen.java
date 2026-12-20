package com.bazaarflip;

import com.bazaarflip.core.FlipCalculator;
import com.bazaarflip.core.FlipResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoubleSupplier;

/**
 * クリックで操作する設定画面（ドラッグで動かせるパネル + トグル / スライダー / ボタン）。
 * スライダーはドラッグのほか、マウスホイールで1段階ずつ調整できる。
 */
public final class ConfigScreen extends Screen {
    // 配色
    private static final int PANEL_BG = 0xE6121216;
    private static final int HEADER_BG = 0xFF1B1B22;
    private static final int SECTION_BG = 0xFF17171D;
    private static final int ROW_HOVER = 0x18FFFFFF;
    private static final int ACCENT = 0xFF3DDC84;
    private static final int ACCENT_DIM = 0xFF1F6E44;
    private static final int TRACK = 0xFF2A2A33;
    private static final int TEXT = 0xFFE8E8EE;
    private static final int TEXT_DIM = 0xFF9A9AA8;
    private static final int OFF = 0xFF4A4A55;

    private static final int WIDTH = 230;
    private static final int HEADER_H = 20;
    private static final int SECTION_H = 16;
    private static final int PAD = 6;

    // パネル位置は画面を開き直しても保持する
    private static int panelX = -1, panelY = 20;

    private final FlipConfig config;
    private final FlipTracker tracker;
    private final List<Section> sections = new ArrayList<>();

    private boolean draggingPanel;
    private double dragOffX, dragOffY;
    private Slider activeSlider;
    private boolean dirty;

    public ConfigScreen(FlipConfig config, FlipTracker tracker) {
        super(Component.translatable("bazaarflip.gui.title"));
        this.config = config;
        this.tracker = tracker;
        build();
    }

    private void build() {
        FlipCalculator.Settings s = config.calc;

        Section filter = new Section("bazaarflip.gui.section.filter");
        filter.rows.add(new Slider("bazaarflip.gui.budget", 100_000, 2_000_000_000, 0, true,
                () -> s.budget, v -> s.budget = v, FlipResult::coins));
        filter.rows.add(new Slider("bazaarflip.gui.backlog", 0, 168, 1, false,
                () -> s.maxBacklogDays <= 0 ? 0 : s.maxBacklogDays * 24, v -> s.maxBacklogDays = v <= 0 ? 0 : v / 24.0,
                v -> v <= 0 ? off() : FlipResult.backlog(v / 24.0)));
        filter.rows.add(new Slider("bazaarflip.gui.minmargin", 0, 30, 0.5, false,
                () -> s.minMarginPercent, v -> s.minMarginPercent = v, v -> String.format("%.1f%%", v)));
        filter.rows.add(new Slider("bazaarflip.gui.minvolume", 0, 10_000, 50, false,
                () -> s.minHourlyVolume, v -> s.minHourlyVolume = v, v -> FlipResult.coins(v) + "/h"));
        filter.rows.add(new Slider("bazaarflip.gui.share", 1, 50, 1, false,
                () -> s.volumeShare * 100, v -> s.volumeShare = v / 100.0, v -> String.format("%.0f%%", v)));
        filter.rows.add(new Slider("bazaarflip.gui.tax", 1.0, 1.25, 0.125, false,
                () -> s.taxRate * 100, v -> s.taxRate = v / 100.0, v -> String.format("%.3f%%", v)));
        sections.add(filter);

        Section hud = new Section("bazaarflip.gui.section.hud");
        hud.rows.add(new Toggle("bazaarflip.gui.hud", () -> config.hudEnabled, v -> config.hudEnabled = v));
        hud.rows.add(new Slider("bazaarflip.gui.hudlines", 1, 15, 1, false,
                () -> config.hudLines, v -> config.hudLines = (int) Math.round(v), v -> String.valueOf((int) Math.round(v))));
        sections.add(hud);

        Section data = new Section("bazaarflip.gui.section.data");
        data.rows.add(new Slider("bazaarflip.gui.refresh", 10, 120, 5, false,
                () -> config.refreshSeconds, v -> config.refreshSeconds = (int) Math.round(v), v -> (int) Math.round(v) + "s"));
        data.rows.add(new Button("bazaarflip.gui.refresh_now", tracker::refresh));
        sections.add(data);
    }

    private static String off() {
        return Component.translatable("bazaarflip.backlog.off").getString();
    }

    // ---------------------------------------------------------------- 描画

    @Override
    public void extractRenderState(GuiGraphicsExtractor g) {
        super.extractRenderState(g);
        Font font = Minecraft.getInstance().font;
        if (panelX < 0) panelX = (this.width - WIDTH) / 2;
        int mx = g.mouseX(), my = g.mouseY();

        int x = panelX, y = panelY;
        int h = totalHeight();
        g.fill(x, y, x + WIDTH, y + h, PANEL_BG);

        // ヘッダー
        g.fill(x, y, x + WIDTH, y + HEADER_H, HEADER_BG);
        g.fill(x, y + HEADER_H - 1, x + WIDTH, y + HEADER_H, ACCENT);
        g.text(font, this.getTitle().getString(), x + PAD, y + 6, TEXT);
        String status = Component.translatable("bazaarflip.gui.matches", tracker.top(50).size()).getString();
        g.text(font, status, x + WIDTH - PAD - font.width(status), y + 6, ACCENT);
        y += HEADER_H;

        for (Section sec : sections) {
            g.fill(x, y, x + WIDTH, y + SECTION_H, SECTION_BG);
            String arrow = sec.open ? "▼ " : "▶ ";
            g.text(font, arrow + tr(sec.key), x + PAD, y + 4, TEXT_DIM);
            y += SECTION_H;
            if (!sec.open) continue;
            for (Row r : sec.rows) {
                boolean hover = mx >= x && mx < x + WIDTH && my >= y && my < y + r.height();
                if (hover) g.fill(x, y, x + WIDTH, y + r.height(), ROW_HOVER);
                r.draw(g, font, x + PAD, y, WIDTH - PAD * 2, hover);
                y += r.height();
            }
        }

        String hint = tr("bazaarflip.gui.hint");
        g.text(font, hint, x + PAD, y + 3, TEXT_DIM);
    }

    private int totalHeight() {
        int h = HEADER_H;
        for (Section sec : sections) {
            h += SECTION_H;
            if (sec.open) for (Row r : sec.rows) h += r.height();
        }
        return h + 14;
    }

    // ---------------------------------------------------------------- 入力

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x(), my = event.y();
        int x = panelX, y = panelY;
        if (event.button() == 0 && inside(mx, my, x, y, WIDTH, HEADER_H)) {
            draggingPanel = true;
            dragOffX = mx - panelX;
            dragOffY = my - panelY;
            return true;
        }
        y += HEADER_H;
        for (Section sec : sections) {
            if (inside(mx, my, x, y, WIDTH, SECTION_H)) {
                sec.open = !sec.open;
                return true;
            }
            y += SECTION_H;
            if (!sec.open) continue;
            for (Row r : sec.rows) {
                if (inside(mx, my, x, y, WIDTH, r.height())) {
                    r.click(mx, x + PAD, WIDTH - PAD * 2, event.button());
                    if (r instanceof Slider sl && event.button() == 0) activeSlider = sl;
                    return true;
                }
                y += r.height();
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingPanel) {
            panelX = (int) Math.max(0, Math.min(this.width - WIDTH, event.x() - dragOffX));
            panelY = (int) Math.max(0, Math.min(this.height - HEADER_H, event.y() - dragOffY));
            return true;
        }
        if (activeSlider != null) {
            activeSlider.setFromMouse(event.x(), panelX + PAD, WIDTH - PAD * 2);
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        draggingPanel = false;
        activeSlider = null;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        int x = panelX, y = panelY + HEADER_H;
        for (Section sec : sections) {
            y += SECTION_H;
            if (!sec.open) continue;
            for (Row r : sec.rows) {
                if (r instanceof Slider sl && inside(mx, my, x, y, WIDTH, r.height())) {
                    sl.nudge(scrollY > 0 ? 1 : -1);
                    return true;
                }
                y += r.height();
            }
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public void onClose() {
        if (dirty) config.save();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void changed() {
        dirty = true;
        tracker.recompute();
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static String tr(String key) {
        return Component.translatable(key).getString();
    }

    // ---------------------------------------------------------------- 部品

    private static final class Section {
        final String key;
        final List<Row> rows = new ArrayList<>();
        boolean open = true;

        Section(String key) {
            this.key = key;
        }
    }

    private abstract class Row {
        final String key;

        Row(String key) {
            this.key = key;
        }

        int height() {
            return 16;
        }

        abstract void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, boolean hover);

        abstract void click(double mx, int x, int w, int button);
    }

    private final class Toggle extends Row {
        final BooleanSupplier get;
        final Consumer<Boolean> set;

        Toggle(String key, BooleanSupplier get, Consumer<Boolean> set) {
            super(key);
            this.get = get;
            this.set = set;
        }

        @Override
        void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, boolean hover) {
            g.text(font, tr(key), x, y + 4, TEXT);
            boolean on = get.getAsBoolean();
            int sx = x + w - 22, sy = y + 4;
            g.fill(sx, sy, sx + 22, sy + 9, on ? ACCENT_DIM : OFF);
            int knob = on ? sx + 13 : sx + 1;
            g.fill(knob, sy + 1, knob + 8, sy + 8, on ? ACCENT : TEXT_DIM);
        }

        @Override
        void click(double mx, int x, int w, int button) {
            set.accept(!get.getAsBoolean());
            changed();
        }
    }

    private final class Button extends Row {
        final Runnable action;

        Button(String key, Runnable action) {
            super(key);
            this.action = action;
        }

        @Override
        void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, boolean hover) {
            g.fill(x, y + 2, x + w, y + 14, hover ? ACCENT_DIM : TRACK);
            String label = tr(key);
            g.text(font, label, x + (w - font.width(label)) / 2, y + 4, TEXT);
        }

        @Override
        void click(double mx, int x, int w, int button) {
            action.run();
        }
    }

    /** 数値スライダー。log=true なら対数目盛り（予算のように桁が大きく変わる値向け）。step=0 なら有効数字2桁に丸める。 */
    private final class Slider extends Row {
        final double min, max, step;
        final boolean log;
        final DoubleSupplier get;
        final DoubleConsumer set;
        final DoubleFunction<String> fmt;

        Slider(String key, double min, double max, double step, boolean log,
               DoubleSupplier get, DoubleConsumer set, DoubleFunction<String> fmt) {
            super(key);
            this.min = min;
            this.max = max;
            this.step = step;
            this.log = log;
            this.get = get;
            this.set = set;
            this.fmt = fmt;
        }

        @Override
        int height() {
            return 22;
        }

        double toFraction(double v) {
            v = clamp(v);
            return log ? Math.log(v / min) / Math.log(max / min) : (v - min) / (max - min);
        }

        double fromFraction(double f) {
            f = Math.max(0, Math.min(1, f));
            return log ? min * Math.pow(max / min, f) : min + f * (max - min);
        }

        double clamp(double v) {
            return Math.max(min, Math.min(max, v));
        }

        double snap(double v) {
            if (step > 0) return clamp(Math.round((v - min) / step) * step + min);
            // 有効数字2桁（例: 12,345,678 → 12,000,000）
            double mag = Math.pow(10, Math.floor(Math.log10(Math.max(v, 1))) - 1);
            return clamp(Math.round(v / mag) * mag);
        }

        void apply(double v) {
            double nv = snap(v);
            if (nv != get.getAsDouble()) {
                set.accept(nv);
                changed();
            }
        }

        void setFromMouse(double mx, int x, int w) {
            apply(fromFraction((mx - x) / w));
        }

        void nudge(int dir) {
            double v = get.getAsDouble();
            if (step > 0) {
                apply(v + dir * step);
            } else {
                // 対数スライダーは1/40ずつ動かす
                apply(fromFraction(toFraction(v) + dir / 40.0));
            }
        }

        @Override
        void draw(GuiGraphicsExtractor g, Font font, int x, int y, int w, boolean hover) {
            double v = get.getAsDouble();
            g.text(font, tr(key), x, y + 3, TEXT);
            String val = fmt.apply(v);
            g.text(font, val, x + w - font.width(val), y + 3, ACCENT);
            int by = y + 15;
            g.fill(x, by, x + w, by + 3, TRACK);
            int fillW = (int) Math.round(toFraction(v) * w);
            g.fill(x, by, x + fillW, by + 3, ACCENT);
            int kx = x + fillW;
            g.fill(kx - 2, by - 2, kx + 2, by + 5, hover ? TEXT : ACCENT);
        }

        @Override
        void click(double mx, int x, int w, int button) {
            if (button == 0) setFromMouse(mx, x, w);
        }
    }
}

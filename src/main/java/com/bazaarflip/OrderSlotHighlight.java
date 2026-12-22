package com.bazaarflip;

import com.bazaarflip.core.PlainText;
import com.bazaarflip.core.MyOrder;
import com.bazaarflip.core.Product;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Field;
import java.util.Locale;

/**
 * /bz の「Co-op Bazaar Orders」画面で、自分の注文の枠を状態の色で囲む。
 * 1位は緑、同値（先着順）は黄、抜かれた（負け）は赤。登録されていない注文は囲まない。
 * 表示だけで、クリックや注文の操作は一切しない。
 */
public final class OrderSlotHighlight {
    private static final int GREEN = 0xFF55FF55;
    private static final int YELLOW = 0xFFFFFF55;
    private static final int RED = 0xFFFF5555;

    // 画面の左上の座標は protected なので、読み取り用に一度だけ取り出す（書き換えはしない）。
    // 取り出せなければ枠を描かないだけで、他の機能には影響しない。
    private static final Field LEFT_POS = field("leftPos");
    private static final Field TOP_POS = field("topPos");

    private OrderSlotHighlight() {
    }

    public static void register(FlipConfig config, FlipTracker tracker) {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) ->
                ScreenEvents.afterExtract(screen).register((s, graphics) ->
                        draw(s, graphics, config, tracker)));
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

    private static void draw(Screen s, GuiGraphicsExtractor g, FlipConfig config, FlipTracker tracker) {
        if (!(s instanceof AbstractContainerScreen<?> cs) || !ManageOrdersSync.isManageOrders(cs)) return;
        if (config.myOrders.isEmpty()) return;
        if (LEFT_POS == null || TOP_POS == null) return;
        int left;
        int top;
        try {
            left = LEFT_POS.getInt(cs);
            top = TOP_POS.getInt(cs);
        } catch (IllegalAccessException e) {
            return;
        }
        for (Slot slot : cs.getMenu().slots) {
            ItemStack st = slot.getItem();
            if (st.isEmpty()) continue;
            String name = PlainText.strip(st.getHoverName().getString()).trim();
            boolean sell;
            String product;
            if (name.startsWith("BUY ")) {
                sell = false;
                product = name.substring(4);
            } else if (name.startsWith("SELL ")) {
                sell = true;
                product = name.substring(5);
            } else {
                continue;
            }
            Product p = findProduct(tracker, product.trim());
            if (p == null) continue;
            MyOrder mine = null;
            for (MyOrder o : config.myOrders) {
                if (o.id.equals(p.id()) && o.sell == sell) {
                    mine = o;
                    break;
                }
            }
            if (mine == null) continue;
            int color = switch (mine.status(p)) {
                case FIRST -> GREEN;
                case TIED -> YELLOW;
                case BEHIND -> RED;
                case NONE -> 0;
            };
            if (color == 0) continue;
            int x = left + slot.x - 1;
            int y = top + slot.y - 1;
            // 枠線（厚さ1px）
            g.fill(x, y, x + 18, y + 1, color);
            g.fill(x, y + 17, x + 18, y + 18, color);
            g.fill(x, y, x + 1, y + 18, color);
            g.fill(x + 17, y, x + 18, y + 18, color);
        }
    }

    private static Product findProduct(FlipTracker tracker, String displayName) {
        for (Product p : tracker.products()) {
            if (p.displayName().toLowerCase(Locale.ROOT).equals(displayName.toLowerCase(Locale.ROOT))) return p;
        }
        return null;
    }
}

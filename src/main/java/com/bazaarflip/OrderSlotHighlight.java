package com.bazaarflip;

import com.bazaarflip.core.MyOrder;
import com.bazaarflip.core.Product;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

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

    private OrderSlotHighlight() {
    }

    public static void register(FlipConfig config, FlipTracker tracker) {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) ->
                ScreenEvents.afterRender(screen).register((s, graphics, mouseX, mouseY, tickDelta) ->
                        draw(s, graphics, config, tracker)));
    }

    private static void draw(Screen s, GuiGraphicsExtractor g, FlipConfig config, FlipTracker tracker) {
        if (!(s instanceof AbstractContainerScreen<?> cs) || !ManageOrdersSync.isManageOrders(cs)) return;
        if (config.myOrders.isEmpty()) return;
        for (Slot slot : cs.getMenu().slots) {
            ItemStack st = slot.getItem();
            if (st.isEmpty()) continue;
            String name = st.getHoverName().getString().trim();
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
            int x = cs.leftPos + slot.x - 1;
            int y = cs.topPos + slot.y - 1;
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

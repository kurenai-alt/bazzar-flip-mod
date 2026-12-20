package com.bazaarflip.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * ゲーム外で計算ロジックを試すためのコマンド。
 *   java ... com.bazaarflip.core.Main            → APIから取得して上位10件
 *   java ... com.bazaarflip.core.Main file.json  → 保存したJSONで計算
 */
public final class Main {
    public static void main(String[] args) throws Exception {
        List<Product> products = (args.length > 0
                ? BazaarClient.parse(Files.readString(Path.of(args[0])))
                : new BazaarClient().fetch()).products();

        FlipCalculator calc = new FlipCalculator(new FlipCalculator.Settings());
        List<FlipResult> top = calc.topFlips(products, 10);
        System.out.printf("%-28s %10s %10s %9s %7s %10s %8s %9s %10s%n",
                "商品", "買い注文", "売り注文", "利益/個", "利益率", "利益/時", "backlog", "予算で個数", "予算の利益");
        for (FlipResult r : top) {
            System.out.printf("%-28s %10s %10s %9s %6.1f%% %10s %8s %9d %10s%n",
                    r.product().displayName(),
                    FlipResult.coins(r.buyPrice()), FlipResult.coins(r.sellPrice()),
                    FlipResult.coins(r.profitPerItem()), r.marginPercent(),
                    FlipResult.coins(r.profitPerHour()), FlipResult.backlog(r.backlogDays()),
                    r.budgetQty(), FlipResult.coins(r.budgetProfit()));
        }
    }
}

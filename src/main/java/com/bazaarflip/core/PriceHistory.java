package com.bazaarflip.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 商品の価格と週間出来高の履歴。2つの層で持つ。
 *
 *   直近60分: 取得のたび（約20秒）にメモリへ保存。利益が何分続いているかを数えるのに使う。
 *   7日間:    5分ごとに1件を保存（メモリ + ファイル）。利益率の中央値を取るのに使う。
 *
 * 7日分を全商品・20秒ごとに保存すると、1週間で約2,263 × 30,240 件（約 6,800 万件）になり現実的でないため、
 * 長期は5分ごとにしている。20秒の粒度が必要な「利益が続いている時間」は直近60分だけで判定する。
 *
 * ファイルは1行1件のCSV: id,時刻(ミリ秒),最高買い注文,最安売り注文,週の即売り量,週の即買い量
 * 7日より古い行は読み込み時と1時間ごとの書き直しで捨てる。
 */
public final class PriceHistory {
    /** 20秒サンプルを保持する時間。 */
    public static final long RECENT_MS = 60 * 60_000L;
    /** 7日分の保存で5分ごとに1件記録する間隔。 */
    public static final long LONG_INTERVAL_MS = 5 * 60_000L;
    /** 保存する期間。 */
    public static final long KEEP_MS = 7L * 24 * 60 * 60_000L;
    /** 連続とみなす最大の間隔。これより空いていたら途切れたとみなす（取得が止まっていた等）。 */
    public static final long MAX_GAP_MS = 90_000L;
    private static final long REWRITE_MS = 60 * 60_000L;

    /** 1件の記録。 */
    public record Sample(long time, double topBuy, double lowSell, double weekIn, double weekOut) {
    }

    /** 通常の価格（記録の中央値）。gap は 売り − 買い の中央値（売りが買いより高い記録だけ）。 */
    public record Normal(double topBuy, double lowSell, double gap) {
    }

    private final Path file;
    private final Map<String, ArrayDeque<Sample>> recent = new HashMap<>();
    private final Map<String, ArrayDeque<Sample>> longTerm = new HashMap<>();
    private final Map<String, Long> lastLong = new HashMap<>();
    private long lastRewrite = 0;

    /** @param file 保存先（null なら保存しない。テスト用）。 */
    public PriceHistory(Path file) {
        this.file = file;
    }

    /** 起動時に保存ファイルを読む。7日より古い行は捨てて、ファイルも書き直す。 */
    public synchronized void load(long now) throws IOException {
        if (file == null || !Files.exists(file)) return;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] f = line.split(",");
            if (f.length != 6) continue;
            try {
                long t = Long.parseLong(f[1]);
                if (now - t > KEEP_MS) continue;
                push(longTerm, f[0], new Sample(t, Double.parseDouble(f[2]), Double.parseDouble(f[3]),
                        Double.parseDouble(f[4]), Double.parseDouble(f[5])), now - KEEP_MS);
                lastLong.put(f[0], t);
            } catch (NumberFormatException e) {
                // 壊れた行は読み飛ばす
            }
        }
        rewrite(now);
    }

    /**
     * 取得のたびに呼ぶ（新しいデータが届いたときだけ）。追跡中の商品を記録する。
     * 5分以上たったものだけ長期のサンプルとして保存する。
     */
    public synchronized void record(long now, List<Product> products) throws IOException {
        List<String> lines = new ArrayList<>();
        for (Product p : products) {
            Sample s = new Sample(now, p.topBuyOrder(), p.lowestSellOffer(), p.instaSellWeek(), p.instaBuyWeek());
            push(recent, p.id(), s, now - RECENT_MS);
            Long last = lastLong.get(p.id());
            if (last == null || now - last >= LONG_INTERVAL_MS) {
                lastLong.put(p.id(), now);
                push(longTerm, p.id(), s, now - KEEP_MS);
                lines.add(line(p.id(), s));
            }
        }
        if (file == null) return;
        if (!lines.isEmpty()) {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.write(file, lines, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        if (now - lastRewrite >= REWRITE_MS) rewrite(now);
    }

    /**
     * 直近 hours 時間の利益率（%）の中央値。
     * 利益率は保存した最高買い注文と最安売り注文から、今の税率で計算し直す。
     * 件数が minSamples 未満なら NaN（判定しない）。
     */
    public synchronized double medianMarginPercent(String id, long now, double hours, double taxRate, int minSamples) {
        ArrayDeque<Sample> dq = longTerm.get(id);
        if (dq == null) return Double.NaN;
        long from = now - (long) (hours * 3_600_000L);
        List<Double> margins = new ArrayList<>();
        for (Sample s : dq) {
            if (s.time() < from) continue;
            double m = FlipCalculator.marginPercent(s.topBuy(), s.lowSell(), taxRate);
            if (!Double.isNaN(m)) margins.add(m);
        }
        if (margins.size() < minSamples || margins.isEmpty()) return Double.NaN;
        Collections.sort(margins);
        int n = margins.size();
        return n % 2 == 1 ? margins.get(n / 2) : (margins.get(n / 2 - 1) + margins.get(n / 2)) / 2;
    }

    /**
     * 長期の記録（最大7日）の中央値。最高買い注文・最安売り注文・売りと買いの差。
     * 記録が minSamples 件未満なら null（判定しない）。
     */
    public synchronized Normal normal(String id, int minSamples) {
        ArrayDeque<Sample> dq = longTerm.get(id);
        if (dq == null || dq.size() < minSamples) return null;
        List<Double> buys = new ArrayList<>();
        List<Double> sells = new ArrayList<>();
        List<Double> gaps = new ArrayList<>();
        for (Sample s : dq) {
            if (s.topBuy() > 0) buys.add(s.topBuy());
            if (s.lowSell() > 0) sells.add(s.lowSell());
            if (s.topBuy() > 0 && s.lowSell() > s.topBuy()) gaps.add(s.lowSell() - s.topBuy());
        }
        return new Normal(median(buys), median(sells), median(gaps));
    }

    private static double median(List<Double> xs) {
        if (xs.isEmpty()) return 0;
        Collections.sort(xs);
        int n = xs.size();
        return n % 2 == 1 ? xs.get(n / 2) : (xs.get(n / 2 - 1) + xs.get(n / 2)) / 2;
    }

    /**
     * 利益率が minMarginPercent 以上で続いている時間（分）。
     * 最新から遡り、利益が無かった時点を見つけて、その次から今までの時間を返す。
     * 途中のデータが抜けている・記録の先頭まで利益が続いている・最新の記録が古すぎる場合は、
     * 始まりが分からないので -1（判定しない）。
     */
    public synchronized double streakMinutes(String id, long now, double minMarginPercent, double taxRate) {
        ArrayDeque<Sample> dq = recent.get(id);
        if (dq == null || dq.isEmpty()) return -1;
        Sample[] a = dq.toArray(new Sample[0]);
        int i = a.length - 1;
        if (now - a[i].time() > MAX_GAP_MS || !profitable(a[i], minMarginPercent, taxRate)) return -1;
        long start = a[i].time();
        for (int j = i - 1; j >= 0; j--) {
            if (a[j + 1].time() - a[j].time() > MAX_GAP_MS) return -1;
            if (!profitable(a[j], minMarginPercent, taxRate)) return (now - start) / 60_000.0;
            start = a[j].time();
        }
        return -1;
    }

    /** 長期の記録の件数（テストや表示用）。 */
    public synchronized int longTermCount(String id) {
        ArrayDeque<Sample> dq = longTerm.get(id);
        return dq == null ? 0 : dq.size();
    }

    private static boolean profitable(Sample s, double minMarginPercent, double taxRate) {
        double m = FlipCalculator.marginPercent(s.topBuy(), s.lowSell(), taxRate);
        return !Double.isNaN(m) && m >= minMarginPercent;
    }

    private static void push(Map<String, ArrayDeque<Sample>> m, String id, Sample s, long cutoff) {
        ArrayDeque<Sample> dq = m.computeIfAbsent(id, k -> new ArrayDeque<>());
        dq.addLast(s);
        while (!dq.isEmpty() && dq.peekFirst().time() < cutoff) dq.pollFirst();
    }

    private static String line(String id, Sample s) {
        return id + "," + s.time() + "," + s.topBuy() + "," + s.lowSell() + "," + s.weekIn() + "," + s.weekOut();
    }

    /** 長期の記録を全部書き直す（古い行を捨てるため）。 */
    private void rewrite(long now) throws IOException {
        lastRewrite = now;
        if (file == null) return;
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, ArrayDeque<Sample>> e : longTerm.entrySet()) {
            for (Sample s : e.getValue()) {
                if (now - s.time() <= KEEP_MS) lines.add(line(e.getKey(), s));
            }
        }
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) Files.createDirectories(parent);
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(tmp, lines, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}

# Bazaar Flip Helper（Minecraft 26.4 / Fabric）

Hypixel SkyBlock の Bazaar で「買い注文 → 売り注文」のフリップで儲かりそうな品目を、
Hypixel の公開 Bazaar API（APIキー不要）から計算して表示する補助modです。

**表示だけのmodです。** 注文や購入を自動で行う機能はありません（Hypixel のルールで自動操作は禁止されています）。

## 使い方

| コマンド | 内容 |
|---|---|
| `/bzflip` | 1時間あたり利益が大きい順に上位10件 |
| `/bzflip top 20` | 上位N件 |
| `/bzflip item ENCHANTED_DIAMOND` | 品目の詳細とおすすめ価格（Tabで候補） |
| `/bzflip refresh` | 今すぐデータ更新（通常は20秒ごとに自動。Hypixel側でデータが更新されたときだけ表示が変わります） |
| `/bzflip hud` または **Jキー** | 画面左上の表示をON/OFF |
| `/bzflip budget 50000000` | 1回のフリップに使う予算 |
| `/bzflip tax 1.125` | Bazaar税率（%）。Bazaar Flipper強化に合わせて変更 |
| `/bzflip minvolume 200` | 1時間あたり取引量がこれ未満の品目を除外 |
| `/bzflip minmargin 2` | 利益率（%）がこれ未満の品目を除外 |
| `/bzflip settings` | 今の設定 |

設定は `.minecraft/config/bazaarflip.json` に保存されます（`volumeShare` = 市場の取引量のうち自分が取れると見込む割合、`refreshSeconds` = 更新間隔 なども変更可）。

## 計算方法

- 買い注文価格 = 一番高い買い注文 + 0.1
- 売り注文価格 = 一番安い売り注文 − 0.1
- 1個あたり利益 = 売り注文価格 ×（1 − 税率）− 買い注文価格
- 1時間あたり取引量 = min(週間の即売り量, 週間の即買い量) ÷ 168
- 1時間あたり利益 = 1個あたり利益 × min(予算で買える個数, 取引量 × 取り分)

## ビルド方法

1. **JDK 25** をインストール（例: Adoptium Temurin 25）
2. このフォルダで `./gradlew build`（Windowsは `gradlew.bat build`）
3. `build/libs/bazaar-flip-helper-0.1.0.jar` を `.minecraft/mods/` に入れる
4. 同じ `mods` フォルダに **Fabric API（26.4用）** も入れ、Fabric Loader 0.20.1 以上で起動

## ファイル構成

- `src/main/java/com/bazaarflip/core/` … Minecraftに依存しない計算部分（API取得・利益計算）
  - `Main.java` でゲーム外でも試せます
- `src/main/java/com/bazaarflip/` … mod本体（コマンド、HUD、設定、定期更新）

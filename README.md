# Bazaar Flip Helper（Minecraft 26.4 / Fabric）

Hypixel SkyBlock の Bazaar で「買い注文 → 売り注文」のフリップで儲かりそうな品目を、
Hypixel の公開 Bazaar API（APIキー不要）から計算して表示する補助modです。

**表示だけのmodです。** 注文や購入を自動で行う機能はありません（Hypixel のルールで自動操作は禁止されています）。

## 使い方

**Kキー** または `/bzflip gui` で設定画面が開きます。パネルのタイトルをドラッグで移動、セクション名クリックで折りたたみ、スライダーはクリックしたまま左右ドラッグかマウスホイールで調整できます。右側の数値をクリックするとキーボードで入力できます（Enterで確定、Escで取り消し。予算は `500k` `10m` `1.5b`、売れ残り期間は `30m` `12h` `3d` のように入力）。設定画面を開いている間は、HUDもドラッグで好きな位置に動かせます。変更はすぐ一覧・HUDに反映され、画面を閉じると保存されます。下のコマンドでも同じ設定を変えられます。


| コマンド | 内容 |
|---|---|
| `/bzflip` | 1時間あたり利益が大きい順に上位10件 |
| `/bzflip top 20` | 上位N件 |
| `/bzflip item ENCHANTED_DIAMOND` | 品目の詳細とおすすめ価格（Tabで候補） |
| `/bzflip refresh` | 今すぐデータ更新（通常は20秒ごとに自動。Hypixel側でデータが更新されたときだけ表示が変わります） |
| `/bzflip hud` または **Jキー** | 画面左上の表示をON/OFF |
| `/bzflip budget 50000000` | 1回のフリップに使う予算。一覧・`item`・HUD に、この予算で買える個数とその利益が出ます |
| `/bzflip tax 1.125` | Bazaar税率（%）。Bazaar Flipper強化に合わせて変更 |
| `/bzflip minvolume 200` | 1時間あたり取引量がこれ未満の品目を除外 |
| `/bzflip minmargin 2` | 利益率（%）がこれ未満の品目を除外 |
| `/bzflip backlog 30m` / `12h` / `3d` | 売れ残り期間（sales backlog）が上限を超える品目を除外。`m` で分、`h` で時間、`d` または単位なしで日。既定3日、`0` 以下で無効 |
| `/bzflip fill 30m` / `6h` / `1d` | 買い注文が埋まる目安が上限を超える品目を除外。既定は無効、`0` で無効 |
| `/bzflip preset short` / `long` | テンプレートを適用。**短時間**: 1時間あたり利益順、買い埋まり1時間以内、売れ残り12時間以内、利益率2%以上。**長時間**: 総利益順、買い埋まり制限なし、売れ残り3日以内、利益率5%以上。予算・税率・モード・エンチャント・注文数/個数の上限は変えない（GUIの「テンプレ」ボタンでも同じ） |
| `/bzflip fav add <ID>` / `remove <ID>` / `list` | お気に入り品目。フィルタを無視して今の価格・利益・売り切るまでの時間を表示 |
| `/bzflip split [件数]` | 予算を上位N件（既定3）に等分して、それぞれ何個買うか・利益を表示。端数のコインは使わない |
| `/bzflip template save <名前>` / `use <名前>` / `delete <名前>` / `list` | 今のフィルタと並べ替えを名前つきで保存・呼び出し（予算・税率・モードは含まない） |
| `/bzflip myorder buy <ID> <価格> [個数]` / `sell ...` / `remove <ID>` / `list` | 自分の注文を手で登録し、1位かどうかを表示・HUDに表示。同じ価格は「同値(先着順)」。Hypixelのデータからは注文を取れないため、登録は手入力。`/bz` の「Manage Orders」画面を開くと、そこに無い注文を登録から自動で外す（読み取るだけで、画面の操作はしない）。画面の文字の形式は未検証 |
| 自動登録 | チャットの `[Bazaar] Buy Order Setup! 900x … for … coins` / `Sell Offer Setup!` で自分の注文を登録し、`Cancelled! Refunded … coins from cancelling …` で返金額の近い注文を削除（確認済みの文面のみ） |
| 抜かれ通知 | 自分の注文が1位から抜かれた・同値になったとき、チャットでお知らせする（設定画面の「抜かれたら通知」でオフにできる） |
| 設定画面 | 3列のOdin風。項目をクリックか右クリックで右側に詳細が開く。「テンプレート」列に「マイ設定」の保存と適用がある |
| `/bzflip sort hour` / `total` / `item` / `backlog` / `fill` / `cycle` | 並べ替え（1時間あたり利益／総利益／1個あたり利益／売れ残りが短い順／買い注文が早く埋まる順／売り切るまでが短い順） |
| `/bzflip enchants` | エンチャント本を含めるかの切り替え（既定は除外） |
| `/bzflip mode bazaar` / `/bzflip mode npc` | モード切り替え。Bazaar Flip（買い注文→売り注文）と NPC Flip（買い注文→NPCに売る）を分けて表示 |
| `/bzflip maxoffers 3` | 出す注文の数の上限（1注文は最大71,680個）。`0` で無制限 |
| `/bzflip maxitems 500k` | 扱う個数の上限。`0` で無制限 |
| `/bzflip settings` | 今の設定 |

設定は `.minecraft/config/bazaarflip.json` に保存されます（`volumeShare` = 市場の取引量のうち自分が取れると見込む割合、`refreshSeconds` = 更新間隔 なども変更可）。

## 計算方法

- 買い注文価格 = 一番高い買い注文 + 0.1
- 売り注文価格 = 一番安い売り注文 − 0.1
- 1個あたり利益 = 売り注文価格 ×（1 − 税率）− 買い注文価格
- 1時間あたり取引量 = min(週間の即売り量, 週間の即買い量) ÷ 168
- 予算で買える個数 = floor(予算 ÷ 買い注文価格)
- 予算の利益 = 1個あたり利益 × 予算で買える個数（全部が売り注文で売れたと仮定）
- 1時間あたり利益 = 1個あたり利益 × min(予算で買える個数, 取引量 × 取り分)
- 予算で買える個数には「注文数の上限 × 71,680」と「個数の上限」もかかります。`/bzflip item` で注文の分け方（何件、最後の注文が何個か）を表示します
- NPC Flipモード：NPCの買取価格（Hypixelの公開アイテム一覧 `v2/resources/skyblock/items` の `npc_sell_price`、起動時と1時間ごとに取得）に売る前提で計算します。NPC売りに税金はかからず、取引量は買い注文側（即売り量）だけで決まり、売れ残り期間は対象外（`NPC` と表示）です。Bazaar Flipモードでは NPC 価格は使いません
- エンチャント本（`ENCHANTMENT_` で始まる商品）は既定で除外します
- 売れ残り日数（sales backlog）= 売り注文の総数量 ÷ (sellMovingWeek ÷ 7)
- 買い注文が埋まる目安 = 予算で買える個数 ÷ (即売り量/週 ÷ 7)、売り切れる目安 = 同じ個数 ÷ (即買い量/週 ÷ 7)。市場の約定がすべて自分に来た場合の最短の推定。HUDでは1時間以内=緑、12時間以内=黄、1日以内=橙、それ以上=赤
  - 売り注文の総数量は API の `sell_summary` の各注文の `amount` 合計（一覧が無ければ `quick_status.sellVolume`）
  - `sellMovingWeek` が 0 の品目は無限大として除外
  - **この式は推測です。** 参考にしたサイトの式は未確認です。また API の名前は直感と逆で、`sell_summary` と `sellMovingWeek` はどちらも即売り側（買い注文の板とその約定量）を表します。`sell_summary` は上位の注文だけに切り詰められているため、合計が実際より小さく出ることがあります
  - 一覧（`/bzflip`）、詳細（`/bzflip item`）、HUD に表示されます。1時間未満は分（例 `45m`）、1日未満は時間（例 `18.5h`）、それ以上は日（例 `2.3d`）で表示

## ビルド方法

1. **JDK 25** をインストール（例: Adoptium Temurin 25）
2. このフォルダで `./gradlew build`（Windowsは `gradlew.bat build`）
3. `build/libs/bazaar-flip-helper-<バージョン>.jar` を `.minecraft/mods/` に入れる
4. 同じ `mods` フォルダに **Fabric API（26.4用）** も入れ、Fabric Loader 0.20.1 以上で起動

## ファイル構成

- `src/main/java/com/bazaarflip/core/` … Minecraftに依存しない計算部分（API取得・利益計算）
  - `Main.java` でゲーム外でも試せます
- `src/main/java/com/bazaarflip/` … mod本体（コマンド、HUD、設定、定期更新）

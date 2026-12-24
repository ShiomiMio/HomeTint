# 実機チェックリスト（ColorOS）

[English](DEVICE_CHECKS.md) · [简体中文](DEVICE_CHECKS.zh-Hans.md) · [繁體中文](DEVICE_CHECKS.zh-Hant.md) · **日本語**

エミュレーター（Pixel Launcher）では ColorOS 固有のコードパスをテストできません。フックのコードを変更したとき、およびスマートフォンのランチャーが更新されたときは、毎回次の順序で確認してください。ログで確認できる項目はログだけで確認し、スマートフォンは操作しません。

## 0. 準備

```sh
adb connect <スマートフォンのアドレス>
python -I tools/hook_precheck.py <スマートフォンから取得した OplusLauncher.apk>   # ランチャーを再起動する前に実行。RELEASING.md を参照
```

モジュールのログは `/data/adb/lspd/log/modules_*.log` にあります（root が必要）。ColorOS では HomeTint のログは logcat に出ません。

```sh
adb shell su -c "grep -h 'moe.shiomi.hometint' /data/adb/lspd/log/modules_*.log | grep -v 'Loading\|Loaded' | tail -40"
```

## 1. ログだけで確認できるもの

| 項目 | ログにあるべきもの | あってはならないもの |
|---|---|---|
| フックがすべて導入された | `hooks installed for com.android.launcher, v… (<バージョン番号>…)` | `install failed`、`skip hook` |
| 起動に成功した | `launcher started, crash streak cleared` | `crash counted` |
| アニメーション中の Monet アイコン | `themed bitmaps active for animations`、`themed bitmaps: N built in M ms` | `themed bitmap failed` |
| アプリごとのアイコンの状態の記録 | `icon cache state: per app (…)` | `whole config`、`no config stamp` |
| カラーアイコン（カラーアイコンを含むアイコンライブラリがある場合） | `colour icons active (…)` | `colour icon failed`、`colour file … missing` |
| 設定変更後の更新 | `config changed (stamp …), refreshing icons` | `icon refresh failed` |
| 設定アプリがモジュールに接続できる | （`status bridge unavailable` なし） | `status bridge unavailable` |

スタートページのステータスカード：`有効` はステータスの通信経路が正常であることを示します。「HomeTint をランチャーで起動できませんでした」と表示される場合は、ステータスカードの「ログをエクスポート」にエラーの詳細が含まれます。

## 2. 目で確認するもの（数分）

1. ホーム画面：あるアプリの Monet アイコンを変更して（アプリアイコン › 任意のアプリ）ランチャーに戻ると、そのアプリのアイコンだけが変わり、ほかのアイコンはちらつきません。
2. ドロワーと検索：カラーアイコン（カラーアイコンを含むアイコンライブラリを使っている場合）がドロワー、検索、履歴に表示され、「システムのアイコン形状に切り抜く」のときは形がシステムのアイコンと一致します。
3. システム画面のカラーアイコン（アイコンの見た目 › システム画面でもカラーアイコンを使用、オンの場合）：設定のアプリ一覧や共有メニューにカラーアイコンが表示されます。
4. アプリアイコン › グリッド表示：「カラーアイコン」に切り替えると、カラーアイコンのないアプリにはランチャー上の元のアイコン（ART+）が表示され、形はランチャーと一致します。
5. アイコンパック：アイコンパックを新規作成すると、そのページの「ランチャーで使う」に「システムランチャー」があり、それをタップするとテーマエディターが開き、ランチャー › アイコンでこのパックを選べます（プレビューのみで、適用は不要です）。
6. ランチャーの再起動後、数秒以内にスタートページのステータスカードが「有効」になります。

## 3. 問題が起きたとき

- まずログをエクスポートします（設定 › トラブルシューティング › ログをエクスポート、またはステータスカードのボタン）。
- `install failed` の後の例外がフックを示します。`tools/hook_precheck.py` でランチャーの APK と照合し、対象が欠落しているのか抽象メソッドなのかを確認します。
- `app_icons.db` は削除しないでください。`/data/oplus/uxicons` は、確認した後に限り、先にバックアップしてから書き込みます。

## 4. HyperOS（システムアイコンを適用中のテーマとして書き込む）

1. LSPosed：HomeTint の適用範囲に「システムフレームワーク」がある（スイッチをオンにすると要求します）。再起動後の logcat に `theme guard: N check(s) in system_server`（N ≥ 1）が出る。
2. アイコンの見た目 › システム画面でもカラーアイコンを使用：説明行に問題が表示されない。`/data/system/theme/icons` に `META-INF/hometint.properties` と `res/drawable-xxhdpi/<パッケージ名>.png` がある。ホーム画面と設定にアイコンが表示される。
3. テーマの検証を過ぎるまで待つ（起動 30 分後、その後 8 時間ごと）：アイコンが変わらない。
4. 壁紙を変える：1 分以内にアイコンが追従する。ダークモードを切り替える：アイコンが書き直され、数秒で変わる（HyperOS 4 のホーム画面自体にはダークモード用のアイコンがない）。ほかのアプリを開いているときは、そのアプリを離れてから 15 秒以内（遅くとも 1 時間後）に変わり、アプリは作り直されない。
5. 時計やカレンダーを持つアイコンライブラリかランチャーのアイコンパックを使う：アイコンが時刻に合わせて動く（アイコン内の `layer_animating_icons/<パッケージ名>/`）。HomeTint がアイコンを描かないアプリはテーマの動くアイコンのまま。
6. アイコンがレイヤーに分かれたテーマ（`res/drawable-xxhdpi/<パッケージ名>/0.png`、`1.png`）：HomeTint がアイコンを描かないアプリはテーマのアイコンのまま。
7. 端末を再起動し、HomeTint を開かない：それでもアイコンがダークモードに追従する。中国版では、スイッチがオンの間 HomeTint の「自動起動」の権限がオンになる。
8. スイッチをオフにする：元のアイコンに戻り、`/data/system/theme/.runtime/hometint` が削除される。

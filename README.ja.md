<p align="center">
  <img src="docs/readme/sticker.png" width="560" alt="HomeTint">
</p>

<p align="center">
  <a href="README.md">English</a> · <a href="README.zh-Hans.md">简体中文</a> · <a href="README.zh-Hant.md">繁體中文</a> · <b>日本語</b>
</p>

<p align="center">
  <a href="https://shiomi.moe/hometint/">公式サイト</a> · <a href="https://icons.shiomi.moe/">コミュニティライブラリ</a> · <a href="https://github.com/ShiomiMio/HomeTint/releases">ダウンロード</a>
</p>

HomeTint は、Pixel や AOSP ベースの Android 向けのアイコンテーマストアです。アイコンライブラリはオンラインコミュニティから入手するか自作でき、Monet アイコンとカラーアイコンの両方を収められます。HomeTint はライブラリをスマートフォン上でアイコンパックにします。アイコンパックに対応したランチャーでは、root なしで、すべてのアプリに壁紙の色に合わせたアイコンが付きます（ColorOS / OxygenOS のランチャーもアイコンパックに対応していますが、各アプリのアイコンはどこでも 1 つです）。root がある場合、LSPosed 版は Pixel Launcher と AOSP Launcher3 でも動作し、ColorOS / OxygenOS ではホーム画面だけを Monet アイコンにして、ほかの場所はカラーアイコンのままにします。

<p align="center">
  <img src="docs/readme/ja/home.png" width="24%" alt="HomeTint のアイコンを使ったホーム画面">
  <img src="docs/readme/ja/libraries.png" width="24%" alt="アイコンライブラリとライブラリのメニュー">
  <img src="docs/readme/ja/pack.png" width="24%" alt="HomeTint が作ったアイコンパックのページ">
  <img src="docs/readme/ja/icons.png" width="24%" alt="アイコンパックのアイコン">
</p>
<p align="center"><sub>Android 17 の Pixel Launcher · アイコンライブラリ · HomeTint が作ったアイコンパック · そのアイコン</sub></p>

## Pixel・AOSP 向けのアイコンテーマストア

- **選んで適用**：コミュニティからライブラリをダウンロードし、Lawnchair、Nova、Kvaesitso などアイコンパックに対応したランチャーでアイコンパックとして適用します。root がある場合、LSPosed 版は Pixel Launcher と AOSP Launcher3 に直接適用します。
- **システムのランチャーで好きなアイコンパック**（LSPosed 版）：アイコンの見た目 › ランチャーのアイコンパック で、インストール済みのアイコンパックを Pixel Launcher と AOSP Launcher3 に適用します。形式のすべてが有効です：今日の日付を表示するカレンダー、針が動く時計、用途で指定されたアイコン（既定のブラウザ、電話など）、パックにアイコンのないアプリ向けの背景・マスク・縮小率。One UI ホームでもここで選んだパックが使えます。ランチャー自身がパックを適用する ColorOS / OxygenOS と OriginOS では、そのランチャーが読まないカレンダー、針が動く時計、用途で指定されたアイコンを HomeTint が補います。
- **常に最新**：ライブラリの新しいバージョンはインストール済みのものをそのまま更新し、アイコンやアプリが変わるとアイコンパックは自動で作り直されます。
- **すべてのアプリに対応**：テーマアイコンのないアプリにも、ライブラリ、システムの再描画、またはアプリアイコンからの自動生成でアイコンが付きます。

## アイコンライブラリ：Monet アイコンとカラーアイコン

アイコンライブラリは、2 種類のアイコンをまとめて収められる zip で、パッケージ名でアプリと照合されます。

- **Monet アイコン**：壁紙の色で塗られる白い図形（テーマアイコンのスタイル）。
- **カラーアイコン**：フルカラーのアイコン。デザインどおりに表示するか、システムの形に切り抜きます。

ライブラリは、コミュニティからの入手、インストール済みのテーマアイコンパック（Lawnicons、Arcticons など）からの移行、任意のライブラリ zip や Huawei / Honor のテーマ（.hwt または .hnt。中のアイコンから Monet アイコンを生成可能）のインポート、アイコンパックの変換（個人での使用に限る。インストール済みのものも APK ファイルも可）で用意できます。HomeTint はサードパーティのアイコンを同梱していません。ライブラリは Huawei / Honor のテーマとして、任意の場所に保存するか、テーマアプリが読み込むフォルダにインストールできます。そのフォルダでは、ライブラリより古いテーマを示して更新でき、ほかのテーマのアイコンをライブラリのものに置き換えられます（アイコン以外の内容は変わりません）。アイコンパックの APK ファイルはテーマに、テーマはアイコンパックの APK に、どちらもインストールせずに変換できます。アイコンライブラリから作ったアイコンパックとテーマにはそのアイコンライブラリも入るため、元に戻すと同じアイコンライブラリになります（設定 › 作成 › 変換内容 で反映される内容のみを選んだ場合を除く）。テーマのページは EMUI、HarmonyOS、MagicOS で表示され、ほかの端末では設定でオンにできます（Huawei や Honor の端末では未検証）。

ほかのシステムのテーマも同じように、どの端末でも読み込めます：HyperOS / MIUI（.mtz）、OriginOS（.itz）、ColorOS / OxygenOS（無料テーマ。有料テーマのアイコンは暗号化されています）、One UI のテーマパッケージとアイコンパッケージ。どれもライブラリとしてインポートするか、アイコンパックの APK や Huawei / Honor のテーマに変換できます。「この端末のテーマ」には、選んだフォルダ（システム自身のダウンロードフォルダを最初に開きます）、One UI のテーマ、root がある場合（LSPosed 版）は使用中のテーマとプリインストールのテーマが並びます。各テーマアプリは自社ストアのファイルや署名済みのファイルしか受け付けないため、HomeTint はそれらのテーマを作りません。アイコンパックを読み込まない HyperOS のランチャーには、LSPosed 版が使用中のテーマへアイコンを書き込みます（後述）。

自作するときは、アプリが今表示しているアイコンからアプリごとに選ぶか、[アイコンライブラリの作り方](docs/CREATING_LIBRARIES.ja.md)に沿って作ります。[`hometint-libtools`](docs/LIBRARY_TOOLS.ja.md) はライブラリを検査し、できるだけ小さい zip にパックします。

## スマートフォンでアイコンパックを作成

- **アイコンパックを作成**：HomeTint がスマートフォン上であなたのアイコンからアイコンパックのアプリを作り、インストールします。
- **専用のページ**：各アイコンパックには Material 3 Expressive のページがあり、アイコン、端末のアプリをどれだけカバーしているか、作者とライセンスの情報、適用方法を表示します。
- **共有・販売**：独自のパッケージ名、バージョン、署名鍵を設定でき、支援の方法やメールでのアイコンリクエストを添えられます。Android プロジェクトとしてエクスポートし、ストア向けの App Bundle をビルドすることもできます。インストールや共有の前に、HomeTint はアイコンパックの中身が HomeTint のテンプレートとあなたのアイコンだけで、権限を要求しないことを検査します。詳しくは[アイコンパックの公開](docs/PUBLISHING_PACKS.ja.md)をご覧ください。

## オンラインコミュニティ

[icons.shiomi.moe](https://icons.shiomi.moe/) とアプリ内で：

- **見つける**：検索し、いいねの多い順、ダウンロードの多い順、評価が高い順、今週の人気順で並べ替えられます。
- **フォロー**：ライブラリへのいいねとブックマーク、作者のフォロー、作者ページの閲覧、作者への直接の支援ができます。
- **共有**：GitHub でログインして、ライブラリとその新しいバージョンをアップロードします。
- **GitHub から公開**：自分の公開リポジトリを連携すると、ライブラリの `.zip` を添付した新しいリリースが新しいバージョンとして公開されます（[仕組み](docs/COMMUNITY.ja.md#655-github-リポジトリからの公開)）。
- **評価**：ライブラリをおすすめするかどうかを選んでレビューを書けます。全体の評価には Steam の用語（非常に好評、賛否両論など）を使い、作者は各レビューに返信できます。
- **願いとフィードバック**：ライブラリにまだないアプリのアイコンを願ったり、アイコンの問題を作者に知らせたりできます。願いがかなったとき、問題が修正されたときはアプリに表示されます。誰が書いたかは作者には表示されません。

<p align="center">
  <img src="docs/readme/ja/community.png" width="24%" alt="コミュニティのアイコンライブラリ一覧">
  <img src="docs/readme/ja/library.png" width="24%" alt="コミュニティのライブラリの詳細と Monet アイコン">
</p>
<p align="center"><sub>コミュニティのアイコンライブラリ · ライブラリの詳細と Monet アイコン</sub></p>

コミュニティサーバーは誰でも運用でき（[コミュニティサーバーの運用](docs/SELF_HOSTING.ja.md)）、アプリは複数のサーバーを使えます。コミュニティ機能は設定でオフにできます。[プライバシーポリシー](docs/PRIVACY.ja.md)と[利用ポリシー](docs/RULES.ja.md)もご覧ください。

## そのほかの機能

- **アプリごとの設定**：取得元（アプリ内蔵、システムの再描画、4 つの生成方式、アイコンライブラリ、アイコンパックのアイコン、画像、別のアプリのレイヤー、元のアイコン）とサイズ（30〜150%）を選べます。
- **アイコンのプリセット**：使用中のアイコンライブラリ、個別に変更したアイコン、アイコンの見た目をまとめて保存し、いつでも切り替えられます。
- **カラーアイコンを統一**：すべてのカラーアイコンの形（システムに従う、角丸四角形、円形、四角形、クッキー、アーチ）と大きさをそろえられます。ランチャーでも、作成したアイコンパックでも有効です。
- **ColorOS と OxygenOS**（LSPosed 版）：Monet アイコンはホーム画面、ホーム画面のフォルダ、ドックだけに表示され、アプリドロワー、検索、履歴は ART+ のアイコンのまま、またはアイコンライブラリのカラーアイコンを表示します。アプリを開く・閉じるアニメーションもテーマアイコンを使います。任意で、設定や共有メニューなどのシステム画面でもカラーアイコンを使えます。アイコンライブラリにあるカラーの時計とカレンダー、Monet のカレンダーは時間とともに変わります。
- **One UI ホームと OriginOS のランチャー**（LSPosed 版）：アイコンライブラリのカラーアイコン、または Monet アイコンを表示します（「アイコンの見た目」でホーム画面のみかすべての場所を選択）。時計とカレンダーは時間とともに変わります。任意で、アプリを長押ししたときのメニューに「アイコンを変更」を追加できます。各社のランチャーをエミュレーターで検証済みです。Samsung と vivo の端末では未検証です。
- **HyperOS**（LSPosed 版、root が必要、試験運用）：「システム画面でもカラーアイコンを使用」で HomeTint のアイコンを使用中のテーマに書き込み、ホーム画面、設定、ほかのアプリに表示します。テーマのほかの内容はそのままで、オフにすると元のアイコンに戻ります。モジュールの適用範囲の「システムフレームワーク」が、HyperOS がアイコンを既定に戻すのを防ぎます。ダークモード用のアイコンも書き込みます。オンにすると、「ランチャーのアイコンパック」で、インストール済みのアイコンパックを同じ方法で適用します。アイコンパックやアイコンライブラリの時計とカレンダーは時刻に合わせて動き、ほかのアプリはテーマ自身の動くアイコンのままです。Xiaomi の端末では未検証です。
- **Pixel Launcher と AOSP Launcher3（Android 13–17）**（LSPosed 版）：Monet アイコンをどこに表示するかはシステムのテーマアイコンのスイッチで決まります。アイコンライブラリにある時計とカレンダー（カラーと Monet）は時間とともに変わります。変更はランチャーを再起動せずにその場で反映され、ランチャーがクラッシュを繰り返すとモジュールは自動で無効になります。
- **移行**（LSPosed 版、root が必要）：Lawnchair（と Neo Launcher）や Kvaesitso でアプリごとに設定したアイコンを HomeTint に移行できます。
- **アプリ**：Material 3 Expressive で、壁紙の色に合わせて表示されます。タブレットや開いた折りたたみ端末では 2 ペイン表示になり、キーボード、マウス、ドラッグ＆ドロップ、TalkBack に対応しています。すべての設定とカスタムアイコンを 1 つの zip に、手動または変更のたびに自動でバックアップします。
- **言語**：English（US / UK）、简体中文、繁體中文（台灣 / 香港）、日本語、한국어、Deutsch、Español、Français、Português (Brasil)、Русский、Türkçe、العربية、Tiếng Việt、Bahasa Indonesia。アイコンパックのページも同じ言語で表示されます。

## ダウンロード

[GitHub Releases](https://github.com/ShiomiMio/HomeTint/releases)。2 つの版は同時にインストールできます。

| | root 不要版 | LSPosed 版 |
|---|---|---|
| ファイル | `HomeTint-v*-noroot.apk` | `HomeTint-v*.apk` |
| 必要なもの | Android 12 以降 | root と LSPosed または Vector（API 102 以降） |
| アイコンが表示される場所 | アイコンパックに対応したランチャー | システムのランチャーと、アイコンパックに対応したランチャー |

「設定 › バックアップと復元 › 設定を…版に移行」で、設定とアイコンライブラリをもう一方の版に移せます。アイコンパックは作成した版がそれぞれ管理します。

LSPosed 版は LSPosed モジュールリポジトリ（`moe.shiomi.hometint`）にもあります。設定方法：

1. LSPosed または Vector（API 102 以降）をインストールします。
2. `HomeTint-v*.apk` をインストールします。
3. LSPosed → モジュール → HomeTint を有効にし、適用範囲で使っているランチャー（ColorOS の「システムランチャー」、Pixel Launcher、Launcher3、One UI ホーム、OriginOS のランチャー）を選びます。HyperOS では代わりに「システムフレームワーク」を選びます。
4. HomeTint のスタートページで「ランチャーを再起動」をタップするか、端末を再起動します（HyperOS では端末の再起動が必要です）。ColorOS / OxygenOS では、システムのアイコンスタイルを ART+ のままにします。

アンインストール：「システム画面でもカラーアイコンを使用」をオンにしている場合は先にオフにし、アプリをアンインストールしてから、ランチャーまたは端末を再起動します。

## 開発者向け

| ドキュメント | 内容 |
|---|---|
| [アイコンライブラリの作り方](docs/CREATING_LIBRARIES.ja.md) | ライブラリを手作業で作る手順 |
| [ライブラリツール](docs/LIBRARY_TOOLS.ja.md) | `hometint-libtools`：ライブラリの検査、できるだけ小さい zip へのパック（エイリアスは自動で書き込み）、展開、新規作成。CI の例付き |
| [フォーマット仕様](docs/LIBRARY_FORMAT.ja.md) | フォーマットのすべてのルール |
| [アイコンパックの公開](docs/PUBLISHING_PACKS.ja.md) | パッケージ名、署名鍵、ライセンス、ストア向けビルド |
| [コミュニティの説明](docs/COMMUNITY.ja.md)、[コミュニティサーバーの運用](docs/SELF_HOSTING.ja.md) | コミュニティサーバーの API と、自分で運用する方法 |

### ビルド

JDK 17 以降と Android SDK（compileSdk 37.2、SDK の `platforms/android-37.2`）が必要です。

```bash
./gradlew distApk
```

APK は `dist/` に出力されます：`HomeTint-v<バージョン>.apk`（LSPosed 版）と `HomeTint-v<バージョン>-noroot.apk`（root 不要版）。どちらも同じコードから Gradle のフレーバー `lsposed` と `noroot` としてビルドされます。
`./gradlew verify` で、CI と同じく全モジュールの単体テストと Android Lint を実行します。コンパイラと Lint の警告はビルドを失敗させます（ローカルで試すときは `-Phometint.allowWarnings` で通せます）。`./gradlew :libtools:libtoolsJar` でライブラリツールを、`./gradlew :server:serverJar` でコミュニティサーバーをビルドします。Android SDK がない環境では、どちらも `-Phometint.serverOnly=true` を付けます。

UI のテキスト：言語ごとに `tools/i18n/<言語>.json` の 1 ファイルです（`en.json` が原文、`NOTES.md` は翻訳者向け、共通の用語は `tools/i18n/GLOSSARY.md`）。編集したら `python tools/strings_gen.py` を実行してください。抜けている項目、プレースホルダー、複数形をチェックしてから `strings.xml`（アイコンパックのテンプレートとコミュニティサーバーのページのテキストを含む）を生成します。`python tools/glossary_check.py` は共通の用語を確認します。CI もこの 2 つを実行します。生成されたファイルは直接編集しないでください。

リリース署名：プロジェクトのルートに `keystore.properties`（`storeFile`、`storePassword`、`keyAlias`、`keyPassword`）を置くか、環境変数 `HOMETINT_STORE_FILE`、`HOMETINT_STORE_PASSWORD`、`HOMETINT_KEY_ALIAS`、`HOMETINT_KEY_PASSWORD` を設定します。どちらもない場合、APK は署名されず（`HomeTint-v<バージョン>-unsigned.apk`）、インストールできません。ビルドを試すときは、デバッグ鍵で署名される `./gradlew :app:assembleNorootDebug` か `:app:assembleLsposedDebug` を使ってください。

### 仕組み

- `hook/`：ランチャーのプロセス内のフック。ColorOS のランチャー（`Hooks`）：ランチャーがキャッシュするアイコンにモノクロレイヤーと ART+ の形のプレートを付け、ランチャー自身のテーマアイコンをホーム画面、フォルダ、ドックでだけ描画させます。Launcher3 ベースのランチャー（`Launcher3Hooks`）：ランチャーがアイコンプロバイダーにアイコンを求めたときに、HomeTint のモノクロレイヤーまたはカラーアイコンを渡し、設定をアイコンキャッシュの状態に書き込むので、設定が変わるとアイコンが作り直されます。
- `core/`：ランチャーと設定アプリで共有する取得元の解決と描画。プレビューと実際の表示が一致します。
- `app/`：設定アプリ。設定はアプリ内に保存され、LSPosed のリモート設定とリモートファイルでランチャーに渡されます。
- `format/`：ライブラリのフォーマット。アプリ、コミュニティサーバー（`server/`）、ライブラリツール（`libtools/`）で共有しています。
- `apk/`：端末上でアイコンパックの APK を書き出します（バイナリ XML、`resources.arsc`、zip のアラインメント、APK 署名）。Android に依存しない純粋な Kotlin なので、`aapt2` と `apksigner` に照らしてテストできます。
- `iconpack/`：アイコンパック自身のアプリ（Apache-2.0）で、`apk/` が中身を書き込みます。`iconpack/project/` は HomeTint が書き出す Android プロジェクトで、Android Studio でアイコンパックをビルドするためのものです。
- `server/`：コミュニティサーバー。`libtools/`：ライブラリツール。`third_party/`：同梱の material-color-utilities。
- `tools/`：`strings_gen.py`（UI のテキスト）、`hook_precheck.py`（ランチャーの APK に照らしたフック対象の確認）、`ui_regress.sh` と `ui_langs.sh`（エミュレータで全ページのスクリーンショット）。

## 謝辞

HomeTint は、次のプロジェクトの成果とドキュメントを参考にし、または利用しています。

- [LSPosed](https://github.com/LSPosed/LSPosed) と [libxposed](https://github.com/libxposed)：LSPosed 版が動作するフレームワーク。
- [material-color-utilities](https://github.com/material-foundation/material-color-utilities)：Monet アイコンの配色。
- [ADW Launcher](https://github.com/AnderWeb/android_packages_apps_Launcher)、[Nova Launcher](https://novalauncher.com)、[Lawnchair](https://github.com/LawnchairLauncher/lawnchair)、[Kvaesitso](https://github.com/MM2-0/Kvaesitso)、[CandyBar](https://github.com/zixpo/candybar)：HomeTint がアイコンパックの読み書きで従う慣例。
- [Lawnicons](https://github.com/LawnchairLauncher/lawnicons) と [Arcticons](https://github.com/Arcticons-Team/Arcticons)：オープンソースのアイコンセット。HomeTint はこれらからアイコンライブラリを作るとき、そのライセンスを表示します。
- [HyperIconPack](https://github.com/yungui314/HyperIconPack)：HyperOS が適用中のテーマのアイコンを検証・再読み込みする仕組み。HomeTint の HyperOS 対応はこれに沿っています。
- [Magic Themer](https://github.com/tzii/magic-themer)：Honor MagicOS のテーマに関する調査（ランチャーがアイコンを名前で探す方法、テーマアプリが受け付ける説明ファイル・タイトル・アーカイブ構成）。
- [Huawei-To-Honor-Theme-Converter](https://github.com/buergerr/Huawei-To-Honor-Theme-Converter) と [Huawei_theme_package_utils](https://github.com/yanhuajun/Huawei_theme_package_utils_v9.x)：Huawei と Honor のテーマでシステムアプリのアイコンに使われるファイル名。

## 開発を支援

Ethereum などの EVM チェーン：`0x065DD4B7409FCFC466373ed2E3b693a6262d0D0E`

## ライセンス

© 2026 汐見未央（ShiomiMio）。[GPL-3.0-or-later](LICENSE)。サードパーティのコンポーネント：[NOTICE](NOTICE)。

アイコンパックのテンプレート（`iconpack/`：HomeTint が作るすべてのアイコンパックに含まれるページとコード）は別途 [Apache-2.0](iconpack/LICENSE) でライセンスされています（[iconpack/NOTICE](iconpack/NOTICE)）。HomeTint で作ったアイコンパックは、作者が決めた条件で共有・公開・販売できます（[アイコンパックの公開](docs/PUBLISHING_PACKS.ja.md)）。その際、各アイコンパックに含まれる表記（アイコンパックのページ › 情報 › オープンソース ライセンス）を残してください。アイコンパックのアイコンとテキストは作者のものです。ほかのアイコンライブラリから取り入れたアイコンには、そのライブラリのライセンスが適用されます。

「概要」ページに表示される作者のプロフィール画像（`app/src/main/res/drawable-nodpi/author_avatar.webp`）は [あうち](https://www.pixiv.net/users/68895837) 氏によるイラストで（© あうち）、同氏の許諾を得て使用しています。GPL を含む本リポジトリのいずれのライセンスの対象でもなく、同氏の許諾なくほかで使用することはできません。

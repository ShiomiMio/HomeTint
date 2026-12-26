# リリース手順

[English](RELEASING.md) · [简体中文](RELEASING.zh-Hans.md) · [繁體中文](RELEASING.zh-Hant.md) · **日本語**

## バージョンと変更履歴

1. `gradle.properties`：`hometint.versionName` を設定し、`hometint.versionCode` を上げます。バージョンコードは上げるだけで、下げません。
2. `CHANGELOG.md` と `CHANGELOG.zh-Hans.md`（すべての変更履歴）：そのバージョンに日付を付けます。アプリの更新ページ、GitHub のリリース、F-Droid に表示する短い説明は `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`（en-US、zh-CN、zh-TW、ja-JP。500 文字以内で、新しいことを気軽な数行で）に書きます。`python -I tools/release_notes.py app <フォルダ>` で https://shiomi.moe/hometint/changelog/ 用のアプリの `<言語>.md` ファイルを、`python -I tools/release_notes.py release <バージョン>` でリリースの本文を作ります。
3. 設定アプリ：HomeTint_API37 エミュレーターで `tools/ui_regress.sh check` を実行すると、前回の `baseline`（前のリリースのときに取得したもの）と見た目が異なるページが一覧表示されます。build/ui-regress/check にある、一覧の各ページの PNG を確認してください。
4. 新しいビルドでランチャーを再起動する前に（およびランチャーの更新後に）、フックをランチャーと照合します：ランチャーの APK を取り出し（`adb shell pm path com.android.launcher` のあと `adb pull`。Pixel は `com.google.android.apps.nexuslauncher`、One UI は `com.sec.android.app.launcher`、vivo は `com.bbk.launcher2`。それぞれ確認します）、`python -I tools/hook_precheck.py <apk>` を実行します。このツールは SDK の dexdump で APK の dex ファイルを読み、フックのコードが参照するすべてのクラス、メソッド、フィールドについて報告します：`MISSING`（必須のものがない：モジュールは起動しません）、`ABSTRACT`（LSPosed がフックを拒否します）、`missing-optional`（スキップしてログに記録します）。最初の 2 つのいずれかがあると終了ステータスは 1 です。フックのコードが新しいものを参照するときは、同じ変更で `tools/hook_targets.json` に追加してください。`--dump <class>` は、ランチャーがあるクラスで宣言しているものを一覧表示します。ツールが dexdump を見つけられない場合（Microsoft Store の Python からは AppData の下の SDK が見えません）、`build-tools/<version>` の `dexdump.exe` とその隣の DLL を自分のフォルダーにコピーし、`--dexdump` で指定してください。
   再起動後の端末上での確認：[docs/DEVICE_CHECKS.ja.md](docs/DEVICE_CHECKS.ja.md)。

## GitHub（ソースリポジトリ `ShiomiMio/HomeTint`）

1. 署名用のリポジトリシークレット：`SIGNING_KEYSTORE_BASE64`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`。すべてのリリースは同じ鍵で署名する必要があります。そうでないと、ユーザーは更新の前にアンインストールしなければなりません。キーストアや `keystore.properties` は絶対にコミットしないでください。
   リリース鍵は `signing/hometint.p12`（エイリアス `hometint`、`CN=ShiomiMio`、証明書の SHA-256 `79:62:35:4C:C2:20:18:3E:08:C3:FA:4C:AA:A9:FE:EE:53:AD:0C:E8:4A:F0:F1:81:89:D9:0C:4A:95:58:1C:19`）で、パスワードはリポジトリの外に保管しています。どちらもプロジェクトの外にバックアップしておいてください。
2. 書き換えた履歴をプッシュする前に：書き換えた履歴のバックアップを残さないこと（`git for-each-ref refs/original` が何も出力しないこと。`git update-ref -d` で削除し、`git gc --prune=now` を実行します）。
3. タグ `v<version>` を作成してプッシュします。ワークフローがビルドし、APK、コミュニティサーバーの jar、ライブラリツール（`hometint-libtools.jar`。ツールのガイドがこの名前でリンクしているので、常にこの名前です）を添付した下書きのリリースを作成します。
   署名用のシークレットがない場合、ワークフローは何も添付しません（その APK は署名されません）：`gh release create` でリリースを作成し、`keystore.properties` を使ってローカルでビルドした同じファイルを添付してください。

## LSPosed モジュールリポジトリ（modules.lsposed.org）

パッケージ名 `moe.shiomi.hometint` は、作者のドメイン shiomi.moe の下にあります。リポジトリは提出を承認する前にドメインの所有の証明を求めます：ルートドメイン（サブドメインではなく shiomi.moe）に、値が `lsposed-modules-repo-verification=ShiomiMio`（提出する GitHub ユーザー名）の TXT レコードを追加します。手順 1 の前に、ドメインの DNS ホストで設定してください。

1. 初回：`Xposed-Modules-Repo/submission` に `[submission] moe.shiomi.hometint` というタイトルの issue を作成します。ボットが `Xposed-Modules-Repo/moe.shiomi.hometint` を作成し、あなたをメンテナーとして招待します。
2. そのリポジトリで（ソースコードは置きません）：
   - `SUMMARY` と `README.md`：[docs/lsposed-repo](docs/lsposed-repo) からコピーします。
   - Description は `HomeTint`、Home page は `https://github.com/ShiomiMio/HomeTint`（どちらもブラウザーで設定します。API では変更できません）。
   - サイトが読み取るほかのメタファイルは、提出用 README からリンクされている例のリポジトリに記載されています。リポジトリが作成されたときに確認してください。
3. 各リリース：タグ `<versionCode>-<versionName>`（`gradle.properties` の値）、タイトルはバージョン名、本文はリリースの本文（`tools/release_notes.py release`）としてリリースを作成し、GitHub のリリースにある署名済みの LSPosed 版の APK（`HomeTint-v<version>.apk`。`-noroot` のものではありません）を添付します。APK はリリースの作成時に添付してください：ボットは作成時に APK が添付されていたリリースだけを取り込みます。

## アプリストア（root 不要版）

- ストアの掲載文：`fastlane/metadata/android/<locale>/`（`title.txt`、`short_description.txt`、`full_description.txt`。en-US、zh-CN、zh-TW）。F-Droid、IzzyOnDroid、fastlane が読み取る構成です。
- スクリーンショット：HomeTint_API37 エミュレーターで `PACK=<インストール済みの HomeTint のアイコンパック> tools/store_shots.sh` を実行すると、掲載言語ごとに 6 枚を `fastlane/metadata/android/<locale>/images/phoneScreenshots/` に書き出します（1080 × 2160：ストアが受け付けるのは 2:1 までです。ステータスバーを整えるために System UI のデモモードを使います）。実際のアイコンとアイコンパックがあるエミュレーターで実行してください：スクリーンショットにはエミュレーターにあるアプリ、ルール、アイコンパックが写ります。
- App Bundle：`./gradlew :app:bundleNorootRelease`（リリース鍵で署名）→ `app/build/outputs/bundle/norootRelease/app-noroot-release.aab`。
- プライバシーポリシーの URL：公開リポジトリの docs/PRIVACY.md（zh-CN の掲載文は docs/PRIVACY.zh-Hans.md、zh-TW は docs/PRIVACY.zh-Hant.md）。
- どこから入手した場合でも、両方の版は同じ鍵で署名されている必要があります：両方が同じ署名権限（`moe.shiomi.hometint.permission.MOVE_SETTINGS`）を宣言しており、署名の異なる別のアプリがすでに宣言している権限を宣言するアプリのインストールを Android は拒否します。ストア独自の鍵で署名するストア（F-Droid の通常のビルド）では、もう一方の版がインストールできなくなります：リリース APK をそのまま公開するストア（IzzyOnDroid）か、開発者の署名を保つ F-Droid の再現可能ビルドを使ってください。
- 配布先：GitHub Releases、F-Droid / IzzyOnDroid、そのほかのアプリストア。いずれも APK をそのまま使います。
- F-Droid：メタデータは [docs/fdroid/moe.shiomi.hometint.noroot.yml](docs/fdroid/moe.shiomi.hometint.noroot.yml) で、マージリクエストにより gitlab.com/fdroid/fdroiddata に `metadata/moe.shiomi.hometint.noroot.yml` として追加します。F-Droid はタグのコードをビルドし、自分の未署名ビルドがリリースの `-noroot` APK とバイト単位で同じときにその APK を公開します（`Binaries`）。以降のバージョンはタグから見つけます。リリースビルドはどこでも同じバイトになります（git のリビジョンなし、タイムゾーンに左右されない zip の時刻、リリース鍵がなければ未署名）。タグを付ける前に、`keystore.properties` のない別のチェックアウトで `:app:assembleNorootRelease` をビルドし、署名ブロックを除いた署名済み APK と比較します。

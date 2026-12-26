# アイコンライブラリツール hometint-libtools

[English](LIBRARY_TOOLS.md) · [简体中文](LIBRARY_TOOLS.zh-Hans.md) · [繁體中文](LIBRARY_TOOLS.zh-Hant.md) · **日本語**

`hometint-libtools` は、パソコンでアイコンライブラリの新規作成、検査、最適化してのパック、展開を行うコマンドラインツールです。HomeTint アプリやコミュニティサーバーと同じ読み取りコードを使います。アイコンライブラリは、[アイコンライブラリの作り方](CREATING_LIBRARIES.ja.md)に沿って手作業で zip に圧縮することもできます。

## 目次

- [インストール](#インストール)
- [5 分で始める](#5-分で始める)
- [init：アイコンライブラリを作成](#initアイコンライブラリを作成)
- [check：検査](#check検査)
- [pack：最適化してパック](#pack最適化してパック)
- [エイリアス：使っても使わなくてもよい](#エイリアス使っても使わなくてもよい)
- [unpack：展開](#unpack展開)
- [system-apps：ほかの端末のシステムアプリ](#system-appsほかの端末のシステムアプリ)
- [from-theme：テーマから始める](#from-themeテーマから始める)
- [upgrade：古いアイコンライブラリを最新にする](#upgrade古いアイコンライブラリを最新にする)
- [preview：すべてのアイコンをブラウザで確認](#previewすべてのアイコンをブラウザで確認)
- [CI での使用](#ci-での使用)
- [検査結果一覧](#検査結果一覧)
- [よくある質問](#よくある質問)

## インストール

1. Java 17 以降（任意の JDK または JRE。例：[Eclipse Temurin](https://adoptium.net/)）をインストールします。`java -version` でインストール済みのバージョンを確認できます。
2. HomeTint の[リリースページ](https://github.com/ShiomiMio/HomeTint/releases/latest)から `hometint-libtools.jar` をダウンロードします。
3. 次を実行すると、すべてのコマンドが一覧表示されます。

   ```
   java -jar hometint-libtools.jar
   ```

以下では `java -jar hometint-libtools.jar` を `hometint-libtools` と書きます。このコマンドの設定方法：

Windows（PowerShell）：`notepad $PROFILE` で開いたファイルに次の 1 行を追加します。ターミナルを開き直すと有効になります。

```powershell
function hometint-libtools { java -jar "D:\tools\hometint-libtools.jar" @args }
```

macOS / Linux：`~/.zshrc` または `~/.bashrc` に次を追加します。

```sh
alias hometint-libtools='java -jar ~/tools/hometint-libtools.jar'
```

メッセージは英語または中国語で、デフォルトではシステムの言語に合わせます（中国語以外のシステムでは英語）。`--lang zh` または `--lang en` で指定できます（`zh-hans`、`zh-cn`、`zh-hant`、`zh-tw` は `zh` として扱われます）。`hometint-libtools --version` はツールのバージョンを表示します。

ソースからビルドする場合：HomeTint のソースフォルダで `./gradlew :libtools:libtoolsJar` を実行すると、`libtools/build/libs/hometint-libtools.jar` が生成されます。

## 5 分で始める

```
hometint-libtools init SeaSalt --author あなたの名前
```

`SeaSalt` フォルダにアイコンを入れます。アプリごとに、パッケージ名を名前にしたフォルダを 1 つ作ります（[作り方ガイドのステップ 4](CREATING_LIBRARIES.ja.md#ステップ-4対応するフォルダに入れる)を参照）。次に：

```
hometint-libtools check SeaSalt
hometint-libtools pack SeaSalt
```

生成された `SeaSalt.zip` を HomeTint でインポートします。

| コマンド | 機能 |
|---|---|
| `init <folder>` | アイコンライブラリを新規作成：情報ファイルと `icons/` フォルダを生成 |
| `check <folder or zip>` | HomeTint の読み取り方で検査 |
| `pack <folder or zip>` | 最適化して、できるだけ小さい zip にパック |
| `unpack <zip>` | アイコンライブラリの zip を編集できるフォルダに展開 |
| `upgrade <folder or zip>` | 以前の HomeTint 向けに作ったアイコンライブラリを最新にする |
| `preview <folder or zip>` | 端末での表示どおりに各アイコンを並べた HTML ページを生成 |
| `system-apps [<folder or zip>]` | システムアプリの種類と、各ブランドでのパッケージ名を表示 |
| `from-theme <theme>` | テーマ（Huawei/Honor、HyperOS、OriginOS、ColorOS）をアイコンライブラリに変換 |
| `help <command>` | 特定のコマンドのすべてのオプションを表示 |

`check` と `pack` はフォルダまたは zip を処理します。ほかの人が公開したアイコンライブラリや、HomeTint でエクスポートしたアイコンライブラリも対象です。

## init：アイコンライブラリを作成

```
hometint-libtools init SeaSalt --author あなたの名前
```

生成されるもの：

```
SeaSalt/
├── hometint-library.json
└── icons/
```

```json
{
  "format": 2,
  "name": "SeaSalt",
  "id": "hometint-64cd95bf202a4025",
  "author": "あなたの名前",
  "description": "",
  "version": "1.0",
  "license": ""
}
```

`id` はランダムに生成され、重複しません。以後のすべてのバージョンで変えないでください。`description`（説明）と `license`（ライセンス）を記入してください。各フィールドの意味は[作り方ガイドのステップ 5](CREATING_LIBRARIES.ja.md#ステップ-5情報ファイルを書く)を参照してください。

| オプション | 説明 |
|---|---|
| `--name NAME` | アイコンライブラリの名前。デフォルトはフォルダ名 |
| `--author AUTHOR` | 作者 |
| `--id ID` | 自分の id を使います。例：`io.github.yourname.seasalt` |
| `--force` | 既存の情報ファイルを上書きします |

## check：検査

```
hometint-libtools check SeaSalt
```

```
Library: SeaSalt
  Sea Salt Icons · format 2 · version 1.0 · id io.github.someone.seasalt
  4 apps: 3 with a Monet icon, 3 with a colour icon
  2 more Monet icons to pick by hand
  8 images, 60.0 KB

Warnings (1)
  com.example.notes/monochrome.png: no transparency HomeTint counts (alpha under 250): read as a picture, and HomeTint generates a shape from it. A Monet icon is a white shape on transparency  [mono_opaque]

Notes (4)
  README.md: not an image (fine to keep)  [side_file]
  com.android.chrome/icon.png: 900 px: HomeTint keeps 512 px (`pack` scales it ahead, for a smaller zip)  [color_size]
  com.tencent.mm.lite/monochrome.png: 600 px: HomeTint keeps 432 px (`pack` scales it ahead, for a smaller zip)  [mono_size]
  com.tencent.mm/monochrome.png: 600 px: HomeTint keeps 432 px (`pack` scales it ahead, for a smaller zip)  [mono_size]

Result: 0 errors, 1 warning, 4 notes.
HomeTint can import it. The warnings say what it would leave out or read differently.
Tip: `hometint-libtools pack` would write 1 app with another app's icons as aliases, scale 3 oversized images to the size HomeTint keeps, compress every PNG losslessly.
```

結果は 3 つのレベルに分かれます。

| レベル | 意味 |
|---|---|
| エラー | HomeTint が zip 全体またはその一部を拒否します |
| 警告 | インポートはできますが、読み取られない内容があるか、読み取り結果が意図と異なります |
| 注記 | 不備ではありません。多くの注記は `pack` が自動で処理します |

各結果の末尾の角かっこ内はそのコードです。[検査結果一覧](#検査結果一覧)を参照してください。同じ種類の結果が 5 件を超える場合は最初の 3 件だけが表示されます。`--all` を付けるとすべて表示されます。

| オプション | 説明 |
|---|---|
| `--strict` | 警告がある場合も失敗として扱います（終了コード 1）。CI 向け |
| `--fast` | 画像をデコードしないため高速ですが、透明度と PNG の破損の検査を省略します |
| `--json` | レポートを JSON で出力し、スクリプトで処理しやすくします（[CI での使用](#ci-での使用)を参照） |
| `--list` | アイコンライブラリがカバーするすべてのアプリを一覧表示します（M = Monet アイコン、C = カラーアイコン、A = エイリアス経由） |
| `--all` | すべての結果を表示します |
| `--quiet` | エラーと警告だけを表示します |

終了コード：`0` エラーなし、`1` エラーあり（`--strict` を付けた場合は警告も含む）、`2` コマンドの書き方が誤っている。

## pack：最適化してパック

```
hometint-libtools pack SeaSalt
```

```
Packing 8 images from SeaSalt…
Wrote D:\icons\SeaSalt.zip in 0.3 s
  Size: 60.2 KB → 4.5 KB (−93%)
  6 images · 1 app written as aliases · 2 Monet icons reduced to their shape · 3 images scaled down
  Checked: read back as HomeTint reads it, every app gets its icons, none missing or extra.
```

`pack` は次の処理を一度に行います。

1. **可逆圧縮**：すべての PNG を HomeTint 自身のエンコーダーで再エンコードし、最も小さいカラータイプを選びます。
2. **必要なピクセルだけを残す**：Monet アイコンの見えるピクセルはすべて白に変え、透明度を保ちます。HomeTint は Monet アイコンを描くときに透明度だけを使います。HomeTint が通常の画像として読む Monet アイコン（アルファ値 250 未満の点がない。`mono_opaque` を参照）は色を残します。HomeTint はその色から図形を作るためです。
3. **HomeTint が保存するサイズに縮小**：432 px より大きい Monet アイコンは 432 px に縮小し、512 px より大きいか正方形でないカラーアイコンは縮小して正方形に補います。HomeTint のインポート時と同じ処理です。
4. **自動の重複排除**：すべてのアイコンが別のアプリと同じで、カレンダー、時計、カレンダーの背景、動的画像、レイヤー、ダークモード用の画像も同じアプリは、自分の画像を残さずエイリアスとして書き込みます（次の節を参照）。
5. **構造の整理**：情報ファイルがない場合は自動で追加します。パッケージ名を名前にした画像（例：`com.example.png`）はパッケージ名のフォルダに移します。
6. **パック後の照合**：新しい zip を HomeTint の方法で読み直し、アプリごとに得られるもの（アイコン、レイヤー、カレンダー、時計、カレンダーの背景、動的画像。エイリアスの分も含む）と、どのアプリにも対応しないアイコンを照合します。不一致が見つかった場合は新しい zip を削除し、置き換えるはずだったファイルはそのまま残して、エラーを報告します。続いて新しい zip を `check` と同じ方法で検査し、残ったエラー（`no_icons` など）を一覧にして、終了コード 1 を返します。

14372 個のアイコンを含むアイコンライブラリで実測したところ、画像は合計 57.4 MB、パック後の zip は 30.0 MB で、そのうち 4152 個のアプリが自動でエイリアスとして書き込まれ、所要時間は約 40 秒でした。

アイコンの隣に置くファイル（[フォーマット仕様 §2.4〜§2.12](LIBRARY_FORMAT.ja.md#24-アイコンパックの追加要素カレンダーとフォールバック)）も zip に入れます。日付アイコン、レイヤー、ダークモードの画像、時計のレイヤー、カレンダーの背景、動的画像は同じ種類のアイコンと同じように縮小して正方形に補い、フォールバックの画像はそのまま残し、エントリファイルと `hometint-icon-pack.json` は HomeTint が読み取らない項目を除いて書き直します（後者のパスは指しているアイコンに合わせます）。エイリアスは対応するアプリのカレンダー、時計、カレンダーの背景、動的画像を使うため、新しいエイリアス自身のそれらのコピーは省き、その時計の項目も省きます。アイコンライブラリにアイコンのないパッケージ名のエントリも、使われないため省きます。

そのほかの規則：

- `check` が報告したエラーが `zip_size`、`too_many`、`picture_bytes` の場合は、パックで解消されるため続行します。重複を除いても `too_many` の上限を超える場合は書き込まないため、ライブラリを分けてください。そのほかのエラーでは止まります。
- README、LICENSE、NOTICE、CHANGELOG、COPYING のファイル（それぞれ 1 MB まで）は、そのままの内容で元のフォルダの位置に zip に入れます。
- WebP 画像は変更せず zip に入れます。
- 透明な背景のない Monet アイコンや誤ったパッケージ名などの警告は修正されません。元のアイコンライブラリに警告がある場合、`pack` はその旨を示し、`check` での確認を案内します。
- 情報ファイルのフィールドは、`x-` で始まる自分用のフィールドを含めてすべて残ります。`pack` は足りない `format` と `name` を補い（`--name` があればその名前を書き込み）、新しいエイリアスを既存のエイリアスの後に追加するだけです。
- 既存のファイルは `--force` を付けた場合にだけ上書きします。ソースフォルダは変更しません。
- エイリアスは、情報ファイルが 1 MB（ほかの内容も含む）以内に収まり、合計 20000 件までの範囲で書き込みます。残りのアプリは自分の画像を残します。

縮小に使う拡大縮小アルゴリズムは HomeTint と異なるため、ピクセルにわずかな違いが出ることがあります。

| オプション | 説明 |
|---|---|
| `-o, --out FILE` | 出力先。デフォルト：フォルダ `SeaSalt` → `SeaSalt.zip`、zip `SeaSalt.zip` → `SeaSalt-packed.zip` |
| `--name NAME` | アイコンライブラリの名前。情報ファイルの名前の代わりに使います（情報ファイルがない場合はフォルダ名） |
| `--lossless` | すべてのピクセルを保持します。可逆圧縮と重複排除だけを行い、図形を簡略化せず、縮小もしません |
| `--no-aliases` | 重複したアイコンはコピーのまま残し、エイリアスを書き込みません |
| `--thorough` | すべての PNG フィルター方式を試します。上記のアイコンライブラリの実測ではさらに約 1% 小さくなり（30.0 MB → 29.6 MB）、所要時間はデフォルトの約 5 倍です |
| `--force` | 出力ファイルがすでにある場合は上書きします |
| `--all` | パックされなかったファイルをすべて表示します |

## エイリアス：使っても使わなくてもよい

複数のアプリが同じアイコンを共有する場合（たとえば同じアプリの正式版とベータ版）、アイコンライブラリには 2 つの書き方があり、HomeTint の読み取り結果は同じです。

**従来の書き方：画像をコピーする**

```
com.tencent.mm/monochrome.png
com.tencent.mm/icon.png
com.tencent.mm.lite/monochrome.png    同じ画像のコピー
com.tencent.mm.lite/icon.png          同じ画像のコピー
```

zip に同じ画像が複数保存されます。

**エイリアスの書き方：情報ファイルに `aliases` を書く**

```json
"aliases": {
  "com.tencent.mm.lite": "com.tencent.mm"
}
```

左側のアプリは右側のアプリのフォルダにあるすべてのアイコンを使い、画像は 1 つだけ保存されます。

画像のコピーで足ります。`pack` がアイコンのまったく同じアプリを見つけ、エイリアスとして書き込み、余分な画像を取り除きます。`unpack --expand-aliases` はエイリアスを画像のコピーに戻します。HomeTint のエクスポートも重複を排除します。

ルール（詳しくは[フォーマット仕様 §4.3](LIBRARY_FORMAT.ja.md#43-aliases)を参照）：

- **すべての**アイコン（Monet とカラー）が別のアプリと同じ場合にだけ、エイリアスとして書き込まれます。Monet アイコンが同じでカラーアイコンが異なるアプリは、自分の画像を残します。
- エイリアスは対応するアプリのカレンダー、時計、カレンダーの背景、動的画像も（自分にないとき）使い、アイコンのレイヤーはアイコンに付いていきます。そのため `pack` は、それらも同じとき（または両方のアプリにないとき）にだけエイリアスにします。
- エイリアスは連鎖しません。右側は zip 内に画像があるアプリでなければなりません。
- 手で書いたエイリアスは `pack` がそのまま残します。エイリアスから参照されているアプリは、常に自分の画像を残します。
- エイリアスは最大 20000 件で、すべてのエイリアスで追加されるアイコンは合計 40000 個までです。

これらのルールはすべて `check` で検査されます。

## unpack：展開

```
hometint-libtools unpack SeaSalt.zip
```

zip を同じ名前のフォルダに展開し、情報ファイルを 1 行に 1 フィールドの形に整形し直して、編集しやすくします。アイコンライブラリのほかのファイルもそのまま展開されます：日付アイコン、レイヤー、時計のレイヤー、カレンダーの背景、動的画像、フォールバックの画像、エントリファイル、`hometint-icon-pack.json`。HomeTint が読めない情報ファイル（1 MB を超える、または有効な JSON でない）は、直せるようにそのまま展開します。

| オプション | 説明 |
|---|---|
| `-o, --out FOLDER` | 展開先。デフォルトは zip と同じ名前のフォルダ |
| `--expand-aliases` | 各エイリアスをコピー（アプリごとに 1 フォルダ）として書き出します：アイコンとそのレイヤー、エイリアスが使うカレンダー、時計（`hometint-icon-pack.json` の項目も）、カレンダーの背景、動的画像。情報ファイルから `aliases` を取り除きます。`hometint-icon-pack.json` に書ける時計は最大 64 個で、それを超えるとエイリアスの時計は書き出さず、`unpack` がその数を知らせます |
| `--force` | 空でないフォルダへの書き込みを許可します |

`unpack` は、zip の外を指すパスを含む zip を拒否します。すべてのファイルは対象フォルダの中にだけ書き込まれます。zip 内の名前がお使いのシステムでファイル名にできない場合（Windows での `a:b.png` など）や、大文字と小文字だけが違う 2 つの名前がある場合（`Icon.png` と `icon.png`。Windows と macOS では同じファイルです）、展開すると 1 つのファイルが 64 MB、すべてのファイルの合計が 512 MB を超える場合は、理由を示して止まります。`check` が綴りの誤りとして示す画像（`.iconbak.png` など）は、名前を直せるように展開します。システムファイル（`.DS_Store`、`__MACOSX`）は展開しません。

## system-apps：ほかの端末のシステムアプリ

```
hometint-libtools system-apps SeaSalt
```

端末ではアプリは自分のパッケージ名でアイコンを受け取ります。連絡先・ギャラリー・時計などのシステムアプリは、
ブランドごとにパッケージ名が異なります（`com.google.android.contacts`、`com.samsung.android.app.contacts`、
`com.huawei.contacts` など）。`system-apps` は、ライブラリにアイコンがあるシステムアプリの種類ごとに、その種類で
まだアイコンのないパッケージ名を一覧にします。Huawei、Honor、ColorOS、OxygenOS、One UI、OriginOS、MIUI/HyperOS（一部の種類）、
AOSP、Pixel のパッケージ名に対応しています。ライブラリを指定しないとすべてを一覧にします。

| オプション | |
|---|---|
| `--copy` | 種類ごとのフォルダーを、アイコンのないパッケージ名にコピーします（フォルダーのみ）。その後 `pack` がコピーをエイリアスとして書くので、zip はほとんど大きくなりません |
| `--json` | 機械可読な形式で出力します |

Android の連絡先パッケージ（`com.android.contacts`）は一覧に出ません。多くの端末では電話アプリも兼ねているためです。

独自のロゴを持つアプリも、同じ種類のほかのアプリとアイコンを共有するのに適さないため一覧に出ません。Chrome、Gmail、Google Keep、Google フォト、YouTube Music、Google Fit、Fitbit と、各ブランドのアプリストア、ショップ、コミュニティ、ウォレットです。

## from-theme：テーマから始める

```
hometint-libtools from-theme Crown.hwt -o Crown.zip
```

HomeTint の「インポート」と同じ方法でテーマをライブラリに変換します。Huawei/Honor のテーマ（`.hwt`、`.hnt`）はそのまま読み込み、
HyperOS / MIUI（`.mtz`）、OriginOS（`.itz`）、ColorOS / OxygenOS のテーマはアプリと同じく先に Huawei のテーマに書き換えます（ColorOS
の有料テーマのアイコンは暗号化されていて読み込めません。ColorOS の内蔵テーマ（`/my_product/media/theme` のコピー）は
`uxicons` フォルダから読み込みます）。One UI のテーマパッケージはアイコンが Android のリソースのため、アプリでのみ読み込めます。各アイコンはレイヤーとダークモード版（HyperOS、ColorOS の内蔵テーマ）付きの
カラーアイコンになり、時計、カレンダーの背景と文字色、天気アイコンの画像、アイコンのないアプリ向けのテーマの見た目も
含まれます。アイコンはテーマのパッケージ名のままです。ほかの端末のパッケージ名は `system-apps --copy` で追加できます。
Activity クラス名で名付けたアイコンは、テーマにそのパッケージのアイコンがあればエントリとして残し
（`com.android.stk` に対する `com.android.stk.StkLauncherActivity2`）、「電話」のアイコン（`…DialtactsActivity`）は
Android の連絡先（`com.android.contacts`）のものとして残します。それ以外の Activity 名だけで名付けたアイコンは省き、
その数を知らせます。アプリのアイコンがないテーマからはライブラリを作りません。テーマの WebP アイコンはそのまま残します。JDK は WebP を読めないため、アイコンがないアプリの外観には PNG 画像だけを使います（端末上の HomeTint はどちらも使えます）。
共有してよいテーマだけを変換してください。

| オプション | |
|---|---|
| `-o, --out ファイル` | 出力するライブラリの zip（既定：テーマのファイル名に `.zip`。テーマ自身のファイルには書き込みません） |
| `--force` | 既存のファイルを上書きします |

## upgrade：古いアイコンライブラリを最新にする

```
hometint-libtools upgrade SeaSalt.zip
```

すべてのアプリのアイコンを保ったまま、次の作業を一度に行います。

- 現在のレイアウトと形式で書き直す
- どのアイコンも使っていないレイヤーを省く
- 各種類のシステムアプリのアイコンを、ほかの端末の同じ種類のアプリのパッケージにも割り当てる
  （`system-apps --copy` と同じく、エイリアスとして書き込む）
- バージョンの最後の数字を上げる（`1.2` → `1.3`、`2.0.9` → `2.0.10`）。上げると元より古いとみなされるバージョン（`1.0-beta9`）は、次のバージョン（`1.1`）にする
- `pack` と同じ方法でパックする

結果は元のファイルの隣の `SeaSalt-upgraded.zip` です。`check` が報告するエラー（パックで解消される
`zip_size`、`too_many`、`picture_bytes` を除く）がある場合は書き込まずに止まり、アイコンを失うアプリがある場合は
出力を削除します。結果は `pack` と同じ方法で検査されます。結果は同じアイコンライブラリの新しい
バージョンとして公開してください。`id` を変えなければ、インストール済みの端末に更新が表示されます。

| オプション | |
|---|---|
| `-o, --out FILE` | 出力する zip（既定：隣の `<名前>-upgraded.zip`） |
| `--version V` | 新しいバージョン。20 文字までで、元のバージョンより新しいもの（既定：最後の数字を上げる） |
| `--keep-version` | バージョンを変えない |
| `--no-system-apps` | ほかの端末のシステムアプリを追加しない |
| `--lossless` | すべてのピクセルをそのまま保つ |
| `--force` | 既存のファイルを上書きする |

## preview：すべてのアイコンをブラウザで確認

```
hometint-libtools preview SeaSalt
```

アイコンライブラリの隣に `SeaSalt-preview.html` を生成します（`preview .` はフォルダの隣に `<フォルダ名>-preview.html` を生成します）。1 つのファイルで、どのブラウザでもネットワーク接続なしで開けます。アプリごとに、ライトとダークのテーマアイコンのプレート上の Monet アイコン、カラーアイコン、ダークの四角の上にカラーアイコンのダークモード画像（アイコンライブラリ形式の 2.12 節、ある場合）、そしてアプリの時計とカレンダーとそのダークモード版を表示します。エイリアスには参照先のアプリが示されます。プレートの色は AOSP Launcher3 と同じで、サンプルの壁紙の色から計算され、ページ上部で切り替えられます。ページにはアイコンライブラリの情報と `check` が報告するエラーと警告も表示され、パッケージ名でアプリを絞り込めます。

| オプション | |
|---|---|
| `-o, --out FILE` | ページの出力先（デフォルト：アイコンライブラリの隣の `<名前>-preview.html`） |
| `--force` | FILE が既にある場合は置き換える |

`check` がエラーを見つけた場合、終了コードは 1 です。ページはどちらの場合も生成されます。

## CI での使用

`check` と `pack` は Git リポジトリのルートを直接処理できます。`.git`、`.github` などの隠しフォルダは読み取られず、README や LICENSE などのファイルは注記が 1 件出るだけで、`pack` はそれらを zip に残します。

GitHub Actions の例（`.github/workflows/library.yml`）：

```yaml
name: Icon library
on: [push, pull_request]

jobs:
  library:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: 21
      - name: Download hometint-libtools
        run: curl -fsSL -o "$RUNNER_TEMP/hometint-libtools.jar" https://github.com/ShiomiMio/HomeTint/releases/latest/download/hometint-libtools.jar
      - name: Check
        run: java -jar "$RUNNER_TEMP/hometint-libtools.jar" check . --strict
      - name: Pack
        run: java -jar "$RUNNER_TEMP/hometint-libtools.jar" pack . -o "$RUNNER_TEMP/library.zip"
      - uses: actions/upload-artifact@v4
        with:
          name: library
          path: ${{ runner.temp }}/library.zip
```

`check --json` は JSON オブジェクトを 1 つ出力します。

| フィールド | 説明 |
|---|---|
| `tool`、`version`、`source` | ツールの名前とバージョン、検査したパス |
| `ok` | 合格したかどうか（終了コードと一致） |
| `errors`、`warnings`、`notes` | 各レベルの結果の件数 |
| `library` | `name`、`id`、`version`、`author`、`format` |
| `stats` | `apps`（カバーするアプリ数）、`monetApps`、`colorApps`、`extraMonetIcons`、`aliases`、`aliasIcons`、`images`、`imageBytes`、`zipBytes`、`cover`、`dedupableApps`（`pack` がエイリアスにできるアプリ数）、`oversizedImages`、`calendars`（完全なカレンダーの数）、`fallbackPictures`、`entryPoints`（読み取った Activity 名の数）、`extraColorIcons`、`layeredIcons`、`darkIcons`（ダークモード版のあるカラーアイコン）、`clocks`、`calendarBackgrounds`、`darkClocks`、`darkCalendars`、`darkCalendarBackgrounds`（それぞれダークモード版のあるものの数）、`dynamicApps`（動的な画像のあるアプリ）、`categories`、`launcherKeywords` |
| `findings` | 各結果：`level`（`error` / `warning` / `note`）、`code`、`path`（`null` の場合あり）、`message` |
| `apps` | カバーするアプリの一覧（`--list` を付けた場合のみ） |

`code` とフィールド名はバージョン間で変わりません。`message` の文言は言語とバージョンによって変わります。

## 検査結果一覧

### エラー

| コード | 意味 | 対処方法 |
|---|---|---|
| `escape` | `/` で始まるか `..` を含むファイルパスがあり、zip の外を指しています | フォルダの中のファイルを選択して圧縮し直すか、`pack` でフォルダを直接パックします |
| `duplicate` | 同じパスが zip 内に 2 回出現しています | 同上 |
| `zip_size` | zip が 256 MB を超えています | `pack` でパックします。通常は大幅に小さくなります |
| `too_many` | アイコンが 20000 個、またはその他の画像（レイヤー、日付アイコン、時計のレイヤーなど）が 40000 枚を超えており、超えた分は読み取られません | まず `pack` で重複を排除します。それでも超える場合は、複数のアイコンライブラリに分けます |
| `no_icons` | Monet アイコンもカラーアイコンも（自分のものもエイリアス経由のものも）なく、HomeTint とコミュニティサーバーはこのアイコンライブラリを受け付けません | アイコンを追加します |
| `info_size` | 情報ファイルが 1 MB を超えており、読み取られません。アイコンライブラリは名前、`id`、エイリアス、翻訳を失います | 通常はエイリアスが多すぎることが原因です。手で書いたエイリアスを減らします |
| `info_json` | 情報ファイルが有効な JSON ではありません | カンマ、引用符（全角の引用符は使えません）、エンコード（UTF-8）を確認します |
| `alias_count` | エイリアスで追加されるアイコンが合計 40000 個を超えています | 情報ファイルの `aliases` からエイリアスを削除します（`unpack --expand-aliases` はエイリアスをコピーとして書き出します） |
| `picture_bytes` | 画像が展開後の合計で 256 MB を超えています | `pack` でパックします。画像がずっと小さくなります |

### 警告

| コード | 意味 | 対処方法 |
|---|---|---|
| `ignored` | ファイルが読み取られません。名前がルールに合わない、`.` で始まるが[フォーマット仕様 §2.1](LIBRARY_FORMAT.ja.md#21-ファイルの場所)のどの名前でもない（`.iconback.png`、`.icon_01.png` など）、ウィジェットのサイズ違い（`_2x2`）、または HomeTint が対応していない画像形式（JPG、SVG など）です | 説明に従って名前を変えるか、PNG に変換します |
| `info_encoding` | 情報ファイルが UTF-8 ではなく、名前や説明が文字化けします | UTF-8 で保存します（メモ帳：「名前を付けて保存」で文字コードを UTF-8 に） |
| `name` | `name` がありません。HomeTint はファイル名を表示します | 名前を追加します |
| `field_type` | テキストのフィールドが数値やリストなどになっています | 引用符で囲んだテキストに変えます |
| `too_long` | テキストが長さの上限を超えており、切り詰められます | 短くします（名前と作者は 80 文字、説明は 500 文字、バージョンは 20 文字、ライセンスは 80 文字） |
| `version` | `version` が数字で始まらず、新旧を比較できません | `1.0` のような書き方に変えます |
| `id` | `id` がルールに合わず、無視されます | 3〜100 文字の英字、数字、`.`、`_`、`-` で、先頭と末尾は英字か数字 |
| `homepage` | `homepage` が `https://` で始まる完全な URL ではありません | 完全な URL に変えます |
| `shape` | `shape` が `keep` でも `system` でもありません | どちらかを選びます |
| `translations` | 翻訳の書き方が正しくないか、言語コードが無効であるか、言語が 40 を超えています（超えた分は読み取られません） | [作り方ガイド](CREATING_LIBRARIES.ja.md#多言語の名前と説明)を参照 |
| `alias` | エイリアスのパッケージ名の書き方が正しくないか、自分自身を指しています | `"パッケージ名": "パッケージ名"` の形に変えます |
| `aliases` | `aliases` がオブジェクトではないか、有効な項目が 20000 件を超えています | [エイリアス](#エイリアス使っても使わなくてもよい)を参照 |
| `image_bytes` | 1 枚の画像が 2 MB を超えています | 画像を小さくするか、`pack` でパックします |
| `image_type` | ファイルの内容が PNG でも WebP でもありません（拡張子とは無関係） | PNG として書き出し直します |
| `image_large` | 画像が 4096 px を超えています | 画像を縮小します |
| `image_small` | 画像が 16 px 未満です | もっと大きい画像に替えます |
| `image_broken` | PNG が壊れていて、デコードできません | 書き出し直します |
| `mono_square` | Monet アイコンが正方形ではなく、HomeTint は長い辺と同じ幅の正方形の中央に置くため、108 dp のキャンバスと対応しなくなります | 正方形で書き出します |
| `mono_opaque` | Monet アイコンに HomeTint が透明とみなす部分（約 32 × 32 点の格子上でアルファ値 250 未満）がなく、HomeTint はそれを通常の画像として扱って図形を生成します | 白い図形と透明な背景の PNG を書き出します |
| `color_place` | 名前はカラーアイコンのようですが、パッケージ名のフォルダに入っておらず、Monet アイコンとして扱われます | `<パッケージ名>/icon.png` に移します |
| `package_name` | フォルダ名が有効なパッケージ名ではなく、アイコンはどのアプリにも一致しません | アプリのパッケージ名に変えます（大文字と小文字を区別） |
| `activity_name` | ファイル名の Activity クラス名が完全ではなく、アイコンはどのアプリにも一致しません（カラーのものは Monet アイコンとして読まれます） | 完全なクラス名を書きます。例：`com.example.app.MainActivity_monochrome.png` |
| `mono_twice`、`color_twice` | 同じアプリに Monet アイコン（またはカラーアイコン）が 2 つあり、そのうち 1 つしか使われません | 余分な 1 つを削除します |
| `cover_twice` | カバーが 2 つあります（`cover.png` と `cover.webp`）。HomeTint とコミュニティサーバーは 1 つ目を表示します | 1 つを削除します |
| `alias_chain` | エイリアスの右側自体もエイリアスで、このエイリアスは機能しません | 右側を画像のあるアプリに変えます |
| `alias_target` | エイリアスの右側のアプリに zip 内の画像がなく、このエイリアスは機能しません | 同上 |
| `alias_own` | あるアプリがエイリアスであり、かつ自分の画像も持っています | どちらか一方を残します |
| `calendar_days` | カレンダーに 31 日分の日付アイコンがそろっておらず、どれも使われません | 足りない日を追加します（`.icon_1.png` から `.icon_31.png` まで） |
| `fallback` | `fallback` がオブジェクトではないか、その `scale` が 0.01〜2 の数値ではありません。1 として扱われます | `"fallback": {"scale": 0.8}` のような書き方に変えます |
| `entry_points` | エントリファイルが読み取られない（情報ファイルがない、または JSON オブジェクトではない）か、その一部の項目が無視されます | 情報ファイルと同じ場所に `"パッケージ名": ["完全な Activity クラス名"]` の形で書きます |
| `entry_points_size` | エントリファイルが 4 MB を超えており、読み取られません | アイコンライブラリに必要なパッケージだけを残します |
| `layer_icon` | レイヤー（`.<基本名>_foreground.png`）の隣にカラーアイコンがないため、使われません | 隣にアイコン `<基本名>.png` を置きます |
| `dark_icon` | ダークモードの画像（`.<基本名>_dark.png`）の隣に対応する画像がないため、使われません | 隣に対応するアイコン、日付アイコン、時計のレイヤー、またはカレンダーの背景を置きます |
| `calendar_dark_days` | カレンダーの 31 日分の日付アイコンのうち一部にしかダークモード版がないため、どれも使われません | 足りない日を追加します（`.icon_1_dark.png` から `.icon_31_dark.png` まで） |
| `pack_data` | `hometint-icon-pack.json` が読み取られません（情報ファイルがない、または JSON オブジェクトではない） | [フォーマット仕様 §2.10](LIBRARY_FORMAT.ja.md#210-hometint-icon-packjson) のとおりに書きます |
| `pack_data_size` | `hometint-icon-pack.json` が 4 MB を超えており、読み取られません | 小さくします |
| `pack_data_paths` | `hometint-icon-pack.json` のパスがアイコンライブラリ内のどのアイコンも指しておらず、無視されます | パスを直すか、アイコンを追加します |
| `calendar_text` | `hometint-icon-pack.json` の `calendarText` に `weekday`、`date`、`shadow` 以外のキーか、`#RRGGBB` でも `#AARRGGBB` でもない色があり、無視されます | [フォーマット仕様 §2.10](LIBRARY_FORMAT.ja.md#210-hometint-icon-packjson) のとおりに書きます |
| `clock_data` | 時計のレイヤー（`.clock_<n>.png`）に `clocks` の項目がないため、使われません | `clocks` にその時計を追加します |
| `clock_layers` | `clocks` に挙げたレイヤーの画像がない、または回る針がないため、その組（または時計全体）が使われません | 足りない `.clock_<n>.png` を追加するか、役割を直します |
| `clock_count` | 時計が 64 個を超えています（`clocks` の中で、またはエイリアスが使う分も含めて）。超えた分は使われません | 大事な時計だけを残します |
| `calendar_count` | エイリアスが使う分も含めて、ある種類のカレンダーまたはカレンダーの背景が 256 個を超えています。超えた分は使われません | 同上 |
| `dynamic_count` | 動的画像のあるアプリが 64 個、または 1 つのアプリの動的画像が 64 枚を超えています。超えた分は使われません | アプリが実際に使う画像だけを残します |
| `category_count` | カテゴリが 500 個、またはカテゴリ内のアイコンが 60000 個を超えています。超えた分は読み取られません | カテゴリをまとめます |
| `special_count` | ランチャーのキーワードが 200 個を超えています。超えた分は読み取られません | 大事なキーワードだけを残します |
| `icon_count` | エイリアスで追加される分も含めて、アイコンが 20000 個を超えています。HomeTint は 20000 個を残し、エイリアスの分が最後です | エイリアスを減らすか、アイコンライブラリを分けます |

### 注記

| コード | 意味 |
|---|---|
| `top_folder` | すべてのファイルが 1 つのフォルダに入っています。HomeTint はそれをルートとして扱います |
| `side_file` | 画像ではないファイル（README など）は読み取られません。`pack` は README、LICENSE、NOTICE、CHANGELOG、COPYING のファイルを残します |
| `hidden` | 隠しファイルとシステムファイル（`.DS_Store`、`__MACOSX` など、`.` で始まる画像以外のファイル）は読み取られません |
| `no_info` | 情報ファイルがないため、システムの再描画の構成として読み取られます（Monet アイコンのみ、名前はファイル名）。`init` または `pack` で追加できます |
| `format` | `format` がこのツールの知っているバージョンより新しいため、このツールの知っているルールで検査します |
| `version` | `version` がありません。新旧を比較できるよう、追加をおすすめします |
| `id` | `id` がありません。新しいバージョンで既存のアイコンライブラリを更新できるよう、追加をおすすめします |
| `license` | `license` がありません。コミュニティサーバーはライセンスのないアイコンライブラリを受け付けません |
| `cleaned` | テキスト中の制御文字、不可視文字、余分な空白は取り除かれます |
| `unknown_field` | 認識できないフィールドで、無視されます。自分用のフィールドは `x-` で始めることをおすすめします |
| `png16` | 1 チャンネルあたり 16 ビットの PNG で、読み取り時は 8 ビットとして扱われます（`pack` が変換します） |
| `mono_size`、`color_size` | 画像が HomeTint の保存するサイズより大きくなっています（`pack` が事前に縮小します） |
| `color_square` | カラーアイコンが正方形ではありません。HomeTint は透明な正方形の中央に配置します（`pack` が事前に処理します） |
| `clock_dark`、`calendar_dark` | アプリのアイコンにはダークモード版がありますが、時計またはカレンダーにはないため、ダークモードでもライトのままです |
| `calendar_text_dark` | カレンダーの背景にダークモード版がありますが、`calendarText` に `dark` の色がありません。その上の日付はライトモードの色になります |
| `calendar_icon` | アイコンライブラリにその種類のアイコンがないアプリのカレンダー（カラーまたは Monet）です。その日付アイコンは、そのアプリのその種類のアイコンがこのアイコンライブラリのものである場合にだけ使われます |
| `fallback_files` | `fallback` が書かれていますが、フォールバックの画像（`.iconback_<n>.png`、`.iconmask.png`、`.iconupon.png`）がないため、機能しません |
| `clock_icon` | 時計のアプリにアイコンライブラリ内のアイコン（自分のものもエイリアス経由のものも）がありません。針を回さないランチャーでは何も表示されません |
| `clock_data` | `clocks` に挙げたアプリに時計のレイヤーがないため、その項目は無視されます |
| `entry_points_unused` | エントリファイルに、アイコンライブラリにアイコンのないパッケージ名があります。それらのエントリは使われません（`pack` は省きます） |

## よくある質問

**`java` コマンドが見つからないと表示される？**
Java がインストールされていないか、インストール後にターミナルを開き直していません。ターミナルを開き直して `java -version` を実行し、確認してください。

**`check` が zip のファイル名が UTF-8 でないと言う？**
Windows 標準の「送る › 圧縮 (zip 形式) フォルダー」は、システムのコードページでファイル名を書くことがあり、HomeTint はそれを読めません。7-Zip でフォルダを圧縮するか、`pack` で zip を作ってください。

**`check` が zip のエントリが 60000 個を超えていると言う？**
HomeTint とコミュニティサーバーは、フォルダも数えてエントリが 60000 個を超える zip を読み取らずに拒否します。展開してから、そのフォルダを `pack` でパックしてください。

**Windows のターミナルで中国語が文字化けする？**
Windows Terminal を使うか、先に `chcp 65001` を実行してください。`--lang en` を付けて英語のメッセージに切り替えることもできます。

**パックにはどのくらい時間がかかる？**
時間の大半は PNG の圧縮にかかり、最大 8 個の CPU コアを同時に使います。数百個のアイコンなら通常は数秒、1 万個を超えるアイコンでは約 1 分かかります。

**パックしたアイコンライブラリをもう一度パックできる？**
できます。結果は同じか、より小さくなります。

**検査結果がスマートフォンで見たものと異なる？**
`check --json` の出力を添えて、[HomeTint の Issues](https://github.com/ShiomiMio/HomeTint/issues) で報告してください。

## 関連ドキュメント

- [アイコンライブラリの作り方](CREATING_LIBRARIES.ja.md)：ゼロからアイコンライブラリを作る
- [アイコンライブラリのフォーマット仕様](LIBRARY_FORMAT.ja.md)：各ルールの詳しい説明
- [コミュニティの説明](COMMUNITY.ja.md)：アイコンライブラリのアップロードと共有

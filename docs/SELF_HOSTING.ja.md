# コミュニティサーバーの運用

[English](SELF_HOSTING.md) · [简体中文](SELF_HOSTING.zh-Hans.md) · [繁體中文](SELF_HOSTING.zh-Hant.md) · **日本語**

HomeTint のコミュニティサーバーは自分で運用できます。サーバーは Java のプログラム（Kotlin 製で、JDK に含まれる HTTP サーバーを使い、他のライブラリには依存しません）で、データは 1 つのディレクトリに保存され、前段に HTTPS を担当するリバースプロキシを置くだけで動きます。API とディレクトリの形式は[コミュニティの説明](COMMUNITY.ja.md)を参照してください。

HomeTint にあなたのサーバーを追加すると、「サードパーティ」のソースとして表示され、ユーザーが追加するときに次の注意が表示されます：あなたのサーバーは HomeTint 公式のプライバシーポリシーと利用ポリシーの対象外であり、それらについてはあなたが責任を負います。

## 必要なもの

- 長期間稼働できる Linux サーバー 1 台と、ドメイン 1 つ（以下では `icons.example.org` を例にします）。
- HTTPS を担当するリバースプロキシ。例：Caddy。
- ログインに使う GitHub OAuth App 1 つ：
  - GitHub の Settings › Developer settings › OAuth Apps で作成します。
  - Authorization callback URL には `https://icons.example.org/login/callback` を入力します。
  - 権限は何も選択する必要はありません。サーバーはユーザー名、ユーザー番号およびアカウントの登録日時だけを読み取ります。
- Docker または Java 21 のいずれか。

## ビルド

サーバーだけをビルドする場合、Android SDK は不要です：

```sh
./gradlew -Phometint.serverOnly=true :server:serverJar
```

成果物は `server/build/libs/hometint-community.jar` です。各リリースにもこのファイルが添付されます。

## 設定

[`server/community.example.properties`](../server/community.example.properties) を `community.properties` としてコピーし、少なくとも次の項目を入力します：

| キー | 説明 |
|---|---|
| `publicUrl` | ユーザーがアクセスするアドレス。`/` で終わります。例：`https://icons.example.org/` |
| `dataDir` | データディレクトリ（アイコンライブラリ、プレビュー画像、`state.json`）。バックアップが必要です |
| `githubClientId` | OAuth App の Client ID |
| `admins` | 管理者の GitHub ユーザー番号。カンマ区切り（`https://api.github.com/users/<ユーザー名>` の `id` で確認できます） |
| `operator`、`contact`、`location` | 運営者、連絡先、データの保存国（2 文字のコード）。プライバシーポリシーのページとログイン前の告知に表示されます |

GitHub の Client Secret はファイルに書かず、環境変数 `HOMETINT_GITHUB_SECRET` で渡します。

### 審査のパラメーター

各要素の重み、管理ページに載るスコア、ログインしていないユーザーのダウンロード上限、管理者のログインの有効期間などは、コードにはデフォルト値しかありません。別のファイルを用意し、設定で `moderationFile=` を使って指定できます。キー名は [`Moderation.kt`](../server/src/main/kotlin/moe/shiomi/hometint/server/Moderation.kt) を参照してください。このファイルはどのリポジトリにも入れず、その中の値も公開しないでください。

### 地域制限（任意）

1. 国のアドレス表を `dataDir/geoip.csv` に置きます。各行の形式は `開始アドレス,終了アドレス,国コード` です。例えば DB-IP の無料の IP to Country Lite で、CC BY 4.0 ライセンスです。
2. 設定で次のいずれかのモードを選びます。
   - `blockedCountries=XX,YY`：これらの国または地域を除くすべての場所でサービスを提供します。
   - `allowedCountries=JP,US`：これらの国または地域だけでサービスを提供します（許可リスト）。`blockedCountries` の国または地域は引き続き除外されます。

ブロックされた訪問者は、ポリシーのページの閲覧と、自分の既存のデータを処理する API の利用しかできません。`/regions` ページにはサービスを提供する地域が表示されます。アドレス表にないアドレスはブロックされません。アドレス表がない場合は誰もブロックしません。

## 実行：Docker

リポジトリのルートでイメージをビルドします：

```sh
docker build -f server/Dockerfile -t hometint-community .
```

設定に `bind=0.0.0.0`、`dataDir=/data` と書いてから、実行します：

```sh
docker run -d --name hometint-community --restart unless-stopped \
  -p 127.0.0.1:8787:8787 \
  -v /etc/hometint:/config:ro \
  -v /srv/hometint-community:/data \
  -e HOMETINT_GITHUB_SECRET=あなたのシークレット \
  hometint-community
```

注意：

- ホスト上のデータディレクトリは、コンテナ内のユーザー（uid 10001）が書き込めるようにしてください。
- リバースプロキシが Docker のブリッジ経由で接続する場合は、`trustedProxies` にプロキシの接続元アドレス（例：`172.17.0.1`）を書いてください。そうしないと、サーバーはすべての訪問者をプロキシ自身とみなし、全員が同じレート制限を共有することになります。

## 実行：Java

```sh
java -Xmx512m -jar hometint-community.jar --config /etc/hometint/community.properties
```

systemd で実行し、サービスがデータディレクトリにしか書き込めないようにすることをおすすめします：

```ini
[Service]
User=hometint
EnvironmentFile=/etc/hometint/github.env
WorkingDirectory=/srv/hometint-community
ExecStart=/usr/bin/java -Xmx512m -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError -jar /opt/hometint/hometint-community.jar --config /etc/hometint/community.properties
Restart=on-failure
SuccessExitStatus=143
NoNewPrivileges=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes
ReadWritePaths=/srv/hometint-community
```

## リバースプロキシ（Caddy の例）

```
icons.example.org {
	encode zstd gzip
	request_body {
		max_size 30MB
	}
	reverse_proxy 127.0.0.1:8787
}
```

サーバーのページは、セキュリティ関連のレスポンスヘッダーを自分で設定します。Caddy はデフォルトではアクセスログを書き込まないので、そのままにしてください。プライバシーポリシーでは、訪問者の IP アドレスを保存しないことを約束しています。

## 公開前のチェック

- [ ] `https://icons.example.org/privacy` に表示される運営者、連絡先、データの保存場所はすべて正しいです。
- [ ] HomeTint であなたのサーバーを追加し、ログインとアップロードができ、ウェブページでも閲覧できます。
- [ ] データディレクトリのバックアップがあります。
- [ ] プライバシーポリシー上の義務はあなたが負います。これにはエクスポート、削除、訂正の請求への対応と、データの保存場所の告知が含まれます。中国本土に設置する場合は、ICP 届出やコンテンツ審査などの要件も確認する必要があります。

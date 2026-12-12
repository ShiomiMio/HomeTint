# 自架社群伺服器

[English](SELF_HOSTING.md) · [简体中文](SELF_HOSTING.zh-Hans.md) · **繁體中文** · [日本語](SELF_HOSTING.ja.md)

HomeTint 的社群伺服器可以自己執行。它是一個 Java 程式（Kotlin，使用 JDK 內建的 HTTP 伺服器，不依賴其他程式庫），資料儲存在一個目錄中，前面放一個負責 HTTPS 的反向代理即可。介面和目錄格式見[社群說明](COMMUNITY.zh-Hant.md)。

在 HomeTint 中新增你的伺服器後，它會顯示為「第三方」來源，使用者新增時會看到提示：你的伺服器不受 HomeTint 官方的隱私權政策和使用政策約束，這些由你負責。

## 需要準備

- 一台能長期執行的 Linux 伺服器，一個網域（以下以 `icons.example.org` 為例）。
- 反向代理，負責 HTTPS，例如 Caddy。
- 一個 GitHub OAuth App，用於登入：
  - 在 GitHub 的 Settings › Developer settings › OAuth Apps 中建立；
  - Authorization callback URL 填 `https://icons.example.org/login/callback`；
  - 不需要勾選任何權限，伺服器只讀取使用者名稱、使用者編號和帳號註冊時間。
- 二選一：Docker，或 Java 21。

## 建構

只建構伺服器時不需要 Android SDK：

```sh
./gradlew -Phometint.serverOnly=true :server:serverJar
```

產出檔案是 `server/build/libs/hometint-community.jar`。每個發布版本也會附帶這個檔案。

## 設定

複製 [`server/community.example.properties`](../server/community.example.properties) 為 `community.properties`，至少填寫以下幾項：

| 鍵 | 說明 |
|---|---|
| `publicUrl` | 使用者存取的網址，以 `/` 結尾，例如 `https://icons.example.org/` |
| `dataDir` | 資料目錄（圖示庫、預覽圖、`state.json`），需要備份 |
| `githubClientId` | OAuth App 的 Client ID |
| `admins` | 管理員的 GitHub 使用者編號，以逗號分隔（在 `https://api.github.com/users/<使用者名稱>` 的 `id` 中查看） |
| `operator`、`contact`、`location` | 經營者、聯絡方式、資料存放國家（兩位代碼）。會顯示在隱私權政策頁面和登入前的告知中 |

GitHub 的 Client Secret 不寫進檔案，透過環境變數 `HOMETINT_GITHUB_SECRET` 傳入。

### 審核參數

各項因素的權重、進入管理頁面的分數、未登入使用者的下載限額、管理員登入後的有效時長等，程式碼中只有預設值。你可以另外寫一個檔案，在設定中用 `moderationFile=` 指定，鍵名見 [`Moderation.kt`](../server/src/main/kotlin/moe/shiomi/hometint/server/Moderation.kt)。這個檔案不要放進任何存放庫，也不要公開其中的數值。

### 地區限制（選用）

1. 把國家位址資料庫放在 `dataDir/geoip.csv`，每行格式為 `起始位址,結束位址,國家代碼`。例如 DB-IP 免費的 IP to Country Lite，採用 CC BY 4.0 授權。
2. 在設定中選擇以下一種模式：
   - `blockedCountries=XX,YY`：除這些國家或地區外，其他地方都提供服務。
   - `allowedCountries=JP,US`：只在這些國家或地區提供服務（白名單）。`blockedCountries` 中的國家或地區仍然排除在外。

被攔截的訪客只能查看政策頁面，以及使用處理自己已有資料的介面。`/regions` 頁面列出提供服務的地區。位址資料庫中查不到的位址不會被攔截；沒有位址資料庫時不攔截任何人。

## 執行：Docker

在存放庫根目錄建構映像檔：

```sh
docker build -f server/Dockerfile -t hometint-community .
```

設定中寫 `bind=0.0.0.0`、`dataDir=/data`，然後執行：

```sh
docker run -d --name hometint-community --restart unless-stopped \
  -p 127.0.0.1:8787:8787 \
  -v /etc/hometint:/config:ro \
  -v /srv/hometint-community:/data \
  -e HOMETINT_GITHUB_SECRET=你的金鑰 \
  hometint-community
```

注意：

- 主機上的資料目錄要允許容器內的使用者（uid 10001）寫入。
- 反向代理透過 Docker 橋接網路連線時，請在 `trustedProxies` 中寫上代理的來源位址，例如 `172.17.0.1`。否則伺服器會把所有訪客都當作代理本身，所有人共用同一份頻率限制。

## 執行：Java

```sh
java -Xmx512m -jar hometint-community.jar --config /etc/hometint/community.properties
```

建議用 systemd 執行，並讓服務只能寫入資料目錄：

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

## 反向代理（Caddy 範例）

```
icons.example.org {
	encode zstd gzip
	request_body {
		max_size 30MB
	}
	reverse_proxy 127.0.0.1:8787
}
```

伺服器的頁面會自行設定安全相關的回應標頭。Caddy 預設不寫存取紀錄，請保持如此：隱私權政策承諾不保存訪客的 IP 位址。

## 上線前檢查

- [ ] `https://icons.example.org/privacy` 顯示的經營者、聯絡方式和資料存放地都正確。
- [ ] 用 HomeTint 新增你的伺服器，能登入、上傳，也能在網頁上瀏覽。
- [ ] 資料目錄有備份。
- [ ] 隱私權政策中的義務由你承擔，包括處理匯出、刪除和更正請求，以及告知資料存放地。部署在中國大陸時，還需要確認 ICP 備案和內容審核等要求。

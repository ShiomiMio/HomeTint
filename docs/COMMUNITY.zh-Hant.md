# 社群圖示庫與社群伺服器

[English](COMMUNITY.md) · [简体中文](COMMUNITY.zh-Hans.md) · **繁體中文** · [日本語](COMMUNITY.ja.md)

## 1. 連網與開關

社群圖示庫預設開啟，可以在「設定 › 社群圖示庫」中關閉。

- 關閉後不顯示社群入口，也不會連線至社群伺服器檢查更新；從社群安裝的圖示庫照常使用。
- 社群之外，應用程式在開啟「關於」頁面時從 GitHub 讀取貢獻者清單及其頭像（每週最多一次），並向 GitHub 查詢應用程式本身是否有新版本：開啟應用程式時（每天最多一次，可在設定中關閉）和手動檢查時。更新紀錄來自 shiomi.moe，只有選擇安裝時才從 GitHub 下載新版本。見[隱私權政策](PRIVACY.zh-Hant.md)。
- 自 Android 10 起，申請了權限的應用程式在隱藏桌面入口後，系統會在桌面補上一個「應用程式資訊」圖示，除非系統設定 `show_hidden_icon_apps_enabled` 為 0（LSPosed 管理器中有對應開關）。
- 建構：`gradlew distApk` 產生 `dist/HomeTint-v<版本>.apk`。預設連線的伺服器由 `gradle.properties` 中的 `hometint.communityServer` 決定；留空時，使用者需要自行新增來源。

## 2. 使用者如何使用

在「圖示庫」頁面輕觸「+」→「社群圖示庫」。

- **來源**：社群伺服器的位址。可以新增多個來源（僅限 `https://`）並在其間切換。
- **瀏覽和下載**：輕觸圖示庫 →「下載」。下載完成後，檔案的大小和 SHA-256 會與目錄核對，然後進入匯入預覽，確認後安裝。
- **登入**：上傳、刪除和檢舉需要用 GitHub 帳號登入。應用程式會開啟瀏覽器，你在 GitHub 頁面上確認後，瀏覽器會把你帶回應用程式完成登入。
- **上傳**：在「圖示庫」頁面輕觸圖示庫 →「上傳至社群」。必須填寫授權條款，上傳後立即公開。再次上傳同一個圖示庫會更新社群中的版本。
- **檢舉和刪除**：可以檢舉別人的圖示庫（侵犯著作權、不當內容、無法使用、其他），也可以刪除自己上傳的圖示庫。被足夠多的不同使用者檢舉後，圖示庫會先隱藏，等待管理員處理。
- **按讚和收藏**：登入後可以為別人的圖示庫按讚（只公開總數，不能為自己按讚），也可以收藏（只有自己看得到）。目錄可以依最新、讚數、下載量、評價或名稱排序，也可以只看收藏。
- **許願池**：登入後可以在別人圖示庫的頁面，或社群裡的「許願池」，許願讓圖示庫加入某個應用程式的圖示。可以輸入應用程式名稱，也可以選擇已安裝的應用程式。圖示庫已有這個應用程式時會提示，仍可繼續許願。願望只有自己看得到；作者只能看到哪些應用程式被許願、各有多少人，看不到是誰。新版本加入了被許願的應用程式時，系統會詢問作者願望是否實現，只有作者確認後狀態才會改變。作者也可以把願望標記為計劃中、已實現或暫無計劃，刪除或檢舉願望，或讓圖示庫不再接受許願。標示為暫無計劃時可以寫明說明，許願的人看得到，也可以檢舉。作者可以複製清單或匯出為 CSV，也可以在網頁上處理。
- **問題回報**：登入後可以在別人圖示庫的頁面或選單裡向作者回報問題，可以選擇與哪個應用程式的圖示有關，也可以不選。作者能看到內容，看不到是誰寫的；可以標示為已修正或不處理，刪除或檢舉回報，或讓圖示庫不再接受回報。「我的」頁的「問題回報」裡可以查看自己回報的處理情況。新版本更換了有待處理回報的應用程式圖示時，會請作者確認是否已修正。標示為不處理時可以寫明說明，回報的人看得到，也可以檢舉。作者也可以在網頁上處理。
- **搜尋**：頂端搜尋列依名稱、簡介（各語言）、作者、上傳者和授權條款搜尋，名稱符合的排在前面。搜尋在裝置上針對已下載的目錄進行，搜尋內容不會傳送至伺服器；只當作一般文字比對（不當作規則運算式或查詢語法），最多看前 100 個字元、8 個詞，忽略大小寫、全形半形和不可見字元。
- **贊助**：作者可以在帳號中填寫贊助方式（https 網頁如愛發電、Ko-fi、GitHub Sponsors，區塊鏈位址，或收款碼），顯示在其圖示庫旁和作者頁面上。新增收款碼圖片時，應用程式先在手機上辨識其中的標準 QR 碼：辨識到時只上傳 QR 碼中的文字（例如付款連結），不上傳圖片，應用程式和網頁據此繪製 QR 碼；辨識不到時上傳圖片。HomeTint 不經手任何款項。
- **頭像**：圖示庫旁、作者頁面和作者清單顯示使用者的頭像。預設是 GitHub 頭像；也可以在帳號中上傳一張圖片（應用程式先裁切成正方形並縮小，不超過 1 MB），或不顯示頭像（顯示名稱的第一個字）。
- **隱私**：每個來源的隱私權政策在其 `/privacy` 頁面（內容見 [PRIVACY.zh-Hant.md](PRIVACY.zh-Hant.md)）。首次在某個來源登入前，應用程式會請使用者閱讀並同意。帳號選單中可以匯出自己的資料，或刪除帳號：刪除後立即隱藏、14 天後徹底刪除，期間可以取消，重新登入也會取消。

## 3. 安全與隱私

### 應用程式

- 只連線至 https 位址（唯一的例外是本機 127.0.0.1，供本機測試伺服器使用）；登入憑證只傳送給來源本身，不會隨重新導向傳往其他位址。
- 登入依 RFC 8252 和 PKCE（RFC 7636）進行：應用程式在本機產生一個隨機驗證字串並加密儲存，只把它的 SHA-256 傳送給伺服器；瀏覽器在 GitHub 確認後帶著一次性授權碼回到應用程式（應用程式自己的連結配置，即套件名稱），應用程式再用授權碼和驗證字串換取登入憑證。驗證字串從不出現在網址中，單獨拿到授權碼也沒有用。別人傳來的登入連結即使在你的瀏覽器中確認，授權碼也只會回到你自己的手機，而你的應用程式沒有發起過這次登入，會拒絕它並提示。
- 登入頁面屬於第一個開啟它的瀏覽器（僅限本站的 Cookie：`publicUrl` 為 https 時名為 `__Host-ht_login`，Secure、`Path=/`、不帶 Domain，其他網站和子網域都不能設定或覆寫它；本機 http 測試時為 `ht_login`），轉給別的瀏覽器開啟或在別的瀏覽器中完成回呼都會被拒絕。伺服器讀取 GitHub 使用者名稱、使用者編號和帳號註冊時間後立即撤銷整個授權（註冊時間只用於判斷帳號是否已註冊滿 `seasonedDays` 天，不儲存），GitHub 帳號中不留 HomeTint 的授權紀錄，每次登入都會重新詢問。
- 目錄中的文字會被清理並限制長度，網址必須是 https 或來源本身。
- 下載的檔案必須與目錄中的大小和 SHA-256 一致，否則立即捨棄；隨後與任何匯入的圖示庫一樣，經過全部格式和安全檢查，所有圖片都會被重新繪製。
- 應用程式從不接觸 GitHub 密碼或權杖。伺服器發給的工作階段憑證用 Android Keystore 中的金鑰加密儲存。
- 安裝了社群圖示庫時，每天一次在背景（連上網路且電量不低時）取得這些圖示庫所在伺服器的目錄，以檢查更新；開啟「自動更新」的圖示庫，新版本會在背景下載並安裝，僅使用非計量付費的網路。使用計量付費的網路時，下載超過 64 MB 的圖示庫前會先詢問。除此之外，只在開啟社群頁面或主動上傳時連網。不蒐集使用資料。取得目錄的請求只帶有 `HomeTint/<版本>` 識別字串，不含任何個人資料。

### 伺服器

- 上傳的壓縮檔使用與應用程式完全相同的程式碼（`:format` 模組）檢查：越界路徑直接拒收，同一名稱出現兩次（`\` 與 `/` 視為相同）也整個拒收（`unsafe_paths`：檢查的和讀取的可能不是同一個檔案）；名稱、大小和圖片尺寸都受限制；別名為其他應用程式新增的圖示合計不超過 40000 個（按任何手機上最多可能新增的數目計算，超出時 413 `too_large`）；必須有資訊檔案、名稱、授權條款和至少一個圖示。伺服器不解碼、不執行其中的任何內容，按原樣儲存。
- 限制：單一檔案 25 MB、每人總空間 200 MB、每人每天 10 次上傳，以及依用戶端的請求頻率限制（IPv4 依位址，IPv6 依 /64；網頁登入 `/sign-in` 與應用程式登入分開計數）（均可設定）。別人已經公開（或曾公開、被隱藏）的壓縮檔不能再次上傳（409 `duplicate`）；與別人「僅限自己」的圖示庫完全相同的壓縮檔照常接受（拒絕會讓上傳者知道有人私下上傳過它），兩個圖示庫共用同一個檔案，但同一內容最多只能有一個是公開的（另一個改為公開時傳回 409 `duplicate`）。自己的圖示庫已經是這個壓縮檔時，再作為新上傳只改變它的公開範圍；作為另一個圖示庫的新版本（上傳或從 GitHub 存放庫取得）則傳回 409 `duplicate`，兩個圖示庫都不變。
- 下載：登入使用者每人每天最多 `userDownloadMbPerDay`（預設 1024 MB）、500 個圖示庫；所有下載合計每天最多 `downloadGbPerDay`（預設 80 GB，按 3 TB/月的流量為網頁和圖片預留餘裕），其中未登入訪客合計 `anonymousGbPerDay`。超出時傳回 429 `rate_limited`（未登入訪客只用完了未登入的限額時傳回 401 `signed_out`，提示登入）。只計實際送出的位元組：HEAD、被拒絕的請求和中斷後沒送出的部分都不計。全站合計數儲存在 `dataDir/traffic.json`，重新啟動不會歸零；依位址和依人的計數只在記憶體中。
- 負載：同時處理 64 個請求、最多 256 個排隊、最多 400 個連線，超出的連線立即關閉；每個用戶端同時最多 8 個請求、3 個圖示庫下載（全站 24 個）；不帶內容的圖片請求（圖示、預覽圖、頭像、收款碼）單獨計算，同時最多 40 個（全站 48 個）。超出時立即傳回 503 `busy`（帶 `Retry-After: 10`），網頁會重新請求被拒絕的圖片，最多兩次。請求標頭最多 32 KB；沒有在時限內傳完的請求（以最大檔案按 32 KB/s 計算再加 2 分鐘，至少 5 分鐘；25 MB 時約 15 分鐘）、讀取太慢的回應（以最大檔案按 16 KB/s 計算時限）會被中斷；被拒絕的請求不再讀取其內容，直接關閉連線。網頁表單先檢查登入再讀取內容，內容依表單種類限 2–24 KB（申訴 24 KB，資料 16 KB，管理員操作 12 KB，檢舉 8 KB，其餘 2 KB）。這些 JDK 參數可以用 `-D` 覆寫（`sun.net.httpserver.maxReqTime`、`maxRspTime`、`maxReqHeaderSize`、`drainAmount`、`jdk.httpserver.maxConnections`）。
- 上傳時可以選擇「僅限自己」：不進入目錄，別人不能按讚、收藏或檢舉，設為僅限自己的時間累計滿 `privateDays`（預設 30）天後連同檔案刪除：改回公開時停止計時，再設為僅限自己時接著計算（用完後回傳 409 `private_used_up`），新版本沿用原來的計時。這類上傳同樣佔用空間限額。
- 圖示庫檔案被刪除（上傳者刪除、隨帳號刪除、「僅限自己」期限屆滿或被新版本取代）後，伺服器在 `kept/`（不在 `files/` 中，不對外提供）保留一份副本 30 天，供管理員處理檢舉、申訴和有權機關的要求；副本不佔用空間限額（一個人的圖示庫與副本合計最多為限額的五倍，超過時 413 `quota`），期滿自動刪除（見 [PRIVACY.zh-Hant.md](PRIVACY.zh-Hant.md) 第八條）。
- 贊助方式最多 8 項，其中收款碼圖片最多 4 張（`qr` 只計入 8 項）。收款碼圖片只收 PNG，邊長 64–1024 px：伺服器讀取尺寸後逐像素重新繪製成自己的 PNG，原檔案中的其他資料（文字區塊、附加資料）一律捨棄；檔案依 SHA-256 命名，應用程式下載後核對雜湊值。沒有任何資料使用的圖片一天後刪除。`qr` 類型的贊助方式只儲存 QR 碼中的文字（最多 1024 個字元，一行，可含空格，不含其他空白和控制字元），沒有圖片，由應用程式和網頁繪製成 QR 碼。贊助方式與暱稱、簡介和聯絡方式一起受檢舉和審核：資料被檢舉隱藏、被管理員移除或帳號被停權期間，贊助方式一律不顯示（收款碼圖片只有本人和管理員能開啟，也不會被清理），隱藏結束、決定被撤銷或解除停權後照原樣顯示。
- 頭像：GitHub 頭像由伺服器依使用者編號向 `avatars.githubusercontent.com` 請求（請求中只有這個編號，不使用任何權杖），在使用者登入或在登入狀態下使用社群時取得並儲存，每天最多一次。上傳的頭像只收 PNG，須為正方形，邊長 64–512 px，不超過 1 MB，每人每天 10 次。所有頭像都重新繪製成伺服器自己的 288×288 PNG，原檔案的任何部分都不保留（拍攝地點等中繼資料隨之移除），依 SHA-256 命名為 `files/avatar-<sha256>.png`；沒有任何資料使用的頭像一天後刪除。被足夠多的不同使用者以「大頭貼不當」檢舉後先隱藏（隱藏和移除期間顯示名稱的第一個字），等待管理員處理；管理員可以移除頭像，並禁止該使用者顯示頭像，直到重新允許（此時上傳傳回 403 `avatar_locked`）。移除只是不再顯示：使用者上傳的頭像和所作的選擇都保留（其檔案只有本人和管理員能開啟，不會被清理），重新允許後照原樣顯示；使用者自己仍可刪除它。
- 工作階段憑證只儲存雜湊值；每人最多保留最近的 10 個工作階段（再次登入時結束最早的一個），過期的工作階段定期清除。GitHub 權杖只用一次（讀取使用者名稱、使用者編號和帳號註冊時間），用完立即撤銷，伺服器不儲存。
- 網頁設定了嚴格的內容安全政策，所有輸出都經過跳脫；檔案只依內容雜湊值命名提供，無法存取其他檔案。檔案內容雖不變，能否顯示會變：目錄中圖示庫的壓縮檔只快取在下載者自己的瀏覽器中（`private, max-age=31536000, immutable`，共用快取不儲存，否則下架後仍會被散布，也會繞過每日下載限額），預覽圖、收款碼和頭像最多快取一天（`public, max-age=86400`，下架或移除後一天內從快取中消失；之後帶著 `ETag` 再次請求時，只傳回 304，不重新傳送），只有部分人能開啟的檔案不快取（`private, no-store`），其他壓縮檔也不快取。網頁的樣式表和指令碼在網頁給出的網址（`?v=` 對應其內容）下快取一年，在其他網址下快取一小時。
- 伺服器不記錄造訪者的 IP 位址（頻率限制只保存在記憶體中；`traffic.json` 只有全站當天的下載位元組合計）。
- 檔案先寫入磁碟（fsync）再移入 `files/`，狀態檔案同樣；停機中途留下的暫存檔（`upload*.zip`、`repo*.zip`、`add*.zip`、`*.tmp` 等伺服器自己的暫存檔名稱，超過一小時的）在啟動時清理。按讚、收藏、追蹤和下載計數最多延遲 2 秒、合併寫入 `state.json`，停止伺服器時立即寫入。
- 按讚只儲存使用者編號，只公開總數；收藏和匯出的資料只有本人能取得。刪除帳號到期後，圖示庫、檔案、讚、收藏和資料全部刪除，檢舉保留但移除帳號名稱（見 [PRIVACY.zh-Hant.md](PRIVACY.zh-Hant.md) 第八條）。
- 願望儲存使用者編號、輸入的應用程式名稱（最多 60 個字元，一行）、選擇已安裝應用程式時的套件名稱、時間和作者的答覆。作者看到的是每個應用程式一列，只有人數和日期（精確到天），列編號不透露任何人的資訊。同一個人對同一應用程式只能有一個未實現的願望，在一個圖示庫最多 20 個未實現的願望，每天最多許願 20 次。未答覆的願望保留到撤回、圖示庫被刪除或帳號被刪除為止；已答覆的在答覆一年後刪除。撤回的願望 10 分鐘內可以復原（只存在記憶體中）；撤回前已被檢舉的，保留到管理員查看為止，最多 30 天。作者拒絕願望或回報時填寫的說明與答覆一起儲存（最多 200 個字元，一行）。
- 回報儲存使用者編號、內容（最多 1000 個字元）、所選應用程式的名稱和套件名稱、當時的圖示庫版本、時間和作者的處理結果。作者看不到是誰寫的，日期只精確到天。同一個人在一個圖示庫最多 10 則待處理的回報，每天最多 20 則。待處理的回報保留到撤回、圖示庫被刪除或帳號被刪除為止；其餘規則與願望相同。

## 4. 伺服器介面（v1）

所有介面傳回 JSON。出錯時傳回 `{"error": "<代碼>"}`。

| 方法和路徑 | 登入 | 說明 |
|---|---|---|
| `GET /api/v1/catalog` | 否 | 目錄（見第 5 節），支援 `ETag` / `If-None-Match`。應用程式最多讀取 4 MB：達到 3.75 MB 後不能再公開更多圖示庫，會使目錄接近 4 MB 的新版本也會被拒絕（507 `server_full`） |
| `GET /api/v1/apps` | 否 | 目錄中每個圖示庫包含的應用程式，依圖示庫檔案列出：`packages` 是套件名稱清單，`libraries` 以檔案的 SHA-256 為鍵，值是在該清單中的位置。應用程式在裝置上與已安裝的應用程式比對；支援 `ETag`。同樣不超過 4 MB：放不下時，清單最長的圖示庫不列出 |
| `GET /api/v1/info` | 否 | 登入前顯示的伺服器資訊：`name`、`operator`、`contact`、`location`、`privacy` 和 `rules`（政策頁面的網址）、`policies`（政策版本）、`available`（所在地區是否可用） |
| `GET /files/<sha256>.zip`、`/files/<sha256>-<n>.png`、`/files/code-<sha256>.png`、`/files/avatar-<sha256>.png` | 否 | 圖示庫、預覽圖、收款碼圖片和頭像；圖示庫永久快取，圖片快取一天；僅限自己的圖示庫和審核期間不顯示的收款碼、頭像只提供給本人和管理員（`private, no-store`）；下載限額見第 3 節 |
| `POST /api/v1/login` | 否 | 開始登入，請求主體 `{"challenge": base64url(SHA-256(驗證字串)), "app": 應用程式的連結配置}`：傳回 `request`、`url`（在瀏覽器中開啟）、`interval`、`expires`；缺少 `challenge` 或 `app`（或格式不正確）時傳回 `update_required` |
| `POST /api/v1/login/<request>` | 否 | 查詢進度：202 `{"pending": true}`，GitHub 已確認時加上 `"confirmed": true`；從不傳回登入憑證 |
| `POST /api/v1/login/<request>/redeem` | 否 | 瀏覽器帶回的 `code` 和開始時的 `verifier`：都正確才傳回 `session`、`login`、`expires`（只傳回一次，錯 5 次作廢） |
| `POST /api/v1/logout` | 是 | 登出目前的工作階段 |
| `GET /api/v1/me` | 是 | 自己的圖示庫（含已隱藏和僅限自己的，帶 `private`、`expires`）、已用空間、限額、`liked`、`favorites`、`support`、`deleteAt`、`deleteDays`、`privateDays`；頭像：`avatar`（顯示的頭像網址，不顯示時為 `null`）、`avatarChoice`（`github`、`custom` 或 `none`）、`githubAvatar` 和 `customAvatar`（GitHub 頭像和上傳的頭像的網址，沒有時為 `null`）、`avatarLocked`（被管理員禁止顯示頭像） |
| `PUT /api/v1/me/profile` | 是 | 每個鍵只在傳送時修改：`{"name": "…"}` 設定顯示的暱稱（最多 40 個字元，空：顯示 GitHub 使用者名稱）；`{"bio": "…"}` 個人簡介（最多 300 個字元、6 行）；`{"contacts": [{"kind": "telegram\|x\|wechat\|qq\|coolapk\|email\|link\|text", "label": "…", "value": "…"}]}` 聯絡方式（最多 8 個；`coolapk` 為使用者編號，`link` 須為 https，`email` 為一般 ASCII 地址），都公開顯示在作者頁面上；`{"avatar": "github\|custom\|none"}` 選擇顯示的頭像：GitHub 頭像、上傳的頭像或不顯示；`{"support": [{"kind": "code\|qr\|address\|page", "label": "…", "value": "…"}]}` 依序設定贊助方式（空清單刪除全部）；`code` 的 `value` 是 `/me/codes` 傳回的編號，`qr` 的 `value` 是 QR 碼中的文字（最多 1024 個字元，一行，可含空格，不含其他空白和控制字元）。 |
| `POST /api/v1/me/codes` | 是 | 上傳一張收款碼（請求主體為 PNG）；傳回 `id`（重新繪製後的 SHA-256）和 `url` |
| `POST /api/v1/me/avatar` | 是 | 上傳頭像（請求主體為 PNG，正方形，邊長 64–512 px，不超過 1 MB，每天 10 次）；被管理員禁止顯示頭像時傳回 403 `avatar_locked` |
| `DELETE /api/v1/me/avatar` | 是 | 刪除上傳的頭像 |
| `GET /api/v1/me/export` | 是 | 匯出伺服器儲存的本人全部資料（JSON，不含任何憑證） |
| `DELETE /api/v1/me` | 是 | 刪除帳號：立即隱藏、其他工作階段失效，`deleteAfterDays` 天後徹底刪除；傳回 `deleteAt` |
| `POST /api/v1/me/restore` | 是 | 取消刪除（重新登入也會取消） |
| `PUT` / `DELETE /api/v1/libraries/<id>/like` | 是 | 按讚 / 取消；傳回 `likes`（不能為自己的圖示庫按讚） |
| `PUT` / `DELETE /api/v1/libraries/<id>/favorite` | 是 | 收藏 / 取消 |
| `GET /privacy` | 否 | 隱私權政策（填入本伺服器的經營者和聯絡方式） |
| `POST /api/v1/libraries[?replace=<id>][&private=0\|1]` | 是 | 上傳（請求主體為 zip）；`replace` 更新自己的圖示庫（被下架的圖示庫不能更新：403 `taken_down`）；`private=1` 僅限自己，`private=0` 公開；不帶時，新圖示庫公開，新版本沿用圖示庫目前的可見範圍 |
| `PUT /api/v1/libraries/<id>/visibility` | 是 | `{"private": true\|false}` 變更自己圖示庫的公開範圍；傳回 `library` |
| `DELETE /api/v1/libraries/<id>` | 是 | 刪除自己的圖示庫。管理員對別人的圖示庫這樣做不會刪除，而是下架，與下面的 `ban` 相同：請求主體 `{"rule": "…", "note": "…"}`，缺少 `rule` 時傳回 400 |
| `POST /api/v1/libraries/<id>/report` | 是 | 檢舉：`{"reason": "copyright\|inappropriate\|broken\|other", "note": "…"}` |
| `POST /api/v1/users/<login>/report` | 是 | 檢舉作者：`{"reason": "inappropriate\|other\|avatar", "note": "…"}`；`avatar` 是「大頭貼不當」，其餘針對暱稱、簡介和聯絡方式（`other` 須寫 `note`）。只能檢舉目錄中有公開圖示庫的作者，且只針對別人現在能看到的內容；否則一律 404 `not_found`（不透露某人是否登入過） |
| `GET /api/v1/authors[?q=&sort=&offset=&limit=]` | 否 | 有公開圖示庫的作者：`login`、`name`、`libraries`、`likes`、`downloads`（總數）、`week`（近 7 天下載）、`followers`、`updated`、`cover`、`avatar`（顯示的頭像網址，不顯示時為 `null`）；`sort=popular\|likes\|downloads\|followers\|libraries\|new`，每次最多 100 位，`total` 為總數 |
| `GET /api/v1/authors/<login>` | 否 | 一位作者：上述各項，加上 `bio`、`contacts`、`support`、`joined`、`entries`（其公開圖示庫）、`reportable`；登入時 `following` 表示是否已追蹤 |
| `PUT` / `DELETE /api/v1/authors/<login>/follow` | 是 | 追蹤 / 取消追蹤；傳回 `followers`。追蹤的人只出現在本人的 `/me`（`following`）和匯出資料中 |
| `GET /api/v1/me/repos` | 是 | 本人名下的公開 GitHub 存放庫（最近推送的在前，最多 100 個），供選擇連結；已連結的帶 `library` |
| `POST /api/v1/repos` | 是 | `{"repo": "owner/name", "private": false}`：從本人的公開 GitHub 存放庫最新發行版發布一個新圖示庫，之後自動更新（見 6.5.5） |
| `PUT` / `DELETE /api/v1/libraries/<id>/repo` | 是 | `{"repo": "owner/name"}` 把自己的圖示庫連結到存放庫（立即取得一次最新發行版）/ 取消連結 |
| `POST /api/v1/libraries/<id>/repo/sync` | 是 | 立即檢查新發行版；傳回 `library` 和 `updated` |
| `GET /api/v1/libraries/<id>` | 否 | 一個圖示庫，內容與目錄中的相同（見第 5 節）；未公開的只提供給上傳者和管理員 |
| `GET /api/v1/libraries/<id>/reviews?filter=up\|down&offset=` | 否 | 有文字的評論，新的在前：`ratings`、`total`、`counts`、`reviews`、自己的評論（`mine`），以及能否撰寫 |
| `PUT` / `DELETE /api/v1/libraries/<id>/review` | 是 | `{"up": true, "text": "…", "anonymous": false}` 評價圖示庫，文字可省略（最多 500 個字元、10 行），再次傳送則修改 / 刪除自己的評論 |
| `POST /api/v1/reviews/<id>/report` | 是 | 檢舉評論，帶 `"part": "reply"` 時檢舉它的回覆：`{"reason": "spam\|inappropriate\|other", "note": "…"}`（`other` 須寫 `note`） |
| `PUT` / `DELETE /api/v1/reviews/<id>/reply` | 是 | `{"text": "…"}` 回覆自己圖示庫的評論（只有一則回覆，可以修改）/ 刪除回覆 |
| `GET /api/v1/me/reviews?offset=`、`POST /api/v1/me/reviews/seen` | 是 | 自己圖示庫收到的評論，標出新的 / 全部標為已讀 |
| `GET /api/v1/me/written`、`POST /api/v1/me/replies/seen` | 是 | 自己寫的評論，標出新的回覆 / 全部標為已讀 |
| `GET /api/v1/me/wishes`、`POST /api/v1/me/wishes/seen` | 是 | 自己的願望，新的在前（`id`、`library`、`libraryName`、`name`、`package`、`status`：`waiting`、`planned`、`granted`、`declined` 或 `removed`、`version` 和日期），標出上次查看後實現的 / 標為已看 |
| `DELETE` / `PUT /api/v1/me/wishes/<id>` | 是 | 撤回願望 / 復原 10 分鐘內撤回的願望 |
| `POST /api/v1/libraries/<id>/wishes/check` | 是 | `{"name": "…", "package": "…"}`（`package` 可省略），許願前查詢：圖示庫裡這個應用程式的圖示（`has`，依名稱比對到的 `exact` 為 `false`；常用應用程式可依多種語言的名稱辨識）、自己未實現的同一願望（`mine`）、作者是否已表示暫無計劃（`declined`），以及有這個應用程式的其他公開圖示庫（`others`，只列幾個） |
| `POST /api/v1/libraries/<id>/wishes` | 是 | 請求內容同上：許願（201）。錯誤：403 `own_library`、403 `wishes_off`、409 `already_wished`、409 `too_many_wishes`、429 `rate_limited` |
| `GET` / `PUT /api/v1/libraries/<id>/wishes` | 是 | 圖示庫作者用：統計（`open`、`granted`、`recent`、`apps`、`new`、`confirm`）和每個應用程式一列的願望及人數，`maybe` 是可能實現了它的版本 / `{"on": false}` 不再接受許願 |
| `POST /api/v1/libraries/<id>/wishes/answer` | 是 | 作者用：`{"changes": [{"app": "<列編號>", "action": "grant\|plan\|decline\|reopen\|delete\|keep"}]}`（`keep`：這個版本沒有實現，不再就它詢問）；`decline` 可附帶 `"reason"`（超過 200 個字元傳回 400 `too_long`），傳回 `undo`；`{"undo": "…"}` 撤銷該次操作 |
| `POST /api/v1/libraries/<id>/wishes/report` | 是 | 作者用：檢舉願望的文字：`{"app": "<列編號>", "reason": "spam\|inappropriate\|other", "note": "…"}` |
| `GET /api/v1/me/pools`、`POST /api/v1/me/pools/seen` | 是 | 自己的圖示庫及其願望統計 / 把收到的願望標為已看 |
| `GET /api/v1/me/feedback`、`POST /api/v1/me/feedback/seen` | 是 | 自己的回報，新的在前（`id`、`library`、`libraryName`、`text`、`name`、`package`、`status`：`open`、`fixed`、`declined` 或 `removed`、修正它的 `version` 和日期），標出上次查看後修正的 / 標為已看 |
| `DELETE` / `PUT /api/v1/me/feedback/<id>` | 是 | 撤回回報 / 復原 10 分鐘內撤回的回報 |
| `POST /api/v1/me/wishes/<id>/report`、`POST /api/v1/me/feedback/<id>/report` | 是 | `{"reason": "inappropriate\|other", "note": "…"}`：檢舉作者拒絕自己願望或回報時填寫的說明（`other` 需要 `note`） |
| `POST /api/v1/libraries/<id>/feedback` | 是 | `{"text": "…", "package": "…", "name": "…"}`：向圖示庫作者回報問題（201）。`package` 和 `name` 表示與哪個應用程式的圖示有關，可省略。錯誤：400 `too_long`、403 `own_library`、403 `feedback_off`、409 `too_much_feedback`、429 `rate_limited` |
| `GET` / `PUT /api/v1/libraries/<id>/feedback` | 是 | 圖示庫作者用：收到的回報（`id`、`text`、`name`、`package`、`day`、`libraryVersion`、`status`、`version`，以及圖示庫裡這個應用程式的 `icons`）和統計（`open`、`new`、`fixed`、`confirm`）；`maybe` 列出可能已修正它的版本 / `{"on": false}` 不再接受回報 |
| `POST /api/v1/libraries/<id>/feedback/answer` | 是 | 作者用：`{"id": "…", "action": "fix\|decline\|reopen\|delete\|keep\|undo", "reason": "…"}`，多則時用 `"ids"`（`keep`：這個版本沒有修正，不再就它詢問；`undo`：撤銷對它的上一次操作；`reason` 可在 `decline` 時附帶） |
| `POST /api/v1/libraries/<id>/feedback/report` | 是 | 作者用：檢舉回報：`{"id": "…", "reason": "spam\|inappropriate\|other", "note": "…"}` |
| `GET /api/v1/me/inboxes`、`POST /api/v1/me/inboxes/seen` | 是 | 自己的圖示庫及其回報統計 / 把收到的回報標為已看 |
| `GET /api/v1/me/stats` | 是 | 自己圖示庫最近 30 天每天的下載、按讚和新增追蹤，以及總數和評價 |
| `POST /api/v1/decisions/<id>/appeal` | 是 | `{"text": "…"}` 對關於自己的決定提出申訴：30 天內，只能一次（最多 2000 個字元） |
| `POST /api/v1/me/admin` | 是 | `{"action": "accept\|decline\|resign"}`：答覆站長的管理員邀請，或辭去管理員 |
| `GET /api/v1/admin/reports` | 管理員 | 檢舉清單 |
| `POST /api/v1/admin/libraries/<id>` | 管理員 | `{"action": "hide\|show\|ban", "rule": "…", "note": "…"}`：暫時隱藏 / 恢復（同時撤銷下架決定）/ 下架。`ban` 須寫 `rule`（`copyright\|inappropriate\|broken\|other`，`other` 須寫 `note`），形成上傳者可以申訴的決定（已下架時傳回 409 `already_banned`）。`delete` 視同 `ban`，不會刪除圖示庫 |
| `POST /api/v1/admin/users/<使用者編號>` | 管理員 | `{"action": "ban\|unban\|sign-out\|remove-name\|show-name\|remove-avatar\|show-avatar\|allow-avatar", "rule": "…", "note": "…"}`：停權帳號（不需要有人檢舉）/ 解除停權（撤銷停權決定，`note` 作為答覆；未停權時傳回 409 `not_banned`）/ 使其所有工作階段失效；移除資料文字 / 恢復被檢舉隱藏的資料；移除頭像並禁止顯示 / 恢復被檢舉隱藏的頭像 / 重新允許顯示頭像。`rule`（違反的類別）和 `note` 用於 `ban` 和 `remove-name` |
| `GET /api/v1/admin/overview?days=30` | 管理員 | 資料概覽（`days` 為 1–400）：`days` 日期清單（UTC）；`series` 每天一個數：`pages`（網頁，不含自動程式）、`robots`、`catalog`（應用程式取得目錄）、`downloads`（`downloadsApp`、`downloadsWeb`）、`counted`（計入圖示庫的下載）、`bytes`、`uploads`、`versions`、`signins`、`newAccounts`、`likes`、`keeps`、`follows`、`reports`、`appeals`；`pages` 依頁面類別合計；`referrers` 來源網站；`appVersions` 應用程式版本；`totals`、`waiting`（待處理）、`server`（執行時間、記憶體、磁碟、當天流量）；`popular`（近 7 天下載最多）、`newest`、`authors`；設定了 `siteVisitsFile` 時還有 `site`（經營者自己的網站）：`series` 的 `pages`、`robots`，`sections` 依欄目，`referrers`，`updatedAt`（計數檔案寫入時間，毫秒）。只儲存每天的總數，見隱私權政策 |
| `GET /api/v1/admin/search?q=…` | 管理員 | 依使用者編號（`123` 或 `#123`）、使用者名稱、暱稱找人，依 id 開頭、名稱（任一語言）、作者、上傳者找圖示庫（含隱藏、私人、已下架的），各 50 筆 |
| `GET /api/v1/admin/users/<使用者編號>` | 管理員 | 使用者概況：資料、全部圖示庫、決定（`banned` 為正在生效的停權）、關於此人的檢舉（不含檢舉人）、此人提出的檢舉、風險因素、事件、工作階段數和最近登入、按讚 / 收藏 / 追蹤數、獲讚和下載數 |
| `GET /api/v1/admin/libraries/<id>` | 管理員 | 圖示庫概況：`state`（`public\|hidden\|taken-down\|private\|owner-banned\|owner-leaving`）、檢舉（不含檢舉人）、決定、按讚 / 收藏 / 下載（總數、近 7 天、近 30 天）、連結的 GitHub 存放庫、內容相同的其他圖示庫、上傳者的風險因素 |
| `GET /api/v1/admin/audit?limit=50&offset=0&action=…&target=…&admin=…` | 管理員 | 稽核紀錄，新的在前；`action` 依開頭篩選（如 `user:ban`），`target` 依包含篩選；`next` 為下一頁的 `offset` |
| `GET /api/v1/admin/kept`、`GET /api/v1/admin/kept/<sha256>.zip` | 管理員 | 已刪除圖示庫的檔案副本，新的在前（`sha256`、`library`、`name`、`ownerId`、`why`：`deleted`、`replaced`、`expired` 或 `account`，`at`、`until`、`size`、`url`）；某一份副本的 zip（不快取，作為 `kept:download` 記入操作紀錄） |
| `GET /api/v1/admin/queue` | 管理員 | 等待管理員處理的全部內容：被檢舉的圖示庫、申訴、帳號、暱稱、頭像、評論、願望和回報 |
| `GET /api/v1/admin/reviews`、`POST /api/v1/admin/reviews/<id>` | 管理員 | 被檢舉或隱藏的評論 / `{"action": "remove\|show\|remove-reply\|show-reply", "rule": "…", "note": "…"}` |
| `POST /api/v1/admin/wishes/<id>` | 管理員 | `{"action": "done"}`：處理完被檢舉的願望；作者的許願池裡不再顯示它 |
| `POST /api/v1/admin/feedback/<id>` | 管理員 | `{"action": "done"}`：處理完被檢舉的回報；作者不再看到它 |
| `POST /api/v1/admin/decisions/<id>` | 管理員 | `{"action": "uphold\|overturn", "answer": "…"}`：答覆申訴（`uphold` 須寫 `answer`）或撤銷決定 |
| `GET` / `POST /api/v1/admin/admins` | 管理員 | 管理員名單 / `{"login": "…", "action": "invite\|revoke"}`：站長邀請管理員或撤銷任命 |

登入憑證放在請求標頭 `Authorization: Bearer <session>` 中。

目錄條目還帶有：`downloads`（下載總數，同一人一天只計一次，不計上傳者本人）、`previewKinds`（與 `previews` 一一對應：`cover`、`color` 或 `mono`，Monet 圖示是透明背景上的白色圖形，應依主題上色）、`ownerName`（上傳者設定的暱稱）、`ownerAvatar`（上傳者顯示的頭像網址，不顯示時為 `null`）、`github`（為 `false` 時是經營者新增的本地帳號，沒有對應的 GitHub 使用者）、`wishes`（圖示庫是否接受許願；沒有這一項的伺服器不支援許願）、`feedback`（是否接受回報，規則同上）。

### 4.1 網頁

同一個伺服器也為瀏覽器提供網頁，只載入本伺服器的樣式表、圖片和指令碼，依瀏覽器的語言（或語言頁面的選擇）顯示：

- `/`：目錄，`?q=` 搜尋（與應用程式相同的規則），`?sort=new|likes|downloads|rating|name` 排序，`?kind=mono|color` 只看 Monet 圖示或彩色圖示，`?n=` 顯示的數量（每次多 48 個，「顯示更多」）；
- `/authors`：作者清單，`?q=` 搜尋，`?sort=popular|likes|downloads|followers|libraries|new` 排序，`?n=` 同上；
- `/library/<id>`：圖示庫的圖片、資訊、下載按鈕和上傳者的贊助方式，`?icons=` 從該位置開始顯示圖示（每種一次 240 個，「顯示更多」）；
- `/user/<GitHub 使用者名稱>`：作者的頭像、暱稱、簡介、統計、聯絡方式、GitHub 帳號、贊助方式和公開的圖示庫；登入後可追蹤。
- `/sign-in?next=<本站頁面>`：用 GitHub 登入（先顯示同意頁面），然後回到該頁面；未登入時按讚、收藏和追蹤按鈕都會先登入。從本站、同一網站的其他頁面或應用程式開啟瀏覽器時直接開始；其他網站的圖片、框架或指令碼請求它會被拒絕（403，依瀏覽器的 `Sec-Fetch-Dest`），從其他網站的連結開啟時（`Sec-Fetch-Site: cross-site`）先顯示一個頁面，輕觸其中的按鈕才開始登入。
- `/me`：我的上傳，只有上傳相關的內容：上傳（選擇檔案或把 .zip 拖曳到頁面上）、新版本、公開範圍、GitHub 存放庫、刪除。
- `/account`：帳號（從右上角的頭像選單進入）：暱稱、簡介和聯絡方式（每行一個，https 連結或電子郵件地址）、作者頁面、`/me/export` 下載本人資料（與 `GET /api/v1/me/export` 相同）、登出、`/me/delete-account` 確認後刪除帳號（等待期間可在 `/account` 或 `/me` 取消）。
- `/saved`：收藏的圖示庫；追蹤的作者顯示在 `/authors` 最前面。圖示庫頁面列出同一上傳者的其他圖示庫。
- `/privacy`、`/rules`：隱私權政策和使用政策（依瀏覽器的語言顯示，`?lang=` 切換）；`/regions`：可用地區。
- `/admin`：管理頁面（見第 6 節）；`/language`：選擇網頁語言；`/favicon.svg`：網站圖示。

圖示庫頁面和作者頁面可以分享（有系統分享時用系統分享，否則複製連結）。不存在的頁面顯示「找不到這個頁面」（介面和檔案仍傳回 JSON 錯誤）。網頁上的修改都用表單送出，須帶有工作階段的表單權杖，並來自本站（`Origin`）。網頁登入的 Cookie 在 `publicUrl` 為 https 時名為 `__Host-ht_session`（Secure、`Path=/`、不帶 Domain，其他網站和子網域都不能設定或覆寫它），本機 http 測試時為 `ht_session`。登入過程中的 `ht_login` 同樣在 https 時名為 `__Host-ht_login`。登入後看到的網頁帶有 `Cache-Control: private, no-cache`（只留在本人的瀏覽器中）。圖示庫頁面和作者頁面帶有連結預覽資訊（`og:title`、`og:description`、`og:image`）。

錯誤代碼：`bad_link`、`bad_address`、`bad_image`、`too_many`、`signed_out`、`not_a_zip`、`unsafe_paths`、`no_info`、`no_name`、`no_license`、`no_icons`、`too_large`、`quota`、`rate_limited`、`duplicate`、`not_owner`、`own_library`、`not_found`、`not_admin`、`bad_request`、`expired`、`login_denied`、`login_github`、`login_mismatch`、`update_required`、`server_error`、`account_deleting`、`already_admin`、`already_appealed`、`appeal_closed`、`bad_contact`、`bad_origin`、`bad_token`、`not_pending`、`note_required`、`server_full`、`too_long`、`unknown_app`、`version_not_higher`；作者與存放庫：`bad_email`、`own_profile`、`repo_not_found`、`repo_not_yours`、`repo_private`、`repo_linked`、`no_release`、`no_library_asset`、`github_unavailable`；地區：`region_unsupported`（HTTP 451）；頭像：`avatar_locked`（HTTP 403）；下架：`taken_down`（HTTP 403：已下架的內容，或為被下架的圖示庫上傳新版本）；負載：`busy`（HTTP 503，同時的請求或下載過多，帶 `Retry-After`），`rate_limited` 也用於當天的下載位元組數用完（HTTP 429）。

## 5. 目錄格式

```json
{
  "format": 1,
  "name": "HomeTint Community",
  "privacy": "https://example.org/privacy",
  "libraries": [
    {
      "id": "28661a5c00f9",
      "name": "Sea Salt Icons",
      "author": "Tester",
      "description": "A set of blue icons.",
      "translations": { "zh-CN": { "name": "海盐图标" } },
      "license": "CC BY-NC 4.0",
      "homepage": "https://example.com/icons",
      "version": "1.0",
      "mono": 2,
      "color": 3,
      "size": 4843,
      "sha256": "5dfbf968…",
      "url": "https://example.org/files/5dfbf968….zip",
      "previews": ["https://example.org/files/5dfbf968…-0.png"],
      "owner": "github-login",
      "ownerAvatar": "https://example.org/files/avatar-0b7d….png",
      "updated": 1795782579277,
      "likes": 12,
      "support": [
        { "kind": "code", "label": "WeChat Pay", "value": "9c1e…", "url": "https://example.org/files/code-9c1e….png" },
        { "kind": "qr", "label": "Alipay", "value": "https://qr.alipay.com/…" },
        { "kind": "page", "label": "Ko-fi", "value": "https://ko-fi.com/github-login" }
      ]
    }
  ]
}
```

- 相容規則與圖示庫格式相同：只增加欄位，不認識的欄位一律忽略；`format` 更高時盡量讀取，並提示使用者更新 HomeTint。
- `support` 是上傳者的贊助方式（檢查規則與圖示包頁面的相同），`qr` 的 `value` 是 QR 碼中的文字，由應用程式繪製成 QR 碼。
- `id` 只含小寫字母、數字和連字號；`sha256` 為 64 位十六進位；`size` 不超過 256 MB；`url` 和 `previews` 必須是 https 或來源本身的網址。不合格的條目會被略過。

## 6. 部署伺服器

### 6.1 建構和執行

```
gradlew :server:serverJar
java -jar server/build/libs/hometint-community.jar --config community.properties
```

執行需要 Java 21（與 `server/Dockerfile` 相同），沒有其他相依項目。所有設定項目見 `server/community.example.properties`。

### 6.2 GitHub 登入

1. 在 GitHub 的 Settings → Developer settings → OAuth Apps 中建立一個 OAuth App。
2. Authorization callback URL 填 `<publicUrl>login/callback`，例如 `https://icons.example.org/login/callback`。
3. 把 Client ID 寫入設定檔的 `githubClientId`；Client secret 透過環境變數 `HOMETINT_GITHUB_SECRET` 提供，不要寫進檔案。

伺服器只請求公開資訊（不申請任何權限範圍），只讀取使用者名稱、使用者編號和帳號註冊時間，然後立即撤銷權杖。GitHub 頭像另依使用者編號從 `avatars.githubusercontent.com` 取得，不使用權杖。

### 6.3 經營者指令

在伺服器停止時直接修改資料目錄：

```
java -jar hometint-community.jar --config community.properties add <zip> <使用者名稱> <使用者編號> [--private] [--replace <id>]
java -jar hometint-community.jar --config community.properties profile <使用者編號> <使用者名稱> [--name 暱稱] [--page 名稱=https://…] [--address 名稱=位址] [--code 名稱=圖片.png] [--qr 名稱=文字]
```

`add` 以指定帳號發布一個圖示庫（與上傳相同的檢查），加 `--replace` 時作為該帳號這個圖示庫的新版本；`profile` 設定該帳號的暱稱和贊助方式。使用者編號為負數時是本地帳號，不對應任何 GitHub 使用者（例如測試用的圖示庫）；使用者名稱最好含有 `--`，GitHub 不允許這樣的使用者名稱，不會與真實使用者重名。

### 6.4 HTTPS

伺服器本身只監聽 HTTP（預設 127.0.0.1:8787），由反向代理提供 HTTPS。Caddy 的設定範例見 [SELF_HOSTING.zh-Hant.md](SELF_HOSTING.zh-Hant.md#反向代理caddy-範例)。

### 6.5 管理

- 管理員：在設定檔的 `admins` 中填寫 GitHub **使用者編號**（以逗號分隔；使用者名稱可以轉手，編號不會。使用者名稱只在 `mockGithub` 開發模式下有效）。
- 管理頁面：管理員在網頁上登入後開啟 `/admin`。頁面列出待審核的圖示庫（被檢舉隱藏或被管理員隱藏、尚未決定）、有檢舉但未隱藏的圖示庫、待處理的申訴、被檢舉的暱稱、多次違規的帳號，以及最近一個月作出的決定（可撤銷）。每個圖示庫都附有下載連結、檢舉內容和對上傳者不利的情況。
- 處理方式（[RULES.zh-Hant.md](RULES.zh-Hant.md) 即《使用政策》是對使用者的承諾）：
  - 檢舉和自動程式只會暫時隱藏；下架圖示庫、移除暱稱、停權帳號都由管理員在 `/admin` 上確認，並選擇違反的類別。選「其他」時必須寫說明。
  - 審核只隱藏，不刪除使用者的資料：被下架的圖示庫（檔案、按讚和收藏）、被移除的資料文字（暱稱、簡介、聯絡方式和贊助方式）和頭像都為本人保留，在決定有效期間不顯示；決定被撤銷、重新允許顯示頭像或解除停權後照原樣顯示。使用者寫了新的資料文字，新的會顯示。資料只在使用者自己刪除或帳號刪除到期時刪除。管理員和經營者都沒有刪除別人圖示庫的途徑：API 和網頁上的「刪除」對別人的圖示庫都是下架，管理員刪除自己的圖示庫則照常刪除。
  - 被下架的圖示庫不能上傳新版本（403 `taken_down`），決定始終對應被下架時的內容。
  - 每項決定使用者可以在 30 天內申訴一次；維持決定時必須寫答覆，答覆即最終決定。管理員發現處理有誤，可以隨時在「已作出的決定」中撤銷。
  - 被下架的內容在決定有效期間不能再次上傳（403 `taken_down`，並記為「重新上傳已下架內容」）：依檔案雜湊值，也依圖示指紋（所有 Monet 和彩色圖示的路徑、CRC-32 和大小），所以改了資訊檔案、壓縮檔註解、外層資料夾、檔案順序或其他檔案的同一套圖示也認得出來。被檢舉隱藏後由上傳者自行刪除的內容（同樣依雜湊值和指紋），無論誰再次上傳都會直接進入待審核。
  - 上傳者有圖示庫正在等待審核（被隱藏且未決定）、近期有圖示庫被下架、或近期刪除過被隱藏的圖示庫時，其上傳（新圖示庫和新版本）一律先隱藏，等管理員查看；「近期」的天數是審核參數之一（6.5.3）。
  - 管理員認為沒有問題而恢復的圖示庫、資料文字或頭像，此前檢舉它的使用者再次檢舉同一內容時仍會記錄給管理員，但不再計入隱藏所需的人數；內容改變（新版本、改寫的資料、更換的頭像）後重新計算。
  - 「多次違規的帳號」依綜合情況排序：被下架的圖示庫、被移除的暱稱、待處理檢舉的人數、重新上傳已下架內容、上傳不安全檔案、達到上傳上限、經資料中心網路登入（權重最低）。這些只給管理員看，判定標準不對使用者公開；是否停權由管理員決定。
- 應用程式中管理員只能隱藏圖示庫（可撤銷）；下架要到 `/admin` 上進行，這樣上傳者才能看到原因並申訴。
- 命令列（寫入類指令須先停止伺服器，否則會被拒絕）：`list`、`reports`、`hide <id>`、`show <id>`（同時撤銷該圖示庫的下架決定）、`takedown <id> <rule> [note]`（下架，與管理員下架相同：記錄為決定，上傳者會看到通知並可以申訴，用 `show` 撤銷；`rule` 為 `copyright`、`inappropriate`、`broken` 或 `other`，`other` 須寫說明，說明可以是多個詞）。沒有刪除指令，`delete` 會被拒絕並提示改用 `takedown`。`hide`、`show` 和 `takedown` 都記入管理頁面的操作紀錄，執行者編號為 `0`（經營者）。
- 備份：所有資料都在 `dataDir` 中（`state.json`、它的上一份 `state.json.bak`、當天下載合計 `traffic.json` 和 `files/`），直接複製即可。`state.json` 損毀時伺服器會讀取 `state.json.bak`；兩份都讀不出時拒絕啟動，不會從空資料開始。

### 6.5.1 公告

在 `dataDir` 中放一個 `notice.json`，應用程式的社群頁面和網頁首頁就會顯示公告，到期自動消失：

```json
{ "until": "2026-12-31", "text": { "zh-CN": "……", "zh-Hant": "……", "en": "…", "ja": "…" } }
```

語言鍵依以下順序比對：完整語言標籤（如 `zh-TW`）、中文依文字系統（`zh-Hant` 用於 zh-TW、zh-HK、zh-MO，其餘用 `zh-CN`）、語言（如 `ja`）、`en`、任意一種。

### 6.5.2 資料中心網路清單（選用）

在 `dataDir` 中放一個 `networks.txt`（每行一個 IPv4 位址範圍，如 `203.0.113.0/24`，`#` 開頭為註解），伺服器就會把來自這些位址範圍的請求視為「機房或代理網路」：

- 未登入下載的每日限額降為五分之一；
- 經這類網路登入的工作階段，上傳限額減半，其檢舉不會單獨觸發隱藏（仍會進入管理頁面）；
- 在「多次違規的帳號」中作為權重最低的一項參考。

伺服器只在記憶體中用 IP 位址進行這項判斷，保存下來的只有工作階段上的「是/否」標記（[PRIVACY.zh-Hant.md](PRIVACY.zh-Hant.md) 第三條）。沒有這個檔案時不做任何區分。清單需要經營者自行維護和定期更新；很多正常使用者使用代理，所以它不能作為停權依據。

### 6.5.3 審核參數（私有）

審核時各項因素的權重、進入管理頁面的分數、未登入下載限額、資料中心網路的折算比例、管理員登入的有效時長、新上傳先隱藏的天數等數字，程式碼中只有預留位置的預設值。正式伺服器在存放庫之外放一個檔案（例如 `/etc/hometint/moderation.properties`，權限與 `community.properties` 相同），並在設定中寫 `moderationFile=` 指向它；鍵名見 `server/src/main/kotlin/moe/shiomi/hometint/server/Moderation.kt`。《使用政策》承諾這些數字不公開：不要把這個檔案提交到任何存放庫，也不要在文件或截圖中寫出其中的值。

### 6.5.4 地區限制（選用）

需要在某些國家或地區停止提供服務時：

1. 在 `dataDir` 中放一個 `geoip.csv`：每行 `起始位址,結束位址,國家代碼`（IPv4 和 IPv6 均可，例如 DB-IP 免費的「IP to Country Lite」CSV，CC BY 4.0，須註明來源；伺服器在拒絕存取的頁面上寫有「IP Geolocation by DB-IP」）。檔案更新後一分鐘內自動重新讀取。
2. 在設定中寫 `blockedCountries=XX,YY`（ISO 3166-1 兩位代碼），重新啟動伺服器。
   也可以寫 `allowedCountries=XX,YY`，只在這些國家或地區提供服務（`blockedCountries` 中的仍被排除）。

來自這些地區的存取只能開啟 `/privacy`、`/rules`、`/regions`（「可用地區」頁面）、`/language` 和 `GET /api/v1/info`（其中 `available` 為 `false`，應用程式據此提示），以及登入和登出，查看、匯出和刪除自己的資料（包括刪除圖示庫、評價、頭像和帳號），在網頁上更正作者資料，解除與 GitHub 存放庫的連結，提出申訴；其他介面傳回 451 `region_unsupported`，網頁顯示「社群在你所在的國家或地區無法使用」。IP 位址只在記憶體中查詢，查詢結果不儲存。沒有 `geoip.csv`、或位址不在表中時不攔截任何人。`server-setup/update-geoip.sh` 可以下載並替換這個檔案（需要時由經營者手動執行或加入排程工作）。

### 6.5.5 從 GitHub 存放庫發布

作者可以把圖示庫放在自己的 GitHub 公開存放庫中，由伺服器從最新發行版取得：

- 發行版須附帶圖示庫 `.zip`；有多個 `.zip` 時，圖示庫檔案以 `.hometint.zip` 結尾。草稿和預發行版不算。
- 只接受存放庫擁有者本人（依 GitHub 使用者編號）的公開存放庫，組織名下的存放庫不行；一個存放庫只能連結一個圖示庫。
- 伺服器以 OAuth 應用程式的身分（client id 和 secret，不使用任何使用者的權杖）請求 `api.github.com`，下載時只跟隨到 GitHub 的檔案網域（`objects.githubusercontent.com`、`release-assets.githubusercontent.com`、`github-releases.githubusercontent.com`），只用 HTTPS，大小不超過 `maxZipMB`，並設有逾時。取得的檔案與上傳經過同樣的檢查，計入每日上傳次數和空間限額，新版本號須更高。
- 約每 6 小時檢查一次，用 `ETag` 詢問，未變化的發行版不計入 GitHub 的請求限額。存放庫改為私人、轉移給他人或刪除後停止取得；圖示庫被下架、帳號被停權或正在刪除時不取得。最近一次失敗的原因儲存在連結上，只有作者本人能看到。

### 6.6 隱私合規清單

上線前逐項確認（[PRIVACY.zh-Hant.md](PRIVACY.zh-Hant.md) 是對使用者的承諾）：

- 在設定中填寫 `operator`、`contact` 和 `location`（資料存放國家的兩位代碼，如 `JP`）。它們出現在 `/privacy` 頁面、首次登入前的同意對話框（應用程式，經由 `GET /api/v1/info`）和同意頁面（網頁）上。
- 可在設定中用 `apps` 限定允許發起登入的應用程式套件名稱（以逗號分隔）。
- 資料實際存放的地點與 PRIVACY.zh-Hant.md 第七條一致（官方伺服器：StarryDNS 日本大阪，檔案直接由伺服器提供，不經過 CDN）。不一致時先修改文件。
- 反向代理不保存存取紀錄（Caddy 預設不寫存取紀錄，不要為社群網站加上 `log` 指令）。官方伺服器上 shiomi.moe 網站的 `log` 只把去掉位址、請求標頭和查詢參數的網頁請求交給本機計數程式，只記每天的總數，不寫紀錄檔（PRIVACY.zh-Hant.md 第三條，設定項目 `siteVisitsFile`）。
- `dataDir` 的備份最多保留 30 天。
- 收到匯出、刪除或更正請求時，在 15 天內處理。帳號刪除可以直接用 `DELETE /api/v1/me` 的流程（需要使用者登入），也可以在伺服器停止時手動編輯 `state.json`。

### 6.7 本機測試

把 `mockGithub=true` 寫入設定，伺服器會在 `/mock/github` 提供一個模擬的 GitHub 登入頁面（只允許在本機使用）。建構測試版時加上 `-Phometint.communityServer=http://127.0.0.1:8787/`，再用 `adb reverse tcp:8787 tcp:8787` 把連接埠轉送到手機或模擬器。

## 7. 合規提示

- 使用者上傳的內容由上傳者負責，但經營者需要處理侵權投訴。收到投訴時，可以用 `hide` 先隱藏，查證後用 `takedown <id> copyright <說明>` 下架；上傳者申訴成立或發現有誤時，用 `show` 恢復。
- 伺服器部署在中國大陸時，網域需要 ICP 備案；提供使用者上傳內容的平台還可能有實名認證和內容審核等義務，請在部署前自行確認。
- 建議在伺服器首頁或專案說明中寫明社群規則：只上傳自己有權分享的圖示，必須註明授權條款，以及侵權投訴的聯絡方式。

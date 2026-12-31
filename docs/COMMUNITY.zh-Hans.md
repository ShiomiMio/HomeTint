# 社区图标库与社区服务器

[English](COMMUNITY.md) · **简体中文** · [繁體中文](COMMUNITY.zh-Hant.md) · [日本語](COMMUNITY.ja.md)

## 1. 联网与开关

社区图标库默认开启，可以在“设置 › 社区图标库”中关闭。

- 关闭后不显示社区入口，也不会连接社区服务器检查更新；从社区安装的图标库照常使用。
- 社区之外，应用在打开“关于”页时从 GitHub 读取贡献者列表及其头像（每周最多一次），并向 GitHub 查询应用自己是否有新版本：打开应用时（每天最多一次，可在设置中关闭）和手动检查时。更新日志来自 shiomi.moe，只有选择安装时才从 GitHub 下载新版本。见 [隐私政策](PRIVACY.zh-Hans.md)。
- Android 10 起，申请了权限的应用在隐藏桌面入口后，系统会在桌面补一个“应用信息”图标，除非系统设置 `show_hidden_icon_apps_enabled` 为 0（LSPosed 管理器中有对应开关）。
- 构建：`gradlew distApk` 生成 `dist/HomeTint-v<版本>.apk`。默认连接的服务器由 `gradle.properties` 中的 `hometint.communityServer` 决定；留空时，用户需要自行添加来源。

## 2. 用户如何使用

在“图标库”页点按“+”→“社区图标库”。

- **来源**：社区服务器的地址。可以添加多个来源（只限 `https://`）并在其间切换。
- **浏览和下载**：点按图标库 →“下载”。下载完成后，文件的大小和 SHA-256 会与目录核对，然后进入导入预览，确认后安装。
- **登录**：上传、删除和举报需要用 GitHub 账号登录。应用会打开浏览器，你在 GitHub 页面上确认后，浏览器把你带回应用完成登录。
- **上传**：在“图标库”页点按图标库 →“上传到社区”。必须填写许可协议，上传后立即公开。再次上传同一个图标库会更新社区中的版本。
- **举报和删除**：可以举报别人的图标库（侵犯版权、不当内容、无法使用、其他），也可以删除自己上传的图标库。被足够多的不同用户举报后，图标库会先隐藏，等待管理员处理。
- **点赞和收藏**：登录后可以给别人的图标库点赞（只公开总数，不能给自己点），也可以收藏（只有自己看得到）。目录可以按最新、赞数、下载量、评价或名称排序，也可以只看收藏。
- **许愿池**：登录后可以在别人图标库的页面，或社区里的“许愿池”，许愿让图标库加入某个应用的图标。可以输入应用名，也可以选择已安装的应用。图标库已有这个应用时会提示，仍可继续许愿。愿望只有自己看得到；作者只能看到哪些应用被许愿、各有多少人，看不到是谁。新版本加入了被许愿的应用时，系统会询问作者愿望是否实现，只有作者确认后状态才会改变。作者也可以把愿望标记为计划中、已实现或暂无计划，删除或举报愿望，或让图标库不再接受许愿。标记为暂无计划时可以写明说明，许愿的人看得到，也可以举报。作者可以复制列表或导出为 CSV，也可以在网页上处理。
- **问题反馈**：登录后可以在别人图标库的页面或菜单里向作者反馈问题，可以选择与哪个应用的图标有关，也可以不选。作者能看到内容，看不到是谁写的；可以标记为已修复或不处理，删除或举报反馈，或让图标库不再接受反馈。“我的”页的“问题反馈”里可以查看自己反馈的处理情况。新版本更换了有待处理反馈的应用图标时，会请作者确认是否已修复。标记为不处理时可以写明说明，反馈的人看得到，也可以举报。作者也可以在网页上处理。
- **搜索**：顶部搜索栏按名称、简介（各语言）、作者、上传者和许可协议查找，名称命中的排在前面。搜索在设备上对已下载的目录进行，搜索内容不会发给服务器；只当作普通文字比较（不当作正则表达式或查询语句），最多看前 100 个字符、8 个词，忽略大小写、全半角和不可见字符。
- **打赏**：作者可以在账户中填写打赏方式（https 网页如爱发电、Ko-fi、GitHub Sponsors，区块链地址，或收款码），显示在他的图标库旁和作者页上。添加收款码图片时，应用先在手机上识别其中的标准二维码：识别到时只上传二维码中的文字（例如付款链接），不上传图片，应用和网页据此画出二维码；识别不到时上传图片。HomeTint 不经手任何款项。
- **头像**：图标库旁、作者页和作者列表显示用户的头像。默认是 GitHub 头像；也可以在账户中上传一张图片（应用先裁剪成正方形并缩小，不超过 1 MB），或不显示头像（显示名称的第一个字）。
- **隐私**：每个来源的隐私政策在其 `/privacy` 页面（内容见 [PRIVACY.zh-Hans.md](PRIVACY.zh-Hans.md)）。首次在某个来源登录前，应用会请用户阅读并同意。账户菜单中可以导出自己的数据，或删除账户：删除后立即隐藏、14 天后彻底删除，期间可以撤销，重新登录也会撤销。

## 3. 安全与隐私

### 应用

- 只连接 https 地址（唯一的例外是本机 127.0.0.1，供本地测试服务器使用）；登录凭证只发给来源本身，不会随重定向发往其他地址。
- 登录按 RFC 8252 和 PKCE（RFC 7636）进行：应用在本机生成一个随机校验串并加密保存，只把它的 SHA-256 发给服务器；浏览器在 GitHub 确认后带着一次性授权码回到应用（应用自己的链接方案，即包名），应用再用授权码和校验串换取登录凭证。校验串从不出现在网址里，授权码单独拿到也没有用。别人发来的登录链接即使在你的浏览器里确认，授权码也只会回到你自己的手机，而你的应用没有发起过这次登录，会拒绝它并提示。
- 登录页属于第一个打开它的浏览器（仅限本站的 Cookie：`publicUrl` 为 https 时名为 `__Host-ht_login`，Secure、`Path=/`、不带 Domain，其他网站和子域名都不能设置或覆盖它；本机 http 测试时为 `ht_login`），转给别的浏览器打开或在别的浏览器里完成回调都会被拒绝。服务器读取 GitHub 用户名、用户编号和账号注册时间后立即撤销整个授权（注册时间只用于判断账号是否已注册满 `seasonedDays` 天，不保存），GitHub 账号里不留 HomeTint 的授权记录，每次登录都会重新询问。
- 目录中的文字会被清理并限制长度，地址必须是 https 或来源本身。
- 下载的文件必须与目录中的大小和 SHA-256 一致，否则立即丢弃；随后与任何导入的图标库一样，经过全部格式和安全检查，所有图片都会被重新绘制。
- 应用从不接触 GitHub 密码或令牌。服务器给的会话凭证用 Android Keystore 中的密钥加密保存。
- 安装了社区图标库时，每天一次在后台（连接网络且电量不低时）获取这些图标库所在服务器的目录，以检查更新；开启“自动更新”的图标库，新版本会在后台下载并安装，仅使用不按流量计费的网络。使用按流量计费的网络时，下载超过 64 MB 的图标库前会先询问。除此之外，只在打开社区页面或主动上传时联网。不收集使用数据。获取目录的请求只带有 `HomeTint/<版本>` 标识，不含任何个人信息。

### 服务器

- 上传的压缩包使用与应用完全相同的代码（`:format` 模块）检查：越界路径直接拒收，同一名称出现两次（`\` 与 `/` 视为相同）也整个拒收（`unsafe_paths`：检查的和读取的可能不是同一个文件）；名称、大小和图片尺寸都受限制；别名为其他应用添加的图标合计不超过 40000 个（按任何手机上最多可能添加的数目计算，超出时 413 `too_large`）；必须有信息文件、名称、许可协议和至少一个图标。服务器不解码、不执行其中的任何内容，按原样保存。
- 限制：单个文件 25 MB、每人总空间 200 MB、每人每天 10 次上传，以及按客户端的请求频率限制（IPv4 按地址，IPv6 按 /64；网页登录 `/sign-in` 与应用登录分开计数）（均可配置）。别人已经公开（或曾公开、被隐藏）的压缩包不能再次上传（409 `duplicate`）；与别人“仅自己可见”的图标库完全相同的压缩包照常接受（拒绝会让上传者知道有人私下上传过它），两个图标库共用同一个文件，但同一内容最多只能有一个是公开的（另一个改为公开时返回 409 `duplicate`）。自己的图标库已经是这个压缩包时，再作为新上传只改变它的可见范围；作为另一个图标库的新版本（上传或从 GitHub 仓库取得）则返回 409 `duplicate`，两个图标库都不变。
- 下载：登录用户每人每天最多 `userDownloadMbPerDay`（默认 1024 MB）、500 个图标库；所有下载合计每天最多 `downloadGbPerDay`（默认 80 GB，按 3 TB/月的流量留出网页和图片的余量），其中未登录访客合计 `anonymousGbPerDay`。超出时返回 429 `rate_limited`（未登录访客只用完了未登录的限额时返回 401 `signed_out`，提示登录）。只计实际发出的字节：HEAD、被拒绝的请求和中断后没发出的部分都不计。全站合计数保存在 `dataDir/traffic.json`，重启不会清零；按地址和按人的计数只在内存中。
- 负载：同时处理 64 个请求、最多 256 个排队、最多 400 个连接，超出的连接立即关闭；每个客户端同时最多 8 个请求、3 个图标库下载（全站 24 个）；不带内容的图片请求（图标、预览图、头像、收款码）单独计算，同时最多 40 个（全站 48 个）。超出时立即返回 503 `busy`（带 `Retry-After: 10`），网页会重新请求被拒绝的图片，最多两次。请求头最多 32 KB；没有在时限内传完的请求（以最大文件按 32 KB/s 计算再加 2 分钟，至少 5 分钟；25 MB 时约 15 分钟）、读得太慢的回应（以最大文件按 16 KB/s 计算时限）会被断开；被拒绝的请求不再读取其内容，直接关闭连接。网页表单先检查登录再读取内容，内容按表单种类限 2–24 KB（申诉 24 KB，资料 16 KB，管理员操作 12 KB，举报 8 KB，其余 2 KB）。这些 JDK 参数可以用 `-D` 覆盖（`sun.net.httpserver.maxReqTime`、`maxRspTime`、`maxReqHeaderSize`、`drainAmount`、`jdk.httpserver.maxConnections`）。
- 上传时可以选择“仅自己可见”：不进目录，别人不能点赞、收藏或举报，设为仅自己可见的时间累计满 `privateDays`（默认 30）天后连同文件删除：改回公开时停止计时，再设为仅自己可见时接着计算（用完后返回 409 `private_used_up`），新版本沿用原来的计时。这类上传同样占用空间限额。
- 图标库文件被删除（上传者删除、随账号删除、“仅自己可见”期限届满或被新版本取代）后，服务器在 `kept/`（不在 `files/` 中，不对外提供）保留一份副本 30 天，供管理员处理举报、申诉和有权机关的要求；副本不占用空间限额（一个人的图标库与副本合计最多为限额的五倍，超过时 413 `quota`），期满自动删除（见 [PRIVACY.zh-Hans.md](PRIVACY.zh-Hans.md) 第八条）。
- 打赏方式最多 8 项，其中收款码图片最多 4 张（`qr` 只计入 8 项）。收款码图片只收 PNG，边长 64–1024 px：服务器读取尺寸后逐像素重新绘制成自己的 PNG，原文件中的其他数据（文字块、附加数据）一律丢弃；文件按 SHA-256 命名，应用下载后核对哈希。没有任何资料使用的图片一天后删除。`qr` 类型的打赏方式只保存二维码中的文字（最多 1024 个字符，一行，可含空格，不含其他空白和控制字符），没有图片，由应用和网页画成二维码。打赏方式与昵称、简介和联系方式一起受举报和审核：资料被举报隐藏、被管理员移除或账号被封禁期间，打赏方式一律不显示（收款码图片只有本人和管理员能打开，也不会被清理），隐藏结束、决定被撤销或解封后照原样显示。
- 头像：GitHub 头像由服务器按用户编号向 `avatars.githubusercontent.com` 请求（请求中只有这个编号，不使用任何令牌），在用户登录或登录状态下使用社区时取得并保存，每天最多一次。上传的头像只收 PNG，须为正方形，边长 64–512 px，不超过 1 MB，每人每天 10 次。所有头像都重新绘制成服务器自己的 288×288 PNG，原文件的任何部分都不保留（拍摄地点等元数据随之去除），按 SHA-256 命名为 `files/avatar-<sha256>.png`；没有任何资料使用的头像一天后删除。被足够多的不同用户以“头像不当”举报后先隐藏（隐藏和移除期间显示名称的第一个字），等待管理员处理；管理员可以移除头像，并禁止该用户显示头像，直到重新允许（此时上传返回 403 `avatar_locked`）。移除只是不再显示：用户上传的头像和所作的选择都保留（其文件只有本人和管理员能打开，不会被清理），重新允许后照原样显示；用户自己仍可删除它。
- 会话凭证只保存哈希值；每人最多保留最近的 10 个会话（再次登录时结束最早的一个），过期的会话定期清除。GitHub 令牌只用一次（读取用户名、用户编号和账号注册时间），用完立即撤销，服务器不保存。
- 网页设置了严格的内容安全策略，所有输出都经过转义；文件只按内容哈希命名提供，无法访问其他文件。文件内容虽不变，能否显示会变：目录中图标库的压缩包只缓存在下载者自己的浏览器里（`private, max-age=31536000, immutable`，共享缓存不保存，否则下架后仍会被分发，也会绕过每日下载限额），预览图、收款码和头像最多缓存一天（`public, max-age=86400`，下架或移除后一天内从缓存中消失；之后带着 `ETag` 再次请求时，只返回 304，不重新发送），只有部分人能打开的文件不缓存（`private, no-store`），其他压缩包也不缓存。网页的样式表和脚本在网页给出的地址（`?v=` 对应其内容）下缓存一年，在其他地址下缓存一小时。
- 服务器不记录访问者的 IP 地址（频率限制只保存在内存中；`traffic.json` 只有全站当天的下载字节合计）。
- 文件先写入磁盘（fsync）再移入 `files/`，状态文件同样；停机中途留下的临时文件（`upload*.zip`、`repo*.zip`、`add*.zip`、`*.tmp` 等服务器自己的临时文件名，超过一小时的）在启动时清理。点赞、收藏、关注和下载计数最多延迟 2 秒、合并写入 `state.json`，停止服务器时立即写入。
- 点赞只保存用户编号，只公开总数；收藏和导出的数据只有本人能取得。删除账户到期后，库、文件、赞、收藏和资料全部删除，举报保留但去掉账户名（见 [PRIVACY.zh-Hans.md](PRIVACY.zh-Hans.md) 第八条）。
- 愿望保存用户编号、输入的应用名（最多 60 个字符，一行）、选择已安装应用时的包名、时间和作者的答复。作者看到的是每个应用一行，只有人数和日期（精确到天），行编号不透露任何人的信息。同一个人对同一应用只能有一个未实现的愿望，在一个图标库最多 20 个未实现的愿望，每天最多许愿 20 次。未答复的愿望保留到撤回、图标库被删除或账号被删除为止；已答复的在答复一年后删除。撤回的愿望 10 分钟内可以恢复（只存在内存中）；撤回前已被举报的，保留到管理员查看为止，最多 30 天。作者拒绝愿望或反馈时填写的说明与答复一起保存（最多 200 个字符，一行）。
- 反馈保存用户编号、内容（最多 1000 个字符）、所选应用的名称和包名、当时的图标库版本、时间和作者的处理结果。作者看不到是谁写的，日期只精确到天。同一个人在一个图标库最多 10 条待处理的反馈，每天最多 20 条。待处理的反馈保留到撤回、图标库被删除或账号被删除为止；其余规则与愿望相同。

## 4. 服务器接口（v1）

所有接口返回 JSON。出错时返回 `{"error": "<代码>"}`。

| 方法和路径 | 登录 | 说明 |
|---|---|---|
| `GET /api/v1/catalog` | 否 | 目录（见第 5 节），支持 `ETag` / `If-None-Match`。应用最多读取 4 MB：达到 3.75 MB 后不能再公开更多图标库，会使目录接近 4 MB 的新版本也会被拒绝（507 `server_full`） |
| `GET /api/v1/apps` | 否 | 目录中每个图标库包含的应用，按图标库文件列出：`packages` 是包名列表，`libraries` 以文件的 SHA-256 为键，值是在该列表中的位置。应用在设备上与已安装的应用比对；支持 `ETag`。同样不超过 4 MB：放不下时，列表最长的图标库不列出 |
| `GET /api/v1/info` | 否 | 登录前显示的服务器信息：`name`、`operator`、`contact`、`location`、`privacy` 和 `rules`（政策页面的地址）、`policies`（政策版本）、`available`（所在地区是否可用） |
| `GET /files/<sha256>.zip`、`/files/<sha256>-<n>.png`、`/files/code-<sha256>.png`、`/files/avatar-<sha256>.png` | 否 | 图标库、预览图、收款码图片和头像；图标库永久缓存，图片缓存一天；仅自己可见的图标库和审核期间不显示的收款码、头像只给本人和管理员（`private, no-store`）；下载限额见第 3 节 |
| `POST /api/v1/login` | 否 | 开始登录，请求体 `{"challenge": base64url(SHA-256(校验串)), "app": 应用的链接方案}`：返回 `request`、`url`（在浏览器中打开）、`interval`、`expires`；缺少 `challenge` 或 `app`（或格式不对）时返回 `update_required` |
| `POST /api/v1/login/<request>` | 否 | 查询进度：202 `{"pending": true}`，GitHub 已确认时加上 `"confirmed": true`；从不返回登录凭证 |
| `POST /api/v1/login/<request>/redeem` | 否 | 浏览器带回的 `code` 和开始时的 `verifier`：都对才返回 `session`、`login`、`expires`（只返回一次，错 5 次作废） |
| `POST /api/v1/logout` | 是 | 注销当前会话 |
| `GET /api/v1/me` | 是 | 自己的图标库（含已隐藏和仅自己可见的，带 `private`、`expires`）、已用空间、限额、`liked`、`favorites`、`support`、`deleteAt`、`deleteDays`、`privateDays`；头像：`avatar`（显示的头像地址，不显示时为 `null`）、`avatarChoice`（`github`、`custom` 或 `none`）、`githubAvatar` 和 `customAvatar`（GitHub 头像和上传的头像的地址，没有时为 `null`）、`avatarLocked`（被管理员禁止显示头像） |
| `PUT /api/v1/me/profile` | 是 | 每个键只在发送时修改：`{"name": "…"}` 设置显示的昵称（最多 40 个字符，空：显示 GitHub 用户名）；`{"bio": "…"}` 个人简介（最多 300 个字符、6 行）；`{"contacts": [{"kind": "telegram\|x\|wechat\|qq\|coolapk\|email\|link\|text", "label": "…", "value": "…"}]}` 联系方式（最多 8 个；`coolapk` 为用户编号，`link` 须为 https，`email` 为普通 ASCII 地址），都公开显示在作者页上；`{"avatar": "github\|custom\|none"}` 选择显示的头像：GitHub 头像、上传的头像或不显示；`{"support": [{"kind": "code\|qr\|address\|page", "label": "…", "value": "…"}]}` 按顺序设置打赏方式（空列表删除全部）；`code` 的 `value` 是 `/me/codes` 返回的编号，`qr` 的 `value` 是二维码中的文字（最多 1024 个字符，一行，可含空格，不含其他空白和控制字符）。 |
| `POST /api/v1/me/codes` | 是 | 上传一张收款码（请求体为 PNG）；返回 `id`（重新绘制后的 SHA-256）和 `url` |
| `POST /api/v1/me/avatar` | 是 | 上传头像（请求体为 PNG，正方形，边长 64–512 px，不超过 1 MB，每天 10 次）；被管理员禁止显示头像时返回 403 `avatar_locked` |
| `DELETE /api/v1/me/avatar` | 是 | 删除上传的头像 |
| `GET /api/v1/me/export` | 是 | 导出服务器保存的本人全部数据（JSON，不含任何凭证） |
| `DELETE /api/v1/me` | 是 | 删除账户：立即隐藏、其他会话失效，`deleteAfterDays` 天后彻底删除；返回 `deleteAt` |
| `POST /api/v1/me/restore` | 是 | 撤销删除（重新登录也会撤销） |
| `PUT` / `DELETE /api/v1/libraries/<id>/like` | 是 | 点赞 / 取消；返回 `likes`（不能给自己的图标库点赞） |
| `PUT` / `DELETE /api/v1/libraries/<id>/favorite` | 是 | 收藏 / 取消 |
| `GET /privacy` | 否 | 隐私政策（填入本服务器的运营者和联系方式） |
| `POST /api/v1/libraries[?replace=<id>][&private=0\|1]` | 是 | 上传（请求体为 zip）；`replace` 更新自己的图标库（被下架的图标库不能更新：403 `taken_down`）；`private=1` 仅自己可见，`private=0` 公开；不带时，新图标库公开，新版本沿用图标库现在的可见范围 |
| `PUT /api/v1/libraries/<id>/visibility` | 是 | `{"private": true\|false}` 改变自己图标库的可见范围；返回 `library` |
| `DELETE /api/v1/libraries/<id>` | 是 | 删除自己的图标库。管理员对别人的图标库这样做不会删除，而是下架，与下面的 `ban` 相同：请求体 `{"rule": "…", "note": "…"}`，缺少 `rule` 时返回 400 |
| `POST /api/v1/libraries/<id>/report` | 是 | 举报：`{"reason": "copyright\|inappropriate\|broken\|other", "note": "…"}` |
| `POST /api/v1/users/<login>/report` | 是 | 举报作者：`{"reason": "inappropriate\|other\|avatar", "note": "…"}`；`avatar` 是“头像不当”，其余针对昵称、简介和联系方式（`other` 须写 `note`）。只能举报目录中有公开图标库的作者，且只针对别人现在能看到的内容；否则一律 404 `not_found`（不透露某人是否登录过） |
| `GET /api/v1/authors[?q=&sort=&offset=&limit=]` | 否 | 有公开图标库的作者：`login`、`name`、`libraries`、`likes`、`downloads`（总数）、`week`（近 7 天下载）、`followers`、`updated`、`cover`、`avatar`（显示的头像地址，不显示时为 `null`）；`sort=popular\|likes\|downloads\|followers\|libraries\|new`，每次最多 100 位，`total` 为总数 |
| `GET /api/v1/authors/<login>` | 否 | 一位作者：上述各项，加上 `bio`、`contacts`、`support`、`joined`、`entries`（其公开图标库）、`reportable`；登录时 `following` 表示是否已关注 |
| `PUT` / `DELETE /api/v1/authors/<login>/follow` | 是 | 关注 / 取消关注；返回 `followers`。关注的人只出现在本人的 `/me`（`following`）和导出数据中 |
| `GET /api/v1/me/repos` | 是 | 本人名下的公开 GitHub 仓库（最近推送的在前，最多 100 个），供选择连接；已连接的带 `library` |
| `POST /api/v1/repos` | 是 | `{"repo": "owner/name", "private": false}`：从本人的公开 GitHub 仓库最新发行版发布一个新图标库，之后自动更新（见 6.5.5） |
| `PUT` / `DELETE /api/v1/libraries/<id>/repo` | 是 | `{"repo": "owner/name"}` 把自己的图标库连接到仓库（立即取一次最新发行版）/ 断开 |
| `POST /api/v1/libraries/<id>/repo/sync` | 是 | 立即检查新发行版；返回 `library` 和 `updated` |
| `GET /api/v1/libraries/<id>` | 否 | 一个图标库，内容与目录中的相同（见第 5 节）；未公开的只给上传者和管理员 |
| `GET /api/v1/libraries/<id>/reviews?filter=up\|down&offset=` | 否 | 有文字的评论，新的在前：`ratings`、`total`、`counts`、`reviews`、自己的评论（`mine`），以及能否撰写 |
| `PUT` / `DELETE /api/v1/libraries/<id>/review` | 是 | `{"up": true, "text": "…", "anonymous": false}` 评价图标库，文字可省略（最多 500 个字符、10 行），再次发送则修改 / 删除自己的评论 |
| `POST /api/v1/reviews/<id>/report` | 是 | 举报评论，带 `"part": "reply"` 时举报它的回复：`{"reason": "spam\|inappropriate\|other", "note": "…"}`（`other` 须写 `note`） |
| `PUT` / `DELETE /api/v1/reviews/<id>/reply` | 是 | `{"text": "…"}` 回复自己图标库的评论（只有一条回复，可以修改）/ 删除回复 |
| `GET /api/v1/me/reviews?offset=`、`POST /api/v1/me/reviews/seen` | 是 | 自己图标库收到的评论，标出新的 / 全部标为已读 |
| `GET /api/v1/me/written`、`POST /api/v1/me/replies/seen` | 是 | 自己写的评论，标出新的回复 / 全部标为已读 |
| `GET /api/v1/me/wishes`、`POST /api/v1/me/wishes/seen` | 是 | 自己的愿望，新的在前（`id`、`library`、`libraryName`、`name`、`package`、`status`：`waiting`、`planned`、`granted`、`declined` 或 `removed`、`version` 和日期），标出上次查看后实现的 / 标为已看 |
| `DELETE` / `PUT /api/v1/me/wishes/<id>` | 是 | 撤回愿望 / 恢复 10 分钟内撤回的愿望 |
| `POST /api/v1/libraries/<id>/wishes/check` | 是 | `{"name": "…", "package": "…"}`（`package` 可省略），许愿前查询：图标库里这个应用的图标（`has`，按名称匹配到的 `exact` 为 `false`；常用应用可按多种语言的名称识别）、自己未实现的同一愿望（`mine`）、作者是否已表示暂无计划（`declined`），以及有这个应用的其他公开图标库（`others`，只列几个） |
| `POST /api/v1/libraries/<id>/wishes` | 是 | 请求内容同上：许愿（201）。错误：403 `own_library`、403 `wishes_off`、409 `already_wished`、409 `too_many_wishes`、429 `rate_limited` |
| `GET` / `PUT /api/v1/libraries/<id>/wishes` | 是 | 图标库作者用：统计（`open`、`granted`、`recent`、`apps`、`new`、`confirm`）和每个应用一行的愿望及人数，`maybe` 是可能实现了它的版本 / `{"on": false}` 不再接受许愿 |
| `POST /api/v1/libraries/<id>/wishes/answer` | 是 | 作者用：`{"changes": [{"app": "<行编号>", "action": "grant\|plan\|decline\|reopen\|delete\|keep"}]}`（`keep`：这个版本没有实现，不再就它询问）；`decline` 可附带 `"reason"`（超过 200 个字符返回 400 `too_long`），返回 `undo`；`{"undo": "…"}` 撤销该次操作 |
| `POST /api/v1/libraries/<id>/wishes/report` | 是 | 作者用：举报愿望的文字：`{"app": "<行编号>", "reason": "spam\|inappropriate\|other", "note": "…"}` |
| `GET /api/v1/me/pools`、`POST /api/v1/me/pools/seen` | 是 | 自己的图标库及其愿望统计 / 把收到的愿望标为已看 |
| `GET /api/v1/me/feedback`、`POST /api/v1/me/feedback/seen` | 是 | 自己的反馈，新的在前（`id`、`library`、`libraryName`、`text`、`name`、`package`、`status`：`open`、`fixed`、`declined` 或 `removed`、修复它的 `version` 和日期），标出上次查看后修复的 / 标为已看 |
| `DELETE` / `PUT /api/v1/me/feedback/<id>` | 是 | 撤回反馈 / 恢复 10 分钟内撤回的反馈 |
| `POST /api/v1/me/wishes/<id>/report`、`POST /api/v1/me/feedback/<id>/report` | 是 | `{"reason": "inappropriate\|other", "note": "…"}`：举报作者拒绝自己愿望或反馈时填写的说明（`other` 需要 `note`） |
| `POST /api/v1/libraries/<id>/feedback` | 是 | `{"text": "…", "package": "…", "name": "…"}`：向图标库作者反馈问题（201）。`package` 和 `name` 表示与哪个应用的图标有关，可省略。错误：400 `too_long`、403 `own_library`、403 `feedback_off`、409 `too_much_feedback`、429 `rate_limited` |
| `GET` / `PUT /api/v1/libraries/<id>/feedback` | 是 | 图标库作者用：收到的反馈（`id`、`text`、`name`、`package`、`day`、`libraryVersion`、`status`、`version`，以及图标库里这个应用的 `icons`）和统计（`open`、`new`、`fixed`、`confirm`）；`maybe` 给出可能已修复它的版本 / `{"on": false}` 不再接受反馈 |
| `POST /api/v1/libraries/<id>/feedback/answer` | 是 | 作者用：`{"id": "…", "action": "fix\|decline\|reopen\|delete\|keep\|undo", "reason": "…"}`，多条时用 `"ids"`（`keep`：这个版本没有修复，不再就它询问；`undo`：撤销对它的上一次操作；`reason` 可在 `decline` 时附带） |
| `POST /api/v1/libraries/<id>/feedback/report` | 是 | 作者用：举报反馈：`{"id": "…", "reason": "spam\|inappropriate\|other", "note": "…"}` |
| `GET /api/v1/me/inboxes`、`POST /api/v1/me/inboxes/seen` | 是 | 自己的图标库及其反馈统计 / 把收到的反馈标为已看 |
| `GET /api/v1/me/stats` | 是 | 自己图标库最近 30 天每天的下载、点赞和新增关注，以及总数和评价 |
| `POST /api/v1/decisions/<id>/appeal` | 是 | `{"text": "…"}` 对关于自己的决定提出申诉：30 天内，只能一次（最多 2000 个字符） |
| `POST /api/v1/me/admin` | 是 | `{"action": "accept\|decline\|resign"}`：答复站长的管理员邀请，或辞去管理员 |
| `GET /api/v1/admin/reports` | 管理员 | 举报列表 |
| `POST /api/v1/admin/libraries/<id>` | 管理员 | `{"action": "hide\|show\|ban", "rule": "…", "note": "…"}`：暂时隐藏 / 恢复（同时撤销下架决定）/ 下架。`ban` 须写 `rule`（`copyright\|inappropriate\|broken\|other`，`other` 须写 `note`），形成上传者可以申诉的决定（已下架时返回 409 `already_banned`）。`delete` 视同 `ban`，不会删除图标库 |
| `POST /api/v1/admin/users/<用户编号>` | 管理员 | `{"action": "ban\|unban\|sign-out\|remove-name\|show-name\|remove-avatar\|show-avatar\|allow-avatar", "rule": "…", "note": "…"}`：封禁账号（不需要有人举报）/ 解除封禁（撤销封禁决定，`note` 作为答复；未封禁时返回 409 `not_banned`）/ 让其所有会话失效；移除资料文字 / 恢复被举报隐藏的资料；移除头像并禁止显示 / 恢复被举报隐藏的头像 / 重新允许显示头像。`rule`（违反的类别）和 `note` 用于 `ban` 和 `remove-name` |
| `GET /api/v1/admin/overview?days=30` | 管理员 | 数据概览（`days` 为 1–400）：`days` 日期列表（UTC）；`series` 每天一个数：`pages`（网页，不含自动程序）、`robots`、`catalog`（应用获取目录）、`downloads`（`downloadsApp`、`downloadsWeb`）、`counted`（计入图标库的下载）、`bytes`、`uploads`、`versions`、`signins`、`newAccounts`、`likes`、`keeps`、`follows`、`reports`、`appeals`；`pages` 按页面类别合计；`referrers` 来源网站；`appVersions` 应用版本；`totals`、`waiting`（待处理）、`server`（运行时间、内存、磁盘、当天流量）；`popular`（近 7 天下载最多）、`newest`、`authors`；配置了 `siteVisitsFile` 时还有 `site`（运营者自己的网站）：`series` 的 `pages`、`robots`，`sections` 按栏目，`referrers`，`updatedAt`（计数文件写入时间，毫秒）。只保存每天的总数，见隐私政策 |
| `GET /api/v1/admin/search?q=…` | 管理员 | 按用户编号（`123` 或 `#123`）、用户名、昵称找人，按 id 开头、名称（任一语言）、作者、上传者找图标库（含隐藏、私有、已下架的），各 50 条 |
| `GET /api/v1/admin/users/<用户编号>` | 管理员 | 用户档案：资料、全部图标库、决定（`banned` 为正在生效的封禁）、关于此人的举报（不含举报者）、此人发出的举报、风险因素、事件、会话数和最近登录、点赞 / 收藏 / 关注数、获赞和下载数 |
| `GET /api/v1/admin/libraries/<id>` | 管理员 | 图标库档案：`state`（`public\|hidden\|taken-down\|private\|owner-banned\|owner-leaving`）、举报（不含举报者）、决定、点赞 / 收藏 / 下载（总数、近 7 天、近 30 天）、关联的 GitHub 仓库、内容相同的其他图标库、上传者的风险因素 |
| `GET /api/v1/admin/audit?limit=50&offset=0&action=…&target=…&admin=…` | 管理员 | 审计日志，新的在前；`action` 按开头筛选（如 `user:ban`），`target` 按包含筛选；`next` 为下一页的 `offset` |
| `GET /api/v1/admin/kept`、`GET /api/v1/admin/kept/<sha256>.zip` | 管理员 | 已删除图标库的文件副本，新的在前（`sha256`、`library`、`name`、`ownerId`、`why`：`deleted`、`replaced`、`expired` 或 `account`，`at`、`until`、`size`、`url`）；某一份副本的 zip（不缓存，作为 `kept:download` 记入操作记录） |
| `GET /api/v1/admin/queue` | 管理员 | 等待管理员处理的全部内容：被举报的图标库、申诉、账号、昵称、头像、评论、愿望和反馈 |
| `GET /api/v1/admin/reviews`、`POST /api/v1/admin/reviews/<id>` | 管理员 | 被举报或隐藏的评论 / `{"action": "remove\|show\|remove-reply\|show-reply", "rule": "…", "note": "…"}` |
| `POST /api/v1/admin/wishes/<id>` | 管理员 | `{"action": "done"}`：处理完被举报的愿望；作者的许愿池里不再显示它 |
| `POST /api/v1/admin/feedback/<id>` | 管理员 | `{"action": "done"}`：处理完被举报的反馈；作者不再看到它 |
| `POST /api/v1/admin/decisions/<id>` | 管理员 | `{"action": "uphold\|overturn", "answer": "…"}`：答复申诉（`uphold` 须写 `answer`）或撤销决定 |
| `GET` / `POST /api/v1/admin/admins` | 管理员 | 管理员名单 / `{"login": "…", "action": "invite\|revoke"}`：站长邀请管理员或撤销任命 |

登录凭证放在请求头 `Authorization: Bearer <session>` 中。

目录条目还带有：`downloads`（下载总数，同一人一天只计一次，不计上传者本人）、`previewKinds`（与 `previews` 一一对应：`cover`、`color` 或 `mono`，莫奈图标是透明底上的白色图形，应按主题着色）、`ownerName`（上传者设置的昵称）、`ownerAvatar`（上传者显示的头像地址，不显示时为 `null`）、`github`（为 `false` 时是运营者添加的本地账户，没有对应的 GitHub 用户）、`wishes`（图标库是否接受许愿；没有这一项的服务器不支持许愿）、`feedback`（是否接受反馈，规则同上）。

### 4.1 网页

同一个服务器也给浏览器提供网页，只加载本服务器的样式表、图片和脚本，按浏览器的语言（或语言页的选择）显示：

- `/`：目录，`?q=` 搜索（与应用相同的规则），`?sort=new|likes|downloads|rating|name` 排序，`?kind=mono|color` 只看莫奈图标或彩色图标，`?n=` 显示的数量（每次多 48 个，“显示更多”）；
- `/authors`：作者列表，`?q=` 搜索，`?sort=popular|likes|downloads|followers|libraries|new` 排序，`?n=` 同上；
- `/library/<id>`：图标库的图片、信息、下载按钮和上传者的打赏方式，`?icons=` 从该位置开始显示图标（每种一次 240 个，“显示更多”）；
- `/user/<GitHub 用户名>`：作者的头像、昵称、简介、统计、联系方式、GitHub 账户、打赏方式和公开的图标库；登录后可关注。
- `/sign-in?next=<本站页面>`：用 GitHub 登录（先显示同意页），然后回到该页面；未登录时点赞、收藏和关注按钮都会先登录。从本站、同一网站的其他页面或应用打开浏览器时直接开始；其他网站的图片、框架或脚本请求它会被拒绝（403，按浏览器的 `Sec-Fetch-Dest`），从其他网站的链接打开时（`Sec-Fetch-Site: cross-site`）先显示一页，点按其中的按钮才开始登录。
- `/me`：我的上传，只有上传相关的内容：上传（选择文件或把 .zip 拖到页面上）、新版本、可见范围、GitHub 仓库、删除。
- `/account`：账号（右上角头像菜单进入）：昵称、简介和联系方式（每行一个，https 链接或邮箱地址）、作者主页、`/me/export` 下载本人数据（与 `GET /api/v1/me/export` 相同）、退出登录、`/me/delete-account` 确认后删除账户（等待期间可在 `/account` 或 `/me` 撤销）。
- `/saved`：收藏的图标库；关注的作者显示在 `/authors` 最前面。图标库页列出同一上传者的其他图标库。
- `/privacy`、`/rules`：隐私政策和使用政策（按浏览器的语言显示，`?lang=` 切换）；`/regions`：可用地区。
- `/admin`：管理页（见第 6 节）；`/language`：选择网页语言；`/favicon.svg`：网站图标。

图标库页和作者页可以分享（有系统分享时用系统分享，否则复制链接）。不存在的页面显示“找不到此页面”（接口和文件仍返回 JSON 错误）。网页上的修改都用表单提交，须带有会话的表单令牌，并来自本站（`Origin`）。网页登录的 Cookie 在 `publicUrl` 为 https 时名为 `__Host-ht_session`（Secure、`Path=/`、不带 Domain，其他网站和子域名都不能设置或覆盖它），本机 http 测试时为 `ht_session`。登录过程中的 `ht_login` 同样在 https 时名为 `__Host-ht_login`。登录后看到的网页带 `Cache-Control: private, no-cache`（只留在本人的浏览器里）。图标库页和作者页带有链接预览信息（`og:title`、`og:description`、`og:image`）。

错误代码：`bad_link`、`bad_address`、`bad_image`、`too_many`、`signed_out`、`not_a_zip`、`unsafe_paths`、`no_info`、`no_name`、`no_license`、`no_icons`、`too_large`、`quota`、`rate_limited`、`duplicate`、`not_owner`、`own_library`、`not_found`、`not_admin`、`bad_request`、`expired`、`login_denied`、`login_github`、`login_mismatch`、`update_required`、`server_error`、`account_deleting`、`already_admin`、`already_appealed`、`appeal_closed`、`bad_contact`、`bad_origin`、`bad_token`、`not_pending`、`note_required`、`server_full`、`too_long`、`unknown_app`、`version_not_higher`；作者与仓库：`bad_email`、`own_profile`、`repo_not_found`、`repo_not_yours`、`repo_private`、`repo_linked`、`no_release`、`no_library_asset`、`github_unavailable`；地区：`region_unsupported`（HTTP 451）；头像：`avatar_locked`（HTTP 403）；下架：`taken_down`（HTTP 403：已下架的内容，或给被下架的图标库上传新版本）；负载：`busy`（HTTP 503，同时的请求或下载过多，带 `Retry-After`），`rate_limited` 也用于当天的下载字节数用完（HTTP 429）。

## 5. 目录格式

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

- 兼容规则与图标库格式相同：只增加字段，不认识的字段一律忽略；`format` 更高时尽量读取，并提示用户更新 HomeTint。
- `support` 是上传者的打赏方式（检查规则与图标包页面的相同），`qr` 的 `value` 是二维码中的文字，由应用画成二维码。
- `id` 只含小写字母、数字和连字符；`sha256` 为 64 位十六进制；`size` 不超过 256 MB；`url` 和 `previews` 必须是 https 或来源本身的地址。不合格的条目会被跳过。

## 6. 部署服务器

### 6.1 构建和运行

```
gradlew :server:serverJar
java -jar server/build/libs/hometint-community.jar --config community.properties
```

运行需要 Java 21（与 `server/Dockerfile` 相同），没有其他依赖。所有配置项见 `server/community.example.properties`。

### 6.2 GitHub 登录

1. 在 GitHub 的 Settings → Developer settings → OAuth Apps 中新建一个 OAuth App。
2. Authorization callback URL 填 `<publicUrl>login/callback`，例如 `https://icons.example.org/login/callback`。
3. 把 Client ID 写入配置文件的 `githubClientId`；Client secret 通过环境变量 `HOMETINT_GITHUB_SECRET` 提供，不要写进文件。

服务器只请求公开信息（不申请任何权限范围），只读取用户名、用户编号和账号注册时间，然后立即撤销令牌。GitHub 头像另按用户编号从 `avatars.githubusercontent.com` 获取，不使用令牌。

### 6.3 运营者命令

在服务器停止时直接修改数据目录：

```
java -jar hometint-community.jar --config community.properties add <zip> <用户名> <用户编号> [--private] [--replace <id>]
java -jar hometint-community.jar --config community.properties profile <用户编号> <用户名> [--name 昵称] [--page 名称=https://…] [--address 名称=地址] [--code 名称=图片.png] [--qr 名称=文字]
```

`add` 以指定账户发布一个图标库（与上传相同的检查），加 `--replace` 时作为该账户这个图标库的新版本；`profile` 设置该账户的昵称和打赏方式。用户编号为负数时是本地账户，
不对应任何 GitHub 用户（例如测试用的图标库）；用户名最好含有 `--`，GitHub 不允许这样的用户名，不会与真实用户重名。

### 6.4 HTTPS

服务器本身只监听 HTTP（默认 127.0.0.1:8787），由反向代理提供 HTTPS。Caddy 的配置示例见 [SELF_HOSTING.zh-Hans.md](SELF_HOSTING.zh-Hans.md#反向代理caddy-示例)。

### 6.5 管理

- 管理员：在配置文件的 `admins` 中填写 GitHub **用户编号**（逗号分隔；用户名可以转手，编号不会。用户名只在 `mockGithub` 开发模式下有效）。
- 管理页：管理员在网页上登录后打开 `/admin`。页面列出待审核的图标库（被举报隐藏或被管理员隐藏、尚未决定）、有举报但未隐藏的图标库、待处理的申诉、被举报的昵称、多次违规的账号，以及最近一个月作出的决定（可撤销）。每个图标库都附有下载链接、举报内容和对上传者不利的情况。
- 处理方式（[RULES.zh-Hans.md](RULES.zh-Hans.md) 即《使用政策》是对用户的承诺）：
  - 举报和自动程序只会暂时隐藏；下架图标库、移除昵称、封禁账号都由管理员在 `/admin` 上确认，并选择违反的类别。选“其他”时必须写说明。
  - 审核只隐藏，不删除用户的数据：被下架的图标库（文件、点赞和收藏）、被移除的资料文字（昵称、简介、联系方式和打赏方式）和头像都保留给本人，在决定有效期间不显示；决定被撤销、重新允许显示头像或解封后照原样显示。用户写了新的资料文字，新的会显示。数据只在用户自己删除或账户删除到期时删除。管理员和运营者都没有删除别人图标库的途径：API 和网页上的“删除”对别人的图标库都是下架，管理员删除自己的图标库则照常删除。
  - 被下架的图标库不能上传新版本（403 `taken_down`），决定始终对应被下架时的内容。
  - 每项决定用户可以在 30 天内申诉一次；维持决定时必须写答复，答复即最终决定。管理员发现处理有误，可以随时在“已作出的决定”里撤销。
  - 被下架的内容在决定有效期间不能再次上传（403 `taken_down`，并记为“重新上传已下架内容”）：按文件哈希，也按图标指纹（所有莫奈和彩色图标的路径、CRC-32 和大小），所以改了信息文件、压缩包注释、外层文件夹、文件顺序或其他文件的同一套图标也认得出。被举报隐藏后由上传者自行删除的内容（同样按哈希和指纹），无论谁再次上传都会直接进入待审核。
  - 上传者有图标库正等待审核（被隐藏且未决定）、近期有图标库被下架、或近期删除过被隐藏的图标库时，其上传（新图标库和新版本）一律先隐藏，等管理员查看；“近期”的天数是审核参数之一（6.5.3）。
  - 管理员认为没有问题而恢复的图标库、资料文字或头像，此前举报它的用户再次举报同一内容时仍会记录给管理员，但不再计入隐藏所需的人数；内容改变（新版本、改写的资料、换的头像）后重新计算。
  - “多次违规的账号”按综合情况排序：被下架的图标库、被移除的昵称、待处理举报的人数、重新上传已下架内容、上传不安全文件、触及上传上限、经数据中心网络登录（权重最低）。这些只给管理员看，判定标准不对用户公开；是否封禁由管理员决定。
- 应用里管理员只能隐藏图标库（可撤销）；下架要到 `/admin` 上做，这样上传者才能看到原因并申诉。
- 命令行（写入类命令须先停止服务器，否则会被拒绝）：`list`、`reports`、`hide <id>`、`show <id>`（同时撤销该图标库的下架决定）、`takedown <id> <rule> [note]`（下架，与管理员下架相同：记录为决定，上传者会看到通知并可以申诉，用 `show` 撤销；`rule` 为 `copyright`、`inappropriate`、`broken` 或 `other`，`other` 须写说明，说明可以是多个词）。没有删除命令，`delete` 会被拒绝并提示改用 `takedown`。`hide`、`show` 和 `takedown` 都记入管理页的操作记录，执行者编号为 `0`（运营者）。
- 备份：所有数据都在 `dataDir` 中（`state.json`、它的上一份 `state.json.bak`、当天下载合计 `traffic.json` 和 `files/`），直接复制即可。`state.json` 损坏时服务器会读取 `state.json.bak`；两份都读不出时拒绝启动，不会从空数据开始。

### 6.5.1 公告

在 `dataDir` 中放一个 `notice.json`，应用的社区页面和网页首页就会显示公告，到期自动消失：

```json
{ "until": "2026-12-31", "text": { "zh-CN": "……", "zh-Hant": "……", "en": "…", "ja": "…" } }
```

语言键按以下顺序匹配：完整语言标签（如 `zh-TW`）、中文按文字（`zh-Hant` 用于 zh-TW、zh-HK、zh-MO，其余用 `zh-CN`）、语言（如 `ja`）、`en`、任意一种。

### 6.5.2 数据中心网络列表（可选）

在 `dataDir` 中放一个 `networks.txt`（每行一个 IPv4 地址段，如 `203.0.113.0/24`，`#` 开头为注释），服务器就会把来自这些地址段的请求视为“机房或代理网络”：

- 未登录下载的每日限额降为五分之一；
- 经这类网络登录的会话，上传限额减半，其举报不会单独触发隐藏（仍会进入管理页）；
- 在“多次违规的账号”里作为权重最低的一项参考。

服务器只在内存中用 IP 地址做这一判断，保存下来的只有会话上的“是/否”标记（[PRIVACY.zh-Hans.md](PRIVACY.zh-Hans.md) 第三条）。没有这个文件时不做任何区分。列表需要运营者自行维护和定期更新；很多正常用户使用代理，所以它不能作为封禁依据。

### 6.5.3 审核参数（私有）

审核时各项因素的权重、进入管理页的分数、未登录下载限额、数据中心网络的折算比例、管理员登录的有效时长、新上传先隐藏的天数等数字，代码里只有占位的默认值。正式服务器在仓库之外放一个文件（例如 `/etc/hometint/moderation.properties`，权限与 `community.properties` 相同），并在配置中写 `moderationFile=` 指向它；键名见 `server/src/main/kotlin/moe/shiomi/hometint/server/Moderation.kt`。《使用政策》承诺这些数字不公开：不要把这个文件提交到任何仓库，也不要在文档或截图中写出其中的值。

### 6.5.4 地区限制（可选）

需要在某些国家或地区停止提供服务时：

1. 在 `dataDir` 中放一个 `geoip.csv`：每行 `起始地址,结束地址,国家代码`（IPv4 和 IPv6 均可，例如 DB-IP 免费的 “IP to Country Lite” CSV，CC BY 4.0，须注明来源；服务器在拒绝访问的页面上写有 “IP Geolocation by DB-IP”）。文件更新后一分钟内自动重新读取。
2. 在配置中写 `blockedCountries=XX,YY`（ISO 3166-1 两位代码），重启服务器。
   也可以写 `allowedCountries=XX,YY`，只在这些国家或地区提供服务（`blockedCountries` 中的仍被排除）。

来自这些地区的访问只能打开 `/privacy`、`/rules`、`/regions`（“可用地区”页面）、`/language` 和 `GET /api/v1/info`（其中 `available` 为 `false`，应用据此提示），以及登录和退出，查看、导出和删除自己的数据（包括删除图标库、评价、头像和账号），在网页上更正作者资料，解除与 GitHub 仓库的连接，提出申诉；其他接口返回 451 `region_unsupported`，网页显示“社区在你所在的国家或地区不可用”。IP 地址只在内存中查询，查询结果不保存。没有 `geoip.csv`、或地址不在表中时不拦截任何人。`server-setup/update-geoip.sh` 可以下载并替换这个文件（需要时由运营者手动运行或加入定时任务）。

### 6.5.5 从 GitHub 仓库发布

作者可以把图标库放在自己的 GitHub 公开仓库里，由服务器从最新发行版获取：

- 发行版须附带图标库 `.zip`；有多个 `.zip` 时，图标库文件以 `.hometint.zip` 结尾。草稿和预发行版不算。
- 只接受仓库所有者本人（按 GitHub 用户编号）的公开仓库，组织名下的仓库不行；一个仓库只能连接一个图标库。
- 服务器以 OAuth 应用的身份（client id 和 secret，不使用任何用户的令牌）请求 `api.github.com`，下载时只跟随到 GitHub 的文件域名（`objects.githubusercontent.com`、`release-assets.githubusercontent.com`、`github-releases.githubusercontent.com`），只用 HTTPS，大小不超过 `maxZipMB`，并带超时。取到的文件与上传走同样的检查，计入每日上传次数和空间限额，新版本号须更高。
- 每约 6 小时检查一次，用 `ETag` 询问，未变化的发行版不计入 GitHub 的请求限额。仓库改为私有、转给他人或删除后停止获取；图标库被下架、账号被封禁或正在删除时不获取。最近一次失败的原因保存在连接上，只有作者本人能看到。

### 6.6 隐私合规清单

上线前逐项确认（[PRIVACY.zh-Hans.md](PRIVACY.zh-Hans.md) 是对用户的承诺）：

- 在配置中填写 `operator`、`contact` 和 `location`（数据存放国家的两位代码，如 `JP`）。它们出现在 `/privacy` 页面、首次登录前的同意弹窗（应用，经 `GET /api/v1/info`）和同意页（网页）上。
- 可在配置中用 `apps` 限定允许发起登录的应用包名（逗号分隔）。
- 数据实际存放的地点与 PRIVACY.zh-Hans.md 第七条一致（官方服务器：StarryDNS 日本大阪，文件直接由服务器提供，不经过 CDN）。不一致时先修改文档。
- 反向代理不保存访问日志（Caddy 默认不写访问日志，不要给社区站点加 `log` 指令）。官方服务器上 shiomi.moe 站点的 `log` 只把去掉地址、请求头和查询参数的网页请求交给本机计数程序，只记每天的总数，不写日志文件（PRIVACY.zh-Hans.md 第三条，配置项 `siteVisitsFile`）。
- `dataDir` 的备份最多保留 30 天。
- 收到导出、删除或更正请求时，在 15 天内处理。账户删除可以直接用 `DELETE /api/v1/me` 的流程（需要用户登录），也可以在服务器停止时手动编辑 `state.json`。

### 6.7 本地测试

把 `mockGithub=true` 写入配置，服务器会在 `/mock/github` 提供一个模拟的 GitHub 登录页（只允许在本机使用）。构建测试版时加上 `-Phometint.communityServer=http://127.0.0.1:8787/`，再用 `adb reverse tcp:8787 tcp:8787` 把端口转发到手机或模拟器。

## 7. 合规提示

- 用户上传的内容由上传者负责，但运营者需要处理侵权投诉。收到投诉时，可以用 `hide` 先隐藏，核实后用 `takedown <id> copyright <说明>` 下架；上传者申诉成立或发现有误时，用 `show` 恢复。
- 服务器部署在中国大陆时，域名需要 ICP 备案；提供用户上传内容的平台还可能有实名认证和内容审核等义务，请在部署前自行确认。
- 建议在服务器首页或项目说明中写明社区规则：只上传自己有权分享的图标，必须注明许可协议，以及侵权投诉的联系方式。

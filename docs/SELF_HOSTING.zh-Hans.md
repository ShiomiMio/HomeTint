# 自建社区服务器

[English](SELF_HOSTING.md) · **简体中文** · [繁體中文](SELF_HOSTING.zh-Hant.md) · [日本語](SELF_HOSTING.ja.md)

HomeTint 的社区服务器可以自己运行。它是一个 Java 程序（Kotlin，使用 JDK 自带的 HTTP 服务器，不依赖其他库），数据保存在一个目录里，前面放一个负责 HTTPS 的反向代理即可。接口和目录格式见 [社区说明](COMMUNITY.zh-Hans.md)。

在 HomeTint 中添加你的服务器后，它会显示为“第三方”来源，用户添加时会看到提示：你的服务器不受 HomeTint 官方的隐私政策和使用政策约束，这些由你负责。

## 需要准备

- 一台能长期运行的 Linux 服务器，一个域名（以下用 `icons.example.org` 举例）。
- 反向代理，负责 HTTPS，例如 Caddy。
- 一个 GitHub OAuth App，用于登录：
  - 在 GitHub 的 Settings › Developer settings › OAuth Apps 中创建；
  - Authorization callback URL 填 `https://icons.example.org/login/callback`；
  - 不需要勾选任何权限，服务器只读取用户名、用户编号和账号注册时间。
- 二选一：Docker，或者 Java 21。

## 构建

只构建服务器时不需要 Android SDK：

```sh
./gradlew -Phometint.serverOnly=true :server:serverJar
```

产物是 `server/build/libs/hometint-community.jar`。每个发布版本也会附带这个文件。

## 配置

复制 [`server/community.example.properties`](../server/community.example.properties) 为 `community.properties`，至少填写以下几项：

| 键 | 说明 |
|---|---|
| `publicUrl` | 用户访问的地址，以 `/` 结尾，例如 `https://icons.example.org/` |
| `dataDir` | 数据目录（图标库、预览图、`state.json`），需要备份 |
| `githubClientId` | OAuth App 的 Client ID |
| `admins` | 管理员的 GitHub 用户编号，逗号分隔（在 `https://api.github.com/users/<用户名>` 的 `id` 中查看） |
| `operator`、`contact`、`location` | 运营者、联系方式、数据存放国家（两位代码）。会显示在隐私政策页和登录前的告知中 |

GitHub 的 Client Secret 不写进文件，通过环境变量 `HOMETINT_GITHUB_SECRET` 传入。

### 审核参数

各项因素的权重、进入管理页的分数、未登录用户的下载限额、管理员登录后的有效时长等，代码里只有默认值。你可以另外写一个文件，在配置中用 `moderationFile=` 指定，键名见 [`Moderation.kt`](../server/src/main/kotlin/moe/shiomi/hometint/server/Moderation.kt)。这个文件不要放进任何仓库，也不要公开其中的数值。

### 地区限制（可选）

1. 把国家地址库放在 `dataDir/geoip.csv`，每行格式为 `起始地址,结束地址,国家代码`。例如 DB-IP 免费的 IP to Country Lite，采用 CC BY 4.0 许可。
2. 在配置中选择以下一种模式：
   - `blockedCountries=XX,YY`：除这些国家或地区外，其他地方都提供服务。
   - `allowedCountries=JP,US`：只在这些国家或地区提供服务（白名单）。`blockedCountries` 中的国家或地区仍然排除在外。

被拦截的访问者只能查看政策页面，以及使用处理自己已有数据的接口。`/regions` 页面列出提供服务的地区。地址库中查不到的地址不会被拦截；没有地址库时不拦截任何人。

## 运行：Docker

在仓库根目录构建镜像：

```sh
docker build -f server/Dockerfile -t hometint-community .
```

配置中写 `bind=0.0.0.0`、`dataDir=/data`，然后运行：

```sh
docker run -d --name hometint-community --restart unless-stopped \
  -p 127.0.0.1:8787:8787 \
  -v /etc/hometint:/config:ro \
  -v /srv/hometint-community:/data \
  -e HOMETINT_GITHUB_SECRET=你的密钥 \
  hometint-community
```

注意：

- 宿主机上的数据目录要允许容器内的用户（uid 10001）写入。
- 反向代理通过 Docker 网桥连接时，请在 `trustedProxies` 中写上代理的来源地址，例如 `172.17.0.1`。否则服务器会把所有访问者都当作代理本身，所有人共用同一份频率限制。

## 运行：Java

```sh
java -Xmx512m -jar hometint-community.jar --config /etc/hometint/community.properties
```

建议用 systemd 运行，并让服务只能写数据目录：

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

## 反向代理（Caddy 示例）

```
icons.example.org {
	encode zstd gzip
	request_body {
		max_size 30MB
	}
	reverse_proxy 127.0.0.1:8787
}
```

服务器的页面会自己设置安全相关的响应头。Caddy 默认不写访问日志，请保持这样：隐私政策承诺不保存访问者的 IP 地址。

## 上线前检查

- [ ] `https://icons.example.org/privacy` 显示的运营者、联系方式和数据存放地都正确。
- [ ] 用 HomeTint 添加你的服务器，能登录、上传，也能在网页上浏览。
- [ ] 数据目录有备份。
- [ ] 隐私政策中的义务由你承担，包括处理导出、删除和更正请求，以及告知数据存放地。部署在中国大陆时，还需要确认 ICP 备案和内容审核等要求。

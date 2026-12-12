# Self-hosting a community server

**English** · [简体中文](SELF_HOSTING.zh-Hans.md) · [繁體中文](SELF_HOSTING.zh-Hant.md) · [日本語](SELF_HOSTING.ja.md)

The community server is a Java program (Kotlin, using the JDK's built-in HTTP server and no other libraries). It keeps
its data in one directory and runs behind a reverse proxy that handles HTTPS. For the API and the directory format, see
[Community notes](COMMUNITY.md).

HomeTint shows a self-hosted server as a "Third party" source. Users adding it see a notice that the server is not
bound by HomeTint's official Privacy Policy and Usage Policy; the operator is responsible for those.

## What you need

- A Linux server that can run for the long term, and a domain name (`icons.example.org` is used as the example below).
- A reverse proxy that handles HTTPS, such as Caddy.
- A GitHub OAuth App, for sign-in:
  - create it on GitHub under Settings › Developer settings › OAuth Apps;
  - set Authorization callback URL to `https://icons.example.org/login/callback`;
  - select no permissions; the server reads only the user name, user number and account registration time.
- One of the two: Docker, or Java 21.

## Building

Building only the server does not need the Android SDK:

```sh
./gradlew -Phometint.serverOnly=true :server:serverJar
```

The output is `server/build/libs/hometint-community.jar`. The same file is attached to every release.

## Configuration

Copy [`server/community.example.properties`](../server/community.example.properties) to `community.properties` and
fill in at least these entries:

| Key | Description |
|---|---|
| `publicUrl` | The address users visit, ending in `/`, for example `https://icons.example.org/` |
| `dataDir` | The data directory (icon libraries, preview images, `state.json`); it needs backing up |
| `githubClientId` | The OAuth App's Client ID |
| `admins` | Administrators' GitHub user numbers, separated by commas (see `id` in `https://api.github.com/users/<username>`) |
| `operator`, `contact`, `location` | Operator, contact details, country where the data is stored (two-letter code). Shown on the privacy policy page and in the notice before sign-in |

The GitHub Client Secret is not written into the file; pass it in the environment variable `HOMETINT_GITHUB_SECRET`.

### Moderation parameters

The code holds only default values for the factor weights, the score at which an item goes to the admin pages, the
download limits for signed-out users, the administrator sign-in duration and similar parameters. To override them,
write a separate file and name it in the configuration with `moderationFile=`; the key names are in
[`Moderation.kt`](../server/src/main/kotlin/moe/shiomi/hometint/server/Moderation.kt). Do not put this file in any
repository, and do not make its values public.

### Region restrictions (optional)

1. Put a country address table at `dataDir/geoip.csv`, one `start address,end address,country code` per line, for
   example DB-IP's free IP to Country Lite (CC BY 4.0).
2. Choose one of two modes in the configuration:
   - `blockedCountries=XX,YY`: the service is offered everywhere except in these countries or regions.
   - `allowedCountries=JP,US`: the service is offered only in these countries or regions (an allow-list). Countries in
     `blockedCountries` stay excluded.

Visitors turned away can only see the policy pages and use the endpoints for handling their own existing data. The
`/regions` page lists where the service is offered. Addresses missing from the table, and all addresses when there is
no table, are not turned away.

## Running: Docker

Build the image in the root directory of the repository:

```sh
docker build -f server/Dockerfile -t hometint-community .
```

Write `bind=0.0.0.0` and `dataDir=/data` in the configuration, then run:

```sh
docker run -d --name hometint-community --restart unless-stopped \
  -p 127.0.0.1:8787:8787 \
  -v /etc/hometint:/config:ro \
  -v /srv/hometint-community:/data \
  -e HOMETINT_GITHUB_SECRET=your-secret \
  hometint-community
```

- The data directory on the host must be writable by the user inside the container (uid 10001).
- When the reverse proxy connects through the Docker bridge, put the proxy's source address in `trustedProxies`, for
  example `172.17.0.1`. Otherwise the server treats every visitor as the proxy, and all visitors share one rate limit.

## Running: Java

```sh
java -Xmx512m -jar hometint-community.jar --config /etc/hometint/community.properties
```

Run it with systemd, with write access limited to the data directory:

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

## Reverse proxy (Caddy example)

```
icons.example.org {
	encode zstd gzip
	request_body {
		max_size 30MB
	}
	reverse_proxy 127.0.0.1:8787
}
```

The server sets its own security response headers. Do not enable Caddy's access log (it is off by default): the privacy
policy promises not to keep visitors' IP addresses.

## Before going live

- [ ] `https://icons.example.org/privacy` shows the correct operator, contact details and data location.
- [ ] After adding the server in HomeTint, you can sign in and upload; the server can also be browsed on the web.
- [ ] The data directory is backed up.
- [ ] You bear the obligations in the privacy policy, including handling export, deletion and correction requests and
  stating where the data is stored. In mainland China, also confirm requirements such as ICP filing and content
  moderation.

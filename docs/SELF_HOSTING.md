# Self-hosting a community server

**English** · [简体中文](SELF_HOSTING.zh-Hans.md) · [繁體中文](SELF_HOSTING.zh-Hant.md) · [日本語](SELF_HOSTING.ja.md)

You can run HomeTint's community server yourself. It is a Java program (Kotlin, using the HTTP server built into the
JDK, with no other libraries) that keeps its data in one directory; all it needs in front is a reverse proxy that
handles HTTPS. For the API and the directory format, see [Community notes](COMMUNITY.md).

Once your server is added in HomeTint, it is shown as a "Third party" source, and users adding it see a notice: your
server is not bound by HomeTint's official Privacy Policy and Usage Policy; those are your responsibility.

## What you need

- A Linux server that can run for the long term, and a domain name (`icons.example.org` is used as the example below).
- A reverse proxy that handles HTTPS, such as Caddy.
- A GitHub OAuth App, for sign-in:
  - create it on GitHub under Settings › Developer settings › OAuth Apps;
  - set Authorization callback URL to `https://icons.example.org/login/callback`;
  - no permissions need to be selected; the server reads only the user name, user number and account registration
    time.
- One of the two: Docker, or Java 21.

## Building

Building only the server does not need the Android SDK:

```sh
./gradlew -Phometint.serverOnly=true :server:serverJar
```

The output is `server/build/libs/hometint-community.jar`. Every release also comes with this file.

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

The weight of each factor, the score at which an item goes to the admin pages, the download limits for signed-out
users, how long an administrator stays signed in and so on have only default values in the code. You can write a
separate file and name it in the configuration with `moderationFile=`; for the key names, see
[`Moderation.kt`](../server/src/main/kotlin/moe/shiomi/hometint/server/Moderation.kt). Do not put this file in any
repository, and do not make its values public.

### Region restrictions (optional)

1. Put a country address table at `dataDir/geoip.csv`, one `start address,end address,country code` per line. For
   example, DB-IP's free IP to Country Lite, licensed under CC BY 4.0.
2. Choose one of two modes in the configuration:
   - `blockedCountries=XX,YY`: the service is offered everywhere except in these countries or regions.
   - `allowedCountries=JP,US`: the service is offered only in these countries or regions (an allow-list). Countries in
     `blockedCountries` stay excluded.

Visitors turned away can only see the policy pages and use the endpoints for handling their own existing data. The
`/regions` page lists where the service is offered. Addresses missing from the table are not turned away. Without an
address table, nobody is turned away.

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

Note:

- The data directory on the host must be writable by the user inside the container (uid 10001).
- When the reverse proxy connects through the Docker bridge, put the proxy's source address in `trustedProxies`, for
  example `172.17.0.1`. Otherwise the server takes every visitor for the proxy itself, and everyone shares one rate
  limit.

## Running: Java

```sh
java -Xmx512m -jar hometint-community.jar --config /etc/hometint/community.properties
```

Running it with systemd is recommended, with the service allowed to write only to the data directory:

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

The server's pages set their own security-related response headers. Caddy writes no access log by default; keep it that
way: the privacy policy promises not to keep visitors' IP addresses.

## Before going live

- [ ] `https://icons.example.org/privacy` shows the correct operator, contact details and data location.
- [ ] Your server, added in HomeTint, lets you sign in and upload, and can also be browsed on the web.
- [ ] The data directory is backed up.
- [ ] You bear the obligations in the privacy policy, including handling export, deletion and correction requests, and
  stating where the data is stored. If you deploy in mainland China, also confirm requirements such as ICP filing and
  content moderation.

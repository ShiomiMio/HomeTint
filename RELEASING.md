# Releasing

**English** · [简体中文](RELEASING.zh-Hans.md) · [繁體中文](RELEASING.zh-Hant.md) · [日本語](RELEASING.ja.md)

## Version and changelog

1. `gradle.properties`: set `hometint.versionName` and raise `hometint.versionCode`; the code only ever goes up.
2. `CHANGELOG.md` and `CHANGELOG.zh-Hans.md` (the full history): date the version. The short notes the app's update
   page, the GitHub release and F-Droid show: `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`
   (en-US, zh-CN, zh-TW, ja-JP; at most 500 characters, a few friendly lines of what's new).
   `python -I tools/release_notes.py app <dir>` makes the app's `<language>.md` files for
   https://shiomi.moe/hometint/changelog/, `python -I tools/release_notes.py release <version>` the release's text.
3. Settings app: `tools/ui_regress.sh check` on the HomeTint_API37 emulator lists the pages that look different from
   the last `baseline` (taken at the previous release); inspect each listed page's PNG in build/ui-regress/check.
4. Check the hooks against the launchers before restarting one with the new build (and after a launcher update):
   pull the launcher APK (`adb shell pm path com.android.launcher`, then `adb pull`; Pixel:
   `com.google.android.apps.nexuslauncher`, One UI: `com.sec.android.app.launcher`, vivo: `com.bbk.launcher2`; check each)
   and run `python -I tools/hook_precheck.py <apk>`. It reads the APK's dex
   files with the SDK's dexdump and reports every class, method and field the hook code looks up: `MISSING` (a
   required one: the module would not start), `ABSTRACT` (LSPosed refuses to hook it) or `missing-optional` (skipped
   and logged). The exit status is 1 if either of the first two occurs. When the hook code looks up something new, add it to
   `tools/hook_targets.json` in the same change; `--dump <class>` lists what a launcher declares in a class. If the
   tool can't find dexdump (a Python from the Microsoft Store doesn't see the SDK under AppData), copy `dexdump.exe`
   and the DLLs beside it from `build-tools/<version>` to a folder of your own and pass `--dexdump`.
   On-device checks after the restart: [docs/DEVICE_CHECKS.md](docs/DEVICE_CHECKS.md).

## GitHub (source repository `ShiomiMio/HomeTint`)

1. Repository secrets for signing: `SIGNING_KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`,
   `SIGNING_KEY_PASSWORD`. Every release must be signed with the same key, or users have to uninstall before
   updating. Never commit the keystore or `keystore.properties`.
   The release key is `signing/hometint.p12` (alias `hometint`, `CN=ShiomiMio`, certificate SHA-256
   `79:62:35:4C:C2:20:18:3E:08:C3:FA:4C:AA:A9:FE:EE:53:AD:0C:E8:4A:F0:F1:81:89:D9:0C:4A:95:58:1C:19`); its passwords
   are kept outside the repository. Keep both backed up outside the project.
2. Before pushing rewritten history: no backups of rewritten history may be left (`git for-each-ref refs/original` prints
   nothing; delete them with `git update-ref -d`, then `git gc --prune=now`).
3. Tag `v<version>` and push; the workflow builds and creates a draft release with the APKs, the community server jar
   and the library tool (`hometint-libtools.jar`, always under that name: the tool's guide links to it).
   Without the signing secrets the workflow attaches nothing (its APKs are unsigned): create the release with
   `gh release create` and the same files built locally with `keystore.properties`.

## LSPosed module repository (modules.lsposed.org)

The package name `moe.shiomi.hometint` is under the author's domain shiomi.moe. Before approving a submission, the
repository requires proof of ownership: a TXT record on the root domain (shiomi.moe, not a subdomain) with the value
`lsposed-modules-repo-verification=ShiomiMio` (the GitHub username that submits). Set it at the domain's DNS host
before step 1.

1. First time: open an issue in `Xposed-Modules-Repo/submission` titled `[submission] moe.shiomi.hometint`.
   A bot creates `Xposed-Modules-Repo/moe.shiomi.hometint` and invites you as a maintainer.
2. In that repository (no source code there):
   - `SUMMARY` and `README.md`: copy from [docs/lsposed-repo](docs/lsposed-repo).
   - Description: `HomeTint`; Home page: `https://github.com/ShiomiMio/HomeTint` (set both in the browser; the
     API can't change them).
   - Other meta files the site reads are listed in the example repository linked from the submission README; check
     it when the repository is created.
3. Each release: create a release with tag `<versionCode>-<versionName>` (from `gradle.properties`),
   title = version name, body = the release's text (`tools/release_notes.py release`), and the signed LSPosed edition's APK (`HomeTint-v<version>.apk`,
   not the `-noroot` one) from the GitHub release attached. Attach the APK when creating the release: the bot only
   picks up releases created with their APK.

## App stores (the no-root edition)

- Listing texts: `fastlane/metadata/android/<locale>/` (`title.txt`, `short_description.txt`, `full_description.txt`;
  en-US, zh-CN, zh-TW), the layout F-Droid, IzzyOnDroid and fastlane read.
- Screenshots: `PACK=<an installed HomeTint pack> tools/store_shots.sh` on the HomeTint_API37 emulator writes six per
  listing language to `fastlane/metadata/android/<locale>/images/phoneScreenshots/` (1080 × 2160: stores take at
  most 2:1; System UI demo mode for a tidy status bar). Run it on an emulator set up with real icons and packs: the
  screenshots show the apps, rules and packs the emulator has.
- App bundle: `./gradlew :app:bundleNorootRelease` (signed with the release key) →
  `app/build/outputs/bundle/norootRelease/app-noroot-release.aab`.
- Privacy policy URL: docs/PRIVACY.md on the public repository (zh-CN listing: docs/PRIVACY.zh-Hans.md; zh-TW:
  docs/PRIVACY.zh-Hant.md).
- Both editions must be signed with the same key wherever they come from: they declare the same signature permission
  (`moe.shiomi.hometint.permission.MOVE_SETTINGS`), and Android refuses to install an app declaring a permission
  another app with a different signature already declares. A store that signs with its own key (F-Droid's usual
  builds) would make the other edition impossible to install: use stores that publish the release APK as it is
  (IzzyOnDroid), or F-Droid's reproducible builds that keep the developer's signature.
- Channels: GitHub Releases, F-Droid / IzzyOnDroid, other app stores, all taking the APK as it is.
- F-Droid: its metadata is [docs/fdroid/moe.shiomi.hometint.noroot.yml](docs/fdroid/moe.shiomi.hometint.noroot.yml),
  added to gitlab.com/fdroid/fdroiddata as `metadata/moe.shiomi.hometint.noroot.yml` by a merge request. F-Droid builds
  the tag and publishes the release's `-noroot` APK (`Binaries`) when its own unsigned build is the same byte for byte;
  later versions it finds by their tags. Release builds give the same bytes anywhere (no git revision, zip times without
  a time zone, unsigned without the release key). Before tagging, build `:app:assembleNorootRelease` in a second
  checkout without `keystore.properties` and compare it with the signed APK, its signing block taken out.

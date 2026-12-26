# Library tools: hometint-libtools

**English** · [简体中文](LIBRARY_TOOLS.zh-Hans.md) · [繁體中文](LIBRARY_TOOLS.zh-Hant.md) · [日本語](LIBRARY_TOOLS.ja.md)

`hometint-libtools` is a command-line tool that starts, checks, packs and unpacks icon libraries on a computer. It
reads libraries with the same code as the HomeTint app and the community server. A library can also be zipped by hand
as described in [Creating icon libraries](CREATING_LIBRARIES.md).

## Contents

- [Install](#install)
- [Five-minute start](#five-minute-start)
- [init: start a library](#init-start-a-library)
- [check: check a library](#check-check-a-library)
- [pack: optimise and pack](#pack-optimise-and-pack)
- [Aliases: optional](#aliases-optional)
- [unpack: unpack a zip](#unpack-unpack-a-zip)
- [system-apps: system apps on other phones](#system-apps-system-apps-on-other-phones)
- [from-theme: start from a theme](#from-theme-start-from-a-theme)
- [upgrade: bring an older library up to date](#upgrade-bring-an-older-library-up-to-date)
- [preview: see every icon in a browser](#preview-see-every-icon-in-a-browser)
- [In CI](#in-ci)
- [All findings](#all-findings)
- [Questions](#questions)

## Install

1. Install Java 17 or newer (any JDK or JRE, such as [Eclipse Temurin](https://adoptium.net/)). `java -version` shows
   the installed version.
2. Download `hometint-libtools.jar` from HomeTint's [releases](https://github.com/ShiomiMio/HomeTint/releases/latest).
3. Run the following; it lists every command:

   ```
   java -jar hometint-libtools.jar
   ```

Below, `java -jar hometint-libtools.jar` is written as `hometint-libtools`. To define that command:

Windows (PowerShell): add this line to the file `notepad $PROFILE` opens, then open a new terminal.

```powershell
function hometint-libtools { java -jar "D:\tools\hometint-libtools.jar" @args }
```

macOS / Linux: add this to `~/.zshrc` or `~/.bashrc`:

```sh
alias hometint-libtools='java -jar ~/tools/hometint-libtools.jar'
```

Messages follow the system language (English or Chinese); `--lang en` or `--lang zh` picks one (`zh-hans`, `zh-cn`, `zh-hant` and `zh-tw` are accepted as `zh`).
`hometint-libtools --version` shows the tool's version.

From source: run `./gradlew :libtools:libtoolsJar` in the HomeTint source folder; the jar is
`libtools/build/libs/hometint-libtools.jar`.

## Five-minute start

```
hometint-libtools init SeaSalt --author Someone
```

Put the icons into `SeaSalt`, one folder per app named after its package (see
[Step 4 of the guide](CREATING_LIBRARIES.md#step-4-put-the-images-in-folders)). Then:

```
hometint-libtools check SeaSalt
hometint-libtools pack SeaSalt
```

Import the resulting `SeaSalt.zip` in HomeTint.

| Command | What it does |
|---|---|
| `init <folder>` | Starts a library: an information file and an `icons/` folder |
| `check <folder or zip>` | Checks it the way HomeTint reads it |
| `pack <folder or zip>` | Optimises it and packs it as small as it can be |
| `unpack <zip>` | Turns a library zip into a folder to edit |
| `upgrade <folder or zip>` | Brings a library made for an earlier HomeTint up to date |
| `preview <folder or zip>` | Writes an HTML page that shows every icon as phones draw it |
| `system-apps [<folder or zip>]` | Kinds of system app and their packages on each brand |
| `from-theme <theme>` | Turns a theme (Huawei/Honor, HyperOS, OriginOS, ColorOS) into a library |
| `help <command>` | Every option of one command |

`check` and `pack` take a folder or a zip, including libraries others released and libraries HomeTint exported.

## init: start a library

```
hometint-libtools init SeaSalt --author Someone
```

It makes:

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
  "author": "Someone",
  "description": "",
  "version": "1.0",
  "license": ""
}
```

The `id` is random and unique; keep it for every later version. Fill in `description` and `license`. Each field is
explained in [Step 5 of the guide](CREATING_LIBRARIES.md#step-5-write-the-information-file).

| Option | |
|---|---|
| `--name NAME` | The library's name (default: the folder's name) |
| `--author AUTHOR` | Your name |
| `--id ID` | Your own id instead of a random one, e.g. `io.github.yourname.seasalt` |
| `--force` | Replace an existing information file |

## check: check a library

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

Findings come in three levels:

| Level | Meaning |
|---|---|
| Error | HomeTint refuses the zip or part of it |
| Warning | It can be imported, but something is left out or read differently from what you meant |
| Note | Not a fault; `pack` handles many of them |

The code in brackets ends each finding; see [All findings](#all-findings). When there are more than 5 findings of one
kind, the first 3 are shown; `--all` lists every one.

| Option | |
|---|---|
| `--strict` | Warnings fail too (exit code 1); for CI |
| `--fast` | Don't decode pictures: faster, but skips the transparency and broken-PNG checks |
| `--json` | The report as JSON, for scripts (see [In CI](#in-ci)) |
| `--list` | List every app the library covers (M = Monet icon, C = colour icon, A = through an alias) |
| `--all` | List every finding |
| `--quiet` | Errors and warnings only |

Exit code: `0` no errors; `1` errors (or warnings, with `--strict`); `2` the command line is wrong.

## pack: optimise and pack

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

In one step `pack`:

1. **Compresses losslessly**: every PNG is encoded again with HomeTint's own encoder, in the smallest colour type that
   holds it.
2. **Keeps only what is drawn**: the visible pixels of a Monet icon become white and its transparency stays; HomeTint
   draws Monet icons from their transparency alone. A Monet icon HomeTint reads as a picture (no alpha under 250, see
   `mono_opaque`) keeps its colours, since HomeTint makes its shape from them.
3. **Scales to what HomeTint keeps**: Monet icons larger than 432 px become 432 px; colour icons larger than 512 px or
   not square are scaled and made square, as HomeTint does on import.
4. **Removes duplicates**: an app whose icons are all the same as another app's, and whose calendars, clock, calendar
   background, dynamic pictures, layers and dark pictures are too, keeps no copy of its own and becomes an alias (see the next section).
5. **Tidies up**: adds an information file when there is none, and moves pictures named after a package (such as
   `com.example.png`) into package folders.
6. **Checks the result**: reads the new zip as HomeTint does and compares what every app gets: its icons, layers,
   calendars, clock, calendar background and dynamic pictures, aliases' included, and the icons of no app. On any difference it deletes
   the new zip, leaves a file it would have replaced as it was, and reports an error. Then it checks the new zip as
   `check` does: errors left there (such as `no_icons`) are listed, and the exit code is 1.

Measured on a library of 14,372 icons: 57.4 MB of pictures became a 30.0 MB zip, with 4,152 apps written as aliases,
in about 40 seconds.

Files beside the icons ([Library format §2.4 to §2.12](LIBRARY_FORMAT.md#24-icon-pack-extras-calendars-and-fallback))
go into the zip too: day icons, layers, dark pictures, clock layers, calendar backgrounds and dynamic pictures are scaled and made square as icons of
their kind are, the fallback pictures stay as they are, and the entry points file and `hometint-icon-pack.json` are
written again without the entries HomeTint wouldn't read (the latter's paths following the icons they name). An alias
takes its app's calendars, clock, calendar background and dynamic pictures, so a new alias's own copies are left out, its clock's entry
too; so are the entry points of packages that have no icon in the library, since nothing uses them.

Further rules:

- `pack` goes on when `check` reports `zip_size`, `too_many` or `picture_bytes`, which packing can fix. A
  library still over the limits of `too_many` with its duplicates removed is not written: split it. Other errors stop it.
- README, LICENSE, NOTICE, CHANGELOG and COPYING files (up to 1 MB each) go into the zip as they are, in their folders.
- WebP pictures go into the zip unchanged.
- Warnings, such as Monet icons without transparency or wrong package names, are not fixed. When the original has
  warnings, `pack` says so and refers to `check`.
- Every field of the information file is kept, your own `x-` fields included; `pack` only adds a missing `format` or
  `name` (or writes `--name`'s) and adds the new aliases after the ones written before.
- An existing file is replaced only with `--force`. The source folder is never changed.
- Aliases are written only while the information file stays within 1 MB (with everything else in it) and up to 20,000
  in all; the remaining apps keep their pictures.

The scaling uses a different algorithm from HomeTint's, so pixels may differ slightly.

| Option | |
|---|---|
| `-o, --out FILE` | Where to write. Default: folder `SeaSalt` → `SeaSalt.zip`; zip `SeaSalt.zip` → `SeaSalt-packed.zip` |
| `--name NAME` | The library's name, in place of the information file's (without one: the folder's name) |
| `--lossless` | Keep every pixel: lossless compression and duplicate removal only, no shape reduction, no scaling |
| `--no-aliases` | Keep repeated icons as copies |
| `--thorough` | Try every PNG filter. On the library above: about 1% smaller (30.0 MB → 29.6 MB), about 5 times slower |
| `--force` | Replace FILE if it exists |
| `--all` | List every file left out |

## Aliases: optional

When apps share one set of icons, such as an app's stable and beta versions, a library can write that in two ways.
HomeTint reads both with the same result.

**The usual way: copy the images**

```
com.tencent.mm/monochrome.png
com.tencent.mm/icon.png
com.tencent.mm.lite/monochrome.png    a copy of the same image
com.tencent.mm.lite/icon.png          a copy of the same image
```

The zip holds the same picture several times.

**Aliases: `aliases` in the information file**

```json
"aliases": {
  "com.tencent.mm.lite": "com.tencent.mm"
}
```

The app on the left uses every icon of the app on the right; the pictures are stored once.

Copies are enough: `pack` finds apps with identical icons, writes them as aliases and leaves out the extra copies.
`unpack --expand-aliases` turns aliases back into copies. HomeTint's own export removes duplicates too.

The rules (all of them in the [format specification §4.3](LIBRARY_FORMAT.md#43-aliases)):

- An app becomes an alias only when **all** its icons (Monet and colour) are the same as another app's. An app with the
  same Monet icon but another colour icon keeps its own pictures.
- An alias also takes its app's calendars, clock, calendar background and dynamic pictures (where it has none of its own), and an icon's
  layers go with the icon. So `pack` makes an app an alias only when those are the same too, or neither app has them.
- Aliases don't chain: the app on the right must have pictures in the zip.
- `pack` keeps aliases you wrote yourself, and an app an alias points to always keeps its pictures.
- At most 20,000 aliases, adding at most 40,000 icons in all.

`check` checks every one of these rules.

## unpack: unpack a zip

```
hometint-libtools unpack SeaSalt.zip
```

Unpacks into a folder named after the zip, with the information file written one field a line for editing. Every
other file of the library is unpacked as it is: day icons, layers, clock layers, calendar backgrounds, dynamic pictures, fallback pictures,
the entry points file and `hometint-icon-pack.json`. An information file HomeTint can't read (over 1 MB, or not valid
JSON) is unpacked as it is, to fix.

| Option | |
|---|---|
| `-o, --out FOLDER` | Where to unpack (default: a folder named after the zip) |
| `--expand-aliases` | Write every alias out as copies (one folder per app): its icons with their layers, and the calendars, clock (with its entry in `hometint-icon-pack.json`), calendar background and dynamic pictures it takes. Drops `aliases` from the information file. `hometint-icon-pack.json` names at most 64 clocks: past them an alias's clock isn't written out, and `unpack` says how many |
| `--force` | Write into a folder that isn't empty |

`unpack` refuses zips with paths that point outside the archive, and it writes only inside the target folder. It stops
with a message when a name in the zip can't be a file name on your system (such as `a:b.png` on Windows), when two
names differ only in case (`Icon.png` and `icon.png`), which are one file on Windows and macOS, or when a file would
unpack to more than 64 MB, or all of them to more than 512 MB. Pictures `check` names as misspelt (such as
`.iconbak.png`) are unpacked to be renamed; system files (`.DS_Store`, `__MACOSX`) are not.

## system-apps: system apps on other phones

```
hometint-libtools system-apps SeaSalt
```

On a phone an app gets an icon by its own package, and each brand gives its Contacts, Gallery, Clock and other system
apps packages of its own (`com.google.android.contacts`, `com.samsung.android.app.contacts`, `com.huawei.contacts`…).
For each kind of system app the library has an icon for, `system-apps` lists that kind's packages it has nothing for.
It knows the packages of Huawei, Honor, ColorOS, OxygenOS, One UI, OriginOS, MIUI/HyperOS (some kinds), AOSP and
Pixel; without a library it lists them all.

| Option | |
|---|---|
| `--copy` | Copy each kind's folder to the packages without one (a folder only). `pack` then writes the copies as aliases, so the zip barely grows |
| `--json` | Machine-readable output |

Android's Contacts package (`com.android.contacts`) is left out: on many phones it is the Phone app too.

Apps with a logo of their own are left out too, as neither their icon nor another app's suits the other: Chrome, Gmail,
Google Keep, Google Photos, YouTube Music, Google Fit and Fitbit, and each brand's app store, shop, community and wallet.

## from-theme: start from a theme

```
hometint-libtools from-theme Crown.hwt -o Crown.zip
```

Turns a theme into a library the way HomeTint's "Import" does. Huawei/Honor themes (`.hwt`, `.hnt`) are read as they
are; HyperOS / MIUI (`.mtz`), OriginOS (`.itz`) and ColorOS / OxygenOS themes are first rewritten as a Huawei theme, as
the app does (a paid ColorOS theme's icons are encrypted and can't be read; ColorOS' built-in theme, a copy of
`/my_product/media/theme`, is read from its `uxicons` folder). One UI's theme packages are read by the
app only, as their icons are Android resources. The library has each icon as a colour icon with its
layers and its dark version (HyperOS, ColorOS' built-in theme), the clock and the calendar background with its text colours, the weather icon's pictures, and the theme's look
for apps without an icon. Icons keep the theme's package names; `system-apps --copy` then adds the other phones'. An
icon named by an activity class is kept as an entry point when the theme has an icon for its package (as
`com.android.stk.StkLauncherActivity2` for `com.android.stk`), and the Phone icon (`…DialtactsActivity`) as Android
Contacts' (`com.android.contacts`); other icons named by an activity alone are left out, and the tool says how many.
A theme without app icons makes no library. A theme's WebP icons are kept as they are. The JDK reads no WebP, so the
look for apps without an icon takes PNG pictures only (HomeTint on a phone takes both). Only convert themes you may share.

| Option | |
|---|---|
| `-o, --out FILE` | The library zip (default: the theme's name with `.zip`; never the theme itself) |
| `--force` | Replace an existing file |

## upgrade: bring an older library up to date

```
hometint-libtools upgrade SeaSalt.zip
```

In one step, with every app keeping its icons:

- the library is written in today's layout and format;
- layers no icon uses are left out;
- each kind of system app's icon is also given to the other phones' packages of that kind (as `system-apps --copy`
  does, written as aliases);
- the version's last number is raised (`1.2` → `1.3`, `2.0.9` → `2.0.10`); a version that would then compare as
  older (`1.0-beta9`) becomes the next one (`1.1`);
- it is packed as `pack` packs it.

The result is `SeaSalt-upgraded.zip` beside the original. The tool stops without writing when
the library has an error `check` reports, other than `zip_size`, `too_many` and `picture_bytes`, which packing fixes,
and it deletes its output if any app would lose its icons. The result is checked as `pack`'s is. Publish the
result as a new version of the same library: keep its `id`, so phones that have it see the update.

| Option | |
|---|---|
| `-o, --out FILE` | The upgraded zip (default: `<name>-upgraded.zip` beside it) |
| `--version V` | The new version, up to 20 characters and newer than the old one (default: the last number raised) |
| `--keep-version` | Keep the version as it is |
| `--no-system-apps` | Don't add other phones' system apps |
| `--lossless` | Keep every pixel exactly as it is |
| `--force` | Replace an existing file |

## preview: see every icon in a browser

```
hometint-libtools preview SeaSalt
```

Writes `SeaSalt-preview.html` beside the library (`preview .` writes `<folder>-preview.html` beside the folder): one file that any browser opens without a network connection. It
shows, for every app, the Monet icon on the light and dark themed-icon plates, then the colour icon and, on a dark
square, its dark mode picture (section 2.12 of the library format) when it has one, and the app's clock and calendar
with their dark versions; aliases appear with the app they
point to. The plate colours are those of AOSP Launcher3, computed from a sample wallpaper colour;
the colour can be switched at the top of the page. The page also lists the library's information and the errors and
warnings `check` reports, and filters apps by package name.

| Option | |
|---|---|
| `-o, --out FILE` | Where to write the page (default: `<name>-preview.html` beside the library) |
| `--force` | Replace FILE if it exists |

The exit code is 1 if `check` finds errors; the page is written either way.

## In CI

`check` and `pack` take a Git repository's root as it is: hidden folders such as `.git` and `.github` aren't read,
files such as README or LICENSE give one note, and `pack` keeps them in the zip.

A GitHub Actions example (`.github/workflows/library.yml`):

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

`check --json` prints one JSON object:

| Field | |
|---|---|
| `tool`, `version`, `source` | The tool's name and version, and the path checked |
| `ok` | Whether the check passed (as the exit code says) |
| `errors`, `warnings`, `notes` | How many findings of each level |
| `library` | `name`, `id`, `version`, `author`, `format` |
| `stats` | `apps` (apps covered), `monetApps`, `colorApps`, `extraMonetIcons`, `aliases`, `aliasIcons`, `images`, `imageBytes`, `zipBytes`, `cover`, `dedupableApps` (apps `pack` would write as aliases), `oversizedImages`, `calendars` (complete calendars), `fallbackPictures`, `entryPoints` (activity names read), `extraColorIcons`, `layeredIcons`, `darkIcons` (colour icons with a dark version), `clocks`, `calendarBackgrounds`, `darkClocks`, `darkCalendars`, `darkCalendarBackgrounds` (those with a dark version), `dynamicApps` (apps with dynamic pictures), `categories`, `launcherKeywords` |
| `findings` | Each finding: `level` (`error` / `warning` / `note`), `code`, `path` (may be `null`), `message` |
| `apps` | The apps covered (with `--list` only) |

Codes and field names are stable between versions; `message` changes with the language and version.

## All findings

### Errors

| Code | Meaning | What to do |
|---|---|---|
| `escape` | A path starts with `/` or contains `..`, pointing outside the zip | Zip the files inside the folder again, or pack the folder with `pack` |
| `duplicate` | One path is in the zip twice | As above |
| `zip_size` | The zip is larger than 256 MB | Pack it with `pack`; it usually shrinks a lot |
| `too_many` | More than 20,000 icons, or 40,000 other pictures (layers, day icons, clock layers and the like); the rest aren't read | Remove duplicates with `pack` first; split the library if it is still too many |
| `no_icons` | No Monet or colour icon, of the library's own or through an alias: HomeTint and the community server refuse it | Add icons |
| `info_size` | The information file is larger than 1 MB and isn't read: the library loses its name, `id`, aliases and translations | Usually too many aliases: write fewer by hand |
| `info_json` | The information file isn't valid JSON | Check commas, quotes (straight ones) and the encoding (UTF-8) |
| `alias_count` | Aliases add more than 40,000 icons in all | Remove aliases from the information file's `aliases` (`unpack --expand-aliases` writes them out as copies) |
| `picture_bytes` | The pictures take more than 256 MB uncompressed | Pack it with `pack`, which makes them much smaller |

### Warnings

| Code | Meaning | What to do |
|---|---|---|
| `ignored` | A file isn't read: its name breaks a rule, it starts with `.` but is none of the names of [Library format §2.1](LIBRARY_FORMAT.md#21-file-locations) (such as `.iconback.png` or `.icon_01.png`), it is a widget size variant (`_2x2`), or it is a picture format HomeTint doesn't read (JPG, SVG and others) | Rename it as the message says, or convert it to PNG |
| `info_encoding` | The information file isn't UTF-8, so names and descriptions come out garbled | Save it as UTF-8 (Notepad: "Save as", encoding UTF-8) |
| `name` | `name` is missing; HomeTint shows the file name | Add a name |
| `field_type` | A text field holds a number, a list or the like | Write it as text in quotes |
| `too_long` | A text is over its limit and is cut | Shorten it (name and author 80 characters, description 500, version 20, licence 80) |
| `version` | `version` doesn't start with a number; versions can't be compared | Write it like `1.0` |
| `id` | `id` breaks the rules and is ignored | 3–100 letters, digits, `.`, `_` and `-`, starting and ending with a letter or digit |
| `homepage` | `homepage` isn't a full `https://` address | Write the full address |
| `shape` | `shape` is neither `keep` nor `system` | Pick one |
| `translations` | A translation is written wrongly, its language code isn't valid, or there are more than 40 languages (the rest aren't read) | See [the guide](CREATING_LIBRARIES.md#names-and-descriptions-in-several-languages) |
| `alias` | An alias names a package wrongly, or names itself | Write it as `"package": "package"` |
| `aliases` | `aliases` isn't an object, or has more than 20,000 valid entries | See [Aliases](#aliases-optional) |
| `image_bytes` | A picture is larger than 2 MB | Make it smaller, or pack with `pack` |
| `image_type` | The file isn't a PNG or WebP inside, whatever its name says | Export it as PNG again |
| `image_large` | A picture is larger than 4096 px | Make it smaller |
| `image_small` | A picture is smaller than 16 px | Use a larger one |
| `image_broken` | The PNG is damaged and can't be decoded | Export it again |
| `mono_square` | A Monet icon isn't square; HomeTint centres it on a square as wide as its longer side, so it no longer matches the 108 dp canvas | Export it square |
| `mono_opaque` | A Monet icon has no transparency HomeTint counts (alpha under 250, on a grid of about 32 × 32 points); HomeTint treats it as a picture and generates a shape | Export a white shape on transparency |
| `color_place` | Named like a colour icon but not in a package folder, so read as a Monet icon | Move it to `<package>/icon.png` |
| `package_name` | A folder name isn't a valid package name; its icon matches no app | Use the app's package name (case matters) |
| `activity_name` | The activity class name in a file name isn't complete; the icon matches no app (a colour one is read as a Monet icon) | Write the full class name, e.g. `com.example.app.MainActivity_monochrome.png` |
| `mono_twice`, `color_twice` | An app has two Monet (or colour) icons; only one is used | Remove one |
| `cover_twice` | Two covers (`cover.png` and `cover.webp`); HomeTint and the community server show the first | Remove one |
| `alias_chain` | The app an alias points to is an alias itself, so it does nothing | Point it to an app with pictures |
| `alias_target` | The app an alias points to has no pictures in the zip, so it does nothing | As above |
| `alias_own` | An app is an alias and has pictures of its own | Keep one of the two |
| `calendar_days` | A calendar doesn't have all 31 day icons, so none of them is used | Add the missing days (`.icon_1.png` to `.icon_31.png`) |
| `fallback` | `fallback` isn't an object, or its `scale` isn't a number from 0.01 to 2; read as 1 | Write it like `"fallback": {"scale": 0.8}` |
| `entry_points` | The entry points file isn't read (no information file, or not a JSON object), or some of its entries are ignored | Write it as `"package": ["full.activity.ClassName"]` next to the information file |
| `entry_points_size` | The entry points file is larger than 4 MB and isn't read | Keep only the packages the library needs |
| `layer_icon` | A layer (`.<stem>_foreground.png`) has no colour icon beside it, so it isn't used | Put the icon `<stem>.png` next to it |
| `dark_icon` | A dark picture (`.<stem>_dark.png`) has no picture beside it that it is the dark one of, so it isn't used | Put that icon, day icon, clock layer or calendar background next to it |
| `calendar_dark_days` | A calendar has dark versions of some of its 31 day icons only, so none of them is used | Add the missing days (`.icon_1_dark.png` to `.icon_31_dark.png`) |
| `pack_data` | `hometint-icon-pack.json` isn't read (no information file, or not a JSON object) | Write it as [Library format §2.10](LIBRARY_FORMAT.md#210-hometint-icon-packjson) shows |
| `pack_data_size` | `hometint-icon-pack.json` is larger than 4 MB and isn't read | Make it smaller |
| `pack_data_paths` | Paths in `hometint-icon-pack.json` name no icon in the library and are ignored | Fix the paths, or add the icons |
| `calendar_text` | `calendarText` in `hometint-icon-pack.json` has a key other than `weekday`, `date` and `shadow`, or a colour that isn't `#RRGGBB` or `#AARRGGBB`; it is ignored | Write it as [Library format §2.10](LIBRARY_FORMAT.md#210-hometint-icon-packjson) shows |
| `clock_data` | Clock layers (`.clock_<n>.png`) without an entry under `clocks`, so they aren't used | Add the clock to `clocks` |
| `clock_layers` | A layer `clocks` lists has no picture, or no hand turns: that set (or the clock) isn't used | Add the missing `.clock_<n>.png`, or fix the roles |
| `clock_count` | More than 64 clocks (in `clocks`, or with those aliases take): the rest aren't used | Keep the clocks that matter most |
| `calendar_count` | More than 256 calendars of one kind, or calendar backgrounds, with those aliases take: the rest aren't used | As above |
| `dynamic_count` | Dynamic pictures of more than 64 apps, or more than 64 of one app: the rest aren't used | Keep the pictures the app actually uses |
| `category_count` | More than 500 categories, or 60,000 icons in them: the rest aren't read | Merge categories |
| `special_count` | More than 200 launcher keywords: the rest aren't read | Keep the keywords that matter most |
| `icon_count` | With what aliases add, more than 20,000 icons: HomeTint keeps 20,000, aliases' last | Write fewer aliases, or split the library |

### Notes

| Code | Meaning |
|---|---|
| `top_folder` | Everything is in one folder; HomeTint reads it as the top |
| `side_file` | A file that isn't a picture (README and such) isn't read; `pack` keeps README, LICENSE, NOTICE, CHANGELOG and COPYING files |
| `hidden` | Hidden and system files (`.DS_Store`, `__MACOSX` and such, files starting with `.` that aren't pictures) aren't read |
| `no_info` | No information file: read as a System redraw zip (Monet icons only, named after the file). `init` or `pack` adds one |
| `format` | `format` is newer than this tool knows: checked by the rules it knows |
| `version` | No `version`; adding one lets versions be compared |
| `id` | No `id`; adding one lets a new version update the installed library |
| `license` | No `license`; the community server takes no library without one |
| `cleaned` | Control characters, invisible characters or extra spaces are removed from a text |
| `unknown_field` | A field HomeTint doesn't know, ignored. Your own fields are best named `x-…` |
| `png16` | A PNG with 16 bits per channel, read as 8 (`pack` converts it) |
| `mono_size`, `color_size` | A picture larger than HomeTint keeps (`pack` scales it first) |
| `color_square` | A colour icon that isn't square; HomeTint centres it on a transparent square (`pack` does it first) |
| `clock_dark`, `calendar_dark` | The app's icon has a dark version, its clock or calendar doesn't, so that stays light in dark mode |
| `calendar_text_dark` | A calendar background has a dark version, `calendarText` has no `dark` colours: the date on it is in light mode's |
| `calendar_icon` | A calendar (colour or Monet) for an app with no icon of that kind in the library: its day icons are used only when that app's icon of that kind comes from this library |
| `fallback_files` | `fallback` is written, but there are no fallback pictures (`.iconback_<n>.png`, `.iconmask.png`, `.iconupon.png`), so it does nothing |
| `clock_icon` | A clock for an app with no icon in the library, of its own or through an alias: launchers that don't turn hands show nothing for it |
| `clock_data` | `clocks` names an app with no clock layers; the entry is ignored |
| `entry_points_unused` | The entry points file names packages with no icon in the library; nothing uses their entry points (`pack` leaves them out) |

## Questions

**The terminal can't find `java`?**
Java isn't installed, or the terminal was opened before it was installed. Open a new terminal and run `java -version`.

**`check` says the zip's file names aren't UTF-8?**
Windows' own "Send to › Compressed folder" may write names in the system's code page, which HomeTint can't read. Zip
the folder with 7-Zip, or let `pack` make the zip.

**`check` says the zip has more than 60,000 entries?**
HomeTint and the community server refuse such a zip unread, folders counted. Unpack it and pack the folder with `pack`.

**Chinese messages are garbled in a Windows terminal?**
Use Windows Terminal, or run `chcp 65001` first; `--lang en` switches the messages to English.

**How long does packing take?**
Most of the time goes into PNG compression, on up to 8 CPU cores. A few hundred icons take seconds; over ten thousand
about a minute.

**Can a packed library be packed again?**
Yes; the result is the same or smaller.

**The check says something other than what the phone shows?**
Report it in [HomeTint's issues](https://github.com/ShiomiMio/HomeTint/issues) with the output of `check --json`.

## See also

- [Creating icon libraries](CREATING_LIBRARIES.md): making a library from scratch
- [Library format](LIBRARY_FORMAT.md): every rule in full
- [Community](COMMUNITY.md): uploading and sharing libraries

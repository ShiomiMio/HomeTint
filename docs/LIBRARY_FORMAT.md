# HomeTint icon library format specification

**English** · [简体中文](LIBRARY_FORMAT.zh-Hans.md) · [繁體中文](LIBRARY_FORMAT.zh-Hant.md) · [日本語](LIBRARY_FORMAT.ja.md)

If you are making an icon library for the first time, read [Creating icon libraries](CREATING_LIBRARIES.md) first.
To check a library against this specification, use the `check` command of the [library tools](LIBRARY_TOOLS.md).

## 1. Overview

An icon library is a zip archive that can contain two kinds of icons:

| Kind | Description | Where it is used |
|---|---|---|
| Monet icons | A monochrome layer, a white shape on a transparent background, tinted by HomeTint with the system theme colours | Home screen, home-screen folders and the dock |
| Colour icons | Ordinary full-colour app icons, the same as the icons in an icon pack | App drawer, search, recents; also on the home screen for apps without a Monet icon |

A library can contain only one of the two kinds, or both. Icons are matched to apps automatically by **package name**.

## 2. Zip structure

```
MyLibrary.zip
├── hometint-library.json        Library information
├── cover.png                    Cover (optional)
├── com.tencent.mm/              Folder named after the package
│   ├── monochrome.png           Monet icon
│   └── icon.png                 Colour icon
├── com.android.contacts/
│   └── com.android.contacts.activities.DialtactsActivity_icon.png
└── icons/
    └── star.png                 Monet icon not tied to any app
```

### 2.1 File locations

| Path | Meaning |
|---|---|
| `<package>/monochrome.png` | The app's Monet icon |
| `<package>/icon.png` | The app's colour icon |
| `<package>/<full activity class name>_monochrome.png` | The Monet icon of one entry point of the app |
| `<package>/<full activity class name>_icon.png` | The colour icon of one entry point of the app |
| `com.android.contacts/dialer_monochrome.png` | The Monet icon of the phone's dialer, the entry point of `com.android.contacts` whose activity class name contains `Dialtacts` or `Dialer` (its name differs between phones); on a phone without one, a Monet icon not tied to any app. Monet only: there is no colour form |
| `<package>/.icon_<day>.png` | The app's colour icon for one day of the month, 1 to 31 (calendars, section 2.4) |
| `<package>/.<full activity class name>_icon_<day>.png` | The same for one entry point of the app |
| `<package>/.monochrome_<day>.png`, `<package>/.<full activity class name>_monochrome_<day>.png` | The same as Monet icons (section 2.4) |
| `.iconback_<number>.png`, `.iconmask.png`, `.iconupon.png` (top level) | What icon packs made from the library draw for apps without an icon (section 2.4) |
| `hometint-entry-points.json` (top level) | The apps' entry points (section 2.5) |
| `<folder>/.<name>_icon.png` | A colour icon not tied to any app (section 2.6) |
| `<folder>/.<stem>_foreground.png`, `<folder>/.<stem>_background.png` | The layers of the adaptive colour icon `<folder>/<stem>.png` or `<folder>/.<stem>.png` (section 2.7) |
| `<folder>/.<stem>_dark.png` | The colour icon `<folder>/<stem>.png` or `<folder>/.<stem>.png` in dark mode (section 2.12) |
| `<package>/.icon_<day>_dark.png`, `<package>/.clock_<n>_dark.png`, `<package>/.calendar_background_dark.png` | The app's day icon, clock layer or calendar background in dark mode (section 2.12) |
| `<package>/.clock_<n>.png`, `<package>/.clock_mono_<n>.png` | The layers of the app's clock icon, colour and Monet (section 2.8) |
| `<package>/.calendar_background.png` | The app's calendar picture without the date (section 2.9) |
| `<package>/.dynamic_<name>.png` | A picture of the app's Huawei/Honor dynamic icon, such as a weather icon's (section 2.11) |
| `hometint-icon-pack.json` (top level) | Categories, icons for launcher keywords and clocks (section 2.10) |
| `cover.png` or `cover.webp` (top level) | The library's cover |
| Any other `.png` / `.webp` file | A Monet icon not tied to any app; users can pick it by hand on an app's page. One named after an app (`<folder>/<package>.png`, `<folder>/<package>_monochrome.png`) is that app's Monet icon, as in section 7 |

- When an app has several entry points (for example, Phone and Contacts belong to the same package), files named with
  the activity class name set each one separately. An entry point without a file of its own uses the `monochrome.png` /
  `icon.png` in the package folder.
- Colour icons of apps can only be in package folders; other images whose names don't start with `.` are always
  treated as Monet icons.
- Clocks and calendar backgrounds of one entry point use `.<full activity class name>_clock_<n>.png` and
  `.<full activity class name>_calendar_background.png`.
- `_<number>x<number>` in a file name (for example `icon_2x2.png`) marks a widget size variant; such files are ignored.
- Other files whose names start with `.`, and the `__MACOSX` folder, are ignored.

### 2.2 Top level

All files should be directly at the top level of the zip.
If the enclosing folder was compressed along with them (all files are inside one folder, and the information file is
in it too), HomeTint treats that folder as the top level. Entries for folders (empty ones too)
and the `__MACOSX` folder don't count.

### 2.3 Path rules

- Folders are separated by `/`; `\` is treated as `/`.
- If even one file's path starts with `/` or contains a `..` segment (pointing outside the zip), the whole zip is
  refused.
- If the same path appears twice (paths that are the same once `\` is treated as `/` count too), the whole zip is
  likewise refused.
- Paths may not contain empty or `.` segments, control characters or invisible characters (those that change text
  direction or hide text), and are at most 240 characters long. Files that break these rules are ignored.
- Package names must be valid Android package names (at least two segments, each starting with a letter and containing
  only letters, digits and underscores).
- Activity class names must be full Java class names (for example `com.example.app.MainActivity`).

### 2.4 Icon pack extras: calendars and fallback

These files (sections 2.4 to 2.11) keep in a library what an icon pack holds besides an icon for each app, so the icon
packs and Huawei/Honor themes HomeTint makes from the library have it too. HomeTint writes them when it converts an icon
pack or a theme into a library; nothing else uses them. On HyperOS, the icons the LSPosed edition writes into the
applied theme also take a library's calendars and clocks (sections 2.4 and 2.8) as live icons, and so do the
launchers the LSPosed edition applies libraries in itself (Pixel Launcher, AOSP Launcher3, ColorOS / OxygenOS; One UI
Home and vivo's launcher: colour calendars, where an icon pack is in use). Versions of HomeTint before 1.0.2 ignore the files (their names
start with `.`), versions before 1.0.3 also ignore Monet day icons and sections 2.6 to 2.10, and versions up to 1.0.4
also ignore section 2.11 and `calendarText` (section 2.10). Versions up to 1.0.7 also ignore section 2.12, and versions up to
1.1.0-beta.4 its dark clocks and calendars.

**Calendars.** `<package>/.icon_1.png` to `<package>/.icon_31.png` are the app's colour icon for each day of the month;
launchers that show calendar icons show the day's one. All 31 are needed, otherwise none is used. They are used where
the app's colour icon in an icon pack comes from this library, and follow the image requirements of colour icons.
`<package>/.monochrome_1.png` to `.monochrome_31.png` are the same as Monet icons (an icon pack's themed calendar), with
the image requirements of Monet icons, used where the app's Monet icon comes from this library. Huawei/Honor themes get
those of one calendar (section 10). At most 256 calendars of each kind are used, those aliases take (section 4.3)
after the library's own.

**Fallback.** What colour icon packs draw for an app they have no icon for:

| File | Meaning |
|---|---|
| `.iconback_1.png` … `.iconback_32.png` | Back plates; each app gets one of them, always the same one |
| `.iconmask.png` | Mask: its opaque parts are cut out of the app's own icon |
| `.iconupon.png` | Drawn on top |

The app's own icon is drawn at the size `fallback.scale` gives (section 4.5). At least one of the files is needed. In an
icon pack they become its `iconback`, `iconmask`, `iconupon` and `scale`, as ADW icon packs write them, and launchers
use them for apps the pack has no icon for. A pack made from all applied libraries takes the first one that has them.

Where `fallback.scale` is as large as the square the mask leaves clear, the app's icon is meant to fill that shape. Icon
packs then name a `scale` 6 % larger, so that no edge of the back plate shows around it, and HomeTint draws icons of other
outlines to fit: one with a plate of its own fills the shape, a logo without one stands on the back plate. The pack
HomeTint installs on the phone has such icons of its apps drawn in; a pack saved or shared has none.

### 2.5 Entry points `hometint-entry-points.json`

Icon packs name each icon by an app's entry point (activity), while libraries name it by package. For an app that is
not on the phone a pack is made on, HomeTint finds its entry points here, so the pack covers that app too:

```json
{
  "com.tencent.mm": ["com.tencent.mm.ui.LauncherUI"],
  "com.android.contacts": ["com.android.contacts.activities.PeopleActivity", "com.android.dialer.DialtactsActivity"]
}
```

- Keys are package names; values are lists of full activity class names (section 2.3). Invalid entries are ignored.
- At most 4 MB and 60,000 entry points.
- Apps on the phone don't need it: HomeTint reads their entry points from the system.
- Without it, an app that is not on the phone gets only its Monet icon in a pack made there (in the themed-icon map,
  which names packages); its colour icon `<package>/icon.png` is left out, because appfilter names entry points.
  Icons named by entry point (`<package>/<full activity class name>_icon.png`) name theirs themselves.

### 2.6 Colour icons not tied to any app

`<folder>/.<name>_icon.png` is a colour icon users can pick by hand on an app's page, like a Monet icon not tied to any
app; `<name>` is shown as its name (its first 120 characters), at most 200 characters, and may not start with `.` or `_`. Any folder works
(HomeTint writes `icons/`).
Icon packs keep such icons for no app in their list of icons to pick (drawable.xml).

### 2.7 Adaptive colour icons

`<folder>/.<stem>_foreground.png` and `<folder>/.<stem>_background.png` are the layers of the colour icon
`<folder>/<stem>.png` (an app's: `<stem>` is `icon` or `<full activity class name>_icon`) or `<folder>/.<stem>.png`
(section 2.6). Each layer is a full adaptive icon layer, 108 dp, of which the icon shows the middle 72 dp; either may be
missing. The colour icon itself stays the flat picture every reader uses. Icon packs made from the library draw the icon
as an `<adaptive-icon>` of the layers, so launchers give it their icon shape; so does the module on Pixel Launcher and
AOSP Launcher3 for icons cut to that shape. Huawei/Honor themes get them as `<name>/foreground.png` and
`<name>/background.png`, unless the theme's fallback would alter them (section 10).

For example, `com.example/.icon_foreground.png` and `com.example/.icon_background.png` are the layers of
`com.example/icon.png`, and `icons/.star_icon_foreground.png` those of `icons/.star_icon.png` (one leading dot, never
two). Layers follow their icon: an alias (section 4.3) that uses the icon uses them too.

### 2.8 Clocks

`<package>/.clock_<n>.png` (`<n>` from 1 to 16, drawn from 1 up) are the layers of the app's colour clock icon, each a
picture like the colour icon: icon packs inset every colour layer, the background too, by a sixth on each side, into
the middle 72 dp of the 108 dp adaptive icon that launchers show. `<package>/.clock_mono_<n>.png` are those of its Monet
clock icon: 108 dp canvases like Monet icons, used as they are.
What each layer is and the time the pictures show are in `hometint-icon-pack.json` (section 2.10); layers without an
entry there are not used. The app's colour or Monet icon stays the picture readers that don't know clocks use. Icon
packs made from the library turn the hands with the time (`<dynamic-clock>`, and the themed clock of Android 13 and
later), and so do the icons the LSPosed edition writes on HyperOS (hour and minute hands, with the layers above them
over the hands; a second hand is left out, as HyperOS draws icons again only once a minute); Huawei/Honor themes get a
dial and each hand pointing at 12 (`dynamic_icons/<package>/ic_deskclock_*.png`; a Monet clock drawn in the
wallpaper's colours).
At most 64 clocks are used, those aliases take after the library's own.

### 2.9 Calendar backgrounds

`<package>/.calendar_background.png` is the app's calendar picture without the date, which the launcher draws on it, as
Huawei/Honor themes have it (`dynamic_icons/<package>/calendar_background.png`). Themes made from the library use it,
and on HyperOS the icons the LSPosed edition writes, on which the launcher writes the date and the weekday in the
colours of `calendarText` (section 2.10); it follows the image requirements of colour icons. At most 256 are used, those aliases take after the library's
own.

### 2.10 `hometint-icon-pack.json`

What a library keeps of an icon pack besides pictures. A JSON object encoded in UTF-8, at most 4 MB:

```json
{
  "categories": [
    { "title": "System", "icons": ["com.android.settings/icon.png", "icons/.star_icon.png"] }
  ],
  "special": { ":BROWSER": ["icons/.browser_icon.png", "icons/browser.png"] },
  "clocks": {
    "com.google.android.deskclock": {
      "layers": ["background", "hour", "minute", "second"],
      "monoLayers": ["hour", "minute"],
      "default": [10, 10, 30]
    }
  },
  "calendarText": { "weekday": "#FFEE674B", "date": "#FF353535" }
}
```

- `categories`: the icons to pick by hand, in the icon pack's order and categories (its drawable.xml). `title` is the
  category's name (at most 80 characters), `""` for icons listed before any category; `icons` are paths of icons in the zip, Monet or colour.
  An icon may be in several categories. At most 500 categories and 60,000 entries.
- `special`: icons for launcher keywords, which icon packs name instead of an app (`:BROWSER`, `:CAMERA`,
  `:LAUNCHER_ACTION_APP_DRAWER` and so on; a Honor theme's `:CAMERA.png`). A keyword is `:` followed by a capital letter
  and at most 63 capital letters, digits and `_`; its value is at most 2 icons (colour and Monet). At most 200 keywords.
- `clocks`: by app (a package name, or `package/full activity class name`), what the layers of section 2.8 are:
  `layers` for `.clock_<n>` and `monoLayers` for `.clock_mono_<n>`, in order, each `background` (an adaptive icon's
  background), `static` (drawn as it is), `hour`, `minute` or `second` (a hand, which turns about the middle; any other
  value is read as `static`); and
  `default`, the time the pictures show as `[hour 0–11, minute, second]`. A clock needs a hand and an image for every
  layer it lists. At most 64 clocks are read; an alias that takes a clock (section 4.3) takes its entry too.
- `calendarText`: the colours of the text Huawei's and Honor's launchers draw on calendars, as a theme gives them
  (`calendar_dynamic`, `calendar_dynamic_date` and `calendar_dynamic_shadow`): `weekday`, `date` and `shadow`, each
  `#RRGGBB` or `#AARRGGBB` (`#RGB` and `#ARGB` too). Themes made from the library use them, and so do the icons the
  LSPosed edition writes on HyperOS; a colour not given is the launcher's own. `dark` in it, an object of the same
  colours, is for calendar backgrounds in dark mode (section 2.12); one not given there is the same as in light mode.
- Paths that name no icon in the zip, and invalid entries, are ignored.

### 2.11 Dynamic pictures

`<package>/.dynamic_<name>.png` is a picture Huawei's and Honor's launchers draw on the app's icon where the app tells
them to, under the name the app gives it, as themes have it (`dynamic_icons/<package>/<name>.png`): the weather app's
`sunny`, `most-cloudy-night`, `ic_weather_background` and so on. `<name>` is a lower-case letter or digit followed by
at most 63 lower-case letters, digits, `_` and `-`, and does not end in `_icon`, `_icon_foreground` or
`_icon_background` (those are colour icons not tied to any app and their layers, sections 2.6 and 2.7). Clocks and calendars have sections of their own (2.4, 2.8, 2.9); their
pictures are not written this way. Only themes made from the library use these pictures; they follow the image
requirements of colour icons. At most 64 pictures of an app and the pictures of 64 apps are used, those aliases take
after the library's own.

### 2.12 Pictures for dark mode

`<folder>/.<stem>_dark.png` is the picture for dark mode of the colour icon `<folder>/<stem>.png` (an app's: `<stem>`
is `icon` or `<full activity class name>_icon`) or `<folder>/.<stem>.png` (section 2.6), named as its layers are
(section 2.7). For example, `com.example/.icon_dark.png` is that of `com.example/icon.png`, and
`icons/.star_icon_dark.png` that of `icons/.star_icon.png`. It follows the image requirements of colour icons; one
beside no colour icon is not used. The colour icon itself stays the picture every reader uses.

Clocks and calendars have theirs the same way, each named after the picture it is for: `<package>/.clock_<n>_dark.png`
(a colour layer, section 2.8), `<package>/.icon_<day>_dark.png` (a day icon, section 2.4) and
`<package>/.calendar_background_dark.png` (section 2.9), with `<full activity class name>_` after the `.` for an entry
point. A clock layer without one is the same in both modes, so hands that suit both need no second picture. A calendar
needs all 31, otherwise none is used. A clock's dark layers show the same time as the light ones and are drawn on the
same canvas. An app's dark icon doesn't stand in for them: without them its clock or calendar stays light in dark mode.

With the module, HomeTint draws them in place of the light pictures while the launcher is in dark mode. Icon packs made from the
library carry it as the `-night` resource of the icon's drawable, which launchers take in dark mode. An alias
(section 4.3) that uses the icon uses it too. Huawei/Honor themes have no dark icons. HomeTint keeps the dark pictures
of an icon pack (its `-night` drawables, and drawables in XML whose colours change in dark mode) and of a HyperOS theme
(its `nightmode/` icons), but not yet a theme's dark clocks and calendars. Monet icons need none: they take the wallpaper's colours in both modes.

HomeTint keeps an icon's layers and dark picture with its picture: of two apps with the same `icon.png` and different
layers or dark pictures, both get the first one's in the zip.

## 3. Image requirements

| | Monet icons | Colour icons |
|---|---|---|
| Format | PNG or WebP | PNG or WebP |
| Size | Square, 432 px recommended | Square, 192–512 px recommended |
| Content | White shape, transparent background; the canvas corresponds to a 108 dp adaptive icon, with the shape within about the central 40% | Ordinary colour icon; may have transparent areas |

- Images whose declared width or height exceeds 4096 px are refused; images smaller than 16 px are ignored.
- A single image must not exceed 2 MB uncompressed.
- HomeTint redraws every image and saves it as its own PNG: Monet icons at most 432 px, colour icons at most 512 px;
  non-square colour icons are centred on a transparent square canvas. Other data in the original file (metadata,
  extra chunks and so on) is not kept.
- A Monet icon without transparent areas is treated as a colour picture, and a monochrome shape is generated from it
  automatically. Transparent means alpha under 250, looked for on a grid of about 32 × 32 points over the image: a
  picture that is 98% opaque everywhere counts as having none.
- A Monet icon that isn't square is centred on a square as wide as its longer side, so its canvas no longer matches the
  108 dp of an adaptive icon.
- PNGs may use any standard colour type: palette (with or without transparency), greyscale, greyscale with alpha, RGB,
  RGBA, at bit depths 1–8. When HomeTint exports a library, it losslessly picks the smallest type for each image (an
  image that names its own colour profile, as a theme's Display P3 pictures do, keeps its pixels and profile as they
  are, without its other data); readers need to support all types.

## 4. Information file `hometint-library.json`

A JSON object encoded in UTF-8, at most 1 MB.

```json
{
  "format": 2,
  "name": "Sea Salt Icons",
  "id": "io.github.yourname.seasalt",
  "author": "Your name",
  "description": "A set of blue icons.",
  "version": "1.2",
  "license": "CC BY-NC 4.0",
  "homepage": "https://example.com/icons",
  "shape": "system",
  "translations": {
    "zh-CN": { "name": "海盐图标", "description": "一套蓝色调的图标。" },
    "ja": { "name": "シーソルトアイコン" }
  },
  "aliases": {
    "com.tencent.mm.lite": "com.tencent.mm"
  }
}
```

### 4.1 Fields

| Field | Type | Required | Description |
|---|---|---|---|
| `format` | Integer | Yes | Always `2` (read as `2` when missing) |
| `name` | Text | Yes | Name, up to 80 characters |
| `id` | Text | No | The library's identity, the same in every version; see 4.4 |
| `author` | Text | No | Author, up to 80 characters |
| `designer` | Text | No | Who drew the icons, when not the author (a Huawei/Honor theme's designer), up to 80 characters |
| `description` | Text | No | Description, up to 500 characters; line breaks allowed |
| `version` | Text | No | Version, up to 20 characters; for how versions are compared, see 4.4 |
| `license` | Text | No | Licence, for example `CC BY 4.0` or `All rights reserved`, up to 80 characters |
| `homepage` | Text | No | Homepage of the author or project; must be a full address starting with `https://`, up to 300 characters |
| `shape` | Text | No | Suggested shape for colour icons: `keep` (keep the original shape, default) or `system` (crop to the system icon shape). Users can still change it when they apply the library |
| `translations` | Object | No | Name and description in other languages; see 4.2 |
| `aliases` | Object | No | Lets other apps use the same icons; see 4.3 |
| `fallback` | Object | No | The size of the app's icon in the fallback; see 4.5 |

- Control characters, and invisible characters that change text direction or hide text, are removed from text; runs of
  whitespace are merged; whatever exceeds the length limit is cut off.
- When a field's value is invalid (for example, the homepage is not an https address), only that field is ignored; the
  rest of the library imports as usual.
- Unknown fields are always ignored. When HomeTint exports a library it also writes `app` and `app_version`, for
  reference only; they are not used when reading.

### 4.2 `translations`

```json
"translations": {
  "zh-TW": { "name": "海鹽圖示", "description": "一套藍色調的圖示。" },
  "zh-CN": { "name": "海盐图标" }
}
```

- Keys are language codes: `en`, `en-GB`, `ja`, `zh-CN`, `zh-TW`, `zh-HK`, `zh-Hant` and so on. Case does not matter,
  and `_` is the same as `-`.
- Values may contain `name` and `description`, either of which may be left out; the length limits are the same as for
  the main fields. At most 40 languages.
- HomeTint chooses by the app's current language: the exact same language and region → the same language and script
  (Simplified: zh-CN, zh-SG, zh-Hans; Traditional: zh-TW, zh-HK, zh-MO, zh-Hant) → the same language → the main fields.
  When the main fields are in Chinese, they are chosen over a translation in the other Chinese script.
- Once the user renames a library, the name the user gave is shown and the translated names are no longer used.

### 4.3 `aliases`

```json
"aliases": {
  "com.tencent.mm.lite": "com.tencent.mm",
  "com.example.beta": "com.example"
}
```

- The key is the app that uses the icons (a package name, or `package/full activity class name`); the value is the app
  that provides them.
- The app in the key uses all icons (Monet and colour) of the app in the value, with their adaptive layers (section
  2.7). Only exactly the same form is matched: with the value `com.example`, `com.example/monochrome.png` and
  `com.example/icon.png` are used.
- It also takes the value app's calendars (colour and Monet, section 2.4), clock (section 2.8, with its entry under
  `clocks` in `hometint-icon-pack.json`), calendar background (section 2.9) and dynamic pictures (section 2.11, as a
  whole; a key that is an entry point gives them to its package, when the package has none and no alias of its own),
  each kind only where it has none of its own: an alias with its own colour calendar keeps it and still takes a Monet
  calendar it lacks. What aliases take
  counts toward the limits of those sections after the library's own. Versions of HomeTint before 1.0.4 give an alias
  only icons and layers.
- Entries whose key is the same as their value, or that are not in a valid form, are ignored. At most 20,000 entries.
  A zip whose aliases add more than 40,000 icons in all is refused, by HomeTint and the community server alike.
- Aliases do not chain: the value must be an app with images in the zip. If the value is itself an alias, or has no
  images in the zip, the entry has no effect.
- When HomeTint exports a library and all icons (Monet and colour) of an app are exactly the same as those of an
  earlier app, and so are its calendars, clock, calendar background, dynamic pictures, layers and dark pictures (or, like that app, it
  has none), only
  that earlier app's images are saved and this app is written as its alias, without its own copies of those files, to
  make the zip smaller. An app with two icons of one kind is compared by the one readers use, the first in the zip.
  The `pack` command of the [library tools](LIBRARY_TOOLS.md) writes aliases automatically by the same rule, and
  `unpack --expand-aliases` turns aliases back into copies of the images.

### 4.4 `id` and versions

- `id` identifies a library; all its versions use the same `id`. It may contain only letters, digits, `.`, `_` and
  `-`, is 3–100 characters long, and starts and ends with a letter or digit; when it is invalid, the field is ignored.
  A reversed domain plus a name is recommended (such as `io.github.username.name`). Libraries created in HomeTint
  automatically use `hometint-` followed by 16 hexadecimal digits.
- `version` is used to tell newer from older: the leading numbers are split at `.` and compared segment by segment (a
  missing segment counts as 0, `2` is the same as `2.0`, `1.10` is newer than `1.9`); when the numbers are the same, a
  version without a suffix is newer than one with a suffix (`1.2` is newer than `1.2-beta`), and two suffixes are
  compared as text; a leading `v` or `V` is ignored. Versions that don't start with a number are not compared.
- When you create a library in HomeTint, `name`, `author`, `version` and `description` are filled in directly,
  `license`, `homepage` and `shape` are under "Advanced options", and `id` is generated automatically; `translations`,
  `aliases` and a custom `id` are available only by editing the information file.

### 4.5 `fallback`

```json
"fallback": { "scale": 0.75 }
```

- `scale`: the size of the app's own icon in the fallback of section 2.4, as a fraction of the icon, from 0.01 to 2;
  1 when left out. Other values are ignored.
- Without the fallback's files (section 2.4) the field does nothing.

## 5. Compatibility

The format evolves by the following rules, so that newer and older versions can read each other's libraries:

1. **Fields are only added; the meaning of existing fields does not change.** Adding fields does not change `format`.
2. **Unknown fields are always ignored.** When an older HomeTint reads a library with new fields, it ignores them and
   uses the rest as usual (for example, an older version that doesn't know `translations` shows the name in the main
   fields; one that doesn't know `aliases` gives the alias apps no icons, but no error occurs).
3. **`format` is raised only when the meaning of an existing field must change.** A reader that meets a higher
   `format` reads as much as it can by the rules it knows, and does not refuse the import.
4. **Icons are written only the way section 2 describes.** There will be no location of an app's icon that only newer
   versions can find, and older versions will not mistake colour icons for Monet icons. Colour icons not tied to any app
   (section 2.6) and the files beside the icons (sections 2.4, 2.7 to 2.12) have names starting with `.`, which older
   versions ignore.
5. **Zips without an information file can be imported.** They are read in the folder layout of System redraw; see
   section 7.

Authors who need extra information for their own use can write it in any field that does not conflict with this
specification; names starting with `x-`, such as `x-source`, are recommended, so they never clash with future fields.

## 6. Security

When HomeTint imports a library:

- **It reads, never runs.** Nothing in the zip is run as code or a script, and nothing is written to a location the zip
  specifies. Icons are saved by their content in HomeTint's own folder.
- **Sizes are limited.** The zip is at most 256 MB with at most 60,000 entries, folders counted, and its pictures at
  most 256 MB uncompressed (a zip with more is refused); at most 20,000 icons and 40,000 other pictures (sections 2.4
  and 2.7 to 2.12) are read; a zip whose aliases would add more than 40,000 icons is refused, and of the
  icons, the library's own and its aliases' together, 20,000 are kept, its own first; a single image is at most 2 MB
  uncompressed; the information file is at most 1 MB and the entry points file at most 4 MB; images whose declared size
  exceeds 4096 px are not decoded.
- **Paths that leave the zip are refused.** A zip containing a path that points outside it (starting with `/` or
  containing `..`) is refused as a whole, for icon libraries and backups alike.
- **Names are checked.** Paths, package names and activity class names must follow the rules in section 2.3; other
  invalid entries are ignored. These names appear in the configuration HomeTint passes to the launcher, and the rules
  keep names from being used to slip in extra content.
- **Images are redrawn.** Every image is decoded and encoded again; other data in the original file is neither kept
  nor passed to the launcher or the system.
- **Text is cleaned.** Control characters and invisible characters are removed from texts such as the name, author and
  description, and their length is limited.
- **Addresses are shown, never opened automatically.** The homepage must be an https address; it is shown in full in
  the import preview and opens in a browser only when the user taps it.
- **Preview first, install after.** Before import, the library's information and all its icons are shown; it is
  installed only after the user confirms.
- **Settings that need root are left alone.** Neither importing a library nor restoring a backup turns on features that
  need root access, such as "Use colour icons in system screens".

## 7. Zips without an information file (System redraw layout)

A zip without `hometint-library.json` is read in the folder layout of System redraw, with Monet icons only and the
zip's file name as its name:

- `<package>/monochrome.png`, `<package>/<Activity>_monochrome.png`;
  `com.android.contacts/dialer_monochrome.png` stands for the dialer entry point;
- images named after a package, for example `com.tencent.mm.png`;
- all other images as icons not tied to any app.

Community servers don't accept such zips (`no_info`).

If a zip has `hometint-library.json` but its content is not valid JSON, HomeTint still reads it with the file locations
of section 2, uses the zip's file name as the name, and says in the import preview that the information file could
not be read.

## 8. Import process

1. The user chooses a zip in HomeTint, or shares it to HomeTint from another app.
2. HomeTint shows a preview: name, author, version, description, licence, homepage, the number of icons of each kind,
   the number of apps on this device it can be used for, and all icons.
3. After the user taps "Install", the library is installed, switched off by default.
4. When the user switches the library on, they choose the shape of colour icons, and whether to replace apps that have
   been set individually.

## 9. Updates

- When an imported library has the same `id` and author as an installed one (or comes from the same community entry), the preview
  shows the old and new versions, and after confirmation the library is updated in place:
  all icons are replaced with the new version's; the switch state, the colour icon shape chosen when it was applied, its
  position in the list and the name the user gave it are kept; apps set individually to an icon from this library
  switch to the icon of the same app (failing that, of the same name) in the new version, and stay as they are when the
  new version has none. A library with only Monet icons that gets its first colour icons this way is switched off, as
  the user hasn't chosen their shape yet.
- When the `id` is the same and the author isn't (anyone can write an `id`), the preview offers the update, but installs
  the zip as a new library by default.
- When the new version is older than the installed one, the preview points this out, and the update is still possible.
  The user can also choose "Install as a new library".
- For a library without an `id` whose name and author both match those of an installed library (also without an `id`),
  the preview offers "Update … instead"; by default it is still installed as a new library.
- Every update can be undone, restoring the library and settings as they were before the update.
- Libraries made in HomeTint or converted from an icon pack can be generated again from their original source as a new
  version; for those converted from an icon pack, HomeTint says a new version is available once the icon pack app's
  version changes.

## 10. Icon packs and Huawei/Honor themes

HomeTint converts libraries, icon packs and Huawei/Honor themes (.hwt, Honor's also .hnt) into each other through
this format. What each
part of a library becomes:

| Library | Icon pack | Huawei/Honor theme |
|---|---|---|
| Colour icon of an entry point | appfilter item | `<full activity class name>.png`, and `<package>.png` when nothing is for the package (below) |
| Colour icon of a package | appfilter item for each entry point known (section 2.5) | `<package>.png` |
| Monet icon | grayscale_icon_map, and `<monochrome>` of an adaptive icon | Drawn in the wallpaper's colours where the app has no colour icon |
| Icons not tied to any app, categories (2.6, 2.10) | drawable.xml | — |
| Calendar day icons (2.4) | calendar items; Monet: calendar items of tinted icons in a Monet pack, a themed-icon map array in a colour pack | `dynamic_icons/com.android.calendar/calendar<d>.png` (below) |
| Fallback (2.4, 4.5) | iconback, iconmask, iconupon, scale | icon_background_NN, icon_mask, icon_border (without a fallback: icon_mask, below) |
| Adaptive layers (2.7) | `<adaptive-icon>` | `<name>/foreground.png`, `background.png` (below) |
| Clocks (2.8) | `<dynamic-clock>`; Monet: themed clock | `dynamic_icons/<package>/ic_deskclock_*.png`; Monet: drawn in the wallpaper's colours |
| Calendar backgrounds (2.9) | — | `dynamic_icons/<package>/calendar_background.png` |
| Calendar text colours (2.10) | — | launcher modules `com.huawei.android.launcher`, `com.hihonor.android.launcher` (`theme.xml`) |
| Dynamic pictures (2.11) | — | `dynamic_icons/<package>/<name>.png` |
| Dark mode pictures (2.12) | The `-night` resource of the icon's, day icon's or clock layer's drawable | — |
| Launcher keywords (2.10) | appfilter `:KEYWORD` items | `:KEYWORD.png` |
| Name, author, designer, description | App name and strings | description.xml |

- An icon pack HomeTint makes of one library also carries the whole library in `assets/hometint-icons.json`, so
  converting it back gives the same library, with what the table shows as "—" and the fields packs have no place for
  (translations, licence, homepage, `id`, `shape`, colour icons of packages whose entry points are unknown). The pack
  shows the library's name and description in the phone's language; converted back, the library has its own again.
- A Huawei/Honor theme HomeTint makes of a library likewise holds the library in its icons module
  (`hometint/library.zip`, stored, with `hometint/library.json`: the SHA-256 of the module's other files' names and
  CRC-32s), which the launchers don't read: converting the theme back gives the same library. A theme written over
  another one gives the library with that theme's icons for apps the library has none for. A module changed since
  (by another tool) is read as a theme. With Settings › Make › Conversion › Only what takes effect, neither icon packs nor
  themes carry the library.
- An icon pack names an app's icon by each of its entry points: those this phone has, and for other apps and other
  entry points the ones the entry points file (section 2.5) keeps. Entry points stay with packs only: a theme names
  one entry point's icon at most (below).
- An icon pack of several libraries carries no copy of them. Each app has the one drawable launchers take, so a clock's
  or layered icon's own flat picture, the other kind of a keyword's icon and calendar backgrounds stay behind; colour
  icons of apps a Monet pack gives Monet icons come back as icons to pick.
- Launchers show a pack's pictures as they are and give only adaptive icons their icon shape. So the colour icons of a
  library that are cut to the system icon shape (`shape` is `system`, or it was chosen when the library was applied),
  calendars' day icons and launcher keywords' icons included, are adaptive icons that fill the shape in a pack: the
  opaque part of the icon, what is clear in it filled in the colours along its edge. A pack without the library in it
  gives these icons when it is converted back.
- Themes have no Monet icons. They have one picture for each hand, pointing at 12 (a clock read from a theme shows
  12:00 by default): layers drawn above the hands are drawn under them, and a second hand of one kind is left out. The
  launchers turn a clock only with its dial, hour hand and minute hand, so a clock without an hour or a minute hand is
  not written to a theme (the app gets its icon), and one without fixed layers gets a clear dial. Near the theme's
  limits (below) a clock's dial and hands, and an icon's two layers, are written whole or not at all. Huawei's launcher
  draws its fallback back plates by its own rule, so an app may get another of them than in an icon pack.
- Huawei's launcher draws an app's own icon in the fallback at the size that fills what `icon_mask.png` covers, not at
  `fallback.scale`: a library read from a theme gives `scale` that size (a library's 0.75 may come back as 0.66, for
  example), so icon packs made from it look as the theme does.
- Huawei's and Honor's launchers draw a theme's icon over the whole icon size and give it no shape. So what HomeTint
  draws in the phone's icon shape fills the middle 172 of 192 pixels, as the icons of their own themes do: Monet
  icons, at the sizes set in HomeTint, and the colour icons of a library whose `shape` is `system`, with its calendar
  pictures, clock dials and launcher keywords. Other colour icons go in as they are.
- They cut apps' own adaptive icons, and a theme's layers, only to `icon_mask.png`. A library without a fallback gives a
  theme the phone's icon shape as `icon_mask.png`, and `hometint/icon_mask.json` with that file's SHA-256: read back, that
  mask is no fallback. A fallback without a mask gets that shape too, as large as the app's icon in it. Layers go
  through the whole fallback, so they are written only where it leaves them as they are: no back plate, nothing on top,
  and a mask that covers at least 88 % of its picture's width. Elsewhere, also in a theme written over, the icon is only
  its flat picture, which is drawn as it is. A theme HomeTint wrote icons into before that has no such look at all
  gets the shape when it is written again.
- They show `dynamic_icons/com.android.calendar/calendar<d>.png` on day `<d>` of the month when that calendar has no
  background. A theme gets the 31 day icons of one calendar there: one under a name Huawei's and Honor's themes give
  calendars first, then one of an app on the phone; Monet ones only where the calendar has no colour icon. Reading a
  theme, 31 such pictures become day icons (section 2.4); fewer, or beside a background, they stay dynamic pictures
  (section 2.11).
- Reading a HyperOS theme, its `nightmode/` icons become the icons' dark pictures (section 2.12); its icon shape
  (`ConfigIconMask` in the icons module's `transform_config.xml`, an SVG path) becomes the fallback's mask when it has
  no `icon_mask.png`. An icon it has only in layers (`<name>/0.png`, `1.png` to `4.png`) becomes an icon with its
  layers (section 2.7): the first the background, the others together the foreground. Its live icons (`layer_animating_icons/`, `animating_icons/`, `fancy_icons/`; the icons module's
  first, then the dynamicicons module's) are read as HyperOS draws them, every layer in order (of a layered one, the middle
  two thirds, which are what shows): a clock (hands turning
  about the middle at any time they show, a second hand too) becomes a clock with its layers as they are and that time
  (section 2.8), and a theme its dial and hands pointing at 12; a calendar of 31 day pictures becomes 31 day icons
  (section 2.4), its other layers a calendar background (section 2.9), and the colours of its weekday and date text
  `calendarText` (section 2.10). In the intermediate Huawei theme, what Huawei's has no place for goes in
  `hometint/<package>/` and `hometint/hometint-icon-pack.json` of the icons module. A live icon with anything else
  (other text, variables, sized pictures; a hidden picture is only passed over) is left out; a weather icon keeps its still picture.
- Reading an OriginOS theme, its live icons (`icons/dynamic_icon/<package>/`, with `manifest.xml`) become a clock
  (`enableClock`: `clock_dial`, `clock_hour`, `clock_minute` and with `enableSecond` `clock_dial_center`, placed by
  their offsets from the dial's middle and turned from 6 to 12), 31 day icons (`dateimage`: `1.png` to `31.png`) or a
  calendar background (`calendar_bg`) with `weektextcolor` and `datetextcolor` as `calendarText`; a weather icon's
  pictures (`dynamic_weather_*.png`) are kept as dynamic pictures (section 2.11).
- Reading a MagicOS theme, a calendar's `ic_calendar_background.png` and a clock's `ic_deskclock_background.png`
  (squares the launcher cuts to the theme's `icon_mask.png`) are cut to that mask: the calendar's takes the place of
  its `calendar_background.png`, which the launcher uses only without it, and the clock's dial is drawn on it.
- Huawei's and Honor's launchers look up `<full activity class name>.png` only for an entry point that has an icon of
  its own, else `<package>.png`: Contacts, which shares its package with Phone, is found by its package. So when
  nothing in the library is for an entry point's package, its icon is also written as `<package>.png`: that of the
  first of the package's entry points without an icon of its own on the phone that writes the theme, else of the
  first (not Phone's, which shares the package with Contacts).
- A system app's icon is also written under the names Huawei's and Honor's themes give that kind of app (Contacts,
  Phone, Messages, Camera, Gallery, Calendar, Clock, Calculator, Files and so on) when nothing in the library is under
  them: a Google Contacts icon also becomes `com.android.contacts.png`, `com.huawei.contacts.png` and
  `com.hihonor.contacts.png`, a Phone icon `com.android.contacts.activities.DialtactsActivity.png`; clocks and calendar
  backgrounds go under those packages too. Reading a theme, an icon named by an activity class is that entry point's of
  the app on the phone, else of the package whose icon the theme has under a shorter name
  (`com.android.stk.StkLauncherActivity2.png` beside `com.android.stk.png`), and Phone's of Android Contacts' package;
  others named by a class alone are left out. The same picture under several of those names is one icon
  (a package's own picture stays an icon of its own even when one of its entry points has the same: the app may have
  entry points the theme doesn't name); the icon of a Huawei or Honor system app that is not on the phone goes to the
  phone's app of that kind, when that has none.
- The launchers take an icon's layers only when its folder (`<name>/`) is an entry of its own in the icons module,
  as in Huawei's and Honor's themes: HomeTint writes each folder's entry before the files it adds. The files it keeps
  of a theme it writes over keep their folders as the theme has them: an entry the theme lacks is not added.
- A theme HomeTint writes gives `12` as its version in description.xml, not the library's, and no screen: the theme
  apps (HarmonyOS 4.2's, MagicOS 11's) compare neither with the system, only the versions of two themes they take as
  the same one (the same title and author on Huawei's, title and designer on Honor's). Of those the higher version
  replaces the other, whose file Honor's deletes; of two of the same version the one listed first stays, with its
  previews kept by its file. So a theme's title is none of the titles of the themes in the themes folder HomeTint was
  given, and a theme written again goes under another file name (`_2` added or taken off). A theme written over the
  one a library was imported from gets the library's name. On an Honor phone it is saved as `.hnt` (Honor's theme app
  lists `.hwt` too, Huawei's only `.hwt`). For a library that names no author it names HomeTint, and the author as the
  designer when the library names none. Reading a theme, its author and designer become the library's, except
  HomeTint's name and a designer who is the author.
- Both theme apps need a `preview/` folder entry and the icons module. A theme HomeTint makes of a library alone has
  the previews the theme apps list it by, with its icons (Honor's the cover, Huawei's the lock screen's), landscape
  ones (`preview_land_*.jpg`, the only ones Huawei's shows on a tablet held sideways), the lock screen as every
  official theme has it (magazine style, the theme's lock-screen wallpaper), and its description as both `briefinfo`
  (Huawei's) and `briefInfo` (Honor's). Its icons module has at most 20000 entries, folders counted: the theme apps
  unzip no more (Honor's then can't apply the theme). The theme file has at most 100,000,000 bytes: Huawei's
  system installs no larger one unless the build raises the limit (HarmonyOS 4.2's sets 200 MiB), and Honor's theme app
  takes at most 100 MiB where the system has no size capability (MagicOS 11 has, for 300 MiB).
  Icons past either are left out, also of those added to a theme written over; those of apps on the phone and of kinds
  of system app go first. A theme written over stays within the lowest of 100,000,000 bytes, 100 MiB and 200 MiB it was
  within, and gets a
  `preview/` folder entry when it has none.
- Writing a library over a theme (the one it was imported from, or one on the phone) changes only what is icons: every
  other entry stays byte for byte, and so do the icons module's own files (masks, borders, backgrounds, shortcut
  badges, folder shapes) and every icon that looks the same as the library's would, with its layers and dynamic icons.
  An app whose icon the library's replaces loses the theme's layers (their whole `<name>/` folder), dynamic icons and
  animated icons for it (`dynamic_icons/<package>/`, MagicOS's `sentience/<package>/`), which the launcher would
  show instead, and the theme's icons for its entry points (`<full activity class name>.png`), which the launcher looks
  up before the package's, give way to the library's icon for the package (not Phone's, which shares Contacts' package);
  the app gets the library's clock, calendar background or day icons and dynamic pictures, if it has them. The launcher
  modules get the library's calendar text colours (only those three colours) when no calendar background of the
  theme's own is left. The title changes only over the theme a library came from.
- Not carried into a library: ADW's shader.xml, LG's theme_resources wallpapers, Nova's theme_patterns and wallpapers,
  icon colours of org.icontheme packs, Nova's `<calendar component=":CALENDAR">`; and everything of a theme that is not
  icons (wallpapers, lock screen, fonts and so on), which stays only when HomeTint writes a library over the theme it
  was imported from.

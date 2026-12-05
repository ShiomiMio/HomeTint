# HomeTint icon library format specification

**English** · [简体中文](LIBRARY_FORMAT.zh-Hans.md) · [繁體中文](LIBRARY_FORMAT.zh-Hant.md) · [日本語](LIBRARY_FORMAT.ja.md)

This is the complete specification of the icon library format, for authors and developers who need to know every rule.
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
| `<package>/.icon_<day>.png` | The app's colour icon for one day of the month, 1 to 31 (calendars, section 2.4) |
| `<package>/.<full activity class name>_icon_<day>.png` | The same for one entry point of the app |
| `.iconback_<number>.png`, `.iconmask.png`, `.iconupon.png` (top level) | What icon packs made from the library draw for apps without an icon (section 2.4) |
| `hometint-entry-points.json` (top level) | The apps' entry points (section 2.5) |
| `cover.png` or `cover.webp` (top level) | The library's cover |
| Any other `.png` / `.webp` file | A Monet icon not tied to any app; users can pick it by hand on an app's page |

- When an app has several entry points (for example, Phone and Contacts belong to the same package), files named with
  the activity class name set each one separately. An entry point without a file of its own uses the `monochrome.png` /
  `icon.png` in the package folder.
- Colour icons can only be in package folders; images anywhere else are always treated as Monet icons.
- `_<number>x<number>` in a file name (for example `icon_2x2.png`) marks a widget size variant; such files are ignored.
- Other files whose names start with `.`, and the `__MACOSX` folder, are ignored.

### 2.2 Top level

All files should be directly at the top level of the zip.
If the enclosing folder was compressed along with them (all files are inside one folder, and the information file is
in it too), HomeTint treats that folder as the top level, with the same result.

### 2.3 Path rules

- Folders are separated by `/`; `\` is treated as `/`.
- If even one file's path starts with `/` or contains a `..` segment (pointing outside the zip), the whole zip is
  refused. Since Android 14 the system itself refuses such zips; HomeTint applies the same rule on every Android
  version.
- If the same path appears twice (paths that are the same once `\` is treated as `/` count too), the whole zip is
  likewise refused: different readers might each take a different one of them.
- Paths may not contain empty segments or control characters, and are at most 240 characters long. Files that break
  these rules are ignored.
- Package names must be valid Android package names (at least two segments, each starting with a letter and containing
  only letters, digits and underscores).
- Activity class names must be full Java class names (for example `com.example.app.MainActivity`).

### 2.4 Icon pack extras: calendars and fallback

An icon pack can hold more than an icon for each app. These files keep that in a library, so the icon packs HomeTint
makes from it have it too; HomeTint writes them when it converts an icon pack into a library. Nothing else uses them:
the library's icons work as before, and versions of HomeTint before 1.0.2 ignore the files (their names start with
`.`).

**Calendars.** `<package>/.icon_1.png` to `<package>/.icon_31.png` are the app's colour icon for each day of the month;
launchers that show calendar icons show the day's one. All 31 are needed, otherwise none is used. They are used where
the app's colour icon in an icon pack comes from this library, and follow the image requirements of colour icons.

**Fallback.** What colour icon packs draw for an app they have no icon for:

| File | Meaning |
|---|---|
| `.iconback_1.png` … `.iconback_32.png` | Back plates; each app gets one of them, always the same one |
| `.iconmask.png` | Mask: its opaque parts are cut out of the app's own icon |
| `.iconupon.png` | Drawn on top |

The app's own icon is drawn at the size `fallback.scale` gives (section 4.5). At least one of the files is needed. In an
icon pack they become its `iconback`, `iconmask`, `iconupon` and `scale`, as ADW icon packs write them, and launchers
use them for apps the pack has no icon for. A pack made from all applied libraries takes the first one that has them.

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
  automatically.
- PNGs may use any standard colour type: palette (with or without transparency), greyscale, greyscale with alpha, RGB,
  RGBA, at bit depths 1–8. When HomeTint exports a library, it losslessly picks the smallest type for each image (Monet
  icons are usually greyscale with alpha or palette); readers need to support all types.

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
| `format` | Integer | Yes | Always `2` |
| `name` | Text | Yes | Name, up to 80 characters |
| `id` | Text | No | The library's identity, the same in every version; see 4.4 |
| `author` | Text | No | Author, up to 80 characters |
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
- The app in the key uses all icons (Monet and colour) of the app in the value. Only exactly the same form is matched:
  with the value `com.example`, `com.example/monochrome.png` and `com.example/icon.png` are used.
- Entries whose key is the same as their value, or that are not in a valid form, are ignored. At most 20,000 entries.
  All aliases together add at most 40,000 icons (readers expand no more, and the community server refuses libraries
  that exceed this).
- Aliases do not chain: the value must be an app with images in the zip. If the value is itself an alias, or has no
  images in the zip, the entry has no effect.
- When HomeTint exports a library and all icons (Monet and colour) of an app are exactly the same as those of an
  earlier app, only that earlier app's images are saved and this app is written as its alias, to make the zip smaller
  (libraries converted from icon packs often have many apps sharing one image).
  You can do the same when making a library by hand, but you don't have to: copying the images works just as well. The
  `pack` command of the [library tools](LIBRARY_TOOLS.md) writes aliases automatically by the same rule, and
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
4. **Icons are written only the way section 2 describes.** There will be no icon location that only newer versions can
   find, and older versions will not mistake colour icons for Monet icons. Files that only icon packs made from the
   library use (section 2.4) have names starting with `.`, which older versions ignore.
5. **Zips without an information file can be imported.** They are read in the folder layout of System redraw; see
   section 7.

Authors who need extra information for their own use can write it in any field that does not conflict with this
specification; names starting with `x-`, such as `x-source`, are recommended, so they never clash with future fields.

## 6. Security

Icon libraries may come from anyone. When HomeTint imports one:

- **It reads, never runs.** Nothing in the zip is run as code or a script, and nothing is written to a location the zip
  specifies. Icons are saved by their content in HomeTint's own folder.
- **Sizes are limited.** The zip is at most 256 MB; at most 20,000 images are read, and aliases add at most 40,000
  more; a single image is at most 2 MB uncompressed; the information file is at most 1 MB and the entry points file at
  most 4 MB; images whose declared size exceeds 4096 px are not decoded.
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

- When an imported library has the same `id` as an installed one (or comes from the same community entry), the preview
  shows the old and new versions, and after confirmation the library is updated in place:
  all icons are replaced with the new version's; the switch state, the colour icon shape chosen when it was applied, its
  position in the list and the name the user gave it are kept; apps set individually to an icon from this library
  switch to the icon of the same app (failing that, of the same name) in the new version, and stay as they are when the
  new version has none.
- When the new version is older than the installed one, the preview points this out, and the update is still possible.
  The user can also choose "Install as a new library".
- For a library without an `id` whose name and author both match those of an installed library (also without an `id`),
  the preview offers "Update … instead"; by default it is still installed as a new library.
- Every update can be undone, restoring the library and settings as they were before the update.
- Libraries made in HomeTint or converted from an icon pack can be generated again from their original source as a new
  version; for those converted from an icon pack, HomeTint says a new version is available once the icon pack app's
  version changes.

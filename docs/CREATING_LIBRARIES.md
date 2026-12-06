# Creating icon libraries

**English** · [简体中文](CREATING_LIBRARIES.zh-Hans.md) · [繁體中文](CREATING_LIBRARIES.zh-Hant.md) · [日本語](CREATING_LIBRARIES.ja.md)

This guide explains how to make an icon library for HomeTint. You prepare images, write a short information file and
pack everything into a zip; no programming is needed. The complete rules are in the
[format specification](LIBRARY_FORMAT.md); everything needed to create a library is also on this page.
On a computer, the [library tool](LIBRARY_TOOLS.md) checks, compresses and packs a library in one step.

## What you need

- A drawing app that can export transparent PNG files.
- A tool that creates zip archives (the one built into your system is enough).
- A device with HomeTint installed, to look up package names and check the result.

> Tip: in HomeTint, tap Icon libraries → + → New icon library, then choose Export from the library's menu. The zip
> you get has exactly the right structure and can serve as a template.

## Step 1: The two kinds of icons

| | Monet icons | Colour icons |
|---|---|---|
| What they are | A white glyph on a transparent background, tinted by HomeTint with the system theme colours | Ordinary full-colour app icons |
| Where they appear | Home screen, home-screen folders and the dock | App drawer, search, recents |
| File name | `monochrome.png` | `icon.png` |

A library can contain either kind or both.

## Step 2: Find the package names

Icons are matched to apps by **package name**; WeChat, for example, is `com.tencent.mm`.

In HomeTint, open App icons and tap an app. App details at the bottom of the page shows the **Package name**; tap it to
copy. When an app has more than one entry point (such as Phone and Contacts), it also shows the **Launcher activity**.

## Step 3: Prepare the images

### Monet icons

- Square PNG, 432 × 432 px recommended.
- A **pure white** glyph on a **fully transparent** background.
- Centre the glyph at about 40% of the canvas (roughly 170–190 px on a 432 px canvas), leaving space around it, as in
  the system's own monochrome icons.

### Colour icons

- Square PNG, 192–512 px recommended.
- Transparency is allowed and the shape is up to you. When users apply the library, they choose between keeping the
  original shape and cropping to the system icon shape; you can suggest one with `shape` (see below).

Both kinds may also be WebP. Width and height must not exceed 4096 px, and one image must not exceed 2 MB uncompressed.

## Step 4: Put the images in folders

Create one folder per app, named after its **package name**, and put the images in it:

```
SeaSalt/
├── hometint-library.json
├── cover.png
├── com.tencent.mm/
│   ├── monochrome.png
│   └── icon.png
└── com.android.chrome/
    └── icon.png
```

- `cover.png` is the library's cover and is optional. Without it, HomeTint builds one from the first few icons.
- For an icon used by only one entry point of an app, name the file `<full activity class name>_monochrome.png` or
  `<full activity class name>_icon.png` and put it in that app's folder.
- Icons that belong to no particular app go in an `icons/` folder, a Monet icon as `<name>.png` and a colour icon as
  `.<name>_icon.png` (a name not starting with `.` or `_`); users can pick them by hand.

## Step 5: Write the information file

Create `hometint-library.json` at the top level and save it as UTF-8. The shortest valid file has two entries:

```json
{
  "format": 2,
  "name": "Sea Salt Icons"
}
```

A typical complete file:

```json
{
  "format": 2,
  "name": "Sea Salt Icons",
  "id": "io.github.yourname.seasalt",
  "author": "Your name",
  "description": "A set of blue icons.",
  "version": "1.0",
  "license": "CC BY-NC 4.0",
  "homepage": "https://example.com/icons",
  "shape": "keep"
}
```

| Field | Required | Meaning |
|---|---|---|
| `format` | Yes | Always `2` |
| `name` | Yes | Library name, up to 80 characters |
| `id` | No | The library's identity, the same in every version (see Releasing a new version) |
| `author` | No | Author, up to 80 characters |
| `designer` | No | Who drew the icons, when not the author, up to 80 characters |
| `description` | No | Description, up to 500 characters; line breaks allowed |
| `version` | No | Version, up to 20 characters, such as `1.0` or `1.2.3` |
| `license` | No | Licence terms, such as `CC BY 4.0` or `All rights reserved`, up to 80 characters |
| `homepage` | No | Your website; must be a full address starting with `https://`, up to 300 characters |
| `shape` | No | Suggested shape for colour icons: `keep` (keep the original shape, default) or `system` (crop to the system icon shape) |
| `translations` | No | Name and description in other languages (see Advanced) |
| `aliases` | No | Other apps that use the same icons (see Advanced) |

Text is cleaned (control characters and invisible direction marks are removed) and cut to the limits above. An
invalid value is ignored on its own; the rest of the library still imports. Unknown fields are ignored.

When you create a library in HomeTint, name, author, version and description are on the page, and licence, homepage and
colour icon shape are under Advanced options; HomeTint gives it an `id` itself. The fields under Advanced below are
available only by editing the information file.

## Step 6: Pack the zip

Select everything **inside** the folder and compress it into a zip. (Compressing the folder itself also works;
HomeTint recognises it.)

Or use the [library tool](LIBRARY_TOOLS.md): `hometint-libtools pack SeaSalt` checks the library, compresses it
losslessly, removes duplicates and writes the smallest zip it can.

## Step 7: Check it on the device

Send the zip to the device, then in HomeTint tap Icon libraries → + → Import and choose the file. HomeTint first shows
a preview: name, author, description, the number of icons, how many apps on this device it works with, and every icon.
Tap Install once everything looks right. If the same library (same `id`) is already installed, the preview says which
version it updates to which, and the button reads Update.
On a computer, `hometint-libtools check SeaSalt` lists first what HomeTint would leave out or read differently.

## Releasing a new version

1. Give the library an `id` and keep it in every version. It may contain letters, digits, `.`, `_` and `-`, is 3–100
   characters long, and starts and ends with a letter or digit. A reversed domain or homepage plus a name, such as
   `io.github.yourname.seasalt`, keeps it from clashing with others. Libraries created in HomeTint get one by themselves
   (starting with `hometint-`), written into every export and share.
2. Raise `version` with each release. HomeTint compares the numbers one by one: `1.10` is newer than `1.9`, `2` equals
   `2.0`, `1.2` is newer than `1.2-beta`; a leading `v` is ignored. A version that doesn't start with a number can't be
   compared; HomeTint then only says it will update.

When someone imports a new version with the same `id`, HomeTint updates the installed library in place: its switch, the
colour icon shape chosen when it was applied, its place in the list and a name the user gave it stay; apps set one by one
to an icon from it move to the same app's (or same name's) icon in the new version. The update can be undone. Importing
an older version than the installed one is pointed out in the preview. For a library without an `id` that has the same
name and author, HomeTint offers to update it instead, but installs it as a new library by default.

Libraries made in HomeTint (converted icon packs too) have Update in their menu: they are made again from the same source
and apps, with the version raised by one, and the other details can be changed too. A library converted from an icon pack
shows Update available once that icon pack app has been updated.

## Advanced

These features require editing the information file by hand. Older versions of HomeTint ignore fields they do not
know, and the library still works there.

### Names and descriptions in several languages

```json
"translations": {
  "zh-CN": { "name": "海盐图标", "description": "一套蓝色调的图标。" },
  "zh-TW": { "name": "海鹽圖示" },
  "ja":    { "name": "シーソルトアイコン" }
}
```

HomeTint shows the version that best matches the device language, and `name` / `description` when none matches.
Common codes: `en`, `en-GB`, `ja`, `zh-CN` (Simplified Chinese), `zh-TW` (Traditional Chinese, Taiwan), `zh-HK`
(Traditional Chinese, Hong Kong). Up to 40 languages.

### Several apps sharing one set of icons

```json
"aliases": {
  "com.tencent.mm.lite": "com.tencent.mm"
}
```

The app on the left uses all icons from the folder of the app on the right, and its calendars, clock and calendar
background where it has none of its own; no images need to be copied. The app on the right must have images in the
zip. Aliases are optional: copying the images into each app's folder works just as well. When HomeTint exports a
library, and when the [library tool](LIBRARY_TOOLS.md#aliases-optional) packs one, apps whose icons (and calendars,
clocks and layers) are all the same become aliases by themselves.

### Clocks, calendars and other icon pack features

Calendars with an icon for each day, clocks whose hands turn, adaptive colour icons, icons for launcher keywords
(such as `:BROWSER`) and a list of icons to pick with its categories are files of their own beside the icons: see the
[format specification](LIBRARY_FORMAT.md) §2.4–§2.10. HomeTint keeps them when it converts an icon pack, and the icon packs
and Huawei/Honor themes it makes of the library use them.

### Notes for yourself

To keep extra information in the file, use field names starting with `x-`, such as `"x-source": "draft v3"`.
HomeTint ignores them, and they will never clash with future fields.

## Compatibility

- Fields are only ever added; the meaning of an existing field never changes, and adding fields does not change
  `format`.
- Readers ignore unknown fields and read files with a higher `format` as far as they understand them.
- Images have one fixed location (Step 4), so an older reader never mistakes a colour icon for a Monet icon.
- A zip without an information file is read as a System redraw zip, with Monet icons only.

## Troubleshooting

**Icons are not matched to apps.**
Check that each folder name is exactly the package name (case-sensitive) and that the files are named
`monochrome.png` / `icon.png`.

**All colour icons became Monet icons.**
Colour icons must be named `icon.png` (or `<activity>_icon.png`), and the zip must contain `hometint-library.json`.
A zip without the information file imports Monet icons only.

**The preview says the information file could not be read.**
The file is not valid JSON. Common causes are a missing comma or quotation mark, typographic quotes (“ ”) instead of
straight ones, or an encoding other than UTF-8. Any JSON validator will point to the problem.

**"This zip contains unsafe file paths."**
Some paths in the zip start with `/` or contain `..`, usually because of a setting in the compression tool. Compress
the files again as described in Step 6.

**The name does not appear.**
Check that `name` is not empty and that the information file is at the top level of the zip.

**A Monet icon appears as a solid block.**
The image has no transparent background, so HomeTint treated it as a colour picture. Export a PNG with transparency.

## Sharing in the community

Tap a library on the Icon libraries page → Upload to community, sign in with GitHub, and it
is public at once. Community libraries must state a licence (`license`). See [the community notes](COMMUNITY.md).

## Before you share

- Share only icons you have the right to share. A library made from someone else's work, including the icons of an
  icon pack, needs its author's permission before it is shared.
- State the terms of use in `license`, so users know whether they may pass the library on or change it.

## Security

HomeTint only reads the images and the information file of a library and never runs anything in it. Every image is
decoded and drawn again, text is cleaned, links open only when the user taps them, and importing a library never
turns on features that need root access. The limits are listed in
[section 6 of the format specification](LIBRARY_FORMAT.md#6-security).

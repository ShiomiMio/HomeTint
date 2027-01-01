# Publishing icon packs made with HomeTint

**English** · [简体中文](PUBLISHING_PACKS.zh-Hans.md) · [繁體中文](PUBLISHING_PACKS.zh-Hant.md) · [日本語](PUBLISHING_PACKS.ja.md)

Icon packs made with HomeTint may be shared, published and sold.

## Licences

- A pack's page and code come from HomeTint's icon pack template, licensed under [Apache-2.0](../iconpack/LICENSE).
  Keep the notice every pack carries (the pack's page › About › Open-source licenses); no source code needs to go
  with it.
- The icons and texts are yours. Icons taken from other icon libraries keep those libraries' licences: the pack's
  "Icon sources" lists the libraries used, their authors and licences, and before you share, HomeTint names libraries
  with no licence or one that forbids commercial use (NC) or changes (ND).

## Signing key

- Stores and phones recognise "the same app" by its signature: with another signature, people who have the pack get
  no more updates.
- Generate or import your own key in HomeTint (Make › Signing key); new packs are signed with it. **Export it
  (a password-locked .p12) before changing phones and keep a backup elsewhere**: without it, a published pack can't
  be updated again.
- Without a key of your own, packs are signed with this device's key and can only be updated from it. That key can't be
  exported and is lost when HomeTint is uninstalled.

## Package and version

- Give a new pack your own package name in its advanced options (for example `com.yourname.icons`); it can't change
  later and is the pack's permanent identity in a store.
- The version name (for example `1.2.0`) is shown to users; HomeTint raises the version code with every update.

## Sharing and stores

- Make › the pack's menu › Share installer exports the APK after PackGuard checks it again (HomeTint's template and data
  only, no permissions). Icons drawn for the apps of this phone aren't in it: where the installed pack has some, the
  pack is made once more without them.
- Whoever receives a pack can Verify it in HomeTint: unchanged, made by another HomeTint version, or containing
  content no HomeTint pack has.
- A pack made of one library contains that library unchanged, when its Icon range is All icons: converting the
  pack in HomeTint gives the same library, its details and licence included.
- The APK can be uploaded as it is wherever APKs are accepted (your own site, GitHub Releases, some app stores).
- Monet icons follow the wallpaper unless Icon colors says otherwise. With Black and white or Custom they have the same
  colours on every phone, one set for light and one for dark mode; a launcher's own themed icons still use the wallpaper's.
- Google Play accepts app bundles (AAB) only. Make › the pack's menu › Export Android project saves the pack as a project
  to build one with Android Studio or on the command line; its README describes building and signing.
- Packs with a package name HomeTint generated (`moe.shiomi.hometint.iconpack.…`) are for sharing; for a store, make
  a pack with your own package name.

## Support and icon requests

- "Support the author" can hold payment codes, on-chain addresses and sponsor pages; with an e-mail address under
  "Icon requests", users can send you the apps they lack icons for.
- All of this is shown unchanged to whoever installs the pack: enter only your own payment details.

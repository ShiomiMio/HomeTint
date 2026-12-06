# Publishing icon packs made with HomeTint

**English** · [简体中文](PUBLISHING_PACKS.zh-Hans.md) · [繁體中文](PUBLISHING_PACKS.zh-Hant.md) · [日本語](PUBLISHING_PACKS.ja.md)

Icon packs made with HomeTint may be shared, published and sold. This is what to prepare and what to look out for.

## Licences

- A pack's page and code come from HomeTint's icon pack template, licensed under [Apache-2.0](../iconpack/LICENSE).
  Keep the notice every pack carries (the pack's page › About › Open-source licenses); no source code needs to go
  with it.
- The icons and texts are yours. Icons taken from other icon libraries keep those libraries' licences: the pack's
  "Icon sources" lists the libraries used, their authors and licences, and HomeTint names libraries with no licence
  or one that forbids commercial use (NC) or changes (ND) before you share.

## Signing key

- Stores and phones recognise "the same app" by its signature: with another signature, people who have the pack get
  no more updates.
- Generate or import your own key in HomeTint (Icon packs › Signing key); new packs are signed with it. **Export it
  (a password-locked .p12) before changing phones and keep a backup elsewhere**: without it, a published pack can't
  be updated again.
- Without a key of your own, packs are signed with this device's key and can only be updated from it: fine for your
  own use.

## Package and version

- Give a new pack your own package name in its advanced options (for example `com.yourname.icons`); it can't change
  later and becomes the pack's lasting identity in a store.
- The version name (for example `1.2.0`) is what people see; HomeTint raises the version code with every update.

## Sharing and stores

- Icon packs › menu › Share installer exports the APK after PackGuard checks it once more (HomeTint's template and
  data only, no permissions).
- Whoever receives a pack can Verify it in HomeTint: unchanged, made by another HomeTint version, or holding what no
  HomeTint pack has.
- A pack made of one library holds that library as it is: converting the pack in HomeTint gives the same library,
  its details and licence included.
- Places that take APKs (your own site, GitHub Releases, some app stores) can take this APK as it is.
- Google Play takes app bundles (AAB) only. Icon packs › menu › Export Android project saves the pack as a project to
  build one with Android Studio or on the command line; its README says how to build and sign it.
- Packs with a package name HomeTint made (`moe.shiomi.hometint.iconpack.…`) are for sharing; for a store, make a pack
  with your own package name.

## Support and icon requests

- "Support the author" can hold payment codes, addresses on a chain and sponsor pages; with an e-mail under "Icon
  requests", people can send you the apps they lack icons for.
- All of this is shown as it is to whoever installs the pack: put in your own payment details only.

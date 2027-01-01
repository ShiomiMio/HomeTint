# Notes for translators

HomeTint is an LSPosed module (root users, Android 12+) that draws themed "Monet" icons on the home screen, with icon
libraries, colour icons and exported icon packs. Text is in `<language>.json`: `strings` (key → text) and `plurals`
(key → quantity → text). `en.json` is the source; `zh-CN.json` and `ja.json` are reviewed translations to compare
meaning with. After editing run `python tools/strings_gen.py`: it refuses a language with a missing key, placeholders
unlike English's, or plural forms Android doesn't use for it.

## Rules

- Use the words in `tools/i18n/GLOSSARY.md` (shared with NavTint) and its tone table for your language.
- Keep every placeholder exactly: `%1$s`, `%2$s`, `%s`, `%d`, `%1$d`. Reorder numbered ones freely; never add or drop one.
  A literal percent sign is `%%`.
- Plurals: give exactly the forms the generator asks for (CLDR). Every form keeps `%d`, except Arabic zero/one/two,
  which may say the number in words.
- Short is better: rows are one line on a phone, buttons one or two words. German and Russian run long; prefer the
  shorter of two correct wordings.
- Say only what the user needs (the owner's rule): no "successfully", no filler, no repeating the title in the
  supporting text.
- Keep as they are: HomeTint, NavTint, LSPosed, Vector, GitHub, Lawnchair, Nova, Kvaesitso, ART+, Material,
  ColorOS, PNG, WebP, https://, file names. "root" stays lowercase Latin unless the glossary gives your language's word.
- Typography: use your language's quotes (see glossary) for names inside text, the ellipsis character `…`, no double
  spaces. Arabic: the text is right to left; keep Latin names and placeholders as they are.
- Snackbars (short messages at the bottom, often with Undo) are statements of what happened: "Settings restored".

## Where text appears

- `status_*`: the status card on the start page: a short title, then one or two sentences of body.
- `stage_*`, `source_*`, `opt_*`: names of icon sources, shown as short choices.
- `section_*`: list section headers (short nouns).
- `*_summary`: the second line of a settings row.
- `*_done`, `*_failed`, `backed_up`, `restored`, `copied`, `refreshed`, `library_*ed`, `uploaded`, `community_reported`,
  `community_deleted`, `log_exported`, `icon_replaced`: snackbars.
- `err_*`: snackbars after a community server refused something.
- `pack_*` (`pack_guide_*`, `pack_made_*`, `pack_use_in`, `pack_current_launcher`, `pack_search`, `pack_no_results`,
  `pack_not_in_pack`, `pack_pick_icon`): the page inside an exported icon pack app.
- `community_*`: the community libraries (their page, and their switch in Settings).
- `srv_*`: web pages of the community server, shown in the browser.

## Keys that need context

- `xposed_description`: the module's description in the LSPosed manager list (one sentence, no final period in en).
- `chain`: page where the user orders icon sources (app's own icon, icon library, generated).
- `stage_native` "App's own": the app's own icon. `stage_system` "System redraw": ColorOS redraws the icon itself.
- `source_art` "Original (ART+)": ColorOS's "ART+" icon style; keep "ART+". `source_original`: the same on every other
  phone, without "(ART+)".
- `status_inactive_body`, `status_no_scope` (`%1$s`), `scope_failed` (`%2$s`): the name of the phone's launcher as the
  LSPosed scope list shows it ("System Launcher", "Pixel Launcher", "One UI Home"), in quotes and without a case ending
  or a particle on it. (`%1$s` in `scope_failed` is what LSPosed answered.)
- `status_scope_action`: button that asks LSPosed to add the launcher to the scope ("Request").
- `status_themed_off_body`: quotes Pixel's Wallpaper & style › Icons › Minimal; use Pixel's own words in your language.
- `hide_icon_synthetic`: quotes the LSPosed manager's own switch ("Stop apps hiding their launcher icons"); translate
  it as a switch name, in quotes.
- `system_icons_other_theme`: the start page's card (HyperOS) when the user applied another theme: HomeTint's icons gave
  way to it. Its button, `apply`, puts them back. (`system_icons_replaced` says the same beside the switch.)
- `auto_backup_failed`, `auto_backup_choose`: the automatic backup's row while it fails (also a card on the start page),
  and the button under it that opens the system's folder picker, to back up to that folder from then on.
- `opt_mono`: a choice: make the icon from a monochrome image the user picks.
- `mode_silhouette`, `mode_luma`, `mode_luma_inverse`: how an image becomes a one-colour glyph: its whole silhouette,
  its light parts, its dark parts.
- `reset`: tooltip of a small button that resets a size slider (and the crop page's square and zoom).
- `crop`, `done`: the page that crops a picture the user picked to a square: its title ("Crop picture") and the
  tooltip of its confirm button. `done` is not a snackbar.
- `crop_fit`, `crop_cutout`, `crop_centre`, `crop_fill`: a three-button choice on that page, beside the icon it makes:
  the picture's subject alone (its background removed) where the square has it, the subject alone centred and sized as
  every generated icon, or the whole square, background included, filling the icon. `crop_fit` names the choice for
  screen readers ("Picture: Cut out"). Keep the three short: they share one row with the icon (German "Freistellen",
  French "Détourer" are the trade's own short words for a cut-out).
- `crop_smaller`, `crop_larger`, `move_left`, `move_right`, `move_up`, `move_down`, `crop_square`: the same page for
  screen readers: actions on the crop square, and what is said of it: its width and its distance from the picture's left
  and top edges, each a percentage of the picture's longer side.
- `update_kept`: the page that makes a new version of a library: how many of its icons are for apps that page can't list
  (not on this phone, say) and stay as they are.
- `draft_restored`: snackbar when the form for an icon pack or a library is opened: what was typed there before, and never
  made into one, is filled in again. Its button, `undo`, empties the form of it.
- `color_mode`, `color_mode_summary`: which Material colour spec version (2021, 2025, 2026) the app uses for its own
  colours.
- `scheme_style`, `style_*`: Android's palette style names (Wallpaper & style); use Android's translations if you know
  them.
- `system_theme_dark`, `system_theme_light`: shown under the Theme choice: what "Follow system" means now.
- `system_uses`: shown under the colour spec choice: the version the system uses (%s = "2025"), not a theme.
- `move_to_noroot`, `move_to_lsposed`: also titles of a Settings row, so they name the edition the settings go to.
- `pack_auto_blocker`: quotes One UI's own Settings; use Samsung's words in your language.
- `srv_private`, `srv_hidden`, `srv_banned`: tags on one library or one person (and labels of a figure): singular.
- `labelled_choice`: "label: value".
- `status_framework`: %1$s is a framework name such as "LSPosed".
- `status_incompatible_body`: %1$s is the launcher version, %2$s a technical reason (English).
- `launcher_version`: "Launcher 15.4.2".
- `migrate_header`, `migrate_hint`, `migrate_from_launcher`, `migrate_launcher`: moving icons over from other apps:
  Lawnicons-style icon packs, or launchers (Lawnchair, Kvaesitso, Neo) where the user set icons per app.
- `migrate_skipped`: appended right after `migrated_count`, e.g. "Moved over 5 icons; 2 couldn't be moved".
- `themed_scope`, `scope_home`, `scope_system`, `scope_all`: where Monet icons appear: on the home screen only, or wherever
  the system shows themed icons (`scope_system`), on Samsung's and vivo's launchers everywhere (`scope_all`).
- `pack_page*`: options for the page inside an exported icon pack (show it, a preview of icons, author, how to use).
- `pack_colors`: what colours an exported icon pack's Monet icons have: the wallpaper's (`pack_colors_wallpaper`, they follow
  it), `pack_colors_plain` or a colour the user chooses (`pack_colors_own`): buttons in one row, keep them short.
  `pack_hue`: the slider under it, over all hues.
- `pack_range`, `range_installed`, `range_usable`, `range_all`: which icons an exported icon pack holds: for apps on this device,
  all but those of system apps only other brands' phones have (Huawei's Contacts on a Xiaomi phone), or all.
- `pack_unmanaged`: an installed icon pack signed with a key this device doesn't have, so HomeTint can't update it.
- `pack_key_unreadable`: the user's own signing key is stored here, but the file can't be read or decrypted.
- `pack_key_in_use`: said before the user's own signing key is removed or another one is imported over it.
- `pack_package_taken`: under the package name field: an app installed on this device has that name.
- `shape_library`: a choice of icon shape for all colour icons, beside "Follow system" and shapes such as Circle: each icon in
  the shape set for its icon library.
- `pack_shape_keep_summary`: under "Keep original shape" for an icon pack: OriginOS rounds the icons of such a pack itself.
- `content_both`: a library holds both Monet icons and colour icons.
- `library_actions`: a floating button's label: add an icon library (new, convert, import, community).
- `browse`: open a library to see its icons.
- `community_kept`, `community_favorite`, `community_unfavorite`: the user's private bookmark list (glossary
  "Bookmark"); `community_like`: public like (heart).
- `community_tip`, `community_tip_link`: a link where the uploader can be supported (Ko-fi, GitHub Sponsors…).
- `community_deleting`: %1$s is a date: the account is deleted for good then (it can be taken back until then).
- `community_consent_*`: shown once before the first sign-in at a server (a legal consent: keep the meaning exact).
- `community_hidden`: a library hidden after reports, waiting for a maintainer.
- `community_avatar_github`, `community_avatar_custom`, `community_avatar_none`: which profile picture is shown (the one
  from GitHub, the one the user uploaded, none): buttons in one row, keep them short. `community_avatar_locked`: shown
  under the row title "Profile picture".
- `upload_rules`: shown before uploading (legal meaning: keep it exact).
- `srv_login_time`: %1$s is a time like 14:05.
- `srv_signed_in`: %1$s is "@login" in bold.
- `srv_lost_lead`, `srv_lost_text`: the 404 page, one sentence in a large type: a short bold question ("Lost?"), then
  the rest in the site's light, friendly voice (a wave dash or tilde is welcome). Also before "This library is no longer
  in the community".
- `srv_donate`: the web footer's small column label over the link "Support development" (one word if your language
  has one: "Donate").
- `copyright`: same in every language.
- `srv_admin_reviews`, `srv_admin_remove_review`, `srv_admin_remove_reply`, `srv_review_deleted`: the web moderation
  page: a section of library reviews (and the library author's replies to them) that users reported; buttons that
  remove one; a label on a review its writer deleted (the server keeps a copy for administrators for 30 days).
- `wish*`, `err_*wish*`: the wishing well: a user wishes for an app's icon in someone's icon library; its author sees which
  apps were wished for and how often (never by whom) and says what becomes of them (planned, fulfilled, not planned).
  `%s` is the app's name, in `wish_guess` a package name. Use one word for "wish" throughout; the texts are
  statements in a neutral, formal tone: no exclamations, no questions as headers.
  `wish_send`: the page's button that submits the wish. `wishes_take`: a switch of the library; `wish_waiting` … `wish_removed`: a wish's state, as a label.
- `srv_admin_wishes`, `srv_admin_wish_done`: the web moderation page: wishes whose text a library's author reported, and
  the button that says one was looked at.
- `about_contributors`: About's section title over the GitHub avatars of the people who worked on the app's repository
  (GitHub's "Contributors"; glossary "Contributors").
- `about_avatar_credit`: under the author's name on About, who drew the author's profile picture; `%1$s` is the
  artist's name (あうち, kept as it is), shown as a link to their pixiv page. Use the word of `srv_avatar`.
- `metered_title`, `metered_body`: a dialog before a large community library is downloaded over mobile data or a hotspot;
  `%s` is the library's name in the title, its size ("128 MB") in the text. Use Android's own word for a metered network.

# Changelog

## 1.1.3-beta.1 (2027-01-02)

- One UI: Monet icons, and color icons cut to the system's icon shape, take the icon shape of the Galaxy theme in use (LSPosed edition).
- One UI: in Theme Park, a shape chosen for all icons is used again for apps a color icon pack has no icon for. Since
  1.1.1 each of them had to be changed by itself. Update the pack, then make the theme in Theme Park again.

## 1.1.2 (2027-01-02)

- Monet icon packs can have colors of their own: black and white or any hue, instead of the wallpaper's.
- Searching apps, icons and settings finds Chinese names by pinyin and by initials: "weixin" or "wx" for 微信.
- Choosing an icon for an app suggests the ones every library here has for it, not only those of the library that is open.
- Chosen apps can be given one library's icons in one go.
- A color icon pack on Home opens the list of apps it has no icon for.
- Icon range for icon packs can leave out the system apps only other brands' phones have, and keep everything else.
- HyperOS 1 to 3: with color icons in system screens on, Gallery, Settings, Messages and other system apps no longer have
  black corners, or a part of Xiaomi's own icon over HomeTint's.
- An icon pack that can't be updated no longer keeps the packs after it from updating, and an automatic update no longer
  takes back a change made to the pack just before it.
- A pack whose record is made again from the pack itself keeps its contacts, support entries and page settings when it is
  made of one library.
- Replacing the icon of a calendar or clock in a library shows the new icon instead of the library's moving one.
- After a library update, icons picked from it by hand in icon presets are the new ones too.
- An app's own icon settings keep working when an update of it adds or removes a launcher entry.
- HomeTint's own updates go on downloading when you leave the app.
- Undo on Icon look and Icon presets stays when the phone is turned.
- Phones without a file picker: HomeTint says so instead of closing.
- When restarting the launcher, adding it to the scope or installing a pack fails, the message goes away once that has been done another way, such as in LSPosed or the system's settings.
- Icons, texts and buttons line up in the lists of every page, and with large text or in longer languages a button, date or name no longer squeezes the text beside it.

## 1.1.1 (2027-01-01)

- Apps a colour icon pack has no icon for no longer have a white edge: their icons fill the pack's shape, and a logo
  without a plate of its own stands on the pack's. HomeTint draws those a launcher can't into the pack on this phone; a
  pack you save or share doesn't have them.
- With Icon shape of color icons set to Follow system, icons of apps the library doesn't cover fill the shape too when they have a plate of their
  own, instead of standing on the launcher's white one (LSPosed edition; ColorOS, Pixel Launcher and AOSP).
- Icon range for icon packs: all icons, or only those of the apps on this device.
- A library whose own name is in Chinese is shown by it, not by its translation into the other Chinese script.

## 1.1.0 (2026-12-31)

Everything new in the test versions 1.1.0-beta.1 to 1.1.0-beta.4 (below), and:

### The app

- Icon presets: save the libraries in use, the icons you changed and the icon look together, and switch between them,
  with Undo.
- Home shows the icons in use and what to do next: add a library, install a launcher that takes icon packs, or apply
  the icon pack.
- Settings can be searched, the options of Icon look too; a result opens where the option is.
- Libraries and icon sources are put in order by dragging. Resetting to defaults and changing the library can be
  undone.
- Add library opens any file HomeTint can read: a library, a theme, an icon pack APK or a backup.
- Shorter lists: one fact under each name; counts, dates and versions at the end.
- Importing, exporting, backing up, restoring and updating go on when you leave the page or the app, and show how far
  they are. An import the system cut off is said on Home at the next start; an export that fails no longer leaves an
  empty file or damages the one it was to replace.
- Large libraries (over 100 MB) are imported, exported and made into Huawei / Honor themes several times faster.
- Home says what keeps your icons off the home screen and what to do about it: a launcher HomeTint doesn't work in, an
  icon pack that isn't applied yet, icons that couldn't be handed over. After an update of HomeTint it asks for a restart
  of the launcher instead of showing it as unsupported.
- An icon pack can be applied in Niagara, Lawnchair, Nova and Square Home with one tap.
- Settings, libraries and dark pictures that can't be read are said and left as they are; nothing is made again, cleaned
  up or backed up from what is left.
- Undo keeps what you changed since, and is offered only while the old pictures are still there. A restore that fails
  half way puts everything back.
- Backups include the choices of the Make page. Automatic backup catches up on a change it missed.
- Photos larger than 4096 pixels can be made icons; "Cut out" keeps round logos whole; a clock or calendar icon picked by
  hand shows the time and the date.
- Updates: the tenth and later test versions of a series are found, and a check asks GitHub every time.
- Texts in 15 languages read again and corrected; more room for long titles, and better use of tablets.
- Apps installed later get their library icon at once. Archived apps keep theirs.
- Crop page: works with a keyboard and TalkBack, and goes on after HomeTint was ended in the background.
- Settings › Troubleshooting › Restore the launcher's own icons (One UI and OriginOS): before you turn off or uninstall
  HomeTint.
- Unfolding, or a window made wider, keeps the tab chosen, the place scrolled to and what was typed on the main pages.
- Automatic backup no longer overwrites backups another installation left in the folder.
- Starts a little faster.
- Uses less power: HomeTint starts in the background far less often, and the module no longer runs each minute while the
  launcher is off screen.
- New apps get their icon at once also where the system doesn't let the launcher start HomeTint.
- The download is about a third smaller.
- When you make an icon library, the Create button is always there and leads to what is still missing.
- Holding an app found by a search on App icons keeps to the apps found; Select all selects only those.
- Home says when the automatic backup fails, and another folder can be chosen right there.
- What was left of an icon pack or a theme that wasn't finished is removed the next time HomeTint opens.
- What you typed for a new icon pack, a pack's update or an icon library is kept when you leave the page, and can be undone.
- Changing one icon draws only that icon again; the other previews stay as they are.
- Hints name your phone's own launcher; ART+ is mentioned only on ColorOS.
- Uses less power: the turning shapes on empty pages and About are drawn less often and rest after a minute, and icon
  previews are released from memory in the background.

### Icon packs, libraries and themes

- Libraries can hold dark pictures of clocks, calendars and calendars' backgrounds. They are kept in icon packs and
  exports, and shown in dark mode by launchers (LSPosed edition), HyperOS included.
- Exported libraries keep the dark picture of every app when several apps share an icon; only the first one kept it.
- Huawei / Honor themes: icons have the size and the shape of the makers' own, the calendar has its 31 days, and other
  apps' icons are no longer sharp-cornered squares. On HarmonyOS, Monet icons take the wallpaper's colours.
- Honor phones made by Huawei (Honor 30, V30): themes go where their Themes app looks.
- An update of an installed icon pack that fails says why. Your own packs can be edited and updated on a new phone once
  the signing key is there.
- Library tools: messages say what is wrong with a file. Samsung Internet, Samsung Email and Galaxy Store no longer get
  Chrome's, Gmail's or Google Play's icon.

- Icon packs: colour icons cut to the system icon shape fill the launcher's shape, and a pack is made again only when an
  icon changed.
- A colour icon pack isn't made again for a new app whose icon it already holds.
- Making a library from an icon pack is faster, and so are the icon pages of large libraries, their search and the "No
  Monet icon" filter.
- An icon pack can have all its icons larger or smaller, and a colour icon pack can have them cut to one shape (rounded
  rectangle, circle, square, cookie or arch) that holds in every launcher. Moving clocks keep the launcher's shape and
  size.
- HomeTint no longer loses track of an icon pack that was installed; packs it had lost track of come back and can be
  edited and updated again. A pack whose signing key isn't on the device says so, and removing or replacing a key that
  packs are signed with asks first.
- An icon pack's menu opens the launcher to apply it. A package name another app has is said as such. The last stage of
  making a pack shows progress and can be cancelled.
- Updating a library made in HomeTint keeps its cover, the icons you replaced and those of apps no longer on the phone.
  Changing the icon source keeps what you typed.
- Pictures: wide ones keep their proportions, large ones are analysed at full quality, and more SVG files are drawn
  correctly.
- One UI and OriginOS themes: more apps get their icons, and a clock is kept when only its second hand can't be read. A
  damaged picture is left out instead of the import failing; themes made to be slow or huge no longer hang it. "Theme in
  use" imports your own theme, not HomeTint's icons.

### Launchers (LSPosed edition)

- ColorOS / OxygenOS: enlarged icons and Recents use the library's icons; Monet icons show the progress of an app being
  installed or updated, darken when pressed, and are used in dock folders. No more old icons after switching between
  light and dark mode or choosing another library.
- Color icons in Icon look: one shape (the system's, rounded rectangle, circle, square, cookie or arch) and one size for
  all colour icons, apart from the Monet icons' size. Clocks and calendars follow. This takes the place of Fill the icon
  shape, which is now Follow system, and also works on ColorOS / OxygenOS, One UI, OriginOS and HyperOS.
- One UI and OriginOS: Monet icons, on the home screen only (its pages, folders and dock; the app list and search stay
  in colour) or everywhere. "Home screen only" is the default: for Monet icons in the app list too, choose "Everywhere"
  in Icon look.
- One UI and OriginOS: Change icon in the touch-and-hold menu. Clocks are right at once after a change.
- One UI: clocks and calendars from libraries and icon packs show correctly on the home screen and in the app list, and
  the widget list and the pages that pick apps have your icons too.
- OriginOS: enlarged icons use your icons too, smaller colour icons have the icon shape set in the launcher, and Monet
  icons show again after an icon pack was dropped.
- Icons with several colours at their edge, such as Chrome's, fill a shape in those colours.
- Pixel / AOSP: icons of older apps are no longer too large, Original icon also holds against Android 17's own themed
  icons, a new day changes only the calendars, and clocks follow the time zone. Home sees the module on Android 16 and
  later.
- HyperOS: the theme's own icons come back when the switch goes off, also after a power cut, and icons are written only
  when they changed. The clock of HyperOS 4 themes runs after importing. Themes on this device shows each theme once.
- HyperOS: a newly installed app gets its icon within seconds, and installing many apps no longer keeps icons from
  following dark mode. Apps only in a work profile get icons too. Security and Theme Store no longer keep the old icon
  under a store theme. Calendars without dark pictures show today's date in dark mode.

### Community

- Feedback: tell a library's author about a problem, with an app's icon or with the library, also straight from an
  icon in the library. The author reads it without seeing who wrote it; you see whether it was fixed.
- Wishing well: wish for the icon of an app you miss in a library, typed or picked from your apps, from an app's page,
  or for several apps at once. HomeTint says when the library has it already, and when your wish came true. Only you
  see your wishes; authors see which apps are wished for and how often, never by whom. After an update they are asked
  which wishes came true, and can mark or delete wishes, or take none. An author can say why a wish or feedback is
  declined.
- The Community tab shows a dot when there are new reviews, wishes or feedback.
- Web pages of libraries with many icons open faster, with no icons missing.
- Following and invitations go on after a change of GitHub user name.
- A library only you can see stays that way in every update.
- Updates come only from a library's own source.
- A community library is installed and updated from its own page.
- Community libraries can be up to 256 MB (before: 64 MB).
- Uploads and downloads go on when you leave HomeTint.
- Automatic library updates are downloaded only on networks that aren't metered.
- On a metered network, HomeTint asks before it downloads a community library over 64 MB.
- A review, an answer or a report that couldn't be sent opens again with what you typed. Downloads go on when the phone is
  turned, and signing in can go on after leaving the browser.
- What the server answers is shown, instead of "couldn't connect".

## 1.1.0-beta.4 (2026-12-23)

### The app

- New interface. Home, Libraries, Community and Make are at the bottom of the screen (at the side in wide windows). Home
  shows whether the module works, your icons and their look; restarting the launcher is a button at its top right, and
  moves to the status card when a restart is needed. Icon packs, Huawei / Honor themes and conversions are made on one
  page, Make. Settings has a page each for appearance and language, making, backup, troubleshooting and updates.
- Icon look (was Source order) holds what changes all icons, with a preview in light and dark mode: order, size, tone,
  and Launcher icon pack, Fill the icon shape and Use colour icons in system screens, which were in Settings.
- Something that went wrong stays on its page as a card that says what happened, with the details to copy and a button
  to try again, instead of a message that disappears.
- App icons: a grid view, more filters, and touch and hold to select several apps and change them together. An app's page
  shows its icon in light and dark mode; changes can be undone.
- Icon libraries: the preview before installing and a library's page show its colour icons first, with a switch to the
  Monet ones that stays at the top; icons for apps on this phone come first.
- A picture shared to HomeTint from another app becomes the icon of an app you pick.
- Settings › Change icon from the home screen (LSPosed edition; experimental, off by default): touching and holding an
  app on the home screen shows Change icon, which opens the app's page in HomeTint. For Pixel Launcher and ColorOS /
  OxygenOS; not yet tested on a ColorOS phone.

### Icon packs, libraries and themes

- The OriginOS icon shape has a new choice for colour packs, Open: every icon in the pack is shown in its own outline,
  uncut, also those made of layers and clocks. Apps the pack has no icon for keep the launcher's shape. ColorOS reads the
  same icon map and shows those icons in their own outlines too.
- Icons made of layers with nothing behind them (a star, a round dial) no longer show black there, on any launcher and
  with any shape. A library converted earlier from such an icon pack has to be converted again to lose the black in the
  library itself; icon packs made from it are right.
- Icon packs and Android projects can be made from libraries with thousands of icons: they ran out of memory.
- Dark pictures (`-night` resources) are kept again when a pack is made a library or converted.
- Phone, an entry point of the Contacts app on HyperOS, ColorOS / OxygenOS, HarmonyOS and MagicOS, shows a library's Phone
  icon; it showed the Contacts one, unless the library named that very entry point.
- Colour icons that are cut to the icon shape and don't fill it (round or cut-out pictures) no longer have white corners:
  the picture's own edge colours go on into them.
- HyperOS themes: clocks, calendars and weather icons read from a theme keep the size they have on HyperOS.
- Huawei / Honor themes: at most 100,000,000 bytes (was 100 MiB), the most a Huawei system installs unless it raises the
  limit.
- Samsung's Auto Blocker: when it stops an icon pack or an update of HomeTint, the page says so and where to turn it off.
- OriginOS tablets, whose launcher can't use icon packs, are no longer offered it.

### All launchers (LSPosed edition)

- Clocks turn their hands at the full minute and show the time at once when the home screen comes back; the launchers'
  own timing is up to a minute late. Monet clocks, the app's own and an icon pack's, take the icon size set in HomeTint.
  An app's own live clock keeps turning on a pack's back plate too. The corners around a round clock face are filled with
  the colour along its edge; a face with an outline of its own keeps it whole.
- A pack that is updated or removed while the launcher runs applies at once, and an icon the pack gives by role moves
  when another default app is chosen.
- A library's calendar shows today's date in dark mode too; before, its picture for dark mode showed one fixed date.
- On a launcher version that lacks something HomeTint uses, only the feature that needs it stays off. An icon whose file
  can't be read for a moment is made again at the next start; before, it could stay wrong. HomeTint also turns itself
  off after repeated launcher crashes when the phone's storage is full.

### Pixel Launcher and AOSP Launcher3 (LSPosed edition)

- Colour icons kept in their original shape show whole, in their own outline, on the home screen, while dragged and while
  an app opens or closes; before, they sat small on a white plate. So does a library's clock. Colour icons cut to the
  icon shape use the library's own foreground and background, so the launcher can move the two apart.
- Icon packs: on Android 15 and 16 pack pictures are shown as the pack draws them, not shrunk onto the launcher's white
  plate. From Android 16 QPR2 on, a pack's dark pictures follow dark mode without restarting the launcher. On Android 13
  to 16 the corners behind a clock with a clear background are no longer black, and a pack clock whose Monet layer
  doesn't turn no longer crashes the launcher.

### HyperOS (LSPosed edition, root; experimental)

- The icons no longer go away half an hour after a start: the system's check could not read HomeTint's record.
- Settings, the share sheet and every other app now show HomeTint's icons for apps with an adaptive icon of their own
  too, for app entries with an icon of their own, and on a phone that has never had a theme applied.
- With Use colour icons in system screens on, Icon look › Launcher icon pack applies an installed icon pack there too,
  with everything the icon pack format holds.
- The home screen follows dark mode. Live clocks and calendars keep the shape and size of their icon and are no longer
  cut at the edges; the Monet icon of Xiaomi's Calendar shows today's date and weekday.
- The icons keep their shape after a font or wallpaper is applied; resetting the theme is taken as choosing another one.
- When System Framework was added to the module's scope, HomeTint says that the phone needs a restart and can restart it.
- Tested on Xiaomi's own HyperOS 4 system in an emulator, not yet on a Xiaomi phone.

### ColorOS / OxygenOS (LSPosed edition)

- Where Monet icons show on the home screen, the system's calendar and clock are Monet icons as well, in folders and the
  dock too. Original icon (ART+), set for the app, brings the live icon back. A library's Monet clock turns its hands in
  the wallpaper's colours.
- Clocks added by HomeTint no longer stand still; clocks, calendars and role icons from the pack, and colour icons kept as
  made, are as large as the icons around them. Opening or closing the clock app, or dragging its icon, shows the clock as
  it is on the home screen.
- A work profile's icons no longer turn into Monet icons where the others keep their colours. An app whose colour icon is
  set to System icon keeps the launcher's own live clock or calendar. The launcher no longer draws every icon again at
  each start.
- Use colour icons in system screens: icons the system downloads in the place of HomeTint's are noticed, and turning the
  switch off keeps the newer system icons. The Night shadow icon style shows HomeTint's icons too, and Icon look says
  when the icon style in use can't show them.
- Tested on the maker's own launcher in an emulator, not yet on a ColorOS phone.

### One UI Home and vivo's launcher (LSPosed edition)

- Colour icons from icon libraries show without an icon pack chosen too, with their clocks, calendars and dark pictures,
  and take the system's icon shape. On vivo's launcher, an icon you chose for an app in the system's settings stays.
- Clocks from the icon pack and colour clocks from icon libraries turn their hands, also in the small picture of a closed
  folder and in the taskbar of tablets and foldables. The pack's dark pictures are used in dark mode.
- One UI Home: a chosen, changed or removed icon pack shows at once; before, the stored icons stayed, even after a
  restart. A work profile's or cloned app's icon on the pack's plate has one badge, not two.
- vivo's launcher: changed colour icons, today's calendars and role icons show on the home screen, in the dock, in
  folders and in the app list, also after a restart. Packs that keep their list only in `res/xml` work, and a pack's
  further back plates and its top picture are used.
- The start page's module state, restarting the launcher and the exported log work with these launchers.
- Tested on the makers' own launchers in an emulator, not yet on Samsung or vivo phones.

## 1.1.0-beta.3 (2026-12-22)

- HyperOS (LSPosed edition, root; experimental): Settings › Use colour icons in system screens writes HomeTint's icons (Monet icons,
  else colour icons from libraries, for light and dark mode) into the applied theme, for the home screen, Settings
  and every other app. The rest of the theme is kept, and turning the switch off puts the previous icons back. The
  module needs the System Framework in its LSPosed scope (asked for when the switch is turned on; then restart the
  phone): there it keeps HyperOS from putting the default icons back. Clocks and calendars from icon libraries that
  keep them (§2.4, §2.8 of the library format) become live icons that move with the time; apps HomeTint draws no icon
  for keep the theme's own live icons. The icons follow wallpaper colours and newly installed apps. Not yet tested on
  a Xiaomi phone.
- Pixel Launcher and AOSP Launcher3 (LSPosed edition): Settings › Launcher icon pack applies an installed icon pack,
  with everything the icon pack format holds: each app's icon, calendars that show today's picture (and change at
  midnight), clocks whose hands turn, icons the pack gives by role (the default browser, phone, messages, email,
  camera, clock, calendar, contacts, gallery, music, calculator, maps, app store and files app), and for apps the
  pack has no icon for, the app's icon on the pack's back plate, cut by its mask, under its top picture, at its
  scale. Pack pictures are shown as the pack draws them, not shrunk onto the launcher's white plate. A clock
  face drawn as a whole picture fills the icon and takes the launcher's icon shape, as the icons around it do. In
  dark mode the pack's dark pictures (`-night` resources) are used.
- ColorOS / OxygenOS (LSPosed edition): with an icon pack chosen in the theme store, HomeTint adds what the launcher
  leaves out of the pack: calendars with today's picture, clocks whose hands turn and icons by role. Calendars, clocks
  and role icons from the pack take the place of the launcher's own live calendar and clock. A pack icon's monochrome
  layer becomes the app's Monet icon glyph after a rule, a library icon, the app's own layer and a system redraw,
  before a generated glyph. Not yet tested on a ColorOS phone.
- One UI Home and vivo's launcher (LSPosed edition; add the launcher to the module's scope in LSPosed): One UI Home
  shows the icon pack chosen in Settings › Launcher icon pack, with calendars showing today's picture, role icons and
  the pack's back plate, mask and scale; clocks show as the pack draws them. On vivo's launcher, which applies the pack
  chosen in its own settings, HomeTint adds today's calendars and role icons. Colour icons from libraries show on both.
  Not yet tested on a Samsung or vivo phone.
- Settings › Fill the icon shape (LSPosed edition, Pixel Launcher and AOSP Launcher3; off by default): colour icons kept
  in their original shape fill the launcher's icon shape when they have a background of their own (an opaque square,
  rounded square or circle), instead of fitting whole inside the circle on a white plate; other pictures are scaled
  by their outline, so they show larger. Previews in the app show the same.
- Clocks and calendars from icon libraries that keep them (§2.4, §2.8 of the library format) move with the time when
  the LSPosed edition applies the libraries itself, without an icon pack: on Pixel Launcher and AOSP Launcher3 colour
  and Monet clocks turn their hands and calendars show today's picture (a Monet clock at the app's icon size, its
  hands turning with the colour face's); on ColorOS / OxygenOS colour clocks turn, and colour and Monet calendars show
  today's picture. On One UI Home and vivo's launcher, where colour icons show in the place of the icon pack in use,
  colour calendars show today's picture too. They are used where the app's icon is the library's, also for icons
  picked by hand and same-kind stand-ins, and take the place of an icon pack's. In dark mode a colour calendar whose
  icon has a picture for dark mode (§2.12) shows that picture. Not yet tested on a ColorOS phone.
- Fixed (LSPosed edition): on Pixel Launcher and AOSP Launcher3 the icon size set for every icon or for one app now
  applies to an app's own monochrome layer, and a rule or library Monet icon for a clock or calendar with a live icon
  applies while it keeps moving. A colour icon set to System icon keeps icon packs off the app. On ColorOS / OxygenOS the
  launcher's own live clock and calendar no longer draw over a colour icon from a library. A size-only rule no longer
  changes which glyph an app gets. Apps whose rule takes another app's glyph are drawn again when that app is updated.
- Conversions keep everything: a Huawei/Honor theme made of a library also carries the library, so converting it
  back gives the same library (as icon packs already did). Settings › Conversion › Only what takes effect leaves
  the library out of both. Other systems' themes keep their live icons: a HyperOS theme's clocks (every layer, a
  second hand too) and calendars (31 day pictures, or a background with the colours of its date and weekday), and an
  OriginOS theme's clocks, calendars and weather pictures. A library made of an icon pack keeps the pack's name and
  description in other languages.
- HyperOS (LSPosed edition): a library's calendar background becomes a live calendar with the date and weekday in
  its colours; a clock's layers above the hands stay above them; a Monet clock in a Huawei/Honor theme is drawn in
  the wallpaper's colours.
- Icon size (global and per app) now also applies to Monet live icons: clocks and calendars in icon packs and in the
  HyperOS theme, a colour pack's themed icons, and icons for apps not on the phone (which took only the global size).
- Live clocks and calendars are kept when a library's icon reaches an app as a stand-in for the same kind of system
  app, or when it was picked by hand from a library (icon packs, HyperOS); icons picked from a library that isn't
  applied keep their dark pictures and layers in icon packs.
- HyperOS: an app's own Monet calendar (such as Google Calendar's) is drawn from each day's monochrome layer; it was
  drawn as a full square.
- Colour icon packs: their themed icons follow each app's own Monet rule and the order of sources, as the module does;
  a borrowed icon goes in only with its rule.
- ColorOS (LSPosed): where the launcher's icon pack gives an app its Monet icon (no rule, nothing but a generated
  glyph), the app list and the app's page show that icon and say "Launcher icon pack".
- An icon pack of one library follows the "same kind" setting; a Huawei/Honor theme takes a clock's Monet layers
  when its colour pictures are missing.
- Fixed: Use colour icons in system screens (ColorOS / OxygenOS) puts the system's own icons back also after HomeTint's
  data was cleared or restored from a backup, and the home screen shows them at once; it could keep HomeTint's old
  pictures until its icons were rebuilt.
- Icons an icon pack gives by role follow a default app changed in the system within a minute.

## 1.1.0-beta.2 (2026-12-21)

- Pictures you add yourself (an app's Monet, monochrome or colour icon, a picture dropped on the app's page, replacing an icon in a library) open a crop page first: drag the square or its corners and sides to choose the part the icon is made from (pinch or the mouse wheel zooms in for small parts), and choose whether the icon keeps only the subject, its background removed (where the square puts it, or centred), or the whole square with its background, filling the icon's shape in up to three flat tones. Placed as framed, the square is the part of the icon no launcher's shape cuts (Android's 66 dp safe zone). The icon it makes is shown below as you go.
- Those pictures can also be SVG files (compressed .svgz too), macOS icons (.icns, their largest picture) and Android vector drawables (.xml), besides every picture format the system reads (PNG, JPEG, WebP, GIF, BMP, ICO, HEIF, AVIF). Text, embedded pictures, masks and filters in an SVG are left out.
- Generated Monet icons are a little larger: their glyph is now 48 dp on the 108 dp icon, the least Android's guidelines for adaptive icons allow (it was about 43 dp).
- Samsung: icon packs now install on phones where One UI gives every app its permission to list apps (`com.samsung.android.permission.GET_APP_LIST`); HomeTint took it for a permission the pack asked for and refused to install it.
- Icon packs: the OriginOS icon shape "OriginOS default" is now called "Rounded rectangle", the shape vivo's launcher gives icons when a pack sets none.
- Settings › Updates: after switching between stable and test versions, the check row no longer says "checked on 1 January 1970"; it shows nothing until the next check.
- LSPosed edition: HomeTint no longer shows the module as not loaded when the framework can't answer one of its questions (such as which processes it has hooked). In the first moments after the app starts, Settings no longer hides the rows that need LSPosed and shows them again.

## 1.1.0-beta.1 (2026-12-18)

- ColorOS/OxygenOS: a system redraw that is a grey picture of the whole icon (Kindle's) is turned into a glyph:
  the tone that covers less of the picture (Kindle's reader and the ground). 1.0.7 left such apps without a system
  redraw.
- Other systems' themes, on every phone: HyperOS / MIUI (.mtz), OriginOS (.itz), ColorOS / OxygenOS (free themes; a
  paid theme's encrypted icons are said, not read) and One UI's theme and icon packages are imported as a library, or
  converted into an icon pack APK or a Huawei / Honor theme (Convert asks which).
- Themes on this device (new page): themes in folders you choose (the system's own download folder offered first), One
  UI's, and with root (LSPosed edition) the theme in use, those the system comes with and the theme apps' downloads
  other apps can't read; each imported or converted. Each theme shows its name, author, system and cover; files that
  are no theme are left out.
- Huawei / Honor themes: "From an icon pack or theme file" also takes another system's theme and installs it as a new
  theme.
- ColorOS/OxygenOS: a system redraw that is a glyph is used before a grey picture of the whole icon found elsewhere,
  and a picture with transparent corners no longer gives dark corners in its glyph.
- `hometint-libtools from-theme` reads HyperOS, OriginOS and ColorOS themes too.
- Libraries: colour icons can have a dark mode picture (library format §2.12). Icon packs made from the library show
  it when the launcher is in dark mode, and so does the LSPosed module. Converting an icon pack keeps its dark mode
  pictures; converting a HyperOS theme keeps its `nightmode/` icons.
- HyperOS themes: the icon shape (`ConfigIconMask`) becomes the library's mask for apps without an icon, and the
  clock's dial and hands become a library clock.
- Converting an icon pack while this device is in dark mode now takes the pack's light pictures as its icons.
- `hometint-libtools check` warns about a dark picture without its colour icon (`dark_icon`) and counts colour icons
  with a dark version.
- ColorOS' built-in theme (with root, on Themes on this device) is read from its own icons, with their layers and
  their dark mode pictures. Before, it gave no icons.
- Use color icons in system screens (ColorOS/OxygenOS): an icon with a dark mode picture shows it there in dark mode.
- Grid view of app icons: colour icons can be shown in light or dark when a library has dark mode pictures.
- `hometint-libtools`: grey PNGs are read with their own values; before, they came out lighter.
- `hometint-libtools preview` shows each colour icon's dark mode picture beside it.

## 1.0.7 (2026-12-18)

- Icon packs: each pack has its own OriginOS icon shape, chosen on the pack's screen when it is created or edited
  (before, one shape in Settings applied to every pack). Settings › OriginOS icon shape offers the option on any
  phone, so packs for OriginOS can be made elsewhere; it is on by default where the launcher uses the shape. Packs
  made before keep the shape chosen for all of them. On OriginOS, previews show the shape of the pack in use.
- ColorOS/OxygenOS: a system redraw that is a grey copy of the whole icon (ColorOS downloads such pictures for some
  newly installed apps, Kindle's for one) is no longer taken as the app's glyph; it gave a solid dark icon a moment
  after the app was installed. Those apps keep their generated icon.
- Huawei/Honor: Monet icons, icon packs, libraries and themes are made from the apps' own icons. Before, the system
  handed HomeTint its themed copies (flattened onto the theme's plate, without the monochrome layer), so an applied
  HomeTint theme was read back into new icons and apps' own monochrome icons were not used.
- An icon pack's own icon is HomeTint's glyph on every phone. Before, it could become a plain grid (One UI and HyperOS
  with an icon theme) or the previous pack's icon (vivo).
- Without the LSPosed module, the app-drawer preview shows the app's original icon on every phone (it showed the
  icon theme's or icon pack's copy on One UI and vivo).
- Generated glyphs and colour previews draw adaptive icons in the icon mask themselves: on HyperOS they no longer
  carry the system's outline along the edge.

## 1.0.6 (2026-12-18)

- Icon packs: a new pack shows on the icon packs page while it is being made, and when it can't be made or the
  system doesn't install it, the page says why (before, its row disappeared and nothing seemed to happen). A pack
  made while another one is being made waits for it instead of being dropped.
- Icon packs and HomeTint updates: the system's install confirmation that arrives while HomeTint is in the background
  now waits and shows when you come back (before, the system dropped it and the pack stayed at "Installing…"). A new
  pack whose install was cut short because the system closed HomeTint in the background is made again and its
  confirmation shown the next time the icon packs page opens (before, it disappeared).
- Icon packs on vivo (OriginOS 7, launcher 17.0.0.454 or later): packs are listed in the launcher's Icon style and
  draw as they should. A pack carries vivo's icon mask and background, puts each app's main entry first, and covers
  the apps vivo's launcher reads by name. Settings › Icon pack shape (vivo only) picks the shape packs are cut to.
  vivo's and ColorOS' launchers show a pack's update only once it is chosen again: the start page then offers to
  open the place to do that.
- Icon packs on One UI: One UI Home reads no icon packs itself; HomeTint and each pack's page point to Good Lock's
  Theme Park, which makes an icon theme of a pack, and after a pack's update the start page says to make the theme
  again. When Samsung's Auto Blocker stops a pack's install, the page says so and where to turn it off.
- Icon packs on ColorOS/OxygenOS: uninstalling the pack in use first offers to change the icon style (the launcher
  would otherwise keep showing a pack that is gone).
- Each pack's own page lists only launchers that read icon packs, and opens each one where a pack is chosen (vivo's
  Icon style, ColorOS' theme editor, Theme Park on One UI); Pixel, AOSP, Huawei and Honor launchers are left out.
  HomeTint also finds packs that declare only older launchers' or dashboards' filters.
- Huawei/Honor themes: an app whose icon the launcher finds by its package gets no icon folders that would hide that
  icon. Themes are saved as HomeTint_<name>.hwt, with only the characters Huawei's theme app keeps in a file name
  (a theme rewritten under another name loses the others too), so the theme app no longer renames them.
- Xiaomi (HyperOS): its launcher reads no icon packs and is no longer offered for them; a pack update asks for
  confirmation, since the system refuses one no one confirmed (before, it failed without a word). Xiaomi's system apps
  (Video, Health, Wallet, Themes, GetApps, Security and others) are matched with other brands' apps of the same kind.
- Built with every compiler and Lint warning treated as an error; dependencies updated.

## 1.0.5 (2026-12-13)

- About shows the author's profile picture in every build without loading it from GitHub, and names the artist
  who drew it, あうち, with a link to their page.
- Huawei/Honor themes: Contacts gets its icon (Huawei's and Honor's launchers find it by its package, not by its
  entry point). A theme now gives the theme engine's version (12) and no screen size, is written with each file's
  size where theme apps read it, takes a title no other theme in the themes folder has (a theme written over the one
  a library came from gets the library's name), and is saved as .hnt on an Honor phone. A theme saved to a folder
  you pick on the phone's storage is written under a hidden name and renamed once complete, so the theme app doesn't
  take it for an empty file; a save that fails leaves nothing behind.
- Huawei/Honor themes: a system app's icon also goes under the names Huawei's and Honor's themes give that kind of app
  (Contacts, Phone, Messages, Camera, Gallery, Calendar, Clock and so on), so a library made on another phone themes
  the Huawei or Honor app too; clocks and calendar backgrounds as well. Reading a theme takes those copies as one icon
  and gives a Huawei or Honor system app's icon to this phone's app of that kind when it has none.
- Huawei/Honor themes: reading a MagicOS theme keeps its calendar's and clock's plates, cut to the theme's icon shape
  with the clock's dial on its plate; they were left out before.
- Huawei/Honor themes: the colours a theme gives the weekday and date launchers draw on calendars are kept in the
  library and written back into themes made from it, for Huawei's and Honor's launchers both; before, a theme made
  from it showed the launcher's own colours. Files, Video, Games, Find Device, Health, Wallet, FM Radio, Browser,
  Music, Reader, the fan club and the roaming app get their icons under the names HarmonyOS 4 and MagicOS 11 themes give them.
- Huawei/Honor themes: the weather icon's pictures (sunny, rain, snow and the rest, which the launcher draws on the
  Weather icon as the weather changes) are kept in the library as dynamic pictures
  ([library format](https://github.com/ShiomiMio/HomeTint/blob/main/docs/LIBRARY_FORMAT.md) §2.11) and written back
  into themes made from it, under Huawei's and Honor's names both; they were left out before. hometint-libtools
  checks, packs and unpacks them.
- Huawei/Honor themes: writing a library over a theme changes only icons. Every other file stays byte for byte, and
  so do the icons module's masks, borders, shortcut badges and folder shapes and every icon that looks the same as the
  library's, with its layers and dynamic icons. An app whose icon is replaced loses the theme's dynamic and animated
  icons for it, which the launcher would show instead, and gets the library's clock, calendar background and weather
  pictures; the calendar text colours change only when none of the theme's own calendar backgrounds is left.
- Kinds of system apps are matched across ColorOS, OxygenOS, One UI, OriginOS, AOSP and Pixel too (Notes, Recorder,
  Files, Weather, Compass, Themes, App Store, Games, Wallet, Find My Phone, Clone Phone, Phone Manager, Tips and more),
  with names read from ColorOS and OxygenOS 17 firmware, One UI firmware (European and Chinese editions), AOSP
  sources and the Play Store and Galaxy Store, so a theme made from a library made on one of those phones themes the
  Huawei or Honor app of that kind.
- Huawei/Honor themes: a theme written from a library and read back gives the library's apps again: the copies under
  other brands' names are written from the theme's own files, and a layered icon is the same as another when both its
  layers are. A theme without an icons module gets one only when there are icons to add.
- A library's icon for a kind of system app on another phone (Contacts, Camera, Clock, Gallery and the rest) also
  serves this phone's app of that kind when no library applied has an icon for it; a library made on a Samsung phone
  gives its camera icon to the Camera here. Settings › "Icons of the same kind of system app" turns it off. The
  libraries list counts those apps in "Works with".
- hometint-libtools: `system-apps` lists the kinds of system app a library has an icon for and the other phones'
  packages of that kind it has nothing for, and `--copy` copies the icons to them (packed as aliases); `from-theme`
  turns a Huawei/Honor theme into a library as HomeTint does
  ([guide](https://github.com/ShiomiMio/HomeTint/blob/main/docs/LIBRARY_TOOLS.md)).
- Libraries made for any earlier HomeTint keep working as they are. hometint-libtools `upgrade` brings one up to date
  in one step for authors who want it to use what is new: today's format, unused layers left out, other phones' system
  apps added, the version raised, every app keeping its icons
  ([guide](https://github.com/ShiomiMio/HomeTint/blob/main/docs/LIBRARY_TOOLS.md#upgrade-bring-an-older-library-up-to-date)).
- hometint-libtools `preview` writes one HTML page that shows every icon of a library as phones draw it: Monet icons
  on the light and dark themed-icon plates, colour icons, and the problems `check` finds
  ([guide](https://github.com/ShiomiMio/HomeTint/blob/main/docs/LIBRARY_TOOLS.md#preview-see-every-icon-in-a-browser)).
- Huawei/Honor themes are written as HarmonyOS 4.2's and MagicOS 11's theme apps need them: preview and lock-screen
  files, the description under both tags, landscape previews, at most 20000 entries in the icons module and 100 MiB in
  all (a theme written over stays within 100 MiB when it was, else 200 MiB). A theme written again goes under another
  file name, so the theme app shows the new one, and HomeTint says how many icons didn't fit.
- Icon packs: a pack with descriptions in two or more languages and none of its own builds again; launchers that read
  the themed-icon map by package show the app's own icon; a pack for very many apps not on the phone leaves the extra
  icons out instead of failing.
- Conversions keep more: a HomeTint icon pack turned into a theme brings its Monet icons; a library made from a pack
  gets back its own name, description and version; packs' names in other languages go to the phone's language they
  are in; entry points of apps this phone lacks stay in packs; clocks and two-layer icons go into themes whole.
- hometint-libtools: `pack` and `upgrade` fix the too-large pictures and zips `check` says they fix, then check what
  they wrote; README and licence files are kept; `check` reports a library without icons or licence; `unpack` limits
  sizes; `from-theme` keeps the Phone icon and never writes over its theme.
- HomeTint checks GitHub for updates only when no app store (F-Droid, Obtainium and the like) installed it, and the
  update page links to the full changelog.

## 1.0.4 (2026-12-06)

- An alias in an icon library also takes its app's calendars, clock and calendar background where it has none of its
  own ([library format](https://github.com/ShiomiMio/HomeTint/blob/main/docs/LIBRARY_FORMAT.md) §4.3); earlier versions
  give aliases icons and layers only. An exported library leaves out an alias's copies of these when they are the same
  as its app's, so the zip is smaller.
- Library zips: an empty folder zipped beside the library's folder no longer hides its information file, and a colour
  icon named `icon.PNG` keeps its layers. An exported library no longer names an icon past the format's 240 characters,
  where it couldn't be read back; such an icon stays as one to pick by hand.
- hometint-libtools:
  - `check` no longer stops on an information file over 1 MB, judges Monet icons' transparency exactly as HomeTint does,
    and tells more: an information file that isn't UTF-8, clocks, calendars, categories, keywords or icons past their
    limits, pictures over 256 MB, misspelt names starting with `.`, and entry points of packages without icons.
  - `pack` keeps the colours of Monet icons HomeTint reads as pictures, no longer makes an app whose layers differ an
    alias (it lost its own layers), leaves out aliases' calendars, clocks and layers
    and unused entry points, compares an app with two icons of one kind by the one readers use, stays within the room of
    the information file, and leaves a file `--force` would replace as it was when its check fails.
  - `unpack --expand-aliases` writes out aliases' layers, calendars, clocks and calendar backgrounds. `unpack` keeps an
    unreadable information file, and stops on names the system can't store or that differ only in case.

## 1.0.3 (2026-12-06)

- Icon libraries, icon packs and Huawei/Honor themes convert into each other keeping everything the other side can
  hold:
  - Converting an icon pack keeps its adaptive icons' layers, its clocks with turning hands, its themed calendars and
    clocks, its icons for launcher keywords (such as `:BROWSER`), and its list of icons to pick with its categories,
    icons for no app among them. Colour icons keep the pack's own size, and colour icons can be taken for every icon
    the pack has, not only for the apps on the phone. Monet icons come from the pack's themed icons and adaptive icons'
    monochrome layers.
  - Icon packs made in HomeTint carry all of that: adaptive icons, clocks, themed calendars, keyword icons, the list of
    icons to pick with its categories, and the whole library, so converting one back gives the same library. The icon
    map is also in res/raw, where some launchers look for it.
  - Huawei/Honor themes: importing one keeps its layered icons, clocks, calendar backgrounds, keyword icons, its look
    for apps without an icon and its designer; exporting writes them, with colour icons at their own size. Not yet
    tried on a Huawei or Honor phone.
  - An icon pack's APK file converted into a theme, or a theme into an icon pack, now has every icon, not only those
    for the apps on the phone.
  - Picking an icon from an icon pack also shows its icons for no app.
- Converting a colour icon pack made in HomeTint no longer makes Monet icons of its colour icons.
- Monet icon packs keep a library's Monet icons at their own size instead of enlarging them.
- Library zips no longer lose colour icons for no app whose names start with "_" or a symbol such as "*".
- Library format: files for these and a `designer` field
  ([library format](https://github.com/ShiomiMio/HomeTint/blob/main/docs/LIBRARY_FORMAT.md) §2.6–§2.10, §10); earlier
  versions ignore them. hometint-libtools checks and packs them.

## 1.0.2 (2026-12-06)

- Converting an icon pack: an app whose entry point the pack names differently (system apps differ between phones)
  now gets the pack's icon for its package. With colour icons, apps the pack has no icon for can take their own icon
  with the pack's back plate and mask, as launchers draw them.
- A library converted from an icon pack keeps the pack's back plate and mask, its calendars' icons for each day and
  the entry points it names. Icon packs made in HomeTint now also cover apps that aren't on the phone they are made
  on, under every entry point known for them; colour icon packs carry the back plate and mask, and calendar icons
  show the date.
- Library zips carry these too ([library format](https://github.com/ShiomiMio/HomeTint/blob/main/docs/LIBRARY_FORMAT.md)
  §2.4, §2.5); earlier versions ignore them. hometint-libtools checks, packs and unpacks them.
- Huawei/Honor themes page: importing a theme whose folder access was taken back shows "Couldn't read this file"
  instead of closing HomeTint.

## 1.0.1 (2026-12-05)

- Huawei / Honor themes (.hwt): import one as an icon library (its icons as colour icons, as the source of Monet icons,
  or both), and export a library as a theme, saved anywhere or installed in the folder the Themes app reads. Not yet
  tried on a Huawei or Honor phone.
- Icon pack APK files and themes convert into each other, without installing either.
- An icon library can be made from an icon pack's APK file without installing the pack: from Import, or from the pack
  choice when converting an icon pack.
- A library converted from an icon pack no longer makes the pack's author the default author of your next library.
- A file opened from another app that gives HomeTint no access to it now shows "Couldn't read this file" instead of
  closing HomeTint.
- Huawei/Honor themes page: the themes in the Themes app's folder. HomeTint's own can be updated when their library or
  the wallpaper colours change; any theme's icons can be replaced with a library's, keeping the rest of the theme;
  themes can be added, or deleted with Undo. Shown on EMUI, HarmonyOS and MagicOS; elsewhere it can be switched on in
  Settings.
- LSPosed edition: HomeTint's icons in Pixel Launcher and AOSP Launcher3 on Android 13, 14 and 15. On Android 16,
  changes now apply without restarting the launcher.

## 1.0.0 (2026-12-05)

Initial release.

- Icon libraries with Monet icons, which take your wallpaper's colours, and colour icons. Get them from the community,
  move them over from Lawnicons or Arcticons, or import a library zip.
- Icon packs made on your phone for Lawnchair, Nova, Kvaesitso and other launchers that use icon packs, no root
  needed. Packs can be shared or sold.
- Online community at [icons.shiomi.moe](https://icons.shiomi.moe/): search, likes, following authors, tips, ratings
  and reviews.
- LSPosed edition: Monet icons in Pixel Launcher and AOSP Launcher3, and on the ColorOS / OxygenOS home screen.
- Two editions that can be installed together: no-root (Android 12 or newer) and LSPosed (root, and LSPosed or Vector
  API 102 or newer).
- New versions from GitHub, checked in the app.
- 16 languages; Material 3 Expressive; two panes on tablets and foldables.

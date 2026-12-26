// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.libtools

import moe.shiomi.hometint.format.LibraryZip
import moe.shiomi.hometint.mcu.hct.Hct
import moe.shiomi.hometint.mcu.scheme.SchemeTonalSpot
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/**
 * `preview`: one HTML file, opened in any browser, that shows a library the way phones draw it: every app's Monet icon
 * on the themed-icon plate in light and dark, its colour icon, the icons to pick by hand, the check's findings and the
 * library's information.
 * Nothing is loaded from the network; the pictures are inside the file.
 *
 * Themed-icon colours are AOSP Launcher3's (frameworks/libs/systemui iconloaderlib, res/values*-v31/colors.xml):
 * light: glyph system_accent1_700 on system_accent1_100; dark: glyph system_accent1_200 on system_accent2_800, that is
 * tones 30 on 90 of the primary palette, and 80 of the primary on 20 of the secondary palette, computed here with
 * material-color-utilities (TonalSpot, the system's default style) from a sample wallpaper colour. "Default" is
 * Launcher3's own fallback without dynamic colours (res/values*, colors.xml).
 */
object Preview {
    class Result(val apps: Int, val bytes: Long)

    /** Sample wallpaper colours; any of them only stands in for a wallpaper. */
    private val SEEDS = listOf(0xFF4285F4.toInt(), 0xFF0F9D58.toInt(), 0xFFDB4437.toInt(), 0xFFF4B400.toInt(), 0xFF8E6CC4.toInt())

    private class Colors(val lightFg: Int, val lightBg: Int, val darkFg: Int, val darkBg: Int)

    private val DEFAULT = Colors(0xFF0842A0.toInt(), 0xFFD3E3FD.toInt(), 0xFFA8C7FA.toInt(), 0xFF003355.toInt())

    private fun colors(seed: Int): Colors {
        val light = SchemeTonalSpot(Hct.fromInt(seed), false, 0.0)
        return Colors(light.primaryPalette.tone(30), light.primaryPalette.tone(90), light.primaryPalette.tone(80), light.secondaryPalette.tone(20))
    }

    private fun hex(argb: Int) = "#%06X".format(argb and 0xFFFFFF)

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun write(lib: Library, check: Check, out: File): Result {
        val byPath = lib.images.associateBy { it.path }
        val byPathId = HashMap<String, Int>()
        val byContent = HashMap<String, Int>()
        /** The pictures the page holds, by their number: a path to read each from. */
        val pictures = ArrayList<String>()
        /** The CSS class of picture [path] (the same picture is in the file once), or null when it can't be read. */
        fun pic(path: String?): String? {
            if (path == null) return null
            byPathId[path]?.let { return "p$it" }
            val img = byPath[path] ?: return null
            val bytes = runCatching { img.read() }.getOrNull() ?: return null
            val digest = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))
            val id = byContent.getOrPut(digest) {
                pictures += path
                pictures.size - 1
            }
            byPathId[path] = id
            return "p$id"
        }
        val aliases = lib.info.aliases
        val apps = check.apps().sorted()
        // Clocks and calendars (§2.8, §2.4, §2.9) as they look with no time or date told: their pictures as they are, the
        // calendar's first day, else its background; each with its dark version (§2.12).
        val scan = LibraryZip.Scan(lib.base, lib.info, lib.images.map { it.item }, packData = check.packDataRead)
        val darks = LibraryZip.darks(scan)
        val clocks = LibraryZip.clocks(scan).filter { it.layers.isNotEmpty() }.associateBy { it.target }
        val calendars = LibraryZip.calendars(scan).associateBy { it.target }
        val backgrounds = LibraryZip.dateBackgrounds(scan)
        /** [pictures] drawn over each other, the first at the bottom; [dark]: on the dark square. */
        fun stack(pictures: List<LibraryZip.Item>, dark: Boolean): String {
            val layers = pictures.map { pic(it.path) ?: return "" }
            return "<span class=\"c s${if (dark) " k" else ""}\">" + layers.joinToString("") { "<i class=\"$it\"></i>" } + "</span>"
        }
        fun live(app: String): String {
            val out = StringBuilder()
            clocks[app]?.let { c ->
                out.append(stack(c.layers.map { it.second }, false))
                LibraryZip.darkLayers(c, darks)?.let { l -> out.append(stack(l.map { it.second }, true)) }
            }
            val calendar = calendars[app]
            val day = calendar?.days?.first() ?: backgrounds[app] ?: return out.toString()
            out.append(stack(listOf(day), false))
            (if (calendar != null) LibraryZip.darkDays(calendar, darks)?.first() else darks[day])?.let { out.append(stack(listOf(it), true)) }
            return out.toString()
        }
        val rows = StringBuilder()
        for (app in apps) {
            val of = aliases[app]
            val mono = pic((check.monoByApp[app] ?: of?.let { check.monoByApp[it] })?.firstOrNull())
            val colorPath = (check.colorByApp[app] ?: of?.let { check.colorByApp[it] })?.firstOrNull()
            val color = pic(colorPath)
            // (Its picture for dark mode, §2.12.)
            val dark = colorPath?.let { c -> pic(listOf("png", "webp").map { LibraryZip.darkPath(c, it) }.firstOrNull { it in byPath }) }
            rows.append("<li data-q=\"").append(esc(app.lowercase())).append("\">")
            if (mono != null) rows.append("<span class=\"m l $mono\"></span><span class=\"m d $mono\"></span>")
            else rows.append("<span class=\"none\"></span><span class=\"none\"></span>")
            if (color != null) rows.append("<span class=\"c $color\"></span>") else rows.append("<span class=\"none\"></span>")
            if (dark != null) rows.append("<span class=\"c k $dark\"></span>")
            rows.append(live(app))
            rows.append("<div><code>").append(esc(app)).append("</code>")
            if (of != null) rows.append("<small>→ ").append(esc(of)).append("</small>")
            rows.append("</div></li>\n")
        }
        // (Icons for no app, by their path.)
        val byHand = StringBuilder()
        for ((path, monet) in check.extraMonoPaths.map { it to true } + check.extraColorPaths.map { it to false }) {
            val p = pic(path) ?: continue
            byHand.append("<li data-q=\"").append(esc(path.lowercase())).append("\">")
            byHand.append(if (monet) "<span class=\"m l $p\"></span><span class=\"m d $p\"></span>" else "<span class=\"c $p\"></span>")
            byHand.append("<div><code>").append(esc(path)).append("</code></div></li>\n")
        }
        val t = { en: String, zh: String -> esc(Msg.t(en, zh)) }
        val info = lib.info
        val facts = buildList {
            if (info.author.isNotBlank()) add(t("Author", "作者") to esc(info.author))
            if (info.version.isNotBlank()) add(t("Version", "版本") to esc(info.version))
            if (info.license.isNotBlank()) add(t("Licence", "许可") to esc(info.license))
            add(t("Apps", "应用") to apps.size.toString())
            add(t("Monet icons", "莫奈图标") to check.monoByApp.size.toString())
            add(t("Colour icons", "彩色图标") to check.colorByApp.size.toString())
        }.joinToString("") { (k, v) -> "<dt>$k</dt><dd>$v</dd>" }
        val findings = check.findings.filter { it.level != Check.Level.NOTE }.joinToString("") { f ->
            val level = if (f.level == Check.Level.ERROR) t("Error", "错误") else t("Warning", "警告")
            "<li class=\"${f.level.name.lowercase()}\"><b>$level</b> <code>${esc(f.code)}</code>" +
                (f.path?.let { " <code>${esc(it)}</code>" } ?: "") + " ${esc(f.message)}</li>"
        }
        val swatches = (listOf("default" to DEFAULT) + SEEDS.map { hex(it) to colors(it) }).mapIndexed { i, (name, c) ->
            val label = if (name == "default") t("Default", "默认") else name
            "<label><input type=\"radio\" name=\"seed\" value=\"$i\"${if (i == 1) " checked" else ""}" +
                " data-c=\"${hex(c.lightFg)} ${hex(c.lightBg)} ${hex(c.darkFg)} ${hex(c.darkBg)}\">" +
                "<span class=\"sw\" style=\"background:${hex(c.lightBg)};color:${hex(c.lightFg)}\">●</span>$label</label>"
        }.joinToString("")
        val first = colors(SEEDS[0])
        val title = esc(info.name?.takeIf { it.isNotBlank() } ?: lib.source.canonicalFile.name)
        val head = """<!DOCTYPE html>
<html lang="${if (Msg.zh) "zh" else "en"}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>$title</title>
<style>
:root{--lf:${hex(first.lightFg)};--lb:${hex(first.lightBg)};--df:${hex(first.darkFg)};--db:${hex(first.darkBg)};color-scheme:light dark;
font-family:system-ui,-apple-system,"Segoe UI",sans-serif;background:#f6f6f3;color:#1c1c1a}
@media (prefers-color-scheme:dark){:root{background:#1c1c1a;color:#e8e6dc}}
body{margin:0 auto;max-width:1100px;padding:24px}
h1{font-size:28px;margin:0 0 8px}h2{font-size:20px;margin:24px 0 8px}dl{display:grid;grid-template-columns:max-content 1fr;gap:4px 16px;margin:0 0 16px}dt{opacity:.7}dd{margin:0}
.bar{display:flex;flex-wrap:wrap;gap:12px;align-items:center;margin:16px 0}.bar label{display:flex;gap:4px;align-items:center}
.sw{display:inline-block;width:20px;height:20px;border-radius:50%;text-align:center;line-height:20px;font-size:12px}
input[type=search]{flex:1;min-width:200px;padding:8px;border-radius:8px;border:1px solid #8885;background:transparent;color:inherit}
ul.apps{list-style:none;padding:0;display:grid;grid-template-columns:repeat(auto-fill,minmax(320px,1fr));gap:8px}
ul.apps li{display:flex;gap:8px;align-items:center;padding:8px;border-radius:12px;background:#8881}
ul.apps div{flex:1;min-width:0}ul.apps code{display:block;font-size:12px;overflow-wrap:anywhere}
ul.apps small{display:block;opacity:.7;font-size:11px;overflow-wrap:anywhere}
.m,.c,.none{flex:none;width:48px;height:48px;border-radius:50%;position:relative}
.m.l{background:var(--lb)}.m.d{background:var(--db)}
.m::after{content:"";position:absolute;inset:0;-webkit-mask:var(--u) center/contain no-repeat;mask:var(--u) center/contain no-repeat}
.m.l::after{background:var(--lf)}.m.d::after{background:var(--df)}
.c{border-radius:0;background:var(--u) center/contain no-repeat}.c.k{border-radius:8px;background-color:#1c1c1a}.s i{position:absolute;inset:0;background:var(--u) center/contain no-repeat}.none{border:1px dashed #8886}
ul.findings{padding-left:20px}li.error b{color:#c5221f}li.warning b{color:#b06000}
"""
        val body = """</style></head><body>
<h1>$title</h1>
<dl>$facts</dl>
${if (findings.isEmpty()) "<p>${t("The check found no errors or warnings.", "检查没有发现错误或警告。")}</p>" else "<ul class=\"findings\">$findings</ul>"}
<div class="bar">$swatches<input type="search" placeholder="${t("Filter by package", "按包名筛选")}"></div>
<p><small>${t("Each app: Monet icon on the light and dark themed-icon plates (AOSP Launcher3 colours from a sample wallpaper colour), then its colour icon and, on a dark square, its colour icon's dark mode picture when it has one; then its clock and its calendar (the first day, else its background), each followed by its dark version on a dark square.", "每个应用依次为：浅色和深色主题图标底板上的莫奈图标（按示例壁纸颜色计算的 AOSP Launcher3 配色）、彩色图标，以及深色方块上的彩色图标深色模式图片（如有）；然后是时钟和日历（第 1 天，没有时为日历底图），各自的深色版本（如有）排在后面的深色方块上。")}</small></p>
<ul class="apps">
$rows</ul>
${if (byHand.isEmpty()) "" else "<h2>${t("Icons to pick by hand", "可手动选用的图标")}</h2>\n<ul class=\"apps\">\n$byHand</ul>"}
<script>
document.querySelectorAll('input[name=seed]').forEach(function(r){r.addEventListener('change',function(){var c=r.dataset.c.split(' '),s=document.documentElement.style;
s.setProperty('--lf',c[0]);s.setProperty('--lb',c[1]);s.setProperty('--df',c[2]);s.setProperty('--db',c[3]);});});
document.querySelector('input[type=search]').addEventListener('input',function(e){var q=e.target.value.trim().toLowerCase();
document.querySelectorAll('ul.apps li').forEach(function(li){li.hidden=q!==''&&li.dataset.q.indexOf(q)<0;});});
</script>
</body></html>
"""
        val part = File(out.absoluteFile.parentFile, "." + out.name + ".part")
        part.absoluteFile.parentFile?.mkdirs()
        try {
            // (The pictures one by one: a large library's all in one text would take several times their size in memory.)
            part.bufferedWriter().use { w ->
                w.write(head)
                pictures.forEachIndexed { i, path ->
                    w.write(".p$i{--u:url(data:image/png;base64,")
                    w.write(Base64.getEncoder().encodeToString(byPath.getValue(path).read()))
                    w.write(")}\n")
                }
                w.write(body)
            }
        } catch (e: java.io.IOException) {
            part.delete()
            throw e
        }
        if (out.exists() && !out.delete()) { part.delete(); throw UserError(Msg.t("Can't replace ${out.path}", "无法替换 ${out.path}")) }
        if (!part.renameTo(out)) { part.delete(); throw UserError(Msg.t("Can't write ${out.path}", "无法写入 ${out.path}")) }
        return Result(apps.size, out.length())
    }
}

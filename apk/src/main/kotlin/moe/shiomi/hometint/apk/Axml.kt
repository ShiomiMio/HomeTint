// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

import java.util.TreeMap

@DslMarker
annotation class AxmlDsl

/**
 * Android binary XML (the ResXMLTree format of AndroidManifest.xml and compiled res/xml, res/drawable files), laid out
 * as aapt2 writes it: XML header, UTF-16 string pool, resource map, namespaces, elements.
 *
 * ```
 * val bytes = Axml.document {
 *     element("manifest") {
 *         attr("package", "com.example.pack")
 *         attr(AndroidAttrs.versionCode, 3)
 *         element("application") { ref(AndroidAttrs.label, table.id("string", "app_name")) }
 *     }
 * }
 * ```
 * Attributes in the android namespace ([Attr]) carry their framework id; the namespace declaration for them is added
 * by itself. Text content is not supported (icon packs need none).
 */
object Axml {
    fun document(block: Document.() -> Unit): ByteArray = Document().apply(block).toByteArray()

    /** The document itself, to write as binary XML ([Document.toByteArray]) or as source ([Document.toText]). */
    fun tree(block: Document.() -> Unit): Document = Document().apply(block)

    @AxmlDsl
    class Document internal constructor() {
        private val namespaces = LinkedHashMap<String, String>() // uri -> prefix
        private var root: Element? = null

        /** Declares a namespace on the root element; the android one is declared by itself when used. */
        fun namespace(prefix: String, uri: String) {
            namespaces[uri] = prefix
        }

        fun element(name: String, block: Element.() -> Unit = {}) {
            check(root == null) { "a document has one root element" }
            root = Element(name).apply(block)
        }

        /**
         * The document as XML source that aapt2 compiles back to the same attributes: strings exactly as they are
         * (escaped as aapt2 reads them, see [ResText.attribute]), references by name ([names] gives `type/name` for an
         * id, `android:type/name` for a framework one), other values as resource XML writes them. [omit] leaves out an
         * element ([omit] (element, null)) or an attribute of it, by name.
         */
        fun toText(names: (Int) -> String?, omit: (element: String, attr: String?) -> Boolean = { _, _ -> false }): String {
            val root = checkNotNull(root) { "no root element" }
            val used = LinkedHashMap(namespaces)
            root.walk { e -> if (e.attrs.any { it.ns == AndroidAttrs.NS }) used.putIfAbsent(AndroidAttrs.NS, "android") }
            val out = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            fun write(e: Element, depth: Int) {
                val indent = "    ".repeat(depth)
                val attrs = ArrayList<String>()
                if (depth == 0) for ((uri, prefix) in used) attrs += "xmlns:$prefix=\"${ResText.attribute(uri)}\""
                for (a in e.attrs) {
                    if (omit(e.name, a.name)) continue
                    val prefix = a.ns?.let { (used[it] ?: error("namespace $it not declared")) + ":" } ?: ""
                    // (An enum attribute takes its value's name in source.)
                    val enum = if (a.ns == AndroidAttrs.NS) a.value?.takeIf { it.dataType == ResValue.TYPE_INT_DEC }
                        ?.let { ENUMS[a.name]?.getOrNull(it.data) } else null
                    val v = enum ?: a.string?.let(ResText::attribute) ?: ResText.xml(ResText.value(checkNotNull(a.value) { "an attribute has a string or a value" }, names))
                    attrs += "$prefix${a.name}=\"$v\""
                }
                val children = e.children.filterNot { omit(it.name, null) }
                val close = if (children.isEmpty()) " />" else ">"
                val inline = "$indent<${e.name}" + attrs.joinToString("") { " $it" } + close
                // One line where it fits, else an attribute per line (as Android Studio lays out a manifest).
                if (inline.length <= 120 || attrs.size < 2) out.append(inline).append('\n')
                else {
                    out.append(indent).append('<').append(e.name).append('\n')
                    attrs.forEachIndexed { i, a -> out.append(indent).append("    ").append(a).append(if (i == attrs.size - 1) close else "").append('\n') }
                }
                if (children.isNotEmpty()) {
                    children.forEach { write(it, depth + 1) }
                    out.append(indent).append("</").append(e.name).append(">\n")
                }
            }
            check(!omit(root.name, null)) { "the root element can't be left out" }
            write(root, 0)
            return out.toString()
        }

        fun toByteArray(): ByteArray {
            val root = checkNotNull(root) { "no root element" }
            // Attribute names with ids lead the pool, in id order, so the resource map is index-aligned with them.
            val ids = TreeMap<Int, String> { a, b -> Integer.compareUnsigned(a, b) }
            root.walk { e ->
                for (a in e.attrs) if (a.id != 0) {
                    val old = ids.put(a.id, a.name)
                    require(old == null || old == a.name) { "id 0x%08x used for $old and ${a.name}".format(a.id) }
                    if (a.ns == AndroidAttrs.NS && AndroidAttrs.NS !in namespaces) namespaces[AndroidAttrs.NS] = "android"
                }
            }
            val pool = StringPool(utf8 = false)
            val nameIndex = HashMap<Int, Int>()
            for ((id, name) in ids) nameIndex[id] = pool.addNew(name)

            val nodes = LeBuffer(1024)
            var line = 1
            for ((uri, prefix) in namespaces) {
                nodes.chunk(Chunk.XML_START_NAMESPACE, NODE_HEADER) {
                    u32(1).u32(Chunk.NO_INDEX).u32(pool.add(prefix)).u32(pool.add(uri))
                }
            }

            fun write(e: Element) {
                val at = line++
                val name = pool.add(e.name)
                val sorted = e.attrs.sortedWith(ORDER)
                nodes.chunk(Chunk.XML_START_ELEMENT, NODE_HEADER) {
                    u32(at).u32(Chunk.NO_INDEX)
                    u32(Chunk.NO_INDEX).u32(name) // element namespace (none), name
                    u16(ATTR_EXT).u16(ATTR_SIZE).u16(sorted.size)
                    // 1-based positions of android:id, class and style, as aapt2 records them.
                    u16(sorted.indexOfFirst { it.id == AndroidAttrs.id.id } + 1)
                    u16(sorted.indexOfFirst { it.ns == null && it.name == "class" } + 1)
                    u16(sorted.indexOfFirst { it.ns == null && it.name == "style" } + 1)
                    for (a in sorted) {
                        u32(if (a.ns == null) Chunk.NO_INDEX else pool.add(a.ns))
                        u32(if (a.id != 0) nameIndex.getValue(a.id) else pool.add(a.name))
                        if (a.string != null) {
                            val s = pool.add(a.string)
                            u32(s).u16(8).u8(0).u8(ResValue.TYPE_STRING).u32(s) // raw value = the same string
                        } else {
                            val v = checkNotNull(a.value) { "an attribute has a string or a value" }
                            u32(Chunk.NO_INDEX).u16(8).u8(0).u8(v.dataType).u32(v.data)
                        }
                    }
                }
                e.children.forEach { write(it) }
                nodes.chunk(Chunk.XML_END_ELEMENT, NODE_HEADER) {
                    u32(at).u32(Chunk.NO_INDEX).u32(Chunk.NO_INDEX).u32(name)
                }
            }
            write(root)
            for ((uri, prefix) in namespaces.entries.reversed()) {
                nodes.chunk(Chunk.XML_END_NAMESPACE, NODE_HEADER) {
                    u32(1).u32(Chunk.NO_INDEX).u32(pool.add(prefix)).u32(pool.add(uri))
                }
            }

            val out = LeBuffer(nodes.size + 1024)
            out.chunk(Chunk.XML, 8) {
                pool.write(this)
                chunk(Chunk.XML_RESOURCE_MAP, 8) { for (id in ids.keys) u32(id) }
                buffer(nodes)
            }
            return out.toByteArray()
        }
    }

    @AxmlDsl
    class Element internal constructor(val name: String) {
        internal val attrs = ArrayList<Attribute>()
        internal val children = ArrayList<Element>()

        fun element(name: String, block: Element.() -> Unit = {}): Element = Element(name).apply(block).also { children += it }

        /** Attributes without a namespace (such as `package`, or `component` in appfilter.xml). */
        fun attr(name: String, value: String) = add(Attribute(null, name, 0, value, null))
        fun attr(name: String, value: Int) = attr(name, ResValue.int(value))
        fun attr(name: String, value: Boolean) = attr(name, ResValue.bool(value))
        fun attr(name: String, value: ResValue) = add(Attribute(null, name, 0, null, value))

        /** Attributes in the android namespace, written with their framework resource id. */
        fun attr(a: Attr, value: String) = add(Attribute(AndroidAttrs.NS, a.name, a.id, value, null))
        fun attr(a: Attr, value: Int) = attr(a, ResValue.int(value))
        fun attr(a: Attr, value: Boolean) = attr(a, ResValue.bool(value))
        fun attr(a: Attr, value: ResValue) = add(Attribute(AndroidAttrs.NS, a.name, a.id, null, value))

        /** `android:x="@0x…"`: a reference to an own (0x7f…) or framework (0x01…) resource. */
        fun ref(a: Attr, id: Int) = attr(a, ResValue.reference(id))

        private fun add(a: Attribute) {
            require(a.id != 0 || a.ns == null)
            require(attrs.none { it.ns == a.ns && it.name == a.name }) { "duplicate attribute ${a.name} on <$name>" }
            attrs += a
        }

        internal fun walk(f: (Element) -> Unit) {
            f(this)
            children.forEach { it.walk(f) }
        }
    }

    internal class Attribute(val ns: String?, val name: String, val id: Int, val string: String?, val value: ResValue?)

    private const val NODE_HEADER = 16 // ResXMLTree_node
    private const val ATTR_EXT = 20 // sizeof(ResXMLTree_attrExt): attributes start right after it
    private const val ATTR_SIZE = 20 // sizeof(ResXMLTree_attribute)

    /** Enum attributes written here, by name: their values' names by value (aapt2 takes only the names in source). */
    private val ENUMS = mapOf(AndroidAttrs.paddingMode.name to listOf("nest", "stack"))

    // aapt2's order: attributes with ids by id (the platform's attribute lookup relies on it), then the rest by name.
    private val ORDER = Comparator<Attribute> { a, b ->
        when {
            a.id != 0 && b.id != 0 -> Integer.compareUnsigned(a.id, b.id)
            a.id != 0 -> -1
            b.id != 0 -> 1
            else -> compareValuesBy(a, b, { it.ns ?: "" }, { it.name })
        }
    }
}

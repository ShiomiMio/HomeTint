// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.apk

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * resources.arsc for one package, laid out as aapt2 writes it: table header, UTF-8 value pool, then the package with
 * its UTF-16 type pool, UTF-8 key pool and, per type, a typeSpec chunk followed by one dense type chunk per
 * configuration. New values are simple ones, or arrays of them ([array]); no styles or plurals.
 *
 * A new table ([ResTable] constructor) has fixed type ids from [TYPES] (drawable = 1 … array = 9, whether used or
 * not); entries are numbered in the order they are first named, through [id] or a value, so [id] can be called before
 * the value is set (for example to reference a resource from binary XML) and the same calls always give the same ids.
 *
 * A loaded table ([load]) starts from an aapt2-built one and only appends: see [load].
 *
 * PNG icons belong in the nodpi configuration (`ResConfig(density = ResConfig.DENSITY_NONE)`, res/drawable-nodpi/):
 * in the default one the platform treats them as mdpi and scales them up for the screen.
 */
class ResTable private constructor(val packageName: String, val packageId: Int, parsed: Parsed?) {
    constructor(packageName: String, packageId: Int = 0x7f) : this(packageName, packageId, null)

    private class Type(val id: Int, val name: String) {
        /** By entry index; null = an id the loaded table leaves unused (removed by resource shrinking). */
        val entries = ArrayList<Entry?>()
        var fromTable = false // has a typeSpec in the loaded table
        var res0 = 0
        var oldFlags = IntArray(0)
        val oldChunks = ArrayList<ByteArray>() // the loaded table's type chunks, verbatim
    }

    private class Entry(val type: Type, val index: Int, val name: String) {
        var key = -1 // index in the key pool
        val values = LinkedHashMap<ResConfig, Value>() // added here
        val oldConfigs = ArrayList<ByteArray>() // 64-byte configurations the loaded table has a value for
    }

    /** A string (into the value pool), a typed value, or an array of typed values ([items]). */
    private class Value(val string: String?, val value: ResValue?, val items: List<ResValue>? = null) {
        /** Its entry's bytes: ResTable_entry and Res_value, or ResTable_map_entry and a ResTable_map per item. */
        val size: Int get() = if (items == null) ENTRY_SIZE else MAP_ENTRY_SIZE + MAP_SIZE * items.size
    }

    private class Parsed(
        val valuePool: StringPool, val typePool: StringPool, val keyPool: StringPool, val header: ByteArray,
        val items: List<Any>, val types: List<Type>,
    )

    private val valuePool = parsed?.valuePool ?: StringPool(utf8 = true)
    private val typePool = parsed?.typePool ?: StringPool(utf8 = false)
    private val keyPool = parsed?.keyPool ?: StringPool(utf8 = true)
    private val packageHeader: ByteArray? = parsed?.header
    private val items: List<Any> = parsed?.items ?: emptyList() // Type or a verbatim chunk, in the table's order
    private val loaded = parsed != null
    private val types = ArrayList<Type>() // by type id - 1
    private val typesByName = HashMap<String, Type>()
    private val byName = HashMap<String, Entry>()
    private val ambiguous = HashSet<String>()

    init {
        require(packageName.isNotEmpty() && packageName.length < 128) { "package name: $packageName" }
        require(packageId in 0x02..0x7f) { "package id: $packageId" }
        if (parsed == null) {
            TYPES.forEach { newType(it) }
        } else {
            for (t in parsed.types) {
                types += t
                typesByName.putIfAbsent(t.name, t)
                for (e in t.entries) if (e != null) {
                    val key = "${t.name}/${e.name}"
                    if (byName.putIfAbsent(key, e) != null) ambiguous += key
                }
            }
        }
    }

    /** The id of `type/name`, giving it the next free entry id of its type the first time. */
    fun id(type: String, name: String): Int = entry(type, name).let { resId(it) }

    /** A file, such as res/drawable-nodpi/x.png or res/xml/appfilter.xml (types drawable, mipmap, xml, raw, color). */
    fun file(type: String, name: String, path: String, config: ResConfig = ResConfig.DEFAULT): Int {
        require(type in FILE_TYPES) { "$type resources are not files" }
        require(path.startsWith("res/") && !path.contains("..") && !path.contains('\\')) { "path: $path" }
        return put(type, name, config, Value(path, null))
    }

    fun string(name: String, value: String, config: ResConfig = ResConfig.DEFAULT): Int =
        put("string", name, config, Value(value, null))

    /** `#AARRGGBB`. */
    fun color(name: String, argb: Int, config: ResConfig = ResConfig.DEFAULT): Int =
        put("color", name, config, Value(null, ResValue.color(argb)))

    /** A color that is another color resource, such as the framework's `system_accent1_100` (0x0106003a). */
    fun colorRef(name: String, id: Int, config: ResConfig = ResConfig.DEFAULT): Int =
        put("color", name, config, Value(null, ResValue.reference(id)))

    fun bool(name: String, value: Boolean, config: ResConfig = ResConfig.DEFAULT): Int =
        put("bool", name, config, Value(null, ResValue.bool(value)))

    fun integer(name: String, value: Int, config: ResConfig = ResConfig.DEFAULT): Int =
        put("integer", name, config, Value(null, ResValue.int(value)))

    /** Any other simple value, for example a reference in a drawable alias. */
    fun value(type: String, name: String, value: ResValue, config: ResConfig = ResConfig.DEFAULT): Int =
        put(type, name, config, Value(null, value))

    /**
     * An `<array>` of typed values ([items], for example references to drawables), as aapt2 writes one: a map entry
     * whose items are named ATTR_MIN + their index. Resources.obtainTypedArray reads it in this order.
     */
    fun array(name: String, items: List<ResValue>, config: ResConfig = ResConfig.DEFAULT): Int {
        require(items.isNotEmpty() && items.size <= MAX_ARRAY) { "array $name: ${items.size} items" }
        return put("array", name, config, Value(null, null, items))
    }

    /** `type/name` of one of this table's own ids (a loaded table's too), or null for any other id. */
    fun name(id: Int): String? {
        if (id ushr 24 != packageId) return null
        val t = types.getOrNull((id ushr 16 and 0xFF) - 1) ?: return null
        val e = t.entries.getOrNull(id and 0xFFFF) ?: return null
        return "${t.name}/${e.name}"
    }

    /**
     * A value added to this table, not one a loaded table had: a file ([isFile], [string] is its path in the APK), a
     * string ([string]), a typed [value] or an array of typed values ([items]).
     */
    class Added(
        val type: String, val name: String, val config: ResConfig, val string: String?, val value: ResValue?,
        val items: List<ResValue>? = null,
    ) {
        val isFile: Boolean get() = type in FILE_TYPES && string != null
    }

    /** Every value added here: by type id, then entry id, then in the order its configurations were added. */
    fun added(): List<Added> = types.flatMap { t ->
        t.entries.filterNotNull().flatMap { e -> e.values.map { (c, v) -> Added(t.name, e.name, c, v.string, v.value, v.items) } }
    }

    fun build(): ByteArray {
        for (t in types) for (e in t.entries) if (e != null) {
            check(e.values.isNotEmpty() || e.oldConfigs.isNotEmpty()) { "${t.name}/${e.name} was named but has no value" }
        }
        // Keys first: the key pool is written before the entries that use it.
        for (t in types) for (e in t.entries) if (e != null && e.key < 0) e.key = keyPool.add(e.name)

        val pkg = LeBuffer(4096)
        pkg.chunk(Chunk.TABLE_PACKAGE, packageHeader?.size ?: PACKAGE_HEADER) { start ->
            u32(packageId)
            for (i in 0 until 128) u16(if (i < packageName.length) packageName[i].code else 0)
            val typeStringsAt = size
            if (packageHeader != null) {
                bytes(packageHeader, 268, packageHeader.size - 268) // lastPublicType/Key, typeIdOffset as they were
            } else {
                zeros(PACKAGE_HEADER - 268) // typeStrings, lastPublicType, keyStrings, lastPublicKey, typeIdOffset
            }
            setU32(typeStringsAt, size - start)
            typePool.write(this)
            setU32(typeStringsAt + 8, size - start)
            keyPool.write(this)
            val written = HashSet<Type>()
            for (item in items) {
                if (item is Type) {
                    writeType(this, item)
                    written += item
                } else {
                    bytes(item as ByteArray)
                }
            }
            for (t in types) if (t !in written) writeType(this, t)
        }

        val out = LeBuffer(pkg.size + 4096)
        out.chunk(Chunk.TABLE, 12) {
            u32(1) // packageCount
            valuePool.write(this)
            buffer(pkg)
        }
        return out.toByteArray()
    }

    private fun writeType(out: LeBuffer, t: Type) {
        if (t.entries.isEmpty() && !t.fromTable) return
        // New configurations: default first, then the others in the order they first appear.
        val configs = LinkedHashSet<ResConfig>()
        if (t.entries.any { it != null && ResConfig.DEFAULT in it.values }) configs += ResConfig.DEFAULT
        for (e in t.entries) if (e != null) configs += e.values.keys
        val n = t.entries.size
        out.chunk(Chunk.TABLE_TYPE_SPEC, 16) {
            u8(t.id).u8(t.res0).u16(t.oldChunks.size + configs.size).u32(n) // id, res0, typesCount, entryCount
            for (i in 0 until n) u32(specFlags(t, i))
        }
        t.oldChunks.forEach { out.bytes(it) }
        for (config in configs) {
            out.chunk(Chunk.TABLE_TYPE, TYPE_HEADER) { typeStart ->
                u8(t.id).u8(0).u16(0) // id, flags (dense, 32-bit offsets), reserved
                u32(n)
                u32(TYPE_HEADER + 4 * n) // entriesStart
                config.write(this)
                check(size - typeStart == TYPE_HEADER)
                var offset = 0
                for (e in t.entries) {
                    val v = e?.values?.get(config)
                    if (v != null) {
                        u32(offset)
                        offset += v.size
                    } else {
                        u32(NO_ENTRY)
                    }
                }
                for (e in t.entries) {
                    if (e == null) continue
                    val v = e.values[config] ?: continue
                    if (v.items != null) {
                        // ResTable_map_entry: size, flags (complex), key, parent (none), count; then name + Res_value each.
                        u16(MAP_ENTRY_SIZE).u16(FLAG_COMPLEX).u32(e.key).u32(0).u32(v.items.size)
                        v.items.forEachIndexed { i, item -> u32(ATTR_MIN + i).u16(8).u8(0).u8(item.dataType).u32(item.data) }
                        continue
                    }
                    u16(8).u16(0).u32(e.key) // ResTable_entry: size, flags, key
                    if (v.string != null) {
                        u16(8).u8(0).u8(ResValue.TYPE_STRING).u32(valuePool.add(v.string))
                    } else {
                        val typed = checkNotNull(v.value) { "a value without items has a string or a typed value" }
                        u16(8).u8(0).u8(typed.dataType).u32(typed.data)
                    }
                }
            }
        }
    }

    // Loaded flags stay; an entry with added values also gets the configuration bits in which any two of its values
    // differ (aapt2's rule), so the platform reloads it when, say, night mode changes.
    private fun specFlags(t: Type, i: Int): Int {
        val old = if (i < t.oldFlags.size) t.oldFlags[i] else 0
        val e = t.entries[i] ?: return old
        if (e.values.isEmpty()) return old
        val configs = e.oldConfigs + e.values.keys.map { it.bytes() }
        var flags = old
        for (a in configs.indices) for (b in a + 1 until configs.size) flags = flags or ResConfig.diff(configs[a], configs[b])
        return flags
    }

    private fun put(type: String, name: String, config: ResConfig, value: Value): Int {
        val e = entry(type, name)
        val bytes = config.bytes()
        require(config !in e.values && e.oldConfigs.none { it.contentEquals(bytes) }) {
            "$type/$name already has a value for $config"
        }
        e.values[config] = value
        return resId(e)
    }

    /** Resources of [type] so far (the loaded table's counted). */
    fun count(type: String): Int = typesByName[type]?.entries?.size ?: 0

    private fun entry(type: String, name: String): Entry {
        val key = "$type/$name"
        require(key !in ambiguous) { "$key names more than one resource in the loaded table" }
        byName[key]?.let { return it }
        require(NAME.matches(name)) { "resource name: $name" }
        val t = typesByName[type] ?: if (loaded && type in TYPES) newType(type) else {
            throw IllegalArgumentException("unsupported resource type $type")
        }
        require(t.entries.size < MAX_ENTRIES) { "too many $type resources" }
        return Entry(t, t.entries.size, name).also {
            t.entries += it
            byName[key] = it
        }
    }

    private fun newType(name: String): Type {
        val t = Type(typePool.size + 1, name)
        require(t.id <= 0xFF) { "too many resource types" }
        typePool.addNew(name)
        types += t
        typesByName[name] = t
        return t
    }

    private fun resId(e: Entry) = (packageId shl 24) or (e.type.id shl 16) or e.index

    companion object {
        /**
         * Entries a type has at most: indices 0..0xFFFE. 0xFFFF is left unused, the value 16-bit entry fields use for
         * "none" (as the 16-bit offsets of a type chunk do, see [load]).
         */
        const val MAX_ENTRIES = 0xFFFF

        /** Types of a new table in type-id order: drawable = 0x01, mipmap = 0x02 … integer = 0x08, array = 0x09. */
        val TYPES = listOf("drawable", "mipmap", "xml", "string", "color", "bool", "raw", "integer", "array")

        /** Items an [array] holds at most. */
        private const val MAX_ARRAY = 1024

        private val FILE_TYPES = setOf("drawable", "mipmap", "xml", "raw", "color")
        private val NAME = Regex("^[A-Za-z_][A-Za-z0-9_.]*$")
        private const val PACKAGE_HEADER = 288 // ResTable_package with typeIdOffset
        private const val TYPE_HEADER = 20 + ResConfig.SIZE // ResTable_type
        private const val ENTRY_SIZE = 16 // ResTable_entry + Res_value
        private const val MAP_ENTRY_SIZE = 16 // ResTable_map_entry
        private const val MAP_SIZE = 12 // ResTable_map: name + Res_value
        private const val FLAG_COMPLEX = 0x0001
        private const val ATTR_MIN = 0x01000001 // ResTable_map::ATTR_MIN, the name of an array's first item
        private const val NO_ENTRY = -1
        private const val FLAG_SPARSE = 0x01
        private const val FLAG_OFFSET16 = 0x02
        private const val ENTRY_FLAG_COMPACT = 0x0008

        /**
         * Reads an aapt2-built resources.arsc with exactly one package and renames that package to [packageName].
         *
         * Everything in it stays as it is, and ids never change: type chunks (simple, complex/bag, compact or sparse
         * entries alike), the value pool (styled strings included), the key and type pools (only appended to), the
         * typeSpec flags, and any other package chunk (library, overlayable, staged alias) are written back verbatim.
         * Only the typeSpec chunks are rewritten, to count added entries and chunks.
         *
         * [id] then finds the existing ids by name (refusing names the table holds twice, as after name collapsing).
         * Added entries take the next ids of their type; a type the table lacks (one of [TYPES]) gets the next type
         * id; values added for an existing name in a new configuration (a night variant, say) are allowed. Added
         * values go into new type chunks, one per configuration, next to the loaded ones.
         *
         * Refused (IllegalArgumentException): a table without exactly one package, other table-level chunks, a
         * package id that is not an app's (0x00 shared library, 0x01 system), a non-zero typeIdOffset, and any chunk
         * whose sizes or offsets do not hold together.
         */
        fun load(arsc: ByteArray, packageName: String): ResTable {
            val b = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
            fun u8(p: Int) = arsc[p].toInt() and 0xFF
            fun u16(p: Int) = b.getShort(p).toInt() and 0xFFFF
            fun u32(p: Int) = b.getInt(p)
            fun chunkEnd(p: Int, end: Int): Int {
                require(p + 8 <= end) { "truncated chunk at $p" }
                val size = u32(p + 4)
                require(size >= 8 && size % 4 == 0 && p.toLong() + size <= end) { "bad chunk size at $p" }
                return p + size
            }

            require(arsc.size >= 12 && u16(0) == Chunk.TABLE && u32(4) == arsc.size) { "not a resource table" }
            require(u32(8) == 1) { "the table must hold exactly one package, not ${u32(8)}" }
            var valuePool: StringPool? = null
            var pkg = -1
            var p = u16(2)
            while (p < arsc.size) {
                val next = chunkEnd(p, arsc.size)
                when (u16(p)) {
                    Chunk.STRING_POOL -> {
                        require(valuePool == null) { "two value string pools" }
                        valuePool = StringPool.parse(arsc, p)
                    }
                    Chunk.TABLE_PACKAGE -> {
                        require(pkg < 0) { "more than one package" }
                        pkg = p
                    }
                    else -> throw IllegalArgumentException("unsupported table chunk 0x%04x".format(u16(p)))
                }
                p = next
            }
            val values = requireNotNull(valuePool) { "no value string pool" }
            require(pkg >= 0) { "no package" }

            val pkgEnd = chunkEnd(pkg, arsc.size)
            val headerSize = u16(pkg + 2)
            require(headerSize >= 284 && pkg + headerSize <= pkgEnd) { "bad package header" }
            val id = u32(pkg + 8)
            require(id in 0x02..0x7f) { "package id 0x%02x is not an app's (shared library or system?)".format(id) }
            require(headerSize < 288 || u32(pkg + 284) == 0) { "typeIdOffset is not supported" }
            val typeStrings = pkg + u32(pkg + 268)
            val keyStrings = pkg + u32(pkg + 276)
            val typePool = StringPool.parse(arsc, typeStrings)
            val keyPool = StringPool.parse(arsc, keyStrings)
            val types = (0 until typePool.size).map { Type(it + 1, typePool[it]) }
            val items = ArrayList<Any>()

            p = pkg + headerSize
            while (p < pkgEnd) {
                val next = chunkEnd(p, pkgEnd)
                when (u16(p)) {
                    Chunk.STRING_POOL -> require(p == typeStrings || p == keyStrings) { "unexpected string pool at $p" }
                    Chunk.TABLE_TYPE_SPEC -> {
                        require(u16(p + 2) == 16) { "typeSpec header size ${u16(p + 2)}" }
                        val tid = u8(p + 8)
                        require(tid in 1..types.size) { "type id $tid without a name" }
                        val t = types[tid - 1]
                        require(!t.fromTable) { "two typeSpec chunks for type $tid" }
                        val n = u32(p + 12)
                        require(n in 0..MAX_ENTRIES && p + 16 + 4L * n <= next) { "bad typeSpec for type $tid" }
                        t.fromTable = true
                        t.res0 = u8(p + 9)
                        t.oldFlags = IntArray(n) { u32(p + 16 + 4 * it) }
                        repeat(n) { t.entries += null }
                        items += t
                    }
                    Chunk.TABLE_TYPE -> {
                        val tid = u8(p + 8)
                        require(tid in 1..types.size && types[tid - 1].fromTable) { "type chunk before its typeSpec" }
                        val t = types[tid - 1]
                        readType(arsc, p, next, t, keyPool)
                        t.oldChunks += arsc.copyOfRange(p, next)
                    }
                    else -> items += arsc.copyOfRange(p, next) // library, overlayable, staged alias…: verbatim
                }
                p = next
            }
            val parsed = Parsed(values, typePool, keyPool, arsc.copyOfRange(pkg, pkg + headerSize), items, types)
            return ResTable(packageName, id, parsed)
        }

        /** Notes which entries the type chunk at [at] has a value for, and their names. */
        private fun readType(arsc: ByteArray, at: Int, end: Int, t: Type, keys: StringPool) {
            val b = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN)
            fun u16(p: Int) = b.getShort(p).toInt() and 0xFFFF
            val headerSize = u16(at + 2)
            val flags = arsc[at + 9].toInt() and 0xFF
            val count = b.getInt(at + 12)
            val entriesStart = b.getInt(at + 16)
            val configSize = b.getInt(at + 20)
            require(headerSize >= 24 && configSize >= 4 && 20 + configSize <= headerSize && at + headerSize <= end) {
                "bad type chunk header for type ${t.id}"
            }
            val wide = flags and FLAG_OFFSET16 == 0 || flags and FLAG_SPARSE != 0
            require(count >= 0 && at + headerSize + count.toLong() * (if (wide) 4 else 2) <= at + entriesStart &&
                at + entriesStart <= end) { "bad type chunk offsets for type ${t.id}" }
            val config = ResConfig.normalize(arsc, at + 20, configSize)
            val offsets = at + headerSize

            fun entry(index: Int, offset: Int) {
                require(index < t.entries.size) { "entry ${t.id}/$index beyond its typeSpec" }
                val e = at + entriesStart + offset
                require(offset >= 0 && e + 8 <= end) { "entry ${t.id}/$index outside its chunk" }
                val compact = u16(e + 2) and ENTRY_FLAG_COMPACT != 0
                val key = if (compact) u16(e) else b.getInt(e + 4)
                require(key in 0 until keys.size) { "entry ${t.id}/$index has no key" }
                val entry = t.entries[index] ?: Entry(t, index, keys[key]).also {
                    it.key = key
                    t.entries[index] = it
                }
                entry.oldConfigs += config
            }

            for (i in 0 until count) {
                when {
                    flags and FLAG_SPARSE != 0 -> {
                        val v = b.getInt(offsets + 4 * i) // u16 index, u16 offset / 4
                        entry(v and 0xFFFF, (v ushr 16) * 4)
                    }
                    flags and FLAG_OFFSET16 != 0 -> {
                        val o = u16(offsets + 2 * i) // offset / 4, 0xFFFF = none
                        if (o != 0xFFFF) entry(i, o * 4)
                    }
                    else -> {
                        val o = b.getInt(offsets + 4 * i)
                        if (o != NO_ENTRY) entry(i, o)
                    }
                }
            }
        }
    }
}

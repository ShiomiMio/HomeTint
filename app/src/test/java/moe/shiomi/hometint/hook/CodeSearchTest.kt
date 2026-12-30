// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.hook

import java.io.ByteArrayInputStream
import java.io.File
import java.util.Base64
import java.util.zip.InflaterInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A method found in a dex file by what it does. */
class CodeSearchTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** An app whose second dex file, of three, is [CODE]. */
    private fun app(second: ByteArray): File = folder.newFile().also { f ->
        ZipOutputStream(f.outputStream()).use { zip ->
            for ((name, data) in listOf("classes.dex" to empty(second), "classes2.dex" to second, "classes3.dex" to empty(second))) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
    }

    /** [dex] with none of its tables. */
    private fun empty(dex: ByteArray) = dex.copyOf().also { it.fill(0, 0x38, 0x68) }

    private val code = InflaterInputStream(ByteArrayInputStream(Base64.getDecoder().decode(CODE))).use { it.readBytes() }

    @Test
    fun `the method that looks up a map, in the class with the text`() {
        assertArrayEquals(arrayOf("a.B", "c"), CodeSearch.lookup(app(code), "Some.Tag"))
        assertArrayEquals(arrayOf("a.C", "c"), CodeSearch.lookup(app(code), "Other.Tag"))
    }

    @Test
    fun `nothing without the text`() {
        assertNull(CodeSearch.lookup(app(code), "Some.Other"))
        assertNull(CodeSearch.lookup(app(code), "kept"))
    }

    private companion object {
        /**
         * Compressed, of:
         * ```
         * class B {
         *     static final ConcurrentHashMap<String, Integer> kept = new ConcurrentHashMap<>();
         *     static int c(String app, String cls) { Integer i = kept.get(app + "/" + cls); return i == null ? 0 : i; }
         *     static int d(String app, String cls) { return new java.io.File(app, cls).exists() ? 1 : 0; }
         *     static void e(String s) { System.out.println("Some.Tag" + s); }
         * }
         * class C {
         *     static int c(String app, String cls) { Integer i = B.kept.get(cls); return i == null ? 2 : i; }
         *     static void f() { System.out.println("Other.Tag"); }
         * }
         * ```
         */
        const val CODE =
            "eNqNlcFvG0UUxt/srtdO4sRbh+AmtMQstOohju021HEc9dACapBRqgZZCFCliT22t1mvV/Y6hAKlSD0AEioHDhxagcSBG2oFElcOHDhwQPR/qD" +
            "hyrEQFfDM7SVzgwFo/v5n3Zt58M7M70xJ7k6UzVRKz6cz9B6+dvffxzT+O/vTtRvv+zTuDl0980k0ShUS011jJkn7u2kSnKPbPAIcRTcBehDVg" +
            "v4Odhf1R19/E388W0W3YP00ihvIUmAU5sAAWgQtOggJYAVugCa6BW+Ar8D34FTwAToJoDbwINsFl0ABvgCugDTzggz54C1wD74OPwC3wGbgDvg" +
            "bfAKSlFMXzmQRTIA2m9Vwzcr7gCJAL8iSYp7jf/pPQ9jfMFcun+B1lW+cm7ZNjPDTjHGntz+my9B/VZZlnXmuQD4MqV+lL0LOqngCxNZRl9JS2" +
            "x5S16TjJvYjjho7L+qLSnlR+C+qeVvpteo5ivc8orXG/iQNra2vRgrImnVBrFcen8J9X48brlNS6/8LzOZJeseO68R9xad/VcQstDB2T79s2cN" +
            "kEhc40cgf5DNSljQUMI8tZlKU9La3joKesZ6EkbSwaNlUNi7JGBjGpbxIlE9bU+eVeuxgxLKXIQRu1/yzDmJ4H6b1zMbvQkao99UZYiO5rnFMa" +
            "mdK4YMxRmJ+BQqmpTGlTajKlzU9SSb1Lxtj8juj5ScUOdn0Ra1xF9ix6S8VSYUavmTGmR463wJ4gmdVBVqZ+++uHb9RJK52Gap9SsaSeE2pFSq" +
            "03fS/wonNkr8fWOFcjtkHmRr1OrE4GTKLOi+drylyo0fF6i/u73k6RB0E/4pHXD4pbXifg0WggajRTv8p3edHrF1/yfNTnDuqXBl4QbUUDwXs1" +
            "mo3dPg86xY0gEh0xqFF2zLm5fVU0o8d96OwFnRrN/8t3fuT5rX+m2Hp7GAmMdSr2jSLPLzb7QXM0GIggKl44KF7kw+4rPPz/LddpYjPqisHyq7" +
            "xDqa1+T6gSa5DRqJPZkGv3Otk8DEXQItYkhn9BttjzhtGQWJvMjogohQVpcH8kyNoRYURmfxRRMpTr5AeUivrx5Cixqxp9wa5ff2H1HXebN3eQ" +
            "111zW2LPXXKb/V7o+WonCr1+SyAwEL7gQ4Fglw8Lza5o7gxHvaG71ub+UCy5PS8o8NBz186Ul9xhlxfK6MQrvFVe5ZXSytnSdqVabZVWVk+LlW" +
            "qlWS5VeeX57XalXS23ZNZdMRhiOHRaXS6XlquFlth13yPDZCePWbnZXCY3nTPliYRj7MMb1pc2++CG9UuSpW4nWOoR+AFfuUkJ7X1ks9TdZPxe" +
            "XrL3z7nHn0/t+PwdjzE6vIuMsfvIpMM7yaLDe0mezft3k02H9xPLx9+FvKOYE/eX566Rj/PLe8vKj+nLx33lWWY6sV/qs3Ubec6R9sv78m9ePh" +
            "Xf"
    }
}

/*
 * Copyright (C) 2026 The MosaicOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.documentsui.qrshare

import kotlin.math.abs
import kotlin.math.max

class QrMatrix(val dim: Int, val modules: ByteArray) {
    companion object {
        const val QUIET_ZONE = 4
        const val DARK: Byte = -1
        const val LIGHT: Byte = 0
    }
}

// Scratch storage belongs to the instance, so each producer must own its encoder.
class QrEncoder(version: Int, ecc: ErrorCorrection) {
    private val spec = specification(version, ecc)
    private val dim = 17 + 4 * version
    private val template = ByteArray(dim * dim) { UNSET }
    private val positions = IntArray(spec.totalBytes * 8)
    private val masks = IntArray(positions.size)
    private val data = IntArray(spec.dataBytes)
    private val interleaved = ByteArray(spec.totalBytes)
    private val parity = ByteArray(spec.blocks * spec.ecBytes)
    private val work = IntArray(spec.shortData + 1 + spec.ecBytes)
    private val products = IntArray(256 * spec.ecBytes)
    private val offsets = IntArray(spec.blocks)

    init {
        var offset = 0
        for (block in offsets.indices) {
            offsets[block] = offset
            offset += blockLength(block)
        }
        val generator = IntArray(spec.ecBytes + 1)
        generator[0] = 1
        var root = 1
        for (degree in 1..spec.ecBytes) {
            for (i in degree downTo 1) {
                generator[i] = generator[i] xor multiply(generator[i - 1], root)
            }
            root = multiply(root, 2)
        }
        for (factor in 0..255) {
            for (i in 0 until spec.ecBytes) {
                products[factor * spec.ecBytes + i] = multiply(factor, generator[i + 1])
            }
        }
        finder(0, 0)
        finder(dim - 7, 0)
        finder(0, dim - 7)
        for (y in spec.centers) {
            for (x in spec.centers) {
                if (template[y * dim + x] != UNSET) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        set(x + dx, y + dy, max(abs(dx), abs(dy)) != 1)
                    }
                }
            }
        }
        for (i in 8 until dim - 8) {
            if (template[6 * dim + i] == UNSET) set(i, 6, i % 2 == 0)
            if (template[i * dim + 6] == UNSET) set(6, i, i % 2 == 0)
        }
        set(8, dim - 8, true)
        val formatData = ((if (ecc == ErrorCorrection.L) 1 else 0) shl 3) or 4
        val format = ((formatData shl 10) or remainder(formatData, 0x537)) xor 0x5412
        for (i in 0 until 15) {
            val dark = (format ushr i) and 1 != 0
            when {
                i < 6 -> set(8, i, dark)
                i < 8 -> set(8, i + 1, dark)
                i == 8 -> set(7, 8, dark)
                else -> set(14 - i, 8, dark)
            }
            if (i < 8) set(dim - 1 - i, 8, dark) else set(8, dim - 15 + i, dark)
        }
        val versionBits = (version shl 12) or remainder(version, 0x1F25)
        for (i in 0 until 18) {
            val dark = (versionBits ushr i) and 1 != 0
            set(i / 3, dim - 11 + i % 3, dark)
            set(dim - 11 + i % 3, i / 3, dark)
        }
        var bit = 0
        var right = dim - 1
        var upwards = true
        while (right > 0) {
            if (right == 6) right--
            for (row in 0 until dim) {
                val y = if (upwards) dim - 1 - row else row
                for (column in 0..1) {
                    val x = right - column
                    val index = y * dim + x
                    if (template[index] != UNSET) continue
                    val mask = if ((y / 2 + x / 3) % 2 == 0) 1 else 0
                    if (bit < positions.size) {
                        positions[bit] = index
                        masks[bit] = mask
                        bit++
                    }
                    // Remainder modules carry zero before masking.
                    template[index] = (-mask).toByte()
                }
            }
            upwards = !upwards
            right -= 2
        }
        check(bit == positions.size)
    }

    fun encode(frame: ByteArray, reuse: ByteArray? = null): QrMatrix {
        require(frame.size == spec.dataBytes - 3) { "Frame must fill the byte-mode capacity" }
        val length = frame.size
        data[0] = 0x40 or (length ushr 12)
        data[1] = (length ushr 4) and 0xFF
        var previous = length and 15
        for (i in frame.indices) {
            val value = frame[i].toInt() and 0xFF
            data[i + 2] = (previous shl 4) or (value ushr 4)
            previous = value and 15
        }
        // Full-capacity frames leave exactly four terminator bits and no pad codewords.
        data[data.lastIndex] = previous shl 4
        for (block in offsets.indices) {
            val count = blockLength(block)
            System.arraycopy(data, offsets[block], work, 0, count)
            java.util.Arrays.fill(work, count, count + spec.ecBytes, 0)
            for (i in 0 until count) {
                val base = work[i] * spec.ecBytes
                for (j in 0 until spec.ecBytes) {
                    work[i + j + 1] = work[i + j + 1] xor products[base + j]
                }
            }
            for (i in 0 until spec.ecBytes) {
                parity[block * spec.ecBytes + i] = work[count + i].toByte()
            }
        }
        var next = 0
        for (column in 0..spec.shortData) {
            for (block in offsets.indices) {
                if (column < blockLength(block)) {
                    interleaved[next++] = data[offsets[block] + column].toByte()
                }
            }
        }
        for (column in 0 until spec.ecBytes) {
            for (block in offsets.indices) {
                interleaved[next++] = parity[block * spec.ecBytes + column]
            }
        }
        val out = if (reuse != null && reuse.size == template.size) {
            reuse
        } else {
            ByteArray(template.size)
        }
        System.arraycopy(template, 0, out, 0, template.size)
        for (i in positions.indices) {
            val bit = (interleaved[i ushr 3].toInt() ushr (7 - (i and 7))) and 1
            out[positions[i]] = (-(bit xor masks[i])).toByte()
        }
        return QrMatrix(dim, out)
    }

    private fun blockLength(block: Int): Int =
        spec.shortData + if (block < spec.shortBlocks) 0 else 1

    private fun set(x: Int, y: Int, dark: Boolean) {
        template[y * dim + x] = if (dark) QrMatrix.DARK else QrMatrix.LIGHT
    }

    private fun finder(left: Int, top: Int) {
        for (y in -1..7) {
            for (x in -1..7) {
                if (left + x !in 0 until dim || top + y !in 0 until dim) continue
                val radius = max(abs(x - 3), abs(y - 3))
                set(left + x, top + y, radius == 3 || radius <= 1)
            }
        }
    }

    private class Specification(
        val shortBlocks: Int,
        val longBlocks: Int,
        val shortData: Int,
        val ecBytes: Int,
        val centers: IntArray
    ) {
        val blocks = shortBlocks + longBlocks
        val dataBytes = blocks * shortData + longBlocks
        val totalBytes = dataBytes + blocks * ecBytes
    }

    companion object {
        private const val UNSET: Byte = 2
        private val V10_M = Specification(4, 1, 43, 26, intArrayOf(6, 28, 50))
        private val V20_M = Specification(3, 13, 41, 26, intArrayOf(6, 34, 62, 90))
        private val V27_L = Specification(8, 4, 122, 30, intArrayOf(6, 34, 62, 90, 118))
        private val V40_L = Specification(19, 6, 118, 30, intArrayOf(6, 30, 58, 86, 114, 142, 170))

        fun frameLength(version: Int, ecc: ErrorCorrection): Int =
            specification(version, ecc).dataBytes - 3

        private fun specification(version: Int, ecc: ErrorCorrection): Specification = when {
            version == 10 && ecc == ErrorCorrection.M -> V10_M
            version == 20 && ecc == ErrorCorrection.M -> V20_M
            version == 27 && ecc == ErrorCorrection.L -> V27_L
            version == 40 && ecc == ErrorCorrection.L -> V40_L
            else -> throw IllegalArgumentException("Unsupported QR version/error correction")
        }

        private fun multiply(a: Int, b: Int): Int {
            var left = a
            var right = b
            var product = 0
            while (right != 0) {
                if (right and 1 != 0) product = product xor left
                left = left shl 1
                if (left and 0x100 != 0) left = left xor 0x11D
                right = right ushr 1
            }
            return product
        }

        private fun remainder(value: Int, polynomial: Int): Int {
            val degree = 31 - Integer.numberOfLeadingZeros(polynomial)
            var rest = value shl degree
            while (rest != 0) {
                val shift = 31 - Integer.numberOfLeadingZeros(rest) - degree
                if (shift < 0) break
                rest = rest xor (polynomial shl shift)
            }
            return rest
        }
    }
}

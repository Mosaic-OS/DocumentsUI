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
package com.android.documentsui.qrshare.raptorq

import kotlin.math.max
import kotlin.math.min

class RaptorQEncoder(private val data: ByteArray, val symbolSize: Int) {

    val sourceSymbols: Int = max(1, (data.size + symbolSize - 1) / symbolSize)

    init {
        require(symbolSize > 0) { "symbol size must be positive" }
        require(sourceSymbols <= RaptorQParams.MAX_SOURCE_SYMBOLS) {
            "$sourceSymbols symbols of $symbolSize B exceed RaptorQ's " +
                "${RaptorQParams.MAX_SOURCE_SYMBOLS}-symbol limit"
        }
    }

    private val params = RaptorQParams.forSourceSymbols(sourceSymbols)
    private val words = Symbols.words(symbolSize)

    private val intermediate: Array<LongArray> = run {
        val isis = LongArray(params.kPrime) { it.toLong() }
        RaptorQSolver(params, symbolSize).solve(isis) { row, dst ->
            if (row < sourceSymbols) {
                Symbols.xorPacked(data, row * symbolSize, sourceLength(row), dst)
            }
        } ?: error("RaptorQ constraint matrix is singular for K'=${params.kPrime}")
    }

    private val scratch = object : ThreadLocal<Scratch>() {
        override fun initialValue() = Scratch(words)
    }

    fun encode(esi: Int, out: ByteArray, offset: Int) {
        require(esi >= 0) { "negative ESI" }
        if (esi < sourceSymbols) {
            val n = sourceLength(esi)
            System.arraycopy(data, esi * symbolSize, out, offset, n)
            java.util.Arrays.fill(out, offset + n, offset + symbolSize, 0.toByte())
            return
        }
        val s = scratch.get()!!
        symbolForIsi(params.isiForEsi(esi), s)
        Symbols.unpack(s.symbol, out, offset, symbolSize)
    }

    private fun symbolForIsi(isi: Long, into: Scratch) {
        java.util.Arrays.fill(into.symbol, 0L)
        val n = params.columns(isi, into.columns)
        for (i in 0 until n) Symbols.xorInto(into.symbol, intermediate[into.columns[i]])
    }

    private fun sourceLength(index: Int): Int =
        min(symbolSize, data.size - index * symbolSize).coerceAtLeast(0)

    private class Scratch(words: Int) {
        val columns = IntArray(RaptorQParams.MAX_ROW_COLUMNS)
        val symbol = LongArray(words)
    }
    companion object {
        const val MAX_SOURCE_SYMBOLS = RaptorQParams.MAX_SOURCE_SYMBOLS
    }
}

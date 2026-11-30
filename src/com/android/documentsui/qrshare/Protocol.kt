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

import com.android.documentsui.qrshare.raptorq.RaptorQEncoder

object Protocol {

    const val MAGIC: Byte = 0x51
    const val VERSION = 2

    // Sessions draw ids below this one, so an announcement never mixes with a broadcast.
    const val ANNOUNCE_STREAM_ID = 0xFFFF

    const val TYPE_HEADER = 0
    const val TYPE_DATA = 1

    const val FLAG_DEFLATE = 0x01

    const val DATA_OVERHEAD = 1 + 1 + 2 + 4 + 4 + 2

    private const val HEADER_FIXED = 1 + 1 + 2 + 4 + 4 + 4 + 2 + 1 + 4 + 1 + 2

    fun frameLength(blockSize: Int): Int = blockSize + DATA_OVERHEAD

    fun maxNameBytes(blockSize: Int): Int = (frameLength(blockSize) - HEADER_FIXED).coerceAtLeast(0)
}

object FrameCodec {

    fun writeDataFrame(
        out: ByteArray,
        streamId: Int,
        blockCount: Int,
        esi: Int,
        encoder: RaptorQEncoder
    ) {
        java.util.Arrays.fill(out, 0.toByte())
        out[0] = Protocol.MAGIC
        out[1] = ((Protocol.VERSION shl 4) or Protocol.TYPE_DATA).toByte()
        putShort(out, 2, streamId)
        putInt(out, 4, blockCount)
        putInt(out, 8, esi)
        encoder.encode(esi, out, 12)
        seal(out)
    }

    fun writeHeaderFrame(
        out: ByteArray,
        streamId: Int,
        blockCount: Int,
        payloadSize: Int,
        payloadCrc32: Int,
        blockSize: Int,
        flags: Int,
        originalSize: Int,
        nameBytes: ByteArray
    ) {
        java.util.Arrays.fill(out, 0.toByte())
        out[0] = Protocol.MAGIC
        out[1] = ((Protocol.VERSION shl 4) or Protocol.TYPE_HEADER).toByte()
        putShort(out, 2, streamId)
        putInt(out, 4, blockCount)
        putInt(out, 8, payloadSize)
        putInt(out, 12, payloadCrc32)
        putShort(out, 16, blockSize)
        out[18] = flags.toByte()
        putInt(out, 19, originalSize)
        val n = minOf(nameBytes.size, 255, out.size - 24 - 2)
        out[23] = n.toByte()
        System.arraycopy(nameBytes, 0, out, 24, n)
        seal(out)
    }

    private fun seal(out: ByteArray) {
        val crc = Crc16.compute(out, 0, out.size - 2)
        putShort(out, out.size - 2, crc)
    }

    private fun putShort(b: ByteArray, off: Int, v: Int) {
        b[off] = (v ushr 8).toByte()
        b[off + 1] = v.toByte()
    }

    private fun putInt(b: ByteArray, off: Int, v: Int) {
        b[off] = (v ushr 24).toByte()
        b[off + 1] = (v ushr 16).toByte()
        b[off + 2] = (v ushr 8).toByte()
        b[off + 3] = v.toByte()
    }
}

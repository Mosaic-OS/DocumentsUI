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

object Crc16 {
    private val TABLE = IntArray(256).also { t ->
        for (i in 0 until 256) {
            var crc = i shl 8
            repeat(8) {
                crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
            }
            t[i] = crc and 0xFFFF
        }
    }

    fun compute(data: ByteArray, offset: Int, length: Int): Int {
        var crc = 0xFFFF
        for (i in offset until offset + length) {
            val idx = ((crc ushr 8) xor (data[i].toInt() and 0xFF)) and 0xFF
            crc = ((crc shl 8) and 0xFFFF) xor TABLE[idx]
        }
        return crc and 0xFFFF
    }
}

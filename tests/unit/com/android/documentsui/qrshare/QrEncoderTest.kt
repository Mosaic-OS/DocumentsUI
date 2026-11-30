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

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
class QrEncoderTest {
    @Test
    fun matchesZxingMatrices() {
        val expected = longArrayOf(4157352613L, 4002170817L, 3418757444L)
        for ((index, preset) in Presets.ALL.withIndex()) {
            assertEquals(preset.id, expected[index], crc(preset.qrVersion, preset.ecc))
        }
        assertEquals("announcement", 1313565744L, crc(10, ErrorCorrection.M))
    }

    private fun crc(version: Int, ecc: ErrorCorrection): Long {
        val frame = ByteArray(QrEncoder.frameLength(version, ecc)) { (it * 31 + 7).toByte() }
        val matrix = QrEncoder(version, ecc).encode(frame)
        return CRC32().apply { update(matrix.modules) }.value
    }
}

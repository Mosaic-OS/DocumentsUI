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

object Announcement {
    private const val VERSION = 10

    // A static, low-density code, because camera apps cannot reliably spot the broadcast itself.
    fun encode(fileName: String, size: Int): QrMatrix {
        val frame = ByteArray(QrEncoder.frameLength(VERSION, ErrorCorrection.M))
        val name = fileName.toByteArray(Charsets.UTF_8)
        val nameLength = minOf(name.size, Protocol.maxNameBytes(frame.size - Protocol.DATA_OVERHEAD))
        val blockSize = Presets.SAFE.blockSize
        FrameCodec.writeHeaderFrame(
            out = frame,
            streamId = Protocol.ANNOUNCE_STREAM_ID,
            blockCount = (size - 1) / blockSize + 1,
            payloadSize = size,
            payloadCrc32 = 0,
            blockSize = blockSize,
            flags = 0,
            originalSize = size,
            nameBytes = name.copyOf(nameLength)
        )
        return QrEncoder(VERSION, ErrorCorrection.M).encode(frame)
    }
}

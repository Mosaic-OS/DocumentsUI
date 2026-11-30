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

import android.content.ContentResolver
import android.net.Uri
import com.android.documentsui.qrshare.raptorq.RaptorQEncoder
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.random.Random

enum class SendError { FILE_TOO_LARGE, CANNOT_OPEN, EMPTY, TOO_LARGE_FOR_PRESET, CANNOT_PREPARE }

class SendException(val error: SendError) : Exception(error.name)

class SendSession private constructor(
    val fileName: String,
    val preset: Preset,
    val payloadSize: Int,
    val originalSize: Int,
    val compressed: Boolean,
    val factory: FrameFactory
) {
    val blockCount: Int get() = factory.blockCount

    fun secondsPerPass(codesPerSecond: Float): Double =
        if (codesPerSecond <= 0f) Double.NaN else blockCount / codesPerSecond.toDouble()

    fun start() = factory.start()
    fun stop() = factory.stop()

    companion object {
        private const val CHUNK_SIZE = 64 * 1024

        fun prepare(
            resolver: ContentResolver,
            uri: Uri,
            fileName: String,
            sizeHint: Long,
            preset: Preset
        ): SendSession = prepare(resolver, uri, fileName, sizeHint, preset, AtomicReference()) {}

        internal fun prepare(
            resolver: ContentResolver,
            uri: Uri,
            fileName: String,
            sizeHint: Long,
            preset: Preset,
            openStream: AtomicReference<InputStream?>,
            checkActive: () -> Unit
        ): SendSession {
            checkActive()
            val raw = read(resolver, uri, sizeHint, openStream, checkActive)
            checkActive()
            if (raw.isEmpty()) throw SendException(SendError.EMPTY)
            val deflated = deflate(raw, checkActive)
            checkActive()
            val payload = deflated ?: raw
            val symbols = (payload.size + preset.blockSize - 1) / preset.blockSize
            if (symbols > RaptorQEncoder.MAX_SOURCE_SYMBOLS) {
                throw SendException(SendError.TOO_LARGE_FOR_PRESET)
            }
            val name = fileName.substringAfterLast('/')
            val crc = CRC32().apply { update(payload) }.value.toInt()
            checkActive()
            val factory = FrameFactory(
                payload = payload,
                preset = preset,
                streamId = Random.nextInt(1, 0xFFFF),
                fileName = name,
                payloadCrc32 = crc,
                originalSize = raw.size,
                flags = if (deflated != null) Protocol.FLAG_DEFLATE else 0
            )
            try {
                checkActive()
                factory.validate()
                checkActive()
            } catch (failure: Throwable) {
                factory.stop()
                throw failure
            }
            return SendSession(name, preset, payload.size, raw.size, deflated != null, factory)
        }

        private fun read(
            resolver: ContentResolver,
            uri: Uri,
            sizeHint: Long,
            openStream: AtomicReference<InputStream?>,
            checkActive: () -> Unit
        ): ByteArray {
            try {
                val input = resolver.openInputStream(uri)
                    ?: throw SendException(SendError.CANNOT_OPEN)
                openStream.set(input)
                return Closeable { openStream.getAndSet(null)?.close() }.use {
                    checkActive()
                    val limit = QrShare.MAX_FILE_BYTES.toInt()
                    var bytes = ByteArray(sizeHint.coerceIn(1L, limit.toLong()).toInt())
                    var count = 0
                    while (true) {
                        checkActive()
                        if (count == bytes.size) {
                            val next = input.read()
                            if (next < 0) break
                            if (count == limit) throw SendException(SendError.FILE_TOO_LARGE)
                            checkActive()
                            bytes = bytes.copyOf((bytes.size * 2).coerceAtMost(limit))
                            bytes[count++] = next.toByte()
                        } else {
                            val n = input.read(bytes, count, minOf(bytes.size - count, CHUNK_SIZE))
                            if (n < 0) break
                            if (n == 0) {
                                checkActive()
                                val next = input.read()
                                if (next < 0) break
                                bytes[count++] = next.toByte()
                            } else {
                                count += n
                            }
                        }
                    }
                    checkActive()
                    if (count == bytes.size) bytes else bytes.copyOf(count)
                }
            } catch (_: IOException) {
                throw SendException(SendError.CANNOT_OPEN)
            } catch (_: SecurityException) {
                throw SendException(SendError.CANNOT_OPEN)
            }
        }

        private fun deflate(input: ByteArray, checkActive: () -> Unit): ByteArray? {
            val limit = (input.size.toLong() * 97 / 100).toInt()
            if (limit == 0) return null
            val deflater = Deflater(Deflater.BEST_COMPRESSION)
            try {
                var offset = 0
                var bytes = ByteArray(minOf(CHUNK_SIZE, limit))
                var count = 0
                while (!deflater.finished()) {
                    checkActive()
                    if (deflater.needsInput() && offset < input.size) {
                        val size = minOf(CHUNK_SIZE, input.size - offset)
                        deflater.setInput(input, offset, size)
                        offset += size
                        if (offset == input.size) deflater.finish()
                    }
                    if (count == bytes.size) {
                        bytes = bytes.copyOf((bytes.size * 2).coerceAtMost(limit))
                    }
                    val n = deflater.deflate(bytes, count, bytes.size - count)
                    count += n
                    if (count >= limit || (n == 0 && offset == input.size)) return null
                }
                return if (count == bytes.size) bytes else bytes.copyOf(count)
            } catch (_: Exception) {
                checkActive()
                return null
            } finally {
                deflater.end()
            }
        }
    }
}

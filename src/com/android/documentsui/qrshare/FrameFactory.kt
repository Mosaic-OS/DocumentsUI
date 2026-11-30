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
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicInteger

class FrameFactory(
    private val payload: ByteArray,
    private val preset: Preset,
    private val streamId: Int,
    fileName: String,
    private val payloadCrc32: Int,
    private val originalSize: Int,
    private val flags: Int
) {

    private val encoder = RaptorQEncoder(payload, preset.blockSize)
    val blockCount: Int get() = encoder.sourceSymbols

    private val frameLength = preset.frameLength
    private val nameBytes: ByteArray = run {
        val raw = fileName.toByteArray(Charsets.UTF_8)
        val max = Protocol.maxNameBytes(preset.blockSize).coerceAtMost(255)
        if (raw.size <= max) raw else raw.copyOf(max)
    }

    private val headerInterval = (preset.codesPerFrame * preset.maxCodeFps).coerceIn(16, 120)

    private val codeSlot = AtomicInteger(0)

    private val dataCounter = AtomicInteger(0)

    private val queue = ArrayBlockingQueue<QrMatrix>(QUEUE_DEPTH)
    private val spare = ArrayBlockingQueue<ByteArray>(QUEUE_DEPTH)
    private val workers = ArrayList<Thread>()

    @Volatile
    private var running = false

    fun validate() {
        val probe = ByteArray(frameLength)
        FrameCodec.writeDataFrame(probe, streamId, encoder.sourceSymbols, 0, encoder)
        QrEncoder(preset.qrVersion, preset.ecc).encode(probe)
    }

    fun start() {
        if (running) return
        running = true
        val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
        repeat(threads) { index ->
            val t = Thread({ produceLoop() }, "qr-encode-$index")
            t.priority = Thread.NORM_PRIORITY + 1
            t.isDaemon = true
            workers.add(t)
            t.start()
        }
    }

    fun stop() {
        running = false
        for (t in workers) t.interrupt()
        workers.clear()
        queue.clear()
        spare.clear()
    }

    fun poll(): QrMatrix? = queue.poll()

    fun recycle(code: QrMatrix) {
        spare.offer(code.modules)
    }

    fun queueDepth(): Int = queue.size

    private fun produceLoop() {
        val qr = QrEncoder(preset.qrVersion, preset.ecc)
        val scratch = ByteArray(frameLength)
        while (running) {
            try {
                val code = buildCode(qr, scratch, codeSlot.getAndIncrement())
                queue.put(code)
            } catch (e: InterruptedException) {
                return
            } catch (_: Exception) {

            }
        }
    }

    private fun buildCode(qr: QrEncoder, scratch: ByteArray, slot: Int): QrMatrix {

        val isHeader = slot < INITIAL_HEADERS || slot % headerInterval == 0
        if (isHeader) {
            FrameCodec.writeHeaderFrame(
                out = scratch,
                streamId = streamId,
                blockCount = encoder.sourceSymbols,
                payloadSize = payload.size,
                payloadCrc32 = payloadCrc32,
                blockSize = preset.blockSize,
                flags = flags,
                originalSize = originalSize,
                nameBytes = nameBytes
            )
        } else {
            val esi = dataCounter.getAndIncrement()
            FrameCodec.writeDataFrame(scratch, streamId, encoder.sourceSymbols, esi, encoder)
        }
        return qr.encode(scratch, spare.poll())
    }

    private companion object {
        const val QUEUE_DEPTH = 24
        const val INITIAL_HEADERS = 3
    }
}

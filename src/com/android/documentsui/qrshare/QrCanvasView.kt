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

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.AttributeSet
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

class QrCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    @Volatile
    var source: (() -> QrMatrix?)? = null

    @Volatile
    var recycler: ((QrMatrix) -> Unit)? = null

    @Volatile
    var codesPerFrame: Int = 1

    @Volatile
    var maxCodeFps: Int = 30

    @Volatile
    var refreshHz: Float = 0f
        private set

    @Volatile
    var holdRefreshes: Int = 0
        private set

    @Volatile
    var codesPerSecond: Float = 0f
        private set

    @Volatile
    var codesShown: Long = 0L
        private set

    private var renderer: Renderer? = null

    init {
        holder.addCallback(this)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        renderer = Renderer(display?.refreshRate ?: 60f).also { it.start() }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        renderer?.redraw()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        renderer?.stop()
        renderer = null
    }

    private class Slot {
        var nextFlip = 0L
        var front: Bitmap? = null
        private var back: Bitmap? = null
        private var padded: ByteArray? = null

        fun load(code: QrMatrix) {
            val dim = code.dim
            var target = back
            if (target == null || target.width != dim) {
                target?.recycle()
                target = Bitmap.createBitmap(dim, dim, Bitmap.Config.ALPHA_8)
            }
            val rowBytes = target.rowBytes
            val pixels = if (rowBytes == dim) {
                code.modules
            } else {
                val buffer = padded?.takeIf { it.size == rowBytes * dim }
                    ?: ByteArray(rowBytes * dim).also { padded = it }
                for (y in 0 until dim) {
                    System.arraycopy(code.modules, y * dim, buffer, y * rowBytes, dim)
                }
                buffer
            }
            target.copyPixelsFromBuffer(ByteBuffer.wrap(pixels, 0, rowBytes * dim))
            back = front
            front = target
        }

        fun release() {
            front?.recycle()
            back?.recycle()
            front = null
            back = null
        }
    }

    private inner class Renderer(initialRefreshHz: Float) : Choreographer.FrameCallback {

        private val thread = HandlerThread("qr-render", Process.THREAD_PRIORITY_DISPLAY)
        private lateinit var handler: Handler
        private var choreographer: Choreographer? = null

        @Volatile
        private var alive = true

        private val paint = Paint().apply {
            isAntiAlias = false
            isFilterBitmap = false
            isDither = false
            color = Color.BLACK
        }
        private val dst = Rect()

        private var slots: Array<Slot> = emptyArray()
        private var hold = 0
        private var needsRedraw = true

        private var vsync = 0L
        private var lastFrameNanos = 0L
        private var periodNanos = (1e9f / initialRefreshHz.coerceIn(30f, 240f)).toLong()
        private val deltas = LongArray(31)
        private var deltaCount = 0
        private var deltaIndex = 0

        private var statsWindowStart = 0L
        private var statsWindowCodes = 0

        fun start() {
            refreshHz = 1e9f / periodNanos
            thread.start()
            handler = Handler(thread.looper)
            handler.post {
                choreographer = Choreographer.getInstance().also { it.postFrameCallback(this) }
            }
        }

        fun redraw() {
            handler.post { needsRedraw = true }
        }

        fun stop() {
            val stopped = CountDownLatch(1)
            val posted = handler.post {
                alive = false
                choreographer?.removeFrameCallback(this)
                for (slot in slots) slot.release()
                slots = emptyArray()
                stopped.countDown()
            }
            if (posted) {
                try {
                    stopped.await(500, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            thread.quitSafely()
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!alive) return
            choreographer?.postFrameCallback(this)
            advanceClock(frameTimeNanos)

            val count = codesPerFrame.coerceIn(1, MAX_CODES)
            val wantedHold = Preset.holdFor(refreshHz, maxCodeFps)
            if (slots.size != count || wantedHold != hold) rephase(count, wantedHold)

            var flipped = false
            for (slot in slots) {
                if (vsync < slot.nextFlip) continue
                slot.nextFlip = nextPhase(vsync, hold)

                val fresh = source?.invoke() ?: continue
                slot.load(fresh)
                recycler?.invoke(fresh)
                flipped = true
                statsWindowCodes++
                codesShown++
            }
            tickStats(frameTimeNanos)

            if (flipped || needsRedraw) {
                needsRedraw = false
                drawFrame()
            }
        }

        private fun advanceClock(frameTimeNanos: Long) {
            val last = lastFrameNanos
            lastFrameNanos = frameTimeNanos
            if (last == 0L) return
            val delta = frameTimeNanos - last
            if (delta <= 0L) return
            vsync += ((delta + periodNanos / 2) / periodNanos).coerceAtLeast(1L)
            recordDelta(delta)
        }

        private fun recordDelta(delta: Long) {
            deltas[deltaIndex] = delta.coerceAtMost(MAX_PERIOD_NANOS)
            deltaIndex = (deltaIndex + 1) % deltas.size
            if (deltaCount < deltas.size) deltaCount++
            if (deltaIndex % 8 == 0 && deltaCount >= 9) {
                val sorted = deltas.copyOf(deltaCount)
                sorted.sort()
                periodNanos = sorted[deltaCount / 2].coerceAtLeast(MIN_PERIOD_NANOS)
                refreshHz = 1e9f / periodNanos
            }
        }

        private fun rephase(count: Int, newHold: Int) {
            if (slots.size != count) {
                for (slot in slots) slot.release()
                slots = Array(count) { Slot() }
                needsRedraw = true
            }
            hold = newHold
            holdRefreshes = newHold
            for (i in slots.indices) {

                slots[i].nextFlip = nextPhase(vsync - 1, newHold)
            }
        }

        private fun nextPhase(after: Long, period: Int): Long {
            val k = after.floorDiv(period.toLong()) + 1
            return k * period
        }

        private fun tickStats(now: Long) {
            if (statsWindowStart == 0L) {
                statsWindowStart = now
                statsWindowCodes = 0
                return
            }
            val elapsed = now - statsWindowStart
            if (elapsed >= 500_000_000L) {
                codesPerSecond = statsWindowCodes * 1e9f / elapsed
                statsWindowStart = now
                statsWindowCodes = 0
            }
        }

        private fun drawFrame() {
            val surfaceHolder = holder
            if (!surfaceHolder.surface.isValid) return
            val canvas: Canvas = try {
                surfaceHolder.lockHardwareCanvas()
            } catch (_: Exception) {
                null
            } ?: return
            try {
                canvas.drawColor(Color.WHITE)
                layout(canvas)
            } catch (_: Throwable) {

            } finally {
                try {
                    surfaceHolder.unlockCanvasAndPost(canvas)
                } catch (_: Exception) {

                }
            }
        }

        private fun layout(canvas: Canvas) {
            val n = slots.size
            if (n == 0) return
            val viewW = canvas.width
            val viewH = canvas.height
            if (viewW <= 0 || viewH <= 0) return

            val cols: Int
            val rows: Int
            when {
                n == 1 -> { cols = 1; rows = 1 }
                n == 2 && viewW >= viewH -> { cols = 2; rows = 1 }
                n == 2 -> { cols = 1; rows = 2 }
                else -> { cols = 2; rows = (n + 1) / 2 }
            }

            val cellW = viewW / cols
            val cellH = viewH / rows

            for (i in 0 until n) {
                val bitmap = slots[i].front ?: continue
                val modules = bitmap.width

                val withQuiet = modules + QrMatrix.QUIET_ZONE * 2
                val scale = max(1, min(cellW / withQuiet, cellH / withQuiet))
                val drawn = modules * scale
                val originX = (i % cols) * cellW + (cellW - drawn) / 2
                val originY = (i / cols) * cellH + (cellH - drawn) / 2
                dst.set(originX, originY, originX + drawn, originY + drawn)
                canvas.drawBitmap(bitmap, null, dst, paint)
            }
        }
    }

    private companion object {
        const val MAX_CODES = 4
        const val MIN_PERIOD_NANOS = 4_000_000L
        const val MAX_PERIOD_NANOS = 100_000_000L
    }
}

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

import kotlin.math.ceil
import kotlin.math.max

enum class ErrorCorrection { L, M }

data class Preset(
    val id: String,
    val qrVersion: Int,
    val ecc: ErrorCorrection,
    val codesPerFrame: Int,
    val maxCodeFps: Int
) {

    val frameLength: Int = QrEncoder.frameLength(qrVersion, ecc)

    val blockSize: Int = frameLength - Protocol.DATA_OVERHEAD

    val modules: Int = 17 + 4 * qrVersion

    fun holdRefreshes(refreshHz: Float): Int = holdFor(refreshHz, maxCodeFps)

    fun codeFpsOn(refreshHz: Float): Float =
        if (refreshHz <= 0f) 0f else refreshHz / holdRefreshes(refreshHz)

    fun rawBytesPerSecond(refreshHz: Float): Double =
        codesPerFrame * codeFpsOn(refreshHz).toDouble() * blockSize

    companion object {

        const val MIN_HOLD_REFRESHES = 2

        fun holdFor(refreshHz: Float, maxCodeFps: Int): Int {
            if (refreshHz <= 0f || maxCodeFps <= 0) return MIN_HOLD_REFRESHES

            val needed = ceil(refreshHz / maxCodeFps - 0.05f).toInt()
            return max(MIN_HOLD_REFRESHES, needed)
        }
    }
}

object Presets {

    val SAFE = Preset(
        id = "safe",
        qrVersion = 20,
        ecc = ErrorCorrection.M,
        codesPerFrame = 1,
        maxCodeFps = 15
    )

    val BALANCED = Preset(
        id = "balanced",
        qrVersion = 27,
        ecc = ErrorCorrection.L,
        codesPerFrame = 2,
        maxCodeFps = 30
    )

    val TURBO = Preset(
        id = "turbo",
        qrVersion = 40,
        ecc = ErrorCorrection.L,
        codesPerFrame = 2,
        maxCodeFps = 60
    )

    val ALL = listOf(SAFE, BALANCED, TURBO)

    val DEFAULT = BALANCED

    fun byId(id: String): Preset = ALL.firstOrNull { it.id == id } ?: DEFAULT
}

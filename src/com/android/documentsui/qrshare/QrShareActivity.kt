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
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import com.android.documentsui.R
import com.android.documentsui.base.DocumentInfo
import com.android.documentsui.base.UserId
import com.android.documentsui.util.Material3Config.Companion.getRes
import com.google.android.material.button.MaterialButton

class QrShareActivity : AppCompatActivity() {
    private lateinit var model: QrShareViewModel
    private lateinit var root: View
    private lateinit var presets: RadioGroup
    private lateinit var startButton: MaterialButton
    private lateinit var detailsButton: MaterialButton
    private lateinit var detailsScroll: View
    private lateinit var canvasContainer: FrameLayout
    private val summaryRows = mutableMapOf<Int, TextView>()
    private val detailRows = mutableMapOf<Int, TextView>()
    private var canvas: QrCanvasView? = null
    private var displayedSession: SendSession? = null
    private var started = false
    private var broadcastWindow = false
    private var originalBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    private var originalMode = 0
    private var modeRequest: Pair<Int, Int>? = null
    private var fileName = ""
    private var fileSize = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val refreshDetails = object : Runnable {
        override fun run() {
            if (!started || model.state.value?.detailsShown != true || canvas == null) return
            updateDetails()
            handler.postDelayed(this, 400)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        theme.applyStyle(getRes(R.style.DocumentsDefaultTheme), false)
        val uri = intent.data
        if (uri == null || uri.scheme != "content") {
            finish()
            return
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        originalBrightness = window.attributes.screenBrightness
        originalMode = window.attributes.preferredDisplayModeId
        setContentView(R.layout.qr_share_activity)
        root = findViewById(R.id.qr_share_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val padding = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(padding.left, padding.top, padding.right, padding.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
        val toolbar = findViewById<Toolbar>(R.id.qr_share_toolbar)
        toolbar.setTitleTextAppearance(this, getRes(R.style.ToolbarTitle))
        setSupportActionBar(toolbar)
        setTitle(R.string.qr_share_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }
        fileName = intent.getStringExtra(EXTRA_NAME)?.substringAfterLast('/')
            ?.takeIf { it.isNotEmpty() } ?: getString(R.string.qr_share_default_file_name)
        fileSize = intent.getLongExtra(EXTRA_SIZE, 0L)
        findViewById<TextView>(R.id.qr_share_file_name).text = fileName
        findViewById<TextView>(R.id.qr_share_file_size).text = formatSize(fileSize)
        if (fileSize in 1L..QrShare.MAX_FILE_BYTES) {
            findViewById<ImageView>(R.id.qr_share_announcement).setImageBitmap(announcement())
        }
        presets = findViewById(R.id.qr_share_presets)
        startButton = findViewById(R.id.qr_share_start)
        detailsButton = findViewById(R.id.qr_share_toggle_details)
        detailsScroll = findViewById(R.id.qr_share_details_scroll)
        canvasContainer = findViewById(R.id.qr_share_canvas_container)
        createRows(R.id.qr_share_summary, summaryRows, intArrayOf(
            R.string.qr_share_code,
            R.string.qr_share_codes_on_screen,
            R.string.qr_share_code_rate,
            R.string.qr_share_peak,
            R.string.qr_share_best_time
        ))
        createRows(R.id.qr_share_details, detailRows, intArrayOf(
            R.string.qr_share_size,
            R.string.qr_share_stream,
            R.string.qr_share_display,
            R.string.qr_share_codes_on_screen,
            R.string.qr_share_raw_rate,
            R.string.qr_share_buffer,
            R.string.qr_share_full_pass
        ))
        val factory = QrShareViewModel.Factory(application)
        model = ViewModelProvider(this, factory)[QrShareViewModel::class.java]
        if (savedInstanceState != null) {
            model.selectPreset(Presets.byId(savedInstanceState.getString(STATE_PRESET) ?: ""))
            model.showDetails(savedInstanceState.getBoolean(STATE_DETAILS))
        }
        presets.setOnCheckedChangeListener { _, checked ->
            model.selectPreset(when (checked) {
                R.id.qr_share_safe -> Presets.SAFE
                R.id.qr_share_turbo -> Presets.TURBO
                else -> Presets.BALANCED
            })
        }
        startButton.setOnClickListener {
            val user = UserId.of(intent.getIntExtra(EXTRA_USER, UserId.UNSPECIFIED_USER.identifier))
            model.prepare(user, uri, fileName, fileSize)
        }
        findViewById<MaterialButton>(R.id.qr_share_stop).setOnClickListener { model.stop() }
        detailsButton.setOnClickListener {
            model.showDetails(model.state.value?.detailsShown != true)
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (model.state.value?.session != null) model.stop() else finish()
            }
        })
        model.state.observe(this) { render(it) }
    }

    override fun onStart() {
        super.onStart()
        started = true
        if (::model.isInitialized) render(model.state.value!!)
    }

    override fun onStop() {
        started = false
        handler.removeCallbacks(refreshDetails)
        setBroadcastWindow(false)
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshDetails)
        removeCanvas()
        setBroadcastWindow(false)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::model.isInitialized) {
            val state = model.state.value!!
            outState.putString(STATE_PRESET, state.preset.id)
            outState.putBoolean(STATE_DETAILS, state.detailsShown)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::model.isInitialized) render(model.state.value!!)
    }

    private fun render(state: QrShareViewModel.UiState) {
        val session = state.session
        findViewById<View>(R.id.qr_share_setup).visibility =
            if (session == null) View.VISIBLE else View.GONE
        findViewById<View>(R.id.qr_share_broadcast).visibility =
            if (session == null) View.GONE else View.VISIBLE
        if (displayedSession !== session) {
            removeCanvas()
            displayedSession = session
            if (session != null) {
                canvas = QrCanvasView(this).also { view ->
                    view.codesPerFrame = session.preset.codesPerFrame
                    view.maxCodeFps = session.preset.maxCodeFps
                    view.source = { session.factory.poll() }
                    view.recycler = { session.factory.recycle(it) }
                    view.contentDescription = getString(R.string.qr_share_canvas_description)
                    canvasContainer.addView(view, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    ))
                }
            }
        }
        setBroadcastWindow(started && session != null)
        detailsScroll.visibility =
            if (session != null && state.detailsShown) View.VISIBLE else View.GONE
        detailsButton.setText(if (state.detailsShown) {
            R.string.qr_share_hide_details
        } else {
            R.string.qr_share_show_details
        })
        handler.removeCallbacks(refreshDetails)
        if (started && session != null && state.detailsShown) handler.post(refreshDetails)
        if (session != null) return
        val radioId = when (state.preset.id) {
            Presets.SAFE.id -> R.id.qr_share_safe
            Presets.TURBO.id -> R.id.qr_share_turbo
            else -> R.id.qr_share_balanced
        }
        if (presets.checkedRadioButtonId != radioId) presets.check(radioId)
        for (i in 0 until presets.childCount) presets.getChildAt(i).isEnabled = !state.preparing
        startButton.isEnabled = !state.preparing
        startButton.setText(
            if (state.preparing) R.string.qr_share_preparing else R.string.qr_share_start
        )
        findViewById<TextView>(R.id.qr_share_preset_description).setText(when (state.preset.id) {
            Presets.SAFE.id -> R.string.qr_share_preset_safe_description
            Presets.TURBO.id -> R.string.qr_share_preset_turbo_description
            else -> R.string.qr_share_preset_balanced_description
        })
        updateSummary(state.preset)
        findViewById<TextView>(R.id.qr_share_error).apply {
            visibility = if (state.error == null) View.GONE else View.VISIBLE
            text = state.error?.let { errorText(it) }
        }
    }

    private fun announcement(): Bitmap {
        val code = Announcement.encode(fileName, fileSize.toInt())
        val quiet = QrMatrix.QUIET_ZONE
        val dim = code.dim + 2 * quiet
        val pixels = IntArray(dim * dim) { Color.WHITE }
        for (y in 0 until code.dim) {
            for (x in 0 until code.dim) {
                if (code.modules[y * code.dim + x] == QrMatrix.DARK) {
                    pixels[(y + quiet) * dim + x + quiet] = Color.BLACK
                }
            }
        }
        val target = resources.getDimensionPixelSize(R.dimen.qr_share_announcement_size)
        val scale = (target / dim).coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(pixels, dim, dim, Bitmap.Config.ARGB_8888)
        return Bitmap.createScaledBitmap(bitmap, dim * scale, dim * scale, false)
    }

    private fun removeCanvas() {
        canvas?.source = null
        canvas?.recycler = null
        if (::canvasContainer.isInitialized) canvasContainer.removeAllViews()
        canvas = null
        displayedSession = null
    }

    private fun setBroadcastWindow(enabled: Boolean) {
        if (!enabled && !broadcastWindow && modeRequest == null) return
        broadcastWindow = enabled
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val currentDisplay = display
            val current = currentDisplay?.mode
            val fastest = currentDisplay?.supportedModes?.filter {
                it.physicalWidth == current?.physicalWidth &&
                    it.physicalHeight == current.physicalHeight
            }?.maxByOrNull { it.refreshRate }
            val request = if (currentDisplay != null && fastest != null) {
                currentDisplay.displayId to fastest.modeId
            } else {
                null
            }
            val previous = modeRequest
            if (previous != null && previous.first != request?.first) {
                requestDisplayModes(previous.first, null)
            }
            if (request != null && request != modeRequest && !modeRequestFailed) {
                requestDisplayModes(request.first, intArrayOf(request.second))
            }
            window.attributes = window.attributes.apply {
                screenBrightness = 1f
                preferredDisplayModeId = fastest?.modeId ?: originalMode
            }
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            modeRequest?.let { requestDisplayModes(it.first, null) }
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply {
                screenBrightness = originalBrightness
                preferredDisplayModeId = originalMode
            }
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun requestDisplayModes(displayId: Int, modeIds: IntArray?) {
        try {
            val manager = getSystemService(DisplayManager::class.java)
            requestModesMethod.invoke(manager, displayId, modeIds)
            modeRequest = modeIds?.let { displayId to it[0] }
        } catch (e: ReflectiveOperationException) {
            logModeRequestFailure(e)
        } catch (e: RuntimeException) {
            logModeRequestFailure(e)
        }
    }

    private fun logModeRequestFailure(e: Exception) {
        if (!modeRequestFailed) Log.w("QrShareActivity", "Display mode request failed", e)
        modeRequestFailed = true
    }

    private fun createRows(parentId: Int, rows: MutableMap<Int, TextView>, labels: IntArray) {
        val parent = findViewById<LinearLayout>(parentId)
        for (label in labels) {
            val row = layoutInflater.inflate(R.layout.qr_share_row, parent, false)
            row.findViewById<TextView>(R.id.qr_share_row_label).setText(label)
            rows[label] = row.findViewById(R.id.qr_share_row_value)
            parent.addView(row)
        }
    }

    private fun updateSummary(preset: Preset) {
        val refresh = display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 60f
        val peak = preset.rawBytesPerSecond(refresh)
        summaryRows.getValue(R.string.qr_share_code).text = getString(
            R.string.qr_share_code_value, preset.qrVersion, preset.ecc.name, preset.blockSize
        )
        summaryRows.getValue(R.string.qr_share_codes_on_screen).text =
            preset.codesPerFrame.toString()
        summaryRows.getValue(R.string.qr_share_code_rate).text = getString(
            R.string.qr_share_code_rate_value, preset.codeFpsOn(refresh), refresh
        )
        summaryRows.getValue(R.string.qr_share_peak).text = formatRate(peak)
        summaryRows.getValue(R.string.qr_share_best_time).text = formatDuration(fileSize / peak)
    }

    private fun updateDetails() {
        val session = model.state.value?.session ?: return
        val view = canvas ?: return
        val preset = session.preset
        findViewById<TextView>(R.id.qr_share_details_name).text = session.fileName
        detailRows.getValue(R.string.qr_share_size).text = if (session.compressed) {
            getString(R.string.qr_share_size_packed,
                formatSize(session.originalSize.toLong()), formatSize(session.payloadSize.toLong()))
        } else {
            formatSize(session.originalSize.toLong())
        }
        detailRows.getValue(R.string.qr_share_stream).text = resources.getQuantityString(
            R.plurals.qr_share_stream_value, session.blockCount, preset.qrVersion,
            preset.ecc.name, preset.codesPerFrame, session.blockCount
        )
        detailRows.getValue(R.string.qr_share_display).text = resources.getQuantityString(
            R.plurals.qr_share_display_value, view.holdRefreshes, view.refreshHz, view.holdRefreshes
        )
        detailRows.getValue(R.string.qr_share_codes_on_screen).text = getString(
            R.string.qr_share_codes_value, view.codesPerSecond, view.codesShown
        )
        detailRows.getValue(R.string.qr_share_raw_rate).text =
            formatRate(view.codesPerSecond.toDouble() * preset.blockSize)
        detailRows.getValue(R.string.qr_share_buffer).text =
            getString(R.string.qr_share_buffer_value, session.factory.queueDepth())
        detailRows.getValue(R.string.qr_share_full_pass).text =
            formatDuration(session.secondsPerPass(view.codesPerSecond))
    }

    private fun errorText(failure: QrShareViewModel.Failure): String = when (failure.error) {
        SendError.FILE_TOO_LARGE ->
            getString(R.string.qr_share_error_too_large, QrShare.MAX_FILE_MEGABYTES)
        SendError.CANNOT_OPEN -> getString(R.string.qr_share_error_open)
        SendError.EMPTY -> getString(R.string.qr_share_error_empty)
        SendError.TOO_LARGE_FOR_PRESET -> getString(R.string.qr_share_error_too_large_for_preset,
            getString(when (failure.preset.id) {
                Presets.SAFE.id -> R.string.qr_share_preset_safe
                Presets.TURBO.id -> R.string.qr_share_preset_turbo
                else -> R.string.qr_share_preset_balanced
            }))
        SendError.CANNOT_PREPARE -> getString(R.string.qr_share_error_prepare)
    }

    private fun formatSize(bytes: Long): String = Formatter.formatFileSize(this, bytes)

    private fun formatRate(bytesPerSecond: Double): String {
        if (bytesPerSecond <= 0.0) return getString(R.string.qr_share_unknown_value)
        return getString(R.string.qr_share_rate, formatSize(bytesPerSecond.toLong()))
    }

    private fun formatDuration(seconds: Double): String {
        if (!seconds.isFinite() || seconds <= 0) return getString(R.string.qr_share_unknown_value)
        val total = seconds.toLong()
        return if (total < 60) {
            getString(R.string.qr_share_duration_seconds, total)
        } else {
            getString(R.string.qr_share_duration_minutes_seconds, total / 60, total % 60)
        }
    }

    companion object {
        private var modeRequestFailed = false
        private val requestModesMethod by lazy {
            DisplayManager::class.java.getMethod(
                "requestDisplayModes", Integer.TYPE, IntArray::class.java
            )
        }

        private const val EXTRA_USER = "qr_share_user"
        private const val EXTRA_NAME = "qr_share_name"
        private const val EXTRA_SIZE = "qr_share_size"
        private const val STATE_PRESET = "qr_share_preset"
        private const val STATE_DETAILS = "qr_share_details"

        @JvmStatic
        fun createIntent(context: Context, doc: DocumentInfo): Intent =
            Intent(context, QrShareActivity::class.java).apply {
                data = doc.derivedUri
                putExtra(EXTRA_USER, doc.userId.identifier)
                putExtra(EXTRA_NAME, doc.displayName)
                putExtra(EXTRA_SIZE, doc.size)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
    }
}

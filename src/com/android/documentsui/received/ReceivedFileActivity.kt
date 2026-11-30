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
package com.android.documentsui.received

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.util.Log
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.android.documentsui.R
import com.android.documentsui.base.DocumentInfo
import com.android.documentsui.base.Providers
import com.android.documentsui.base.UserId
import com.android.documentsui.files.FilesActivity
import com.android.documentsui.qrshare.QrShare
import com.android.modules.utils.build.SdkLevel
import java.io.FileNotFoundException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReceivedFileActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }
        if (!isSystemCameraCaller()) {
            rejectRequest()
            return
        }
        val action = intent.action
        val uri = intent.data
        if (!ReceivedFile.acceptsAction(action) || uri == null || !isGrantedDownloadsItem(uri)) {
            rejectRequest()
            return
        }
        lifecycleScope.launch {
            val doc = withContext(Dispatchers.IO) { resolveDocument(uri) }
            val started = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            val handled = isFinishing || !started || when {
                doc == null -> openDownloads()
                action == ReceivedFile.ACTION_SHARE -> share(doc)
                doc.isContainer -> openDownloads()
                else -> open(doc)
            }
            // The Camera falls back to its own handling unless this reports success.
            if (handled) setResult(RESULT_OK)
            finish()
        }
    }

    private fun isSystemCameraCaller(): Boolean {
        if (!SdkLevel.isAtLeastU()) return false
        val camera = try {
            packageManager.getApplicationInfo(
                "app.mosaicos.camera", PackageManager.ApplicationInfoFlags.of(0)
            )
        } catch (_: PackageManager.NameNotFoundException) {
            return false
        }
        return launchedFromUid == camera.uid && (camera.flags and ApplicationInfo.FLAG_SYSTEM) != 0
    }

    private fun isGrantedDownloadsItem(uri: Uri): Boolean {
        if (!ReceivedFile.acceptsSource(uri.scheme, uri.encodedAuthority)) return false
        val id = uri.lastPathSegment?.toLongOrNull() ?: return false
        if (id <= 0) return false
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        if (uri != MediaStore.Downloads.getContentUri(volume, id) &&
            uri != MediaStore.Files.getContentUri(volume, id)) return false
        if ((intent.flags and FLAG_GRANT_READ_URI_PERMISSION) == 0) return false
        return checkUriPermission(
            uri, Process.myPid(), Process.myUid(), FLAG_GRANT_READ_URI_PERMISSION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun rejectRequest() {
        Log.w(TAG, "Rejected received-file request")
        finish()
    }

    private fun resolveDocument(uri: Uri): DocumentInfo? {
        try {
            val item = contentResolver.query(uri, PROJECTION, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst() || PROJECTION.indices.any { cursor.isNull(it) }) {
                    return null
                }
                ReceivedFile.MediaItem(
                    cursor.getString(0), cursor.getString(1), cursor.getString(2),
                    cursor.getLong(3), cursor.getInt(4), cursor.getInt(5)
                )
            } ?: return null
            val id = item.documentId(Environment.DIRECTORY_DOWNLOADS) ?: return null
            val doc = DocumentInfo.fromUri(contentResolver, documentUri(id), UserId.CURRENT_USER)
            return doc.takeIf { item.matchesDocument(it.displayName, it.size, it.isDirectory) }
        } catch (_: FileNotFoundException) {
            return null
        } catch (_: RuntimeException) {
            return null
        }
    }

    private fun share(doc: DocumentInfo): Boolean {
        val send = Intent(Intent.ACTION_SEND).apply {
            setDataAndType(doc.documentUri, doc.mimeType)
            putExtra(Intent.EXTRA_STREAM, doc.documentUri)
            addFlags(FLAG_GRANT_READ_URI_PERMISSION)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val chooser = Intent.createChooser(send, getText(R.string.share_via))
        QrShare.addToChooser(this, chooser, doc)
        return tryLaunch(chooser) || openDownloads()
    }

    private fun open(doc: DocumentInfo): Boolean {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(doc.documentUri, doc.mimeType)
            addFlags(FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (doc.isWriteSupported) addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        return tryLaunch(view) || openDownloads()
    }

    private fun openDownloads(): Boolean {
        val folder = Intent(this, FilesActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            setDataAndType(documentUri(Providers.DOWNLOAD_DOCUMENT_ID), Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryLaunch(folder)
    }

    private fun tryLaunch(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private companion object {
        const val TAG = "ReceivedFileActivity"
        val PROJECTION = arrayOf(
            MediaColumns.VOLUME_NAME, MediaColumns.RELATIVE_PATH, MediaColumns.DISPLAY_NAME,
            MediaColumns.SIZE, MediaColumns.IS_PENDING, MediaColumns.IS_TRASHED
        )

        fun documentUri(id: String): Uri =
            DocumentsContract.buildDocumentUri(Providers.AUTHORITY_STORAGE, id)
    }
}

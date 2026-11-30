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

import android.content.ContentResolver
import android.provider.MediaStore
import com.android.documentsui.base.Providers

object ReceivedFile {
    const val ACTION_OPEN = "com.android.documentsui.action.OPEN_RECEIVED_FILE"
    const val ACTION_SHARE = "com.android.documentsui.action.SHARE_RECEIVED_FILE"

    fun acceptsAction(action: String?): Boolean = action == ACTION_OPEN || action == ACTION_SHARE

    fun acceptsSource(scheme: String?, encodedAuthority: String?): Boolean =
        scheme == ContentResolver.SCHEME_CONTENT && encodedAuthority == MediaStore.AUTHORITY

    data class MediaItem(
        val volume: String,
        val relativePath: String,
        val name: String,
        val size: Long,
        val pending: Int,
        val trashed: Int
    ) {
        fun documentId(downloads: String): String? {
            if (volume != MediaStore.VOLUME_EXTERNAL_PRIMARY || relativePath != "$downloads/") {
                return null
            }
            if (pending != 0 || trashed != 0 || size < 0) return null
            if (name.isEmpty() || name == "." || name == ".." || '/' in name || '\u0000' in name) {
                return null
            }
            return "${Providers.DOWNLOAD_DOCUMENT_ID}/$name"
        }

        fun matchesDocument(displayName: String?, size: Long, isDirectory: Boolean): Boolean =
            !isDirectory && displayName == name && this.size == size
    }
}

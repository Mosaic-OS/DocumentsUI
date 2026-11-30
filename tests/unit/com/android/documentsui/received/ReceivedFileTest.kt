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

import com.android.documentsui.received.ReceivedFile.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceivedFileTest {
    private val item = MediaItem("external_primary", "Download/", "café #1.apk", 73, 0, 0)

    @Test
    fun acceptsOnlyHandoffActions() {
        assertTrue(ReceivedFile.acceptsAction("com.android.documentsui.action.OPEN_RECEIVED_FILE"))
        assertTrue(ReceivedFile.acceptsAction("com.android.documentsui.action.SHARE_RECEIVED_FILE"))
        val otherActions = listOf(
            null, "", "android.intent.action.VIEW", "android.intent.action.SEND"
        )
        for (action in otherActions) {
            assertFalse(ReceivedFile.acceptsAction(action))
        }
    }

    @Test
    fun requiresExactContentAuthority() {
        assertTrue(ReceivedFile.acceptsSource("content", "media"))
        for (scheme in listOf(null, "file", "https", "CONTENT")) {
            assertFalse(ReceivedFile.acceptsSource(scheme, "media"))
        }
        for (authority in listOf(
            null, "", "10@media", "10%40media", "com.android.externalstorage.documents",
            "media.example", "media:80", "m%65dia", "MEDIA"
        )) {
            assertFalse(ReceivedFile.acceptsSource("content", authority))
        }
    }

    @Test
    fun buildsPrimaryDownloadsDocumentIds() {
        assertEquals("primary:Download/café #1.apk", item.documentId("Download"))
        val empty = item.copy(name = "empty", size = 0)
        assertEquals("primary:Download/empty", empty.documentId("Download"))
    }

    @Test
    fun rejectsOtherVolumes() {
        for (volume in listOf("", "external", "internal", "1234-5678")) {
            assertNull(item.copy(volume = volume).documentId("Download"))
        }
    }

    @Test
    fun requiresImmediateDownloadsParent() {
        for (path in listOf("", "Download", "download/", "Documents/", "Download/nested/",
            "/Download/", "Download/../Download/")) {
            assertNull(item.copy(relativePath = path).documentId("Download"))
        }
    }

    @Test
    fun rejectsTraversalAndNul() {
        for (name in listOf("", ".", "..", "../other", "/abs", "a/b", "a/../b", "a\u0000b")) {
            assertNull(item.copy(name = name).documentId("Download"))
        }
    }

    @Test
    fun requiresPublishedLiveRowWithKnownSize() {
        assertNull(item.copy(pending = 1).documentId("Download"))
        assertNull(item.copy(trashed = 1).documentId("Download"))
        assertNull(item.copy(size = -1).documentId("Download"))
    }

    @Test
    fun requiresMatchingRegularDocument() {
        assertTrue(item.matchesDocument(item.name, 73, false))
        assertFalse(item.matchesDocument("other.apk", 73, false))
        assertFalse(item.matchesDocument(null, 73, false))
        assertFalse(item.matchesDocument(item.name, 72, false))
        assertFalse(item.matchesDocument(item.name, -1, false))
        assertFalse(item.matchesDocument(item.name, 73, true))
    }
}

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

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LabeledIntent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract.Document
import android.service.chooser.ChooserAction
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.filters.SmallTest
import com.android.documentsui.R
import com.android.documentsui.base.DocumentInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
class QrShareTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun sizeBoundaries() {
        assertEquals(32_000_000L, QrShare.MAX_FILE_BYTES)
        assertFalse(QrShare.canShare(document(0)))
        assertFalse(QrShare.canShare(document(-1)))
        assertTrue(QrShare.canShare(document(1)))
        assertTrue(QrShare.canShare(document(32_000_000L)))
        assertFalse(QrShare.canShare(document(QrShare.MAX_FILE_BYTES + 1)))
        assertFalse(QrShare.canShare(document(33_510_000L)))
        assertFalse(QrShare.canShare(document(33_554_432L)))
    }

    @Test
    fun rejectsDirectoryVirtualAndPartial() {
        assertFalse(QrShare.canShare(document(1).apply { mimeType = Document.MIME_TYPE_DIR }))
        assertFalse(QrShare.canShare(document(1).apply { flags = Document.FLAG_VIRTUAL_DOCUMENT }))
        assertFalse(QrShare.canShare(document(1).apply { flags = Document.FLAG_PARTIAL }))
    }

    @Test
    fun oversizedDocumentAddsNeitherExtra() {
        for (hasOtherTargets in listOf(true, false)) {
            val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND), null)
            QrShare.addToChooser(context, chooser, document(33_510_000L), hasOtherTargets)
            assertFalse(chooser.hasExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS))
            assertFalse(chooser.hasExtra(Intent.EXTRA_INITIAL_INTENTS))
            assertFalse(chooser.hasExtra(Intent.EXTRA_AUTO_LAUNCH_SINGLE_CHOICE))
        }
    }

    @Test
    fun qrKeepsTheSheetOpenForASingleTarget() {
        for (hasOtherTargets in listOf(true, false)) {
            val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND), null)
            QrShare.addToChooser(context, chooser, document(1), hasOtherTargets)
            assertFalse(chooser.getBooleanExtra(Intent.EXTRA_AUTO_LAUNCH_SINGLE_CHOICE, true))
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun otherTargetsGetOnlyQrChip() {
        val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND), null)
        QrShare.addToChooser(context, chooser, document(1), hasOtherTargets = true)

        val action = customActions(chooser).single()
        assertEquals(context.getString(R.string.qr_share_action), action.label)
        assertEquals(R.drawable.ic_qr_share, action.icon.resId)
        assertFalse(chooser.hasExtra(Intent.EXTRA_INITIAL_INTENTS))
    }

    @Test
    fun apkAtSizeLimitGetsLabeledQrTarget() {
        val doc = document(QrShare.MAX_FILE_BYTES).apply {
            mimeType = "application/vnd.android.package-archive"
            derivedUri = Uri.parse("content://downloads.documents/document/42")
        }
        val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND).setType(doc.mimeType), null)

        QrShare.addToChooser(context, chooser, doc, hasOtherTargets = false)

        assertFalse(chooser.hasExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS))
        val target = initialIntents(chooser).single() as LabeledIntent
        assertEquals(ComponentName(context, QrShareActivity::class.java), target.component)
        assertEquals(doc.derivedUri, target.data)
        assertEquals(context.packageName, target.sourcePackage)
        assertEquals(R.string.qr_share_action, target.labelResource)
        assertEquals(R.drawable.ic_qr_share_target, target.iconResource)
    }

    @Test
    fun chooserWithoutSendIntentGetsFallback() {
        val chooser = Intent(Intent.ACTION_CHOOSER)
        QrShare.addToChooser(context, chooser, document(1))

        assertTrue(initialIntents(chooser).single() is LabeledIntent)
        assertFalse(chooser.hasExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS))
    }

    @Test
    @SdkSuppress(maxSdkVersion = Build.VERSION_CODES.TIRAMISU)
    fun preUUsesFallbackEvenWithOtherTargets() {
        val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND), null)
        QrShare.addToChooser(context, chooser, document(1), hasOtherTargets = true)

        assertTrue(initialIntents(chooser).single() is LabeledIntent)
        assertFalse(chooser.hasExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS))
    }

    @Test
    fun existingInitialIntentsFollowQrInOriginalOrder() {
        val view = Intent(Intent.ACTION_VIEW)
        val edit = Intent(Intent.ACTION_EDIT)
        val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND), null)
        chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(view, edit))

        QrShare.addToChooser(context, chooser, document(1), hasOtherTargets = false)

        val targets = initialIntents(chooser)
        assertTrue(targets.first() is LabeledIntent)
        assertEquals(listOf(view, edit), targets.drop(1))
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun existingCustomActionsFollowQrInOriginalOrder() {
        val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND), null)
        val icon = Icon.createWithResource(context, R.drawable.ic_qr_share)
        val pending = PendingIntent.getActivity(
            context, 0, QrShareActivity.createIntent(context, document(1)),
            PendingIntent.FLAG_IMMUTABLE
        )
        val first = ChooserAction.Builder(icon, "first", pending).build()
        val second = ChooserAction.Builder(icon, "second", pending).build()
        chooser.putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, arrayOf(first, second))

        QrShare.addToChooser(context, chooser, document(1), hasOtherTargets = true)

        val actions = customActions(chooser)
        assertEquals(context.getString(R.string.qr_share_action), actions.first().label)
        assertEquals(listOf(first, second), actions.drop(1))
    }

    private fun customActions(chooser: Intent) = IntentCompat.getParcelableArrayExtra(
        chooser, Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, ChooserAction::class.java
    ).orEmpty().filterIsInstance<ChooserAction>()

    private fun initialIntents(chooser: Intent) = IntentCompat.getParcelableArrayExtra(
        chooser, Intent.EXTRA_INITIAL_INTENTS, Intent::class.java
    ).orEmpty()

    private fun document(bytes: Long): DocumentInfo = DocumentInfo().apply {
        size = bytes
        mimeType = "application/octet-stream"
    }
}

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
import android.content.Context
import android.content.Intent
import android.content.pm.LabeledIntent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.service.chooser.ChooserAction
import androidx.annotation.VisibleForTesting
import androidx.core.content.IntentCompat
import com.android.documentsui.R
import com.android.documentsui.base.DocumentInfo
import com.android.modules.utils.build.SdkLevel

object QrShare {
    const val MAX_FILE_MEGABYTES = 32
    // Files displays sizes in decimal megabytes.
    const val MAX_FILE_BYTES = 32_000_000L

    @JvmStatic
    fun canShare(doc: DocumentInfo): Boolean =
        doc.size in 1L..MAX_FILE_BYTES && !doc.isDirectory && !doc.isVirtual && !doc.isPartial

    @JvmStatic
    fun addToChooser(context: Context, chooser: Intent, doc: DocumentInfo) {
        val target = IntentCompat.getParcelableExtra(
            chooser, Intent.EXTRA_INTENT, Intent::class.java
        )
        val hasOtherTargets = target != null && context.packageManager
            .queryIntentActivities(target, PackageManager.MATCH_DEFAULT_ONLY)
            .any { it.activityInfo.packageName != context.packageName }
        addToChooser(context, chooser, doc, hasOtherTargets)
    }

    @VisibleForTesting
    fun addToChooser(
        context: Context, chooser: Intent, doc: DocumentInfo, hasOtherTargets: Boolean
    ) {
        if (!canShare(doc)) return
        // The sheet opens a lone target directly, and the QR chip does not count as a target.
        chooser.putExtra(Intent.EXTRA_AUTO_LAUNCH_SINGLE_CHOICE, false)

        if (SdkLevel.isAtLeastU() && hasOtherTargets) {
            val pendingIntent = PendingIntent.getActivity(
                context,
                doc.userId.identifier,
                QrShareActivity.createIntent(context, doc),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val action = ChooserAction.Builder(
                Icon.createWithResource(context, R.drawable.ic_qr_share),
                context.getString(R.string.qr_share_action),
                pendingIntent
            ).build()
            val actions = mutableListOf(action)
            IntentCompat.getParcelableArrayExtra(
                chooser, Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, ChooserAction::class.java
            )?.filterIsInstanceTo(actions)
            chooser.putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, actions.toTypedArray())
            return
        }

        val target = LabeledIntent(
            QrShareActivity.createIntent(context, doc),
            context.packageName,
            R.string.qr_share_action,
            R.drawable.ic_qr_share_target
        )
        val targets = mutableListOf<Intent>(target)
        IntentCompat.getParcelableArrayExtra(
            chooser, Intent.EXTRA_INITIAL_INTENTS, Intent::class.java
        )?.filterIsInstanceTo(targets)
        chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, targets.toTypedArray())
    }
}

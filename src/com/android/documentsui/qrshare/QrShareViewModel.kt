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

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.android.documentsui.base.UserId
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class QrShareViewModel(application: Application) : AndroidViewModel(application) {
    data class Failure(val error: SendError, val preset: Preset)

    data class UiState(
        val preset: Preset = Presets.DEFAULT,
        val preparing: Boolean = false,
        val session: SendSession? = null,
        val error: Failure? = null,
        val detailsShown: Boolean = false
    )

    private val mutableState = MutableLiveData(UiState())
    val state: LiveData<UiState> = mutableState
    private var preparation: Job? = null
    private var preparationInput: AtomicReference<InputStream?>? = null
    private var generation = 0

    fun selectPreset(preset: Preset) {
        val current = mutableState.value!!
        if (!current.preparing && current.session == null && current.preset != preset) {
            mutableState.value = current.copy(preset = preset, error = null)
        }
    }

    fun showDetails(shown: Boolean) {
        mutableState.value = mutableState.value!!.copy(detailsShown = shown)
    }

    fun prepare(user: UserId, uri: Uri, fileName: String, sizeHint: Long) {
        val current = mutableState.value!!
        if (current.preparing || current.session != null) return
        val token = ++generation
        val input = AtomicReference<InputStream?>()
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var prepared: SendSession? = null
            try {
                withContext(Dispatchers.IO) {
                    val resolver = user.getContentResolver(getApplication<Application>())
                    prepared = SendSession.prepare(
                        resolver, uri, fileName, sizeHint, current.preset, input
                    ) { ensureActive() }
                }
                ensureActive()
                if (token == generation) {
                    prepared!!.start()
                    mutableState.value = mutableState.value!!.copy(
                        preparing = false,
                        session = prepared,
                        detailsShown = false
                    )
                    prepared = null
                }
            } catch (failure: Throwable) {
                ensureActive()
                if (token == generation) {
                    mutableState.value = mutableState.value!!.copy(
                        preparing = false,
                        error = Failure(
                            (failure as? SendException)?.error ?: SendError.CANNOT_PREPARE,
                            current.preset
                        )
                    )
                }
            } finally {
                prepared?.stop()
                if (token == generation) {
                    preparation = null
                    preparationInput = null
                }
            }
        }
        preparation = job
        preparationInput = input
        mutableState.value = current.copy(preparing = true, error = null)
        job.start()
    }

    fun stop() {
        generation++
        preparation?.cancel()
        preparation = null
        val input = preparationInput
        preparationInput = null
        try {
            input?.getAndSet(null)?.close()
        } catch (_: IOException) {
            // The cancelled reader has no result to publish.
        }
        val current = mutableState.value!!
        current.session?.stop()
        mutableState.value = current.copy(preparing = false, session = null, detailsShown = false)
    }

    override fun onCleared() {
        stop()
        super.onCleared()
    }

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            QrShareViewModel(application) as T
    }
}

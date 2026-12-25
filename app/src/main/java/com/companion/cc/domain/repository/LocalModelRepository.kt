package com.companion.cc.domain.repository

import android.net.Uri
import com.companion.cc.domain.model.CatalogModel
import com.companion.cc.domain.model.LocalModel
import kotlinx.coroutines.flow.Flow

/** A model-library error safe to display without exposing provider URIs or private paths. */
class LocalModelException(message: String) : IllegalStateException(message)

interface LocalModelRepository {
    fun observeModels(): Flow<List<LocalModel>>
    suspend fun getModel(id: String): LocalModel?
    suspend fun importModel(
        uri: Uri,
        onProgress: (copiedBytes: Long, totalBytes: Long?) -> Unit = { _, _ -> }
    ): LocalModel
    suspend fun importDownload(model: CatalogModel): LocalModel
    suspend fun setContextSize(id: String, contextSize: Int)
    suspend fun deleteModel(id: String)
}

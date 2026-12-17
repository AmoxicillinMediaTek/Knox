package com.knox.app.data.repo

import com.knox.app.data.crypto.CryptoManager
import com.knox.app.data.db.KnoxDatabase
import com.knox.app.data.db.ModelDao
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderDao
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.remote.ChatApi
import com.knox.app.data.remote.RemoteModel
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

class ProviderRepository(
    private val database: KnoxDatabase,
    private val providerDao: ProviderDao,
    private val modelDao: ModelDao,
    private val crypto: CryptoManager,
    private val api: ChatApi,
) {
    fun observeProviders(): Flow<List<ProviderEntity>> = providerDao.observeAll()

    fun observeEnabledModels(): Flow<List<ModelEntity>> = modelDao.observeEnabled()

    fun observeAllModels(): Flow<List<ModelEntity>> = modelDao.observeAll()

    fun observeModels(providerId: Long): Flow<List<ModelEntity>> = modelDao.observeByProvider(providerId)

    suspend fun getProviders(): List<ProviderEntity> = providerDao.getAll()

    suspend fun getProvider(id: Long): ProviderEntity? = providerDao.getById(id)

    suspend fun getModels(providerId: Long): List<ModelEntity> = modelDao.getByProvider(providerId)

    fun apiKeyOf(provider: ProviderEntity): String = crypto.decrypt(provider.encryptedApiKey)

    /**
     * Insert or update a provider, then refresh its model list. Custom models
     * (added through "Use model id") are always kept; only provider-loaded
     * models are replaced by [models].
     */
    suspend fun saveProvider(
        id: Long?,
        name: String,
        baseUrl: String,
        apiKey: String,
        models: List<ModelEntity>,
    ): Long {
        val now = System.currentTimeMillis()
        val encrypted = crypto.encrypt(apiKey.trim())
        val providerId: Long = if (id == null || id <= 0L) {
            providerDao.insert(
                ProviderEntity(
                    name = name.trim(),
                    baseUrl = baseUrl.trim(),
                    encryptedApiKey = encrypted,
                    createdAt = now,
                ),
            )
        } else {
            val existing = providerDao.getById(id)
            providerDao.update(
                ProviderEntity(
                    id = id,
                    name = name.trim(),
                    baseUrl = baseUrl.trim(),
                    encryptedApiKey = encrypted,
                    createdAt = existing?.createdAt ?: now,
                ),
            )
            id
        }

        // Custom models are user data: upsert and never delete them here.
        val customModels = models.filter { it.isCustom }.distinctBy { it.modelId }
        customModels.forEach { custom ->
            val existing = modelDao.find(providerId, custom.modelId)
            if (existing == null) {
                modelDao.insert(
                    ModelEntity(
                        providerId = providerId,
                        modelId = custom.modelId,
                        enabled = custom.enabled,
                        isCustom = true,
                    ),
                )
            } else {
                modelDao.setEnabled(existing.id, custom.enabled)
            }
        }

        // Replace only the provider-loaded models.
        val customIds = customModels.map { it.modelId }.toSet()
        val nonCustom = models
            .filter { !it.isCustom && it.modelId !in customIds }
            .distinctBy { it.modelId }
        modelDao.deleteNonCustomByProvider(providerId)
        if (nonCustom.isNotEmpty()) {
            modelDao.insertAll(
                nonCustom.map {
                    ModelEntity(
                        providerId = providerId,
                        modelId = it.modelId,
                        enabled = it.enabled,
                        isCustom = false,
                        contextLength = it.contextLength,
                        supportsVision = it.supportsVision,
                        supportsReasoning = it.supportsReasoning,
                        supportsTools = it.supportsTools,
                    )
                },
            )
        }
        return providerId
    }

    suspend fun deleteProvider(id: Long) {
        modelDao.deleteByProvider(id)
        providerDao.delete(id)
    }

    suspend fun loadModels(baseUrl: String, apiKey: String): List<RemoteModel> = api.listModels(baseUrl, apiKey)

    /** Persist a model typed by hand. Returns false when provider + id already exist. */
    suspend fun addCustomModel(providerId: Long, modelId: String): Boolean {
        val trimmed = modelId.trim()
        if (providerId <= 0L || trimmed.isEmpty()) return false
        if (modelDao.find(providerId, trimmed) != null) return false
        modelDao.insert(ModelEntity(providerId = providerId, modelId = trimmed, enabled = true, isCustom = true))
        return true
    }

    suspend fun removeModel(id: Long) = modelDao.deleteById(id)

    suspend fun setModelEnabled(id: Long, enabled: Boolean) = modelDao.setEnabled(id, enabled)

    /** Applies one enabled value to many model rows in one transaction, in chunks of at most 500 ids. */
    suspend fun setModelsEnabled(ids: List<Long>, enabled: Boolean) {
        if (ids.isEmpty()) return
        database.withTransaction {
            ids.chunked(500).forEach { chunk ->
                if (chunk.isNotEmpty()) modelDao.setEnabledBatch(chunk, enabled)
            }
        }
    }

    suspend fun clearModels() = modelDao.deleteAllNonCustom()
}
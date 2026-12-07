package com.knox.app.data.repo

import com.knox.app.data.crypto.CryptoManager
import com.knox.app.data.db.ModelDao
import com.knox.app.data.db.ModelEntity
import com.knox.app.data.db.ProviderDao
import com.knox.app.data.db.ProviderEntity
import com.knox.app.data.remote.ChatApi
import kotlinx.coroutines.flow.Flow

class ProviderRepository(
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
     * Insert or update a provider, then replace its stored model list.
     * Returns the provider id.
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
            modelDao.deleteByProvider(id)
            id
        }
        if (models.isNotEmpty()) {
            modelDao.insertAll(
                models.map {
                    ModelEntity(providerId = providerId, modelId = it.modelId, enabled = it.enabled)
                },
            )
        }
        return providerId
    }

    suspend fun deleteProvider(id: Long) {
        modelDao.deleteByProvider(id)
        providerDao.delete(id)
    }

    suspend fun loadModels(baseUrl: String, apiKey: String): List<String> = api.listModels(baseUrl, apiKey)

    suspend fun setModelEnabled(id: Long, enabled: Boolean) = modelDao.setEnabled(id, enabled)

    suspend fun clearModels() = modelDao.deleteAll()
}
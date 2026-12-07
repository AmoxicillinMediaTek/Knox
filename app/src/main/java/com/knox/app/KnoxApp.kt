package com.knox.app

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.knox.app.data.crypto.CryptoManager
import com.knox.app.data.db.KnoxDatabase
import com.knox.app.data.export.KnoxJson
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.remote.ChatApi
import com.knox.app.data.repo.ChatRepository
import com.knox.app.data.repo.ProviderRepository
import com.knox.app.vm.ChatViewModel
import com.knox.app.vm.ProvidersViewModel
import com.knox.app.vm.SettingsViewModel
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val database: KnoxDatabase = KnoxDatabase.build(appContext)
    val crypto: CryptoManager = CryptoManager()
    val settingsRepository: SettingsRepository = SettingsRepository(appContext)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    val chatApi: ChatApi = ChatApi(httpClient, KnoxJson)
    val providerRepository: ProviderRepository =
        ProviderRepository(database.providerDao(), database.modelDao(), crypto, chatApi)
    val chatRepository: ChatRepository =
        ChatRepository(database.chatDao(), database.messageDao(), providerRepository, settingsRepository, chatApi)

    val chatViewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ChatViewModel(chatRepository, providerRepository, settingsRepository) as T
    }

    val providersViewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ProvidersViewModel(providerRepository) as T
    }

    val settingsViewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SettingsViewModel(settingsRepository, chatRepository, providerRepository) as T
    }
}

class KnoxApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
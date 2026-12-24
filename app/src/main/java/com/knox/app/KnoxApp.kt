package com.knox.app

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.knox.app.crash.CRASH_PENDING_FILE
import com.knox.app.crash.CrashActivity
import com.knox.app.crash.CrashReport
import com.knox.app.data.crypto.CryptoManager
import com.knox.app.data.db.KnoxDatabase
import com.knox.app.data.export.KnoxJson
import com.knox.app.data.local.LlamaServerManager
import com.knox.app.data.local.LocalModelRepository
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.data.remote.ChatApi
import com.knox.app.data.ChatTitleGenerator
import com.knox.app.data.repo.ChatRepository
import com.knox.app.data.repo.ProviderRepository
import com.knox.app.linux.AlpineManager
import com.knox.app.linux.AlpineShell
import com.knox.app.linux.ProotLauncher
import com.knox.app.ide.IdeBridge
import com.knox.app.ide.IdeViewModel
import com.knox.app.ide.IdeRunManager
import com.knox.app.ide.ProjectStore
import com.knox.app.ide.git.IdeGit
import com.knox.app.skills.SkillRepository
import com.knox.app.skills.SkillRepositoryClient
import com.knox.app.skills.SkillStorage
import com.knox.app.tools.WebFetchClient
import com.knox.app.tools.WebSearchClient
import com.knox.app.vm.ChatViewModel
import com.knox.app.vm.LocalModelsViewModel
import com.knox.app.vm.ProvidersViewModel
import com.knox.app.vm.SettingsViewModel
import com.knox.app.vm.SkillsViewModel
import com.knox.app.vm.TurnRunner
import com.knox.app.workspace.UploadStore
import com.knox.app.workspace.WorkspaceFiles
import com.knox.app.workspace.WorkspaceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext

    val database: KnoxDatabase = KnoxDatabase.build(appContext)
    val crypto: CryptoManager = CryptoManager()
    val settingsRepository: SettingsRepository = SettingsRepository(appContext, crypto)

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val workspaceManager: WorkspaceManager = WorkspaceManager(appContext)
    val alpineManager: AlpineManager = AlpineManager(appContext, appScope, settingsRepository)
    private val prootLauncher: ProotLauncher = ProotLauncher(appContext)
    val alpineShell: AlpineShell = AlpineShell(alpineManager, prootLauncher)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    private val localClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.MINUTES)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    val downloadClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()

    val chatApi: ChatApi = ChatApi(httpClient, KnoxJson, localClient)
    val webSearchClient: WebSearchClient = WebSearchClient(httpClient)
    val webFetchClient: WebFetchClient = WebFetchClient(httpClient)
    val llamaManager: LlamaServerManager =
        LlamaServerManager(appContext, settingsRepository, appScope, httpClient, KnoxJson)
    val localModelRepository: LocalModelRepository =
        LocalModelRepository(
            appContext,
            database.localModelDao(),
            crypto,
            settingsRepository,
            llamaManager,
            downloadClient,
        )
    val providerRepository: ProviderRepository =
        ProviderRepository(database, database.providerDao(), database.modelDao(), crypto, chatApi)

    /** The client that downloads the skills; only GitHub is allowed. */
    private val skillsHttpClient: OkHttpClient = downloadClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    val skillStorage: SkillStorage = SkillStorage(appContext)
    val skillRepositoryClient: SkillRepositoryClient =
        SkillRepositoryClient(appContext, skillsHttpClient)
    val skillRepository: SkillRepository = SkillRepository(
        appContext,
        database.skillDao(),
        skillStorage,
        skillRepositoryClient,
    )

    /** Saves the files the user attaches into the workspace of the chat. */
    val uploadStore: UploadStore = UploadStore(appContext.contentResolver)

    val chatRepository: ChatRepository =
        ChatRepository(
            database.chatDao(),
            database.messageDao(),
            providerRepository,
            settingsRepository,
            workspaceManager,
            chatApi,
            llamaManager,
            skillRepository,
        )

    val chatTitleGenerator: ChatTitleGenerator = ChatTitleGenerator(
        appScope = appScope,
        chatRepository = chatRepository,
        providerRepository = providerRepository,
        llama = llamaManager,
        api = chatApi,
    )

    /**
     * The owner of every running turn. It lives in the application scope, so
     * a turn survives navigation, the IDE, a rotation and the clearing of the
     * ViewModel.
     */
    val turnRunner: TurnRunner = TurnRunner(
        appScope = appScope,
        chatRepository = chatRepository,
        providerRepository = providerRepository,
        settingsRepository = settingsRepository,
        shell = alpineShell,
        webSearchClient = webSearchClient,
        webFetchClient = webFetchClient,
        localModelRepository = localModelRepository,
        llama = llamaManager,
        titleGenerator = chatTitleGenerator,
        skillRepository = skillRepository,
        uploadStore = uploadStore,
    )

    val projectStore: ProjectStore =
        ProjectStore(appContext, database.projectDao(), database.chatDao(), database.runConfigDao())
    val ideGit: IdeGit = IdeGit(appContext, settingsRepository, projectStore, appScope)
    val ideRunManager: IdeRunManager =
        IdeRunManager(appContext, appScope, settingsRepository, alpineManager, prootLauncher)
    val ideBridge: IdeBridge = IdeBridge()

    init {
        WorkspaceFiles.init(workspaceManager, database.chatDao(), database.projectDao(), File(appContext.filesDir, "projects"))
        // A compaction cannot survive the process; show it as failed on start.
        appScope.launch { database.messageDao().failRunningCompactions() }
        // A copy of files that was interrupted cannot finish any more.
        appScope.launch { chatRepository.failSavingAttachments() }
        appScope.launch {
            runCatching { localModelRepository.recoverInterrupted() }
        }
        appScope.launch {
            settingsRepository.settings.collectLatest { settings ->
                if (!settings.localModelsEnabled) llamaManager.stopAsync()
            }
        }
    }

    val chatViewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ChatViewModel(
                chatRepository,
                providerRepository,
                settingsRepository,
                localModelRepository,
                llamaManager,
                chatTitleGenerator,
                turnRunner,
                ideRunManager,
            ) as T
    }

    val localModelsViewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            LocalModelsViewModel(localModelRepository, llamaManager, settingsRepository) as T
    }

    val providersViewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ProvidersViewModel(
                providerRepository,
                settingsRepository,
                localModelRepository,
                llamaManager,
                skillRepository,
            ) as T
    }

    val skillsViewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SkillsViewModel(skillRepository) as T
    }

    val settingsViewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SettingsViewModel(settingsRepository, chatRepository, providerRepository, workspaceManager, ideRunManager, turnRunner) as T
    }

    fun ideViewModelFactory(
        projectKey: String?,
        openPath: String?,
        line: Int?,
    ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            IdeViewModel(this@AppContainer, projectKey, openPath, line) as T
    }
}

class KnoxApp : Application() {

    lateinit var container: AppContainer
        private set

    /** The handler that was installed before ours (kept for reference). */
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    override fun onCreate() {
        super.onCreate()

        if (isCrashProcess()) {
            // In the crash process do nothing but die if we crash again.
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> Process.killProcess(Process.myPid()) }
            return
        }

        LlamaServerManager.killLeftover(this)
        container = AppContainer(this)
        installCrashHandler()
        openPendingCrashIfAny()
    }

    private fun isCrashProcess(): Boolean {
        val name = currentProcessName()
        return name != null && name.endsWith(CRASH_PROCESS_SUFFIX)
    }

    private fun currentProcessName(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Application.getProcessName()
        }
        val pid = Process.myPid()
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return null
        return manager.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName
    }

    private fun installCrashHandler() {
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val report = CrashReport.build(this, thread, throwable)
                File(filesDir, CRASH_PENDING_FILE).writeText(report)
                startActivity(
                    Intent(this, CrashActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    },
                )
            } catch (t: Throwable) {
                // The handler must never throw.
            }
            try {
                Process.killProcess(Process.myPid())
                System.exit(10)
            } catch (t: Throwable) {
                // Ignore.
            }
        }
    }

    /**
     * If a pending crash report survived (the crash page could not be shown),
     * open the crash page once now.
     */
    private fun openPendingCrashIfAny() {
        try {
            if (File(filesDir, CRASH_PENDING_FILE).exists()) {
                startActivity(
                    Intent(this, CrashActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    },
                )
            }
        } catch (t: Throwable) {
            // Ignore.
        }
    }

    private companion object {
        const val CRASH_PROCESS_SUFFIX = ":crash"
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::container.isInitialized) container.llamaManager.onTrimMemory(level)
    }
}

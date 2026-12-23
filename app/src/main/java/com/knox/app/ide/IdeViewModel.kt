package com.knox.app.ide

import android.os.FileObserver
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.knox.app.AppContainer
import com.knox.app.data.db.ChatEntity
import com.knox.app.data.db.ProjectEntity
import com.knox.app.data.db.RunConfigEntity
import com.knox.app.data.prefs.GitCredential
import com.knox.app.data.prefs.IdeAutoSave
import com.knox.app.data.prefs.IdeSettings
import com.knox.app.ide.git.GitBranchUi
import com.knox.app.ide.git.GitChange
import com.knox.app.ide.git.GitCloneState
import com.knox.app.ide.git.GitCommitFile
import com.knox.app.ide.git.GitCommitUi
import com.knox.app.ide.git.GitDiffUi
import com.knox.app.ide.git.GitErrorUi
import com.knox.app.ide.git.GitIdentityRequiredException
import com.knox.app.ide.git.GitNoRemoteException
import com.knox.app.ide.git.GitProgress
import com.knox.app.ide.git.GitRemoteUi
import com.knox.app.ide.git.GitStashUi
import com.knox.app.ide.git.GitStatusUi
import com.knox.app.ide.git.IdeGit
import com.knox.app.util.FileTypes
import com.knox.app.tools.LineDiff
import com.knox.app.tools.looksBinary
import com.knox.app.util.SniffKind
import com.knox.app.util.AtomicTextFile
import com.knox.app.viewer.EditorLanguages
import com.knox.app.workspace.WorkspaceFiles
import com.knox.app.workspace.WorkspaceRef
import io.github.rosemoe.sora.text.Content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.jgit.lib.Repository
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class IdeSaveError(val message: String, val details: String? = null)

@Immutable
data class IdeRestore(
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    val line: Int = 0,
    val column: Int = 0,
)

@Immutable
data class FileSearchMatch(
    val path: String,
    val line: Int,
    val column: Int,
    val preview: String,
    val start: Int,
    val end: Int,
)

@Immutable
data class FileSearchGroup(
    val path: String,
    val matches: List<FileSearchMatch>,
)

@Immutable
data class FileSearchUi(
    val running: Boolean = false,
    val groups: List<FileSearchGroup> = emptyList(),
    val truncated: Boolean = false,
    val query: String = "",
)

@Immutable
data class IdeScreenState(
    val loading: Boolean = true,
    val project: IdeProjectState = IdeProjectState.None,
    val projectKey: String? = null,
    val rootPath: String = "",
    val settings: IdeSettings = IdeSettings(),
    val rows: List<IdeTreeRow> = emptyList(),
    val expanded: Set<String> = emptySet(),
    val selectedPath: String? = null,
    val tabs: List<IdeTab> = emptyList(),
    val activeTabId: String? = null,
    val notice: String? = null,
    val saveError: IdeSaveError? = null,
    val problems: IdeProblemsState = IdeProblemsState(),
    val gitStatus: GitStatusUi = GitStatusUi(),
    val gitSlow: Boolean = false,
    val gitError: GitErrorUi? = null,
    val gitBranches: List<GitBranchUi> = emptyList(),
    val gitHistory: List<GitCommitUi> = emptyList(),
    val gitHistoryHasMore: Boolean = true,
    val gitCommitFiles: Map<String, List<GitCommitFile>> = emptyMap(),
    val gitCommitExpanded: Set<String> = emptySet(),
    val gitStashes: List<GitStashUi> = emptyList(),
    val gitRemotes: List<GitRemoteUi> = emptyList(),
    val gitIdentityName: String = "",
    val gitIdentityEmail: String = "",
    val gitIdentityPrompt: Boolean = false,
    val gitOpenRemotes: Boolean = false,
    val gitCredentialHosts: List<String> = emptyList(),
    val gitProgress: GitProgress? = null,
    val cloneState: GitCloneState = GitCloneState(),
    val runConfigs: List<RunConfigEntity> = emptyList(),
    val selectedRunId: Long? = null,
    val run: IdeRunUi? = null,
    val chatWorkspaces: List<ChatWorkspaceRow> = emptyList(),
    val projects: List<StandaloneProjectRow> = emptyList(),
    val exitToChat: Boolean = false,
    val commitCompletedAt: Long = 0L,
    val find: FileSearchUi = FileSearchUi(),
) {
    val activeTab: IdeTab? get() = tabs.firstOrNull { it.id == activeTabId }
    val modifiedCount: Int get() = tabs.count { it.dirty }
}

private class TabDocument(
    val path: String,
    var originalText: String,
    var bom: Boolean,
    var crlf: Boolean,
    val readOnly: Boolean,
    var lastModified: Long,
    var lastSize: Long,
)

private data class DirectoryEntry(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val externalSymlink: Boolean,
)

private data class DirectorySnapshot(
    val entries: List<DirectoryEntry>,
    val more: Int,
)

/**
 * State for one IDE route. Owns the project, tabs and their Sora Content
 * objects, explorer cache/observers, diagnostics, run configurations and the
 * one open JGit Repository. Scoped to the route's back stack entry: it
 * survives rotation and dies when the route is popped.
 */
class IdeViewModel(
    private val container: AppContainer,
    initialProjectKey: String?,
    initialOpenPath: String?,
    initialLine: Int?,
) : ViewModel() {

    private val settingsRepository = container.settingsRepository
    private val projectStore = container.projectStore
    private val ideGit: IdeGit = container.ideGit
    private val runManager = container.ideRunManager
    private val appContext = container.appContext
    private val projectDao = container.database.projectDao()
    private val chatDao = container.database.chatDao()
    private val runConfigDao = container.database.runConfigDao()

    private val _state = MutableStateFlow(IdeScreenState())
    val state: StateFlow<IdeScreenState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var currentKey: String? = null
    private var currentRef: WorkspaceRef? = null
    private var currentRoot: File? = null
    private var repository: Repository? = null
    private var currentProjectEntity: ProjectEntity? = null

    private val contents = HashMap<String, Content>()
    private val documents = HashMap<String, TabDocument>()
    private val scrollPositions = HashMap<String, Pair<Int, Int>>()
    /** Last reported cursor/selection head per tab; never mutates Sora's cursor. */
    private val cursorPositions = HashMap<String, Pair<Int, Int>>()
    private val pendingRestores = HashMap<String, IdeRestore>()
    private val lastUsed = HashMap<String, Long>()

    private var initialOpen: Pair<String, Int?>? = initialOpenPath?.let { it to initialLine }
    private var handledInitialOpen = false

    private val dirCache = HashMap<String, DirectorySnapshot>()
    private val observers = mutableListOf<FileObserver>()
    private var watchEnabled = false
    private var observerRefreshJob: Job? = null

    private var gitRefreshJob: Job? = null
    private var gitDebounceJob: Job? = null
    private var gitHistoryJob: Job? = null
    private var gitOperationJob: Job? = null
    private var historySkip = 0
    private var pendingCommitMessage: String? = null
    private var lastCloneProjectId: Long? = null

    private val diagnosticJobs = ConcurrentHashMap<String, Job>()
    private var findJob: Job? = null
    private val diagnosticVersions = ConcurrentHashMap<String, Long>()
    private val autoSaveJobs = HashMap<String, Job>()

    init {
        viewModelScope.launch {
            settingsRepository.ideSettings.collect { settings ->
                _state.update { current ->
                    if (!settings.checkProblems && current.settings.checkProblems) {
                        current.copy(
                            settings = settings,
                            problems = current.problems.copy(editorProblems = emptyMap()),
                        )
                    } else {
                        current.copy(settings = settings)
                    }
                }
                restartFileObservers()
            }
        }
        viewModelScope.launch {
            chatDao.observeAll().collect { chats ->
                _state.update { current ->
                    current.copy(
                        chatWorkspaces = chats.map { chat ->
                            ChatWorkspaceRow(
                                chatId = chat.id,
                                title = chat.title,
                                dirName = chat.workspaceDirName,
                                isCurrent = current.projectKey == "chat:${chat.id}",
                            )
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            projectDao.observeAll().collect { projects ->
                _state.update { current ->
                    current.copy(
                        projects = projects.map { project ->
                            StandaloneProjectRow(
                                id = project.id,
                                name = project.name,
                                dirName = project.dirName,
                                isCurrent = current.projectKey == "proj:${project.id}",
                            )
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            runManager.states.collect { states ->
                val key = currentKey
                val run = if (key == null) null else states[key]
                val previous = _state.value.run
                _state.update { current ->
                    val merged = if (run != null && run.buildProblems.isNotEmpty()) {
                        current.problems.copy(
                            buildProblems = current.problems.buildProblems + run.buildProblems,
                        )
                    } else {
                        current.problems
                    }
                    current.copy(run = run, problems = merged)
                }
                if (previous?.running == true && run?.running == false) {
                    refreshTree(force = true)
                    refreshGit(immediate = true)
                }
            }
        }
        viewModelScope.launch {
            ideGit.progress.collect { progress -> _state.update { it.copy(gitProgress = progress) } }
        }
        viewModelScope.launch {
            ideGit.cloneState.collect { clone ->
                _state.update { it.copy(cloneState = clone) }
                val id = clone.projectId
                if (id != null && id != lastCloneProjectId) {
                    lastCloneProjectId = id
                    openProject("proj:$id", openPath = null, line = null)
                }
            }
        }
        viewModelScope.launch { loadProject(initialProjectKey, initialOpenPath, initialLine) }
    }

    // ------------------------------------------------------------- project

    private suspend fun resolveProject(ref: WorkspaceRef): Triple<File, String, String>? {
        return when (ref) {
            is WorkspaceRef.ChatWorkspace -> {
                val chat = chatDao.getById(ref.chatId) ?: return null
                val root = WorkspaceFiles.rootOf(ref) ?: return null
                val projectId = chat.projectId
                val subtitle = if (projectId != null) {
                    val project = projectDao.getById(projectId)
                    if (project == null) "~/projects/~missing" else "~/projects/${project.dirName}"
                } else {
                    val dir = chat.workspaceDirName.ifBlank { root.name }
                    "~/workspaces/$dir"
                }
                Triple(root, chat.title, subtitle)
            }

            is WorkspaceRef.Standalone -> {
                val project = projectDao.getById(ref.projectId) ?: return null
                val root = WorkspaceFiles.rootOf(ref) ?: return null
                Triple(root, project.name, "~/projects/${project.dirName}")
            }
        }
    }

    private suspend fun loadProject(key: String?, openPath: String?, line: Int?) {
        val ref = WorkspaceRef.parse(key) ?: if (key.isNullOrBlank()) {
            WorkspaceRef.parse(settingsRepository.getIdeLastProject())
        } else {
            null
        }
        saveSessionForCurrent()
        closeRepository()
        stopFileObserversInternal()

        if (ref == null) {
            currentKey = null
            currentRef = null
            currentRoot = null
            currentProjectEntity = null
            contents.clear()
            documents.clear()
            scrollPositions.clear()
            cursorPositions.clear()
            pendingRestores.clear()
            _state.value = IdeScreenState(
                loading = false,
                project = IdeProjectState.None,
                settings = runCatching { settingsRepository.readIdeSettings() }.getOrDefault(IdeSettings()),
            )
            return
        }

        _state.update { it.copy(loading = true) }
        val resolved = withContext(Dispatchers.IO) { runCatching { resolveProject(ref) }.getOrNull() }
        if (resolved == null) {
            currentKey = null
            currentRef = null
            currentRoot = null
            _state.value = IdeScreenState(
                loading = false,
                project = IdeProjectState.None,
                settings = runCatching { settingsRepository.readIdeSettings() }.getOrDefault(IdeSettings()),
                notice = "Project folder not found",
            )
            return
        }
        val (root, title, subtitle) = resolved
        currentKey = ref.key
        currentRef = ref
        currentRoot = root
        currentProjectEntity = if (ref is WorkspaceRef.Standalone) {
            withContext(Dispatchers.IO) { projectDao.getById(ref.projectId) }
        } else {
            null
        }
        runCatching { settingsRepository.setIdeLastProject(ref.key) }
        if (ref is WorkspaceRef.Standalone) runCatching { projectStore.touch(ref.projectId) }

        val explorer = withContext(Dispatchers.IO) {
            runCatching { settingsRepository.getIdeExplorerState(ref.key) }.getOrNull()
        }
        val expanded = parseExpanded(explorer)
        val selected = parseSelected(explorer)

        contents.clear()
        documents.clear()
        scrollPositions.clear()
        cursorPositions.clear()
        pendingRestores.clear()
        lastUsed.clear()
        dirCache.clear()
        handledInitialOpen = false
        initialOpen = openPath?.let { it to line }

        _state.update {
            IdeScreenState(
                loading = true,
                project = IdeProjectState.Ready(
                    title = title,
                    subtitle = subtitle,
                    key = ref.key,
                    rootPath = root.absolutePath,
                ),
                projectKey = ref.key,
                rootPath = root.absolutePath,
                expanded = expanded,
                selectedPath = selected,
                settings = runCatching { settingsRepository.readIdeSettings() }.getOrDefault(IdeSettings()),
                tabs = emptyList(),
                activeTabId = null,
            )
        }

        repository = if (ideGit.isRepository(root)) {
            withContext(Dispatchers.IO) { ideGit.openRepository(root) }
        } else {
            null
        }

        restoreSession(ref.key)
        refreshRunConfigsInternal()
        refreshGitIdentity()
        refreshGitCredentialHosts()
        refreshTreeNow(force = true)
        refreshGit(immediate = true)
        loadStashesInternal()
        loadRemotesInternal()

        if (state.value.activeTabId == null) {
            state.value.tabs.lastOrNull()?.let { activateTabInternal(it.id, 0, 0) }
        }
        val open = initialOpen
        if (open != null && !handledInitialOpen) {
            handledInitialOpen = true
            openFileInternal(open.first, activate = true, line = open.second)
        }
        _state.update { it.copy(loading = false) }
        restartFileObservers()
    }

    fun openProject(key: String?, openPath: String? = null, line: Int? = null) {
        viewModelScope.launch { loadProject(key, openPath, line) }
    }

    fun consumeExitToChat() {
        _state.update { it.copy(exitToChat = false) }
    }

    fun prepareAskAi() {
        val ref = currentRef ?: return
        val active = state.value.activeTab
        val prefill = active?.takeIf { it.mode == IdeTabMode.TEXT }?.path?.let { "In `$it`: " }
        viewModelScope.launch {
            when (ref) {
                is WorkspaceRef.ChatWorkspace -> {
                    container.ideBridge.requestChat(ref.chatId, prefill)
                }

                is WorkspaceRef.Standalone -> {
                    val latest = withContext(Dispatchers.IO) { projectStore.latestChatForProject(ref.projectId) }
                    if (latest != null) {
                        container.ideBridge.requestChat(latest, null)
                    } else {
                        container.ideBridge.requestNewChat(ref.projectId)
                    }
                }
            }
            _state.update { it.copy(exitToChat = true) }
        }
    }

    fun createProject(name: String, addReadme: Boolean) {
        viewModelScope.launch {
            val project = withContext(Dispatchers.IO) { projectStore.createProject(name, addReadme) }
            if (project != null) openProject("proj:${project.id}")
        }
    }

    fun renameProject(projectId: Long, newName: String) {
        viewModelScope.launch {
            val project = withContext(Dispatchers.IO) { projectDao.getById(projectId) } ?: return@launch
            val updated = withContext(Dispatchers.IO) { projectStore.renameProject(project, newName) }
            if (updated != null && currentKey == "proj:$projectId") {
                _state.update {
                    it.copy(
                        project = (it.project as? IdeProjectState.Ready)?.copy(
                            title = updated.name,
                            subtitle = "~/projects/${updated.dirName}",
                        ) ?: it.project,
                    )
                }
                refreshTree(force = true)
            }
        }
    }

    fun deleteProject(projectId: Long) {
        viewModelScope.launch {
            val key = "proj:$projectId"
            runManager.stop(key)
            runManager.clear(key)
            if (currentKey == key) closeRepository()
            val project = withContext(Dispatchers.IO) { projectDao.getById(projectId) } ?: return@launch
            // The chats of the project lose their workspace: their turn ends.
            val bound = withContext(Dispatchers.IO) {
                chatDao.chatsForProject(projectId).map { it.id }
            }
            if (bound.isNotEmpty()) container.turnRunner.cancelChats(bound)
            withContext(Dispatchers.IO) { projectStore.deleteProject(project) }
            if (currentKey == key) {
                openProject(null)
            }
        }
    }

    fun cloneRepository(url: String, folder: String, token: String?, saveToken: Boolean, shallow: Boolean) {
        ideGit.cloneRepository(url, folder, token, saveToken, shallow)
    }

    fun cancelClone() = ideGit.cancelClone()
    fun dismissCloneError() = ideGit.dismissCloneError()

    // -------------------------------------------------------------- explorer

    private fun parseExpanded(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return runCatching {
            val root = JSONObject(raw)
            val array = root.optJSONArray("expanded") ?: JSONArray()
            buildSet {
                for (i in 0 until array.length()) {
                    val value = array.optString(i)
                    if (value.isNotBlank()) add(value)
                }
            }
        }.getOrDefault(emptySet())
    }

    private fun parseSelected(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            JSONObject(raw).optString("selected").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun persistExplorerState() {
        val key = currentKey ?: return
        val state = state.value
        val root = JSONObject()
        root.put("expanded", JSONArray(state.expanded.toList()))
        state.selectedPath?.let { root.put("selected", it) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { settingsRepository.setIdeExplorerState(key, root.toString()) }
        }
    }

    fun selectPath(path: String?) {
        _state.update { it.copy(selectedPath = path) }
        persistExplorerState()
    }

    fun toggleFolder(relative: String) {
        val current = state.value.expanded
        val next = if (relative in current) current - relative else current + relative
        _state.update { it.copy(expanded = next) }
        dirCache.clear()
        persistExplorerState()
        refreshTree(force = false)
        restartFileObservers()
    }

    fun refresh() {
        refreshTree(force = true)
        refreshGit(immediate = true)
    }

    fun refreshTree(force: Boolean = false) {
        if (force) dirCache.clear()
        viewModelScope.launch { refreshTreeNow(force) }
    }

    private suspend fun refreshTreeNow(force: Boolean) {
        val root = currentRoot ?: return
        if (force) dirCache.clear()
        val expanded = state.value.expanded
        val showHidden = state.value.settings.showHidden
        val rows = withContext(Dispatchers.IO) {
            buildVisibleRows(root, expanded, showHidden)
        }
        _state.update { it.copy(rows = rows) }
    }

    private fun buildVisibleRows(
        root: File,
        expanded: Set<String>,
        showHidden: Boolean,
    ): List<IdeTreeRow> {
        val rows = mutableListOf<IdeTreeRow>()
        fun walk(relative: String, depth: Int) {
            if (rows.size >= MAX_TREE_ROWS) return
            val snapshot = snapshotFor(root, relative, showHidden)
            for (entry in snapshot.entries) {
                if (rows.size >= MAX_TREE_ROWS) return
                val decoration = treeDecoration(entry.relativePath)
                val childExpanded = entry.isDirectory && entry.relativePath in expanded
                // Ignore a trailing "x" sentinel; rows are stored in one flat list.
                rows.add(
                    IdeTreeRow(
                        relativePath = entry.relativePath,
                        name = entry.name,
                        isDirectory = entry.isDirectory,
                        depth = depth,
                        expanded = childExpanded,
                        gitDecoration = decoration,
                        externalSymlink = entry.externalSymlink,
                        folderHasChanges = entry.isDirectory && folderHasChanges(entry.relativePath),
                    ),
                )
                if (childExpanded) walk(entry.relativePath, depth + 1)
            }
            if (snapshot.more > 0) {
                rows.add(
                    IdeTreeRow(
                        relativePath = "$relative#more",
                        name = "${snapshot.more} more not shown",
                        isDirectory = false,
                        depth = depth,
                        moreCount = snapshot.more,
                    ),
                )
            }
        }
        walk("", 0)
        return rows
    }

    private fun snapshotFor(root: File, relative: String, showHidden: Boolean): DirectorySnapshot {
        dirCache[relative]?.let { return it }
        val directory = if (relative.isEmpty()) root else ProjectFiles.resolve(root, relative)
        if (directory == null || !directory.isDirectory) {
            val empty = DirectorySnapshot(emptyList(), 0)
            dirCache[relative] = empty
            return empty
        }
        val children = runCatching { directory.listFiles()?.toList().orEmpty() }.getOrDefault(emptyList())
        val entries = mutableListOf<DirectoryEntry>()
        var more = 0
        for (child in children) {
            val name = child.name
            if (name == ".git" || name == ".knox") continue
            if (!showHidden && name.startsWith(".")) continue
            val childRelative = if (relative.isEmpty()) name else "$relative/$name"
            var isDirectory = child.isDirectory
            var external = false
            if (isDirectory) {
                val inside = runCatching {
                    val rootCanonical = root.canonicalFile
                    val target = child.canonicalFile
                    target.path == rootCanonical.path ||
                        target.path.startsWith(rootCanonical.path + File.separator)
                }.getOrDefault(false)
                if (!inside) {
                    isDirectory = false
                    external = true
                }
            }
            if (entries.size >= MAX_ENTRIES_PER_DIRECTORY) {
                more++
            } else {
                entries.add(DirectoryEntry(name, childRelative, isDirectory, external))
            }
        }
        entries.sortWith(
            compareBy<DirectoryEntry>({ !it.isDirectory }, { it.name.lowercase(Locale.US) }, { it.name }),
        )
        val snapshot = DirectorySnapshot(entries, more)
        dirCache[relative] = snapshot
        return snapshot
    }

    private fun treeDecoration(path: String): GitTreeDecoration? {
        val status = state.value.gitStatus
        if (!status.isRepository) return null
        if (status.conflicts.any { it.path == path }) return GitTreeDecoration.CONFLICTED
        if (status.staged.any { it.path == path && it.status == 'A' }) return GitTreeDecoration.ADDED
        if (status.unstaged.any { it.path == path && it.status == 'U' }) return GitTreeDecoration.ADDED
        if (status.staged.any { it.path == path && it.status == 'D' } ||
            status.unstaged.any { it.path == path && it.status == 'D' }
        ) return GitTreeDecoration.DELETED
        if (status.staged.any { it.path == path } || status.unstaged.any { it.path == path }) {
            return GitTreeDecoration.MODIFIED
        }
        return null
    }

    private fun folderHasChanges(relative: String): Boolean {
        val status = state.value.gitStatus
        if (!status.isRepository) return false
        val prefix = if (relative.isEmpty()) "" else "$relative/"
        return (status.staged + status.unstaged + status.conflicts).any {
            it.path.startsWith(prefix)
        }
    }

    // ------------------------------------------------------------- observers

    fun startFileObservers() {
        watchEnabled = true
        restartFileObservers()
    }

    fun stopFileObservers() {
        watchEnabled = false
        stopFileObserversInternal()
    }

    private fun stopFileObserversInternal() {
        observers.forEach { runCatching { it.stopWatching() } }
        observers.clear()
        observerRefreshJob?.cancel()
        observerRefreshJob = null
    }

    @Suppress("DEPRECATION")
    private fun restartFileObservers() {
        val root = currentRoot ?: return
        if (!watchEnabled) return
        stopFileObserversInternal()
        val directories = buildList {
            add("")
            state.value.expanded.forEach { add(it) }
        }.take(MAX_WATCHED_DIRECTORIES)
        val mask = FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or
            FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE
        directories.forEach { relative ->
            val directory = if (relative.isEmpty()) root else ProjectFiles.resolve(root, relative)
            if (directory == null || !directory.isDirectory) return@forEach
            val observer = object : FileObserver(directory.path, mask) {
                override fun onEvent(event: Int, path: String?) {
                    scheduleObserverRefresh()
                }
            }
            runCatching { observer.startWatching() }
            observers.add(observer)
        }
    }

    private fun scheduleObserverRefresh() {
        observerRefreshJob?.cancel()
        observerRefreshJob = viewModelScope.launch {
            delay(400)
            refreshTreeNow(force = true)
            checkExternalChanges()
            refreshGit(immediate = false)
            loadStashesInternal()
        }
    }

    // ----------------------------------------------------------------- tabs

    fun contentFor(tabId: String): Content? = contents[tabId]

    fun takeRestore(tabId: String): IdeRestore? = pendingRestores.remove(tabId)

    fun updateViewport(tabId: String, scrollX: Int, scrollY: Int) {
        scrollPositions[tabId] = scrollX to scrollY
    }

    fun openFile(relative: String, line: Int? = null) {
        viewModelScope.launch { openFileInternal(relative, activate = true, line = line) }
    }

    fun activeTab(): IdeTab? = state.value.activeTab

    private fun addTab(tab: IdeTab, content: Content?, document: TabDocument?): Boolean {
        val current = state.value
        if (current.tabs.any { it.id == tab.id }) {
            _state.update {
                it.copy(activeTabId = tab.id)
            }
            return true
        }
        if (current.tabs.size >= MAX_TABS) {
            val clean = current.tabs.filter { !it.dirty }.minByOrNull { lastUsed[it.id] ?: 0L }
            if (clean == null) {
                _state.update { it.copy(notice = "Close a tab first") }
                return false
            }
            removeTabInternal(clean.id)
        }
        contents[tab.id] = content ?: Content()
        document?.let { documents[tab.id] = it }
        val now = System.currentTimeMillis()
        lastUsed[tab.id] = now
        _state.update {
            it.copy(
                tabs = it.tabs + tab.copy(lastUsed = now),
                activeTabId = tab.id,
                selectedPath = if (tab.mode == IdeTabMode.DIFF) it.selectedPath else tab.path,
                notice = null,
            )
        }
        return true
    }

    private suspend fun openFileInternal(
        relative: String,
        activate: Boolean,
        line: Int? = null,
        restore: IdeRestore? = null,
    ): IdeTab? {
        val root = currentRoot ?: return null
        val normalized = ProjectFiles.normalizeRelative(root, relative)
            ?: return null
        val existing = state.value.tabs.firstOrNull { it.mode == IdeTabMode.TEXT && it.path == normalized }
        if (existing != null) {
            if (activate) activateTabInternal(existing.id, 0, 0)
            if (line != null) pendingRestores[existing.id] = IdeRestore(line = line.coerceAtLeast(1) - 1)
            _state.update { it.copy(selectedPath = normalized) }
            return existing
        }
        val file = ProjectFiles.resolve(root, normalized) ?: return null
        if (!file.isFile) {
            _state.update { it.copy(notice = "File not found") }
            return null
        }
        val sniff = withContext(Dispatchers.IO) { FileTypes.sniff(file) }
        val size = file.length()
        val name = file.name
        if (sniff.kind == SniffKind.IMAGE) {
            val tab = IdeTab(
                id = "file:$normalized",
                mode = IdeTabMode.IMAGE,
                path = normalized,
                name = name,
                mime = sniff.mime,
                imageFile = file,
                lastUsed = System.currentTimeMillis(),
            )
            if (!addTab(tab, null, null)) return null
            if (!activate) activateTabInternal(tab.id, 0, 0)
            pendingRestores[tab.id] = restore ?: IdeRestore(line = (line ?: 1) - 1)
            saveSessionSoon()
            return tab
        }
        if (sniff.kind == SniffKind.BINARY || size > FileTypes.MAX_TEXT_BYTES) {
            val tab = IdeTab(
                id = "file:$normalized",
                mode = IdeTabMode.INFO,
                path = normalized,
                name = name,
                mime = sniff.mime,
                infoExtension = FileTypes.extension(name).uppercase(Locale.US),
                infoSize = size,
                infoBinary = sniff.kind == SniffKind.BINARY,
                lastUsed = System.currentTimeMillis(),
            )
            if (!addTab(tab, null, null)) return null
            if (!activate) activateTabInternal(tab.id, 0, 0)
            saveSessionSoon()
            return tab
        }
        val decoded = withContext(Dispatchers.IO) {
            runCatching { AtomicTextFile.decode(file.readBytes()) }.getOrNull()
        }
        if (decoded == null) {
            val tab = IdeTab(
                id = "file:$normalized",
                mode = IdeTabMode.INFO,
                path = normalized,
                name = name,
                mime = sniff.mime,
                infoExtension = FileTypes.extension(name).uppercase(Locale.US),
                infoSize = size,
                infoBinary = true,
                lastUsed = System.currentTimeMillis(),
            )
            if (!addTab(tab, null, null)) return null
            if (!activate) activateTabInternal(tab.id, 0, 0)
            saveSessionSoon()
            return tab
        }
        val editable = size <= FileTypes.MAX_EDIT_BYTES
        val tab = IdeTab(
            id = "file:$normalized",
            mode = IdeTabMode.TEXT,
            path = normalized,
            name = name,
            readOnly = !editable,
            large = size > FileTypes.MAX_EDIT_BYTES,
            mime = sniff.mime,
            lastUsed = System.currentTimeMillis(),
        )
        val content = Content(decoded.text)
        val document = TabDocument(
            path = normalized,
            originalText = decoded.text,
            bom = decoded.bom,
            crlf = decoded.crlf,
            readOnly = !editable,
            lastModified = file.lastModified(),
            lastSize = size,
        )
        if (!addTab(tab, content, document)) return null
        if (!activate) {
            _state.update { it.copy(activeTabId = tab.id) }
        }
        if (editable) {
            EditorLanguages.ensureInitialized(appContext)
            scheduleDiagnostics(tab.id, decoded.text)
        }
        pendingRestores[tab.id] = restore ?: IdeRestore(
            line = ((line ?: 1) - 1).coerceAtLeast(0),
            column = 0,
        )
        saveSessionSoon()
        return tab
    }

    private fun activateTabInternal(tabId: String, scrollX: Int, scrollY: Int) {
        val current = state.value.activeTabId
        if (current != null && current != tabId) {
            scrollPositions[current] = scrollX to scrollY
        }
        val oldTab = state.value.tabs.firstOrNull { it.id == current }
        if (oldTab != null && oldTab.dirty && state.value.settings.autoSave == IdeAutoSave.ON_FOCUS_CHANGE) {
            viewModelScope.launch { saveTabInternal(oldTab.id, force = false, manual = false) }
        }
        val saved = scrollPositions[tabId]
        if (saved != null && !pendingRestores.containsKey(tabId)) {
            pendingRestores[tabId] = IdeRestore(saved.first, saved.second, 0, 0)
        }
        lastUsed[tabId] = System.currentTimeMillis()
        _state.update { st ->
            st.copy(
                activeTabId = tabId,
                tabs = st.tabs.map {
                    if (it.id == tabId) it.copy(lastUsed = lastUsed[tabId] ?: it.lastUsed) else it
                },
            )
        }
        saveSessionSoon()
    }

    fun activateTab(tabId: String, scrollX: Int, scrollY: Int) {
        activateTabInternal(tabId, scrollX, scrollY)
    }

    fun closeTab(tabId: String) {
        removeTabInternal(tabId)
        saveSessionSoon()
    }

    fun closeOtherTabs(keepId: String) {
        val ids = state.value.tabs.filter { it.id != keepId }.map { it.id }
        ids.forEach { removeTabInternal(it) }
        saveSessionSoon()
    }

    fun closeAllTabs() {
        state.value.tabs.map { it.id }.forEach { removeTabInternal(it) }
        saveSessionSoon()
    }

    private fun removeTabInternal(tabId: String) {
        contents.remove(tabId)
        documents.remove(tabId)
        scrollPositions.remove(tabId)
        cursorPositions.remove(tabId)
        pendingRestores.remove(tabId)
        lastUsed.remove(tabId)
        autoSaveJobs.remove(tabId)?.cancel()
        diagnosticJobs.remove(tabId)?.cancel()
        diagnosticVersions.remove(tabId)
        val tab = state.value.tabs.firstOrNull { it.id == tabId } ?: return
        _state.update { st ->
            val remaining = st.tabs.filterNot { it.id == tabId }
            val active = if (st.activeTabId == tabId) remaining.lastOrNull()?.id else st.activeTabId
            val problems = st.problems.editorProblems.toMutableMap().apply { remove(tab.path) }
            st.copy(
                tabs = remaining,
                activeTabId = active,
                problems = st.problems.copy(editorProblems = problems),
            )
        }
    }

    fun toggleMarkdownPreview(tabId: String) {
        _state.update { st ->
            st.copy(
                tabs = st.tabs.map {
                    if (it.id == tabId) it.copy(markdownPreview = !it.markdownPreview) else it
                },
            )
        }
    }

    fun onEditorChanged(tabId: String, text: String) {
        val tab = state.value.tabs.firstOrNull { it.id == tabId } ?: return
        val document = documents[tabId] ?: return
        if (tab.mode != IdeTabMode.TEXT || tab.readOnly) return
        // Ignore an event that belongs to another tab (the editor shows the
        // text of the tab that is being opened).
        val content = contents[tabId]
        if (content != null && content.toString() != text) return
        val dirty = text != document.originalText
        if (tab.dirty != dirty) {
            _state.update { st ->
                st.copy(tabs = st.tabs.map { if (it.id == tabId) it.copy(dirty = dirty) else it })
            }
        }
        scheduleDiagnostics(tabId, text)
        autoSaveJobs.remove(tabId)?.cancel()
        if (state.value.settings.autoSave == IdeAutoSave.AFTER_2S && dirty) {
            autoSaveJobs[tabId] = viewModelScope.launch {
                delay(2_000)
                saveTabInternal(tabId, force = false, manual = false)
            }
        }
    }

    fun onEditorSelection(tabId: String, line: Int, column: Int) {
        // Never touch content.cursor here: it is the editor's live Sora
        // Cursor, and moving it during SelectionChangeEvent (long-press,
        // double-tap, handle drag) collapses the just-made selection. The
        // latest head position is only bookkeeping for session restore.
        if (tabId in contents) cursorPositions[tabId] = line to column
    }

    // ----------------------------------------------------------------- save

    fun saveActive(manual: Boolean) {
        val tab = state.value.activeTab ?: return
        viewModelScope.launch { saveTabInternal(tab.id, force = false, manual = manual) }
    }

    fun saveTab(tabId: String, manual: Boolean = true) {
        viewModelScope.launch { saveTabInternal(tabId, force = false, manual = manual) }
    }

    fun saveAll(manual: Boolean) {
        viewModelScope.launch { saveAllInternal(manual) }
    }

    private suspend fun saveAllInternal(manual: Boolean): Boolean {
        var allSaved = true
        state.value.tabs.filter { it.mode == IdeTabMode.TEXT }.forEach { tab ->
            if (!saveTabInternal(tab.id, force = false, manual = manual)) allSaved = false
        }
        return allSaved
    }

    private suspend fun saveTabInternal(tabId: String, force: Boolean, manual: Boolean): Boolean {
        val tab = state.value.tabs.firstOrNull { it.id == tabId } ?: return false
        val document = documents[tabId] ?: return false
        val content = contents[tabId] ?: return false
        val root = currentRoot ?: return false
        if (tab.mode != IdeTabMode.TEXT || tab.readOnly) return false
        val text = content.toString()
        val file = ProjectFiles.resolve(root, document.path) ?: return false
        val changedOnDisk = withContext(Dispatchers.IO) {
            file.exists() && (file.lastModified() != document.lastModified || file.length() != document.lastSize)
        }
        if (!force && changedOnDisk) {
            if (text != document.originalText) {
                _state.update { st ->
                    st.copy(tabs = st.tabs.map { if (it.id == tabId) it.copy(conflict = true) else it })
                }
                return false
            }
            reloadTabInternal(tabId)
            return true
        }
        val bytes = AtomicTextFile.encode(text, document.bom, document.crlf)
        val success = withContext(Dispatchers.IO) {
            withContext(NonCancellable) {
                runCatching { AtomicTextFile.writeAtomically(file, bytes) }
            }
        }
        return if (success.isSuccess) {
            document.originalText = text
            document.lastModified = file.lastModified()
            document.lastSize = file.length()
            _state.update { st ->
                st.copy(
                    tabs = st.tabs.map {
                        if (it.id == tabId) it.copy(dirty = false, missing = false, conflict = false, staleBanner = false)
                        else it
                    },
                    saveError = null,
                    problems = st.problems.copy(
                        buildProblems = st.problems.buildProblems - tab.path,
                    ),
                )
            }
            if (manual) _messages.tryEmit("Saved")
            saveSessionSoon()
            refreshTree(force = true)
            refreshGit(immediate = false)
            true
        } else {
            val error = success.exceptionOrNull()
            _state.update {
                it.copy(
                    saveError = IdeSaveError(
                        "Could not save this file. Your edits are kept.",
                        error?.let { e -> "${e.javaClass.name}: ${e.message}" },
                    ),
                )
            }
            false
        }
    }

    fun dismissSaveError() {
        _state.update { it.copy(saveError = null) }
    }

    fun resolveConflictSave(tabId: String) {
        _state.update { st ->
            st.copy(tabs = st.tabs.map { if (it.id == tabId) it.copy(conflict = false) else it })
        }
        viewModelScope.launch { saveTabInternal(tabId, force = true, manual = true) }
    }

    fun resolveConflictReload(tabId: String) {
        _state.update { st ->
            st.copy(tabs = st.tabs.map { if (it.id == tabId) it.copy(conflict = false) else it })
        }
        viewModelScope.launch { reloadTabInternal(tabId) }
    }

    fun cancelConflict(tabId: String) {
        _state.update { st ->
            st.copy(tabs = st.tabs.map { if (it.id == tabId) it.copy(conflict = false) else it })
        }
    }

    fun reloadTab(tabId: String) {
        viewModelScope.launch { reloadTabInternal(tabId) }
    }

    fun keepMine(tabId: String) {
        _state.update { st ->
            st.copy(tabs = st.tabs.map { if (it.id == tabId) it.copy(staleBanner = false) else it })
        }
    }

    private suspend fun reloadTabInternal(tabId: String): Boolean {
        val tab = state.value.tabs.firstOrNull { it.id == tabId } ?: return false
        val document = documents[tabId] ?: return false
        val content = contents[tabId] ?: return false
        val root = currentRoot ?: return false
        val file = ProjectFiles.resolve(root, document.path) ?: return false
        val decoded = withContext(Dispatchers.IO) {
            if (!file.isFile) null else runCatching { AtomicTextFile.decode(file.readBytes()) }.getOrNull()
        } ?: return false
        val saved = cursorPositions[tabId]
        val oldLine = saved?.first ?: 0
        val oldColumn = saved?.second ?: 0
        content.replace(
            0,
            0,
            content.getLineCount() - 1,
            content.getColumnCount(content.getLineCount() - 1),
            decoded.text,
        )
        document.originalText = decoded.text
        document.bom = decoded.bom
        document.crlf = decoded.crlf
        document.lastModified = file.lastModified()
        document.lastSize = file.length()
        _state.update { st ->
            st.copy(
                tabs = st.tabs.map {
                    if (it.id == tabId) {
                        it.copy(dirty = false, missing = false, staleBanner = false, large = false)
                    } else {
                        it
                    }
                },
                problems = st.problems.copy(editorProblems = st.problems.editorProblems - tab.path),
            )
        }
        pendingRestores[tabId] = IdeRestore(
            scrollX = scrollPositions[tabId]?.first ?: 0,
            scrollY = scrollPositions[tabId]?.second ?: 0,
            line = oldLine,
            column = oldColumn,
        )
        saveSessionSoon()
        return true
    }

    // ------------------------------------------------------------ external

    fun checkExternalChanges() {
        val root = currentRoot ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val tabs = state.value.tabs.filter { it.mode == IdeTabMode.TEXT }
            tabs.forEach { tab ->
                val document = documents[tab.id] ?: return@forEach
                val file = ProjectFiles.resolve(root, document.path)
                if (file == null || !file.exists() || !file.isFile) {
                    if (!tab.missing) {
                        _state.update { st ->
                            st.copy(tabs = st.tabs.map { if (it.id == tab.id) it.copy(missing = true) else it })
                        }
                    }
                    return@forEach
                }
                val changed = file.lastModified() != document.lastModified || file.length() != document.lastSize
                if (!changed) return@forEach
                if (tab.dirty) {
                    if (!tab.staleBanner) {
                        _state.update { st ->
                            st.copy(tabs = st.tabs.map { if (it.id == tab.id) it.copy(staleBanner = true) else it })
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) { reloadTabInternal(tab.id) }
                }
            }
        }
    }

    fun onResume() {
        checkExternalChanges()
        refreshTree(force = true)
        refreshGit(immediate = true)
        viewModelScope.launch {
            refreshRunConfigsInternal()
            refreshGitIdentity()
            refreshGitCredentialHosts()
        }
    }

    fun onAppBackground() {
        saveSessionSoon()
        if (state.value.settings.autoSave != IdeAutoSave.OFF) {
            viewModelScope.launch { saveAllInternal(manual = false) }
        }
        checkExternalChanges()
        refreshGit(immediate = false)
    }

    fun onPageLeave() {
        stopFileObservers()
        val key = currentKey ?: return
        val session = buildSessionJson()
        val autoSave = state.value.settings.autoSave != IdeAutoSave.OFF
        val root = currentRoot
        val snapshots = if (autoSave) {
            state.value.tabs.filter { it.mode == IdeTabMode.TEXT && it.dirty }.mapNotNull { tab ->
                val document = documents[tab.id] ?: return@mapNotNull null
                val text = contents[tab.id]?.toString() ?: return@mapNotNull null
                SaveSnapshot(document.path, text, document.bom, document.crlf)
            }
        } else {
            emptyList()
        }
        container.appScope.launch(Dispatchers.IO) {
            if (root != null) {
                snapshots.forEach { snapshot ->
                    val file = ProjectFiles.resolve(root, snapshot.path) ?: return@forEach
                    withContext(NonCancellable) {
                        runCatching {
                            AtomicTextFile.writeAtomically(
                                file,
                                AtomicTextFile.encode(snapshot.text, snapshot.bom, snapshot.crlf),
                            )
                        }
                    }
                }
            }
            runCatching { settingsRepository.setIdeOpenTabs(key, session) }
        }
    }

    private data class SaveSnapshot(
        val path: String,
        val text: String,
        val bom: Boolean,
        val crlf: Boolean,
    )

    private var sessionJob: Job? = null

    private fun saveSessionSoon() {
        sessionJob?.cancel()
        sessionJob = viewModelScope.launch(Dispatchers.IO) {
            delay(250)
            saveSessionNow()
        }
    }

    private suspend fun saveSessionNow() {
        val key = currentKey ?: return
        runCatching { settingsRepository.setIdeOpenTabs(key, buildSessionJson()) }
    }

    private fun saveSessionForCurrent() {
        val key = currentKey ?: return
        val json = buildSessionJson()
        container.appScope.launch(Dispatchers.IO) {
            runCatching { settingsRepository.setIdeOpenTabs(key, json) }
        }
    }

    private fun buildSessionJson(): String {
        val root = JSONObject()
        val array = JSONArray()
        state.value.tabs.filter { it.mode == IdeTabMode.TEXT && !it.missing }.forEach { tab ->
            val cursor = cursorPositions[tab.id]
            val scroll = scrollPositions[tab.id]
            array.put(
                JSONObject()
                    .put("path", tab.path)
                    .put("line", cursor?.first ?: 0)
                    .put("col", cursor?.second ?: 0)
                    .put("x", scroll?.first ?: 0)
                    .put("y", scroll?.second ?: 0),
            )
        }
        val active = state.value.activeTab
        root.put("tabs", array)
        root.put("active", active?.path ?: "")
        return root.toString()
    }

    private suspend fun restoreSession(key: String) {
        val raw = withContext(Dispatchers.IO) {
            runCatching { settingsRepository.getIdeOpenTabs(key) }.getOrNull()
        } ?: return
        val rootObject = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val array = rootObject.optJSONArray("tabs") ?: return
        var activePath: String? = rootObject.optString("active").takeIf { it.isNotBlank() }
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val path = item.optString("path").takeIf { it.isNotBlank() } ?: continue
            val tab = openFileInternal(
                path,
                activate = false,
                restore = IdeRestore(
                    scrollX = item.optInt("x"),
                    scrollY = item.optInt("y"),
                    line = item.optInt("line"),
                    column = item.optInt("col"),
                ),
            ) ?: continue
            if (activePath == path) activePath = tab.id
        }
        if (activePath != null) {
            val tab = state.value.tabs.firstOrNull { it.id == activePath }
                ?: state.value.tabs.firstOrNull { it.path == activePath }
            if (tab != null) activateTabInternal(tab.id, 0, 0)
        }
    }

    // ------------------------------------------------------------- problems

    private fun scheduleDiagnostics(tabId: String, text: String) {
        diagnosticJobs.remove(tabId)?.cancel()
        val tab = state.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.mode != IdeTabMode.TEXT || tab.readOnly) return
        if (!state.value.settings.checkProblems) return
        if (text.length > IdeDiagnostics.MAX_CHECK_CHARS) return
        val version = (diagnosticVersions[tabId] ?: 0L) + 1
        diagnosticVersions[tabId] = version
        diagnosticJobs[tabId] = viewModelScope.launch {
            delay(600)
            val problems = withContext(Dispatchers.Default) {
                IdeDiagnostics.check(tab.name, text)
            }
            if (diagnosticVersions[tabId] != version) return@launch
            if (state.value.tabs.none { it.id == tabId }) return@launch
            _state.update { st ->
                val map = st.problems.editorProblems.toMutableMap()
                map[tab.path] = problems
                st.copy(
                    problems = st.problems.copy(editorProblems = map, version = version),
                )
            }
        }
    }

    fun recomputeDiagnostics(tabId: String) {
        val content = contents[tabId] ?: return
        scheduleDiagnostics(tabId, content.toString())
    }

    fun problemsForActiveFile(): List<IdeProblem> {
        val tab = state.value.activeTab ?: return emptyList()
        val editor = state.value.problems.editorProblems[tab.path].orEmpty()
        val build = state.value.problems.buildProblems[tab.path].orEmpty()
        return editor + build
    }

    fun allProblems(): List<IdeProblem> {
        val state = state.value
        return state.problems.editorProblems.values.flatten() +
            state.problems.buildProblems.values.flatten()
    }

    // ------------------------------------------------------------------ run

    private suspend fun refreshRunConfigsInternal() {
        val key = currentKey ?: return
        val configs = withContext(Dispatchers.IO) { runConfigDao.getByProject(key) }
        val selected = withContext(Dispatchers.IO) { settingsRepository.getIdeSelectedRun(key) }
            ?.takeIf { id -> configs.any { it.id == id } }
        _state.update { it.copy(runConfigs = configs, selectedRunId = selected) }
    }

    fun refreshRunConfigs() {
        viewModelScope.launch { refreshRunConfigsInternal() }
    }

    fun selectRunConfig(id: Long?) {
        val key = currentKey ?: return
        _state.update { it.copy(selectedRunId = id) }
        viewModelScope.launch(Dispatchers.IO) { runCatching { settingsRepository.setIdeSelectedRun(key, id) } }
    }

    fun saveRunConfig(config: RunConfigEntity) {
        val key = currentKey ?: return
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) {
                if (config.id > 0L) {
                    runConfigDao.update(config)
                    config.id
                } else {
                    runConfigDao.insert(config.copy(projectKey = key))
                }
            }
            refreshRunConfigsInternal()
            selectRunConfig(id)
        }
    }

    fun deleteRunConfig(id: Long) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runConfigDao.deleteById(id) }
            if (state.value.selectedRunId == id) selectRunConfig(null)
            refreshRunConfigsInternal()
        }
    }

    fun duplicateRunConfig(config: RunConfigEntity) {
        val key = currentKey ?: return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                runConfigDao.insert(
                    config.copy(
                        id = 0,
                        projectKey = key,
                        name = "${config.name} copy",
                        sortOrder = (state.value.runConfigs.maxOfOrNull { it.sortOrder } ?: 0) + 1,
                    ),
                )
            }
            refreshRunConfigsInternal()
        }
    }

    fun alpineReady(): Boolean = container.alpineManager.state.value is com.knox.app.linux.AlpineState.Ready

    fun runConfig(config: RunConfigEntity) {
        val key = currentKey ?: return
        val root = currentRoot ?: return
        val openFile = state.value.activeTab?.takeIf { it.mode == IdeTabMode.TEXT }?.path
        viewModelScope.launch {
            if (config.saveAllBeforeRun) saveAllInternal(manual = false)
            _state.update { it.copy(problems = it.problems.copy(buildProblems = emptyMap())) }
            runManager.start(key, config, root, openFile)
        }
    }

    fun cancelGitOperation() {
        gitOperationJob?.cancel()
        gitOperationJob = null
    }

    fun stopRun() {
        val key = currentKey ?: return
        runManager.stop(key)
    }

    fun clearRunOutput() {
        val key = currentKey ?: return
        runManager.clearOutput(key)
    }

    // ------------------------------------------------------------------ git

    private fun closeRepository() {
        gitRefreshJob?.cancel()
        gitDebounceJob?.cancel()
        gitHistoryJob?.cancel()
        ideGit.closeRepository(repository)
        repository = null
    }

    private fun currentRepositoryClose() {
        closeRepository()
    }

    fun refreshGitTab() {
        refreshGit(immediate = true)
        viewModelScope.launch {
            loadStashesInternal()
            loadRemotesInternal()
        }
    }

    fun refreshGit(immediate: Boolean) {
        val repo = repository
        if (repo == null) {
            _state.update {
                it.copy(
                    gitStatus = GitStatusUi(isRepository = false),
                    gitBranches = emptyList(),
                    gitSlow = false,
                )
            }
            return
        }
        if (!immediate) {
            gitDebounceJob?.cancel()
            gitDebounceJob = viewModelScope.launch {
                delay(1_500)
                refreshGitNow(repo)
            }
            return
        }
        refreshGitNow(repo)
    }

    private fun refreshGitNow(repo: Repository) {
        gitRefreshJob?.cancel()
        gitRefreshJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val (status, slow) = ideGit.status(repo)
                val branches = if (status.isRepository) runCatching { ideGit.branches(repo) }.getOrDefault(emptyList())
                else emptyList()
                _state.update {
                    it.copy(
                        gitStatus = status,
                        gitSlow = slow,
                        gitBranches = branches,
                        gitError = null,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _state.update { it.copy(gitError = ideGit.mapError(t)) }
            }
        }
    }

    private suspend fun refreshGitIdentity() {
        val name = withContext(Dispatchers.IO) { runCatching { settingsRepository.getGitUserName() }.getOrDefault("") }
        val email = withContext(Dispatchers.IO) { runCatching { settingsRepository.getGitUserEmail() }.getOrDefault("") }
        _state.update { it.copy(gitIdentityName = name, gitIdentityEmail = email) }
    }

    private suspend fun refreshGitCredentialHosts() {
        val hosts = withContext(Dispatchers.IO) { runCatching { settingsRepository.gitCredentialHosts() }.getOrDefault(emptyList()) }
        _state.update { it.copy(gitCredentialHosts = hosts) }
    }

    fun dismissGitError() {
        _state.update { it.copy(gitError = null) }
    }

    fun consumeGitOpenRemotes() {
        _state.update { it.copy(gitOpenRemotes = false) }
    }

    private fun launchGit(block: suspend (Repository) -> Unit) {
        val repo = repository ?: return
        gitOperationJob?.cancel()
        gitOperationJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block(repo) }
                refreshGit(immediate = true)
                loadGitHistory(reset = true)
                refreshTree(force = true)
                loadStashesInternal()
                loadRemotesInternal()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (t is GitNoRemoteException) {
                    _state.update {
                        it.copy(
                            gitOpenRemotes = true,
                            gitError = GitErrorUi(
                                "No remote is configured. Add one in Git settings > Remotes.",
                                "",
                            ),
                        )
                    }
                } else {
                    _state.update { it.copy(gitError = ideGit.mapError(t)) }
                }
            }
        }
    }

    fun initGitRepository() {
        val root = currentRoot ?: return
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) { ideGit.initRepository(root) }
            if (error != null) {
                _state.update { it.copy(gitError = GitErrorUi(error, "")) }
            } else {
                repository = withContext(Dispatchers.IO) { ideGit.openRepository(root) }
                refreshGit(immediate = true)
                refreshTree(force = true)
            }
        }
    }

    fun checkoutBranch(branch: GitBranchUi) = launchGit { ideGit.checkout(it, branch) }
    fun createBranch(name: String, checkOut: Boolean) = launchGit { ideGit.createBranch(it, name, checkOut) }
    fun createBranchAt(name: String, hash: String, checkOut: Boolean) =
        launchGit { ideGit.createBranchAt(it, name, hash, checkOut) }
    fun checkoutDetached(hash: String) = launchGit { ideGit.checkoutDetached(it, hash) }
    fun deleteBranch(name: String) = launchGit { ideGit.deleteBranch(it, name) }
    fun mergeBranch(branch: GitBranchUi) = launchGit { ideGit.merge(it, branch) }

    fun abortMerge() = launchGit { ideGit.abortMerge(it) }

    fun stage(change: GitChange) {
        val root = currentRoot ?: return
        launchGit { ideGit.stage(it, root, change) }
    }

    fun unstage(change: GitChange) = launchGit { ideGit.unstage(it, change) }

    fun discard(change: GitChange) {
        val root = currentRoot ?: return
        launchGit { ideGit.discard(it, root, change) }
    }

    fun commit(message: String) {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) return
        pendingCommitMessage = trimmed
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { settingsRepository.getGitUserName() }
            val email = withContext(Dispatchers.IO) { settingsRepository.getGitUserEmail() }
            if (name.isBlank() || email.isBlank()) {
                _state.update { it.copy(gitIdentityPrompt = true) }
            } else {
                doCommit(name, email, trimmed)
            }
        }
    }

    private fun doCommit(name: String, email: String, message: String) {
        launchGit { repo ->
            try {
                ideGit.commit(repo, name, email, message)
                pendingCommitMessage = null
                _state.update { it.copy(commitCompletedAt = System.currentTimeMillis()) }
            } catch (t: Throwable) {
                throw if (t is GitIdentityRequiredException) GitIdentityRequiredException() else t
            }
        }
    }

    fun saveGitIdentity(name: String, email: String, thenCommit: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { settingsRepository.setGitIdentity(name, email) }
            refreshGitIdentity()
            _state.update { it.copy(gitIdentityPrompt = false) }
            val pending = pendingCommitMessage
            if (thenCommit && pending != null && name.isNotBlank() && email.isNotBlank()) {
                doCommit(name, email, pending)
            }
        }
    }

    fun dismissIdentityPrompt() {
        _state.update { it.copy(gitIdentityPrompt = false) }
        pendingCommitMessage = null
    }

    fun pull(fetchOnly: Boolean) = launchGit { repo ->
        val credential = ideGit.credentialFor(repo)
        if (fetchOnly) ideGit.fetch(repo, credential) else ideGit.pull(repo, credential)
    }

    fun push() {
        val root = currentRoot ?: return
        val key = currentKey
        // Push continues in the application scope when the IDE page is left.
        container.appScope.launch(Dispatchers.IO) {
            val own = ideGit.openRepository(root) ?: return@launch
            try {
                val credential = ideGit.credentialFor(own)
                ideGit.push(own, credential)
                if (key != null && currentKey == key) {
                    _state.update { it.copy(gitError = null) }
                    viewModelScope.launch { refreshGit(immediate = true) }
                }
            } catch (t: Throwable) {
                if (key != null && currentKey == key) {
                    _state.update { it.copy(gitError = ideGit.mapError(t)) }
                }
            } finally {
                ideGit.closeRepository(own)
            }
        }
    }

    fun stashCreate() = launchGit { repo ->
        val name = settingsRepository.getGitUserName().ifBlank { "Knox" }
        val email = settingsRepository.getGitUserEmail().ifBlank { "knox@localhost" }
        ideGit.stashCreate(repo, name, email)
    }

    fun stashApply(index: Int) = launchGit { ideGit.stashApply(it, index) }
    fun stashPop(index: Int) = launchGit {
        ideGit.stashApply(it, index)
        ideGit.stashDrop(it, index)
    }
    fun stashDrop(index: Int) = launchGit { ideGit.stashDrop(it, index) }

    private suspend fun loadStashesInternal() {
        val repo = repository ?: return
        val stashes = withContext(Dispatchers.IO) { runCatching { ideGit.stashList(repo) }.getOrDefault(emptyList()) }
        _state.update { it.copy(gitStashes = stashes) }
    }

    private suspend fun loadRemotesInternal() {
        val repo = repository ?: return
        val remotes = withContext(Dispatchers.IO) { runCatching { ideGit.remotes(repo) }.getOrDefault(emptyList()) }
        _state.update { it.copy(gitRemotes = remotes) }
    }

    fun addGitRemote(name: String, url: String) = launchGit { ideGit.addRemote(it, name, url) }
    fun removeGitRemote(name: String) = launchGit { ideGit.removeRemote(it, name) }

    fun saveGitCredential(host: String, username: String, token: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                settingsRepository.saveGitCredential(host, username, token)
            }
            refreshGitCredentialHosts()
        }
    }

    fun removeGitCredential(host: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { settingsRepository.removeGitCredential(host) }
            refreshGitCredentialHosts()
        }
    }

    fun loadGitHistory(reset: Boolean) {
        val repo = repository ?: return
        gitHistoryJob?.cancel()
        if (!reset && !state.value.gitHistoryHasMore) return
        if (reset) {
            historySkip = 0
            _state.update { it.copy(gitHistory = emptyList(), gitHistoryHasMore = true) }
        }
        val skip = historySkip
        gitHistoryJob = viewModelScope.launch(Dispatchers.IO) {
            val page = runCatching { ideGit.history(repo, skip, HISTORY_PAGE) }.getOrDefault(emptyList())
            historySkip = skip + page.size
            _state.update {
                it.copy(
                    gitHistory = (if (reset) emptyList() else it.gitHistory) + page,
                    gitHistoryHasMore = page.size == HISTORY_PAGE,
                )
            }
        }
    }

    fun expandCommit(hash: String) {
        if (state.value.gitCommitFiles.containsKey(hash)) {
            _state.update {
                it.copy(
                    gitCommitExpanded = if (hash in it.gitCommitExpanded) it.gitCommitExpanded - hash
                    else it.gitCommitExpanded + hash,
                )
            }
            return
        }
        val repo = repository ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val files = runCatching { ideGit.commitFiles(repo, hash) }.getOrDefault(emptyList())
            _state.update {
                it.copy(
                    gitCommitFiles = it.gitCommitFiles + (hash to files),
                    gitCommitExpanded = it.gitCommitExpanded + hash,
                )
            }
        }
    }

    fun openWorkingDiff(path: String) {
        val root = currentRoot ?: return
        val repo = repository ?: return
        viewModelScope.launch {
            val diff = withContext(Dispatchers.IO) { ideGit.workingTreeDiff(repo, root, path) }
            addDiffTab(diff)
        }
    }

    fun openIndexDiff(path: String) {
        val root = currentRoot ?: return
        val repo = repository ?: return
        viewModelScope.launch {
            val diff = withContext(Dispatchers.IO) { ideGit.indexDiff(repo, root, path) }
            addDiffTab(diff)
        }
    }

    fun openCommitDiff(hash: String, path: String) {
        val root = currentRoot ?: return
        val repo = repository ?: return
        viewModelScope.launch {
            val diff = withContext(Dispatchers.IO) { ideGit.commitDiff(repo, hash, path, root) }
            addDiffTab(diff)
        }
    }

    private fun addDiffTab(diff: GitDiffUi) {
        val id = "diff:${diff.header}:${diff.path}"
        val existing = state.value.tabs.firstOrNull { it.id == id }
        if (existing != null) {
            activateTabInternal(existing.id, 0, 0)
            return
        }
        val tab = IdeTab(
            id = id,
            mode = IdeTabMode.DIFF,
            path = diff.path,
            name = diff.path.substringAfterLast('/'),
            diff = diff.diff,
            diffHeader = diff.header,
            diffCanOpenFile = diff.canOpenFile,
            readOnly = true,
            lastUsed = System.currentTimeMillis(),
        )
        addTab(tab, null, null)
    }

    // -------------------------------------------------------------- editing

    fun createEntry(baseDir: String, rawName: String, directory: Boolean): String? {
        val root = currentRoot ?: return "No project open"
        val base = baseDir.trim().trim('/')
        val raw = rawName.trim()
        if (raw.isEmpty()) return "Name is required"
        val relative = if (base.isEmpty()) raw else "$base/$raw"
        val result = if (directory) ProjectFiles.createDirectory(root, relative)
        else ProjectFiles.createFile(root, relative)
        return when (result) {
            is PathResult.Ok -> {
                dirCache.clear()
                refreshTree(force = false)
                restartFileObservers()
                null
            }
            is PathResult.Error -> result.message
        }
    }

    fun renameEntry(relative: String, newName: String): String? {
        val root = currentRoot ?: return "No project open"
        val result = ProjectFiles.rename(root, relative, newName)
        return when (result) {
            is PathResult.Ok -> {
                val old = result.relativePath
                // Re-point open tabs at the new path.
                val oldTabs = state.value.tabs
                val oldActiveId = state.value.activeTabId
                val moved = oldTabs.map { tab ->
                    when {
                        tab.path == relative -> tab.copy(path = old, id = "file:$old", name = old.substringAfterLast('/'))
                        tab.path.startsWith("$relative/") -> {
                            val suffix = tab.path.removePrefix("$relative/")
                            val newPath = "$old/$suffix"
                            tab.copy(path = newPath, id = "file:$newPath", name = newPath.substringAfterLast('/'))
                        }
                        else -> tab
                    }
                }
                val newContents = HashMap<String, Content>()
                val newDocs = HashMap<String, TabDocument>()
                val newScrolls = HashMap<String, Pair<Int, Int>>()
                val newCursors = HashMap<String, Pair<Int, Int>>()
                oldTabs.forEachIndexed { index, oldTab ->
                    val newTab = moved[index]
                    contents[oldTab.id]?.let { newContents[newTab.id] = it }
                    documents[oldTab.id]?.let { doc ->
                        newDocs[newTab.id] = TabDocument(
                            path = newTab.path,
                            originalText = doc.originalText,
                            bom = doc.bom,
                            crlf = doc.crlf,
                            readOnly = doc.readOnly,
                            lastModified = doc.lastModified,
                            lastSize = doc.lastSize,
                        )
                    }
                    scrollPositions[oldTab.id]?.let { newScrolls[newTab.id] = it }
                    cursorPositions[oldTab.id]?.let { newCursors[newTab.id] = it }
                }
                contents.clear()
                contents.putAll(newContents)
                documents.clear()
                documents.putAll(newDocs)
                scrollPositions.clear()
                scrollPositions.putAll(newScrolls)
                cursorPositions.clear()
                cursorPositions.putAll(newCursors)
                val newActive = oldTabs.indexOfFirst { it.id == oldActiveId }
                    .takeIf { it >= 0 }?.let { moved[it].id } ?: state.value.activeTabId
                _state.update {
                    it.copy(
                        tabs = moved,
                        activeTabId = newActive,
                        selectedPath = if (it.selectedPath == relative) old else it.selectedPath,
                    )
                }
                dirCache.clear()
                refreshTree(force = false)
                restartFileObservers()
                saveSessionSoon()
                null
            }
            is PathResult.Error -> result.message
        }
    }

    fun duplicateEntry(relative: String): String? {
        val root = currentRoot ?: return "No project open"
        val result = ProjectFiles.duplicate(root, relative)
        return when (result) {
            is PathResult.Ok -> {
                dirCache.clear()
                refreshTree(force = false)
                null
            }
            is PathResult.Error -> result.message
        }
    }

    fun deleteEntry(relative: String): String? {
        val root = currentRoot ?: return "No project open"
        val result = ProjectFiles.delete(root, relative)
        return when (result) {
            is PathResult.Ok -> {
                val affected = state.value.tabs.filter {
                    it.path == relative || it.path.startsWith("$relative/")
                }
                affected.forEach { removeTabInternal(it.id) }
                dirCache.clear()
                refreshTree(force = false)
                restartFileObservers()
                saveSessionSoon()
                null
            }
            is PathResult.Error -> result.message
        }
    }

    fun fileFor(relative: String): File? {
        val root = currentRoot ?: return null
        return ProjectFiles.resolve(root, relative)
    }

    fun lineEndings(tabId: String): String =
        if (documents[tabId]?.crlf == true) "CRLF" else "LF"

    fun runFile(relative: String) {
        val key = currentKey ?: return
        val root = currentRoot ?: return
        val name = relative.substringAfterLast('/')
        val ext = name.substringAfterLast('.', "").lowercase()
        val command = when (ext) {
            "py", "pyw" -> "python3 \"\$KNOX_FILE\""
            "js", "mjs", "cjs" -> "node \"\$KNOX_FILE\""
            "sh", "bash", "zsh" -> "sh \"\$KNOX_FILE\""
            "make" -> "make"
            else -> "sh \"\$KNOX_FILE\""
        }
        val config = RunConfigEntity(
            projectKey = key,
            name = name,
            templateType = "quick",
            command = command,
            workingDir = ".",
            timeoutSeconds = 600,
            saveAllBeforeRun = true,
            parseProblems = true,
        )
        viewModelScope.launch {
            saveAllInternal(manual = false)
            _state.update { it.copy(problems = it.problems.copy(buildProblems = emptyMap())) }
            runManager.start(key, config, root, relative)
        }
    }

    fun saveAllThen(onSaved: () -> Unit) {
        viewModelScope.launch {
            val all = saveAllInternal(manual = true)
            if (all) onSaved()
        }
    }

    fun saveTabAndClose(tabId: String) {
        viewModelScope.launch {
            if (saveTabInternal(tabId, force = false, manual = true)) {
                removeTabInternal(tabId)
                saveSessionSoon()
            }
        }
    }

    fun saveAllThenClose(ids: List<String>) {
        viewModelScope.launch {
            saveAllInternal(manual = true)
            ids.forEach { removeTabInternal(it) }
            saveSessionSoon()
        }
    }

    // ---------------------------------------------------------------- find

    fun searchFiles(query: String, matchCase: Boolean, wholeWord: Boolean, include: String) {
        findJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            _state.update { it.copy(find = FileSearchUi()) }
            return
        }
        val root = currentRoot ?: return
        _state.update { it.copy(find = FileSearchUi(running = true, query = trimmed)) }
        findJob = viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                searchProject(root, trimmed, matchCase, wholeWord, include)
            }.getOrElse { FileSearchUi(query = trimmed) }
            _state.update { it.copy(find = result.copy(running = false)) }
        }
    }

    fun clearFind() {
        findJob?.cancel()
        _state.update { it.copy(find = FileSearchUi()) }
    }

    private fun searchProject(
        root: File,
        query: String,
        matchCase: Boolean,
        wholeWord: Boolean,
        include: String,
    ): FileSearchUi {
        val patterns = include.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val groups = mutableListOf<FileSearchGroup>()
        var total = 0
        var truncated = false
        val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return FileSearchUi()
        val stack = ArrayDeque<File>()
        stack.add(root)
        val skipDirs = setOf(".git", ".knox", "build", "node_modules", ".gradle", "dist", "out")
        while (stack.isNotEmpty() && total < MAX_FIND_RESULTS) {
            val dir = stack.removeLast()
            val children = runCatching { dir.listFiles()?.toList().orEmpty() }.getOrDefault(emptyList())
            for (child in children) {
                if (total >= MAX_FIND_RESULTS) {
                    truncated = true
                    break
                }
                if (child.isDirectory) {
                    if (child.name in skipDirs) continue
                    val canonical = runCatching { child.canonicalFile }.getOrNull() ?: continue
                    if (!canonical.path.startsWith(rootCanonical.path + File.separator)) continue
                    stack.add(child)
                    continue
                }
                if (!child.isFile) continue
                val relative = child.relativeTo(root).path.replace('\\', '/')
                if (!globMatches(relative, patterns)) continue
                if (child.length() > 1_000_000L) continue
                val bytes = runCatching { child.readBytes() }.getOrNull() ?: continue
                if (looksBinary(bytes)) continue
                val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull() ?: continue
                val matches = mutableListOf<FileSearchMatch>()
                val lines = text.split('\n')
                lines.forEachIndexed { index, rawLine ->
                    if (total >= MAX_FIND_RESULTS) return@forEachIndexed
                    val line = rawLine.trimEnd('\r')
                    var from = 0
                    while (from <= line.length) {
                        val found = indexOf(line, query, from, matchCase)
                        if (found < 0) break
                        if (!wholeWord || isWordBoundary(line, found, query.length)) {
                            val contextStart = (found - 60).coerceAtLeast(0)
                            val contextEnd = (found + query.length + 90).coerceAtMost(line.length)
                            val preview = line.substring(contextStart, contextEnd)
                            matches.add(
                                FileSearchMatch(
                                    path = relative,
                                    line = index + 1,
                                    column = found + 1,
                                    preview = preview,
                                    start = found - contextStart,
                                    end = found - contextStart + query.length,
                                ),
                            )
                            total++
                            if (total >= MAX_FIND_RESULTS) {
                                truncated = true
                                break
                            }
                        }
                        from = found + query.length.coerceAtLeast(1)
                    }
                }
                if (matches.isNotEmpty()) groups.add(FileSearchGroup(relative, matches))
            }
        }
        return FileSearchUi(
            groups = groups.sortedBy { it.path.lowercase(Locale.US) },
            truncated = truncated,
            query = query,
        )
    }

    private fun indexOf(line: String, query: String, from: Int, matchCase: Boolean): Int {
        if (matchCase) return line.indexOf(query, from)
        return line.indexOf(query, from, ignoreCase = true)
    }

    private fun isWordBoundary(line: String, start: Int, length: Int): Boolean {
        val before = line.getOrNull(start - 1)
        val after = line.getOrNull(start + length)
        fun word(ch: Char?): Boolean = ch != null && (ch.isLetterOrDigit() || ch == '_')
        return !word(before) && !word(after)
    }

    private fun globMatches(relative: String, patterns: List<String>): Boolean {
        if (patterns.isEmpty()) return true
        val name = relative.substringAfterLast('/')
        return patterns.any { pattern ->
            val regex = globRegex(pattern)
            regex.matches(if (pattern.contains('/')) relative else name)
        }
    }

    private fun globRegex(pattern: String): Regex {
        val builder = StringBuilder("^")
        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            when (ch) {
                '*' -> {
                    if (i + 1 < pattern.length && pattern[i + 1] == '*') {
                        builder.append(".*")
                        i++
                    } else {
                        builder.append("[^/]*")
                    }
                }
                '?' -> builder.append("[^/]")
                else -> builder.append(Regex.escape(ch.toString()))
            }
            i++
        }
        builder.append("$")
        return runCatching { Regex(builder.toString()) }.getOrDefault(Regex("a^"))
    }

    // -------------------------------------------------------------- settings

    fun setAutoSave(mode: IdeAutoSave) = viewModelScope.launch {
        settingsRepository.setIdeAutoSave(mode)
    }

    fun setTabWidth(width: Int) = viewModelScope.launch {
        settingsRepository.setIdeTabWidth(width)
    }

    fun setShowHidden(value: Boolean) {
        viewModelScope.launch {
            settingsRepository.setIdeShowHidden(value)
            refreshTree(force = true)
        }
    }

    fun setIndentGuides(value: Boolean) = viewModelScope.launch {
        settingsRepository.setIdeIndentGuides(value)
    }

    fun setLineNumbers(value: Boolean) = viewModelScope.launch {
        settingsRepository.setIdeLineNumbers(value)
    }

    fun setCheckProblems(value: Boolean) = viewModelScope.launch {
        settingsRepository.setIdeCheckProblems(value)
    }

    fun setEditorFontSize(value: Float) = viewModelScope.launch {
        settingsRepository.setEditorFontSize(value)
    }

    fun setEditorWordWrap(value: Boolean) = viewModelScope.launch {
        settingsRepository.setEditorWordWrap(value)
    }

    fun clearNotice() {
        _state.update { it.copy(notice = null) }
    }

    // --------------------------------------------------------------- search

    fun findInFilesRequest(): String? = currentKey

    override fun onCleared() {
        stopFileObservers()
        closeRepository()
        super.onCleared()
    }

    private companion object {
        const val MAX_TABS = 12
        const val HISTORY_PAGE = 20
        const val MAX_TREE_ROWS = 5_000
        const val MAX_ENTRIES_PER_DIRECTORY = 5_000
        const val MAX_WATCHED_DIRECTORIES = 200
        const val MAX_FIND_RESULTS = 500
    }
}
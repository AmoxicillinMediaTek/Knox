package com.knox.app.ide.git

import android.content.Context
import com.knox.app.data.db.ProjectEntity
import com.knox.app.data.prefs.SettingsRepository
import com.knox.app.ide.ProjectFiles
import com.knox.app.ide.ProjectStore
import com.knox.app.tools.LineDiff
import com.knox.app.tools.looksBinary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ListBranchCommand
import org.eclipse.jgit.api.MergeResult
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.api.errors.CannotDeleteCurrentBranchException
import org.eclipse.jgit.api.errors.CheckoutConflictException
import org.eclipse.jgit.api.errors.InvalidRemoteException
import org.eclipse.jgit.api.errors.NoHeadException
import org.eclipse.jgit.api.errors.NotMergedException
import org.eclipse.jgit.diff.DiffEntry
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.dircache.DirCacheIterator
import org.eclipse.jgit.lib.BranchConfig
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.lib.Ref
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.RepositoryState
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.transport.PushResult
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.TreeWalk
import org.eclipse.jgit.util.io.DisabledOutputStream
import java.io.File
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger

private class JobProgressMonitor(
    private val job: Job?,
    private val onProgress: (String, Float?) -> Unit,
    private val deadlineAt: Long = Long.MAX_VALUE,
) : ProgressMonitor {
    @Volatile private var title: String = ""
    @Volatile private var total: Int = 0
    private val done = AtomicInteger(0)

    override fun start(totalTasks: Int) {
        total = totalTasks
        done.set(0)
    }

    override fun beginTask(title: String, totalWork: Int) {
        this.title = title
        total = totalWork
        done.set(0)
        onProgress(title, null)
    }

    override fun update(completed: Int) {
        val value = done.addAndGet(completed)
        onProgress(title, if (total > 0) (value.toFloat() / total).coerceIn(0f, 1f) else null)
    }

    override fun endTask() {
        onProgress(title, 1f)
    }

    override fun isCancelled(): Boolean =
        job?.isActive != true || System.currentTimeMillis() >= deadlineAt
}

/**
 * Produces one immutable Git status model, off the main thread and with a 15 s
 * limit through a coroutine-backed progress monitor.
 */
class GitStatusRepository(private val context: Context) {
    suspend fun load(repository: Repository): Pair<GitStatusUi, Boolean> = withContext(Dispatchers.IO) {
        GitEnvironment.init(context)
        val job = currentCoroutineContext()[Job]
        val startedAt = System.currentTimeMillis()
        val monitor = JobProgressMonitor(job, { _, _ -> }, startedAt + 15_000L)
        val result = runCatching {
            val status = Git.wrap(repository).status().setProgressMonitor(monitor).call()
            buildStatus(repository, status)
        }.getOrNull()
        val slow = result == null || System.currentTimeMillis() - startedAt >= 15_000L
        if (result == null) {
            val branch = runCatching { currentBranch(repository) }.getOrNull()
            GitStatusUi(
                isRepository = true,
                branch = branch?.first,
                detached = branch?.second == true,
            ) to slow
        } else {
            result to slow
        }
    }

    private fun currentBranch(repository: Repository): Pair<String, Boolean> {
        val full = repository.fullBranch
        return if (full.startsWith("refs/heads/")) {
            full.removePrefix("refs/heads/") to false
        } else {
            "(detached)" to true
        }
    }

    private fun buildStatus(
        repository: Repository,
        status: org.eclipse.jgit.api.Status,
    ): GitStatusUi {
        val (branch, detached) = currentBranch(repository)
        val merging = repository.repositoryState == RepositoryState.MERGING ||
            repository.repositoryState == RepositoryState.MERGING_RESOLVED
        var truncated = false

        fun cap(list: List<GitChange>): List<GitChange> {
            if (list.size > 2_000) {
                truncated = true
                return list.take(2_000)
            }
            return list
        }

        val stagedFallback = buildList {
            status.added.forEach { add(GitChange(it, 'A')) }
            status.changed.forEach { add(GitChange(it, 'M')) }
            status.removed.forEach { add(GitChange(it, 'D')) }
        }
        val staged = cap(runCatching { stagedChanges(repository) }.getOrElse { stagedFallback })
        val unstaged = cap(buildList {
            status.modified.forEach { add(GitChange(it, 'M')) }
            status.missing.forEach { add(GitChange(it, 'D')) }
            status.untracked.forEach { add(GitChange(it, 'U')) }
        })
        val conflicts = cap(status.conflicting.map { GitChange(it, '!') })

        var ahead = 0
        var behind = 0
        if (!detached) {
            runCatching {
                val config = BranchConfig(repository.config, branch)
                val remote = config.remote
                val merge = config.merge
                if (!remote.isNullOrBlank() && !merge.isNullOrBlank()) {
                    val remoteName = merge.removePrefix("refs/heads/")
                    val counts = aheadBehind(
                        repository,
                        "refs/heads/$branch",
                        "refs/remotes/$remote/$remoteName",
                    )
                    ahead = counts.first
                    behind = counts.second
                }
            }
        }
        return GitStatusUi(
            isRepository = true,
            branch = branch,
            detached = detached,
            ahead = ahead,
            behind = behind,
            staged = staged,
            unstaged = unstaged,
            conflicts = conflicts,
            merging = merging,
            truncated = truncated,
        )
    }

    /** Staged changes from the index tree, with rename detection. */
    private fun stagedChanges(repository: Repository): List<GitChange> {
        val headId = repository.resolve("HEAD")
            ?: return emptyList()
        val reader = repository.newObjectReader()
        try {
            val head = RevWalk(reader).use { it.parseCommit(headId) }
            val oldTree = CanonicalTreeParser().apply { reset(reader, head.tree) }
            val newTree = DirCacheIterator(repository.readDirCache())
            DiffFormatter(DisabledOutputStream.INSTANCE).use { formatter ->
                formatter.setRepository(repository)
                formatter.setDetectRenames(true)
                val entries = formatter.scan(oldTree, newTree)
                return entries.map { entry ->
                    when (entry.changeType) {
                        DiffEntry.ChangeType.ADD -> GitChange(entry.newPath, 'A')
                        DiffEntry.ChangeType.MODIFY -> GitChange(entry.newPath, 'M')
                        DiffEntry.ChangeType.DELETE -> GitChange(entry.oldPath, 'D')
                        DiffEntry.ChangeType.RENAME -> GitChange(entry.newPath, 'R', entry.oldPath)
                        DiffEntry.ChangeType.COPY -> GitChange(entry.newPath, 'A', entry.oldPath)
                    }
                }
            }
        } finally {
            reader.close()
        }
    }

}

private fun aheadBehind(repository: Repository, local: String, remote: String): Pair<Int, Int> {
    val localId = repository.resolve(local) ?: return 0 to 0
    val remoteId = repository.resolve(remote) ?: return 0 to 0
    RevWalk(repository).use { walk ->
        val localSet = HashSet<ObjectId>()
        walk.markStart(walk.parseCommit(localId))
        for (commit in walk) localSet.add(commit)
        walk.reset()
        val remoteSet = HashSet<ObjectId>()
        walk.markStart(walk.parseCommit(remoteId))
        for (commit in walk) remoteSet.add(commit)
        val ahead = localSet.count { it !in remoteSet }
        val behind = remoteSet.count { it !in localSet }
        return ahead to behind
    }
}

/** All Git operations of the IDE. JGit objects are always closed with use {}. */
class IdeGit(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val projectStore: ProjectStore,
    private val appScope: CoroutineScope,
) {
    private val statusRepository = GitStatusRepository(context)

    private val _progress = MutableStateFlow<GitProgress?>(null)
    val progress: StateFlow<GitProgress?> = _progress.asStateFlow()

    private val _cloneState = MutableStateFlow(GitCloneState())
    val cloneState: StateFlow<GitCloneState> = _cloneState.asStateFlow()
    private var cloneJob: Job? = null

    fun openRepository(root: File): Repository? {
        GitEnvironment.init(context)
        return runCatching { Git.open(root).repository }.getOrNull()
    }

    fun isRepository(root: File): Boolean = File(root, ".git").isDirectory

    fun closeRepository(repository: Repository?) {
        runCatching { repository?.close() }
    }

    suspend fun status(repository: Repository): Pair<GitStatusUi, Boolean> =
        statusRepository.load(repository)

    private suspend fun <T> withProgress(task: String, block: suspend () -> T): T {
        _progress.value = GitProgress(task)
        return try {
            block()
        } finally {
            _progress.value = null
        }
    }

    private suspend fun monitor(task: String): ProgressMonitor {
        val job = currentCoroutineContext()[Job]
        return JobProgressMonitor(job, onProgress = { title, fraction ->
            _progress.value = GitProgress(title.ifBlank { task }, fraction)
        })
    }

    suspend fun branches(repository: Repository): List<GitBranchUi> = withContext(Dispatchers.IO) {
        Git.wrap(repository).use { git ->
            val refs = git.branchList().setListMode(ListBranchCommand.ListMode.ALL).call()
            val currentFull = repository.fullBranch
            var ahead = 0
            var behind = 0
            if (currentFull.startsWith("refs/heads/")) {
                runCatching {
                    val branch = currentFull.removePrefix("refs/heads/")
                    val config = BranchConfig(repository.config, branch)
                    val remote = config.remote
                    val merge = config.merge
                    if (!remote.isNullOrBlank() && !merge.isNullOrBlank()) {
                        val counts = aheadBehind(
                            repository,
                            currentFull,
                            "refs/remotes/$remote/${merge.removePrefix("refs/heads/")}",
                        )
                        ahead = counts.first
                        behind = counts.second
                    }
                }
            }
            refs.mapNotNull { ref ->
                val name = ref.name
                val remote = name.startsWith("refs/remotes/")
                val local = name.startsWith("refs/heads/")
                if (!remote && !local) return@mapNotNull null
                val short = when {
                    local -> name.removePrefix("refs/heads/")
                    else -> name.removePrefix("refs/remotes/")
                }
                if (short.endsWith("/HEAD")) return@mapNotNull null
                val isCurrent = name == currentFull
                GitBranchUi(
                    name = short,
                    refName = name,
                    current = isCurrent,
                    remote = remote,
                    ahead = if (isCurrent) ahead else 0,
                    behind = if (isCurrent) behind else 0,
                )
            }.sortedWith(compareBy<GitBranchUi>({ it.remote }, { it.name.lowercase() }))
        }
    }

    suspend fun checkout(repository: Repository, branch: GitBranchUi) = withContext(Dispatchers.IO) {
        withProgress("Checking out ${branch.name}") {
            Git.wrap(repository).use { git ->
                if (branch.remote) {
                    val localName = branch.name.substringAfterLast('/')
                    if (repository.exactRef("refs/heads/$localName") != null) {
                        git.checkout().setName(localName).call()
                    } else {
                        git.checkout()
                            .setCreateBranch(true)
                            .setName(localName)
                            .setStartPoint(branch.refName)
                            .setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
                            .call()
                    }
                } else {
                    git.checkout().setName(branch.name).call()
                }
            }
        }
        Unit
    }

    suspend fun createBranch(repository: Repository, name: String, checkOut: Boolean) =
        withContext(Dispatchers.IO) {
            withProgress("Creating branch $name") {
                Git.wrap(repository).use { git ->
                    git.branchCreate().setName(name).call()
                    if (checkOut) git.checkout().setName(name).call()
                }
            }
            Unit
        }

    suspend fun createBranchAt(
        repository: Repository,
        name: String,
        hash: String,
        checkOut: Boolean,
    ) = withContext(Dispatchers.IO) {
        withProgress("Creating branch $name") {
            Git.wrap(repository).use { git ->
                git.branchCreate().setName(name).setStartPoint(hash).call()
                if (checkOut) git.checkout().setName(name).call()
            }
        }
        Unit
    }

    suspend fun checkoutDetached(repository: Repository, hash: String) = withContext(Dispatchers.IO) {
        withProgress("Checking out ${hash.take(7)}") {
            Git.wrap(repository).use { it.checkout().setName(hash).call() }
        }
        Unit
    }

    suspend fun deleteBranch(repository: Repository, name: String) = withContext(Dispatchers.IO) {
        withProgress("Deleting branch $name") {
            Git.wrap(repository).use { it.branchDelete().setBranchNames(name).call() }
        }
        Unit
    }

    suspend fun merge(repository: Repository, branch: GitBranchUi): MergeResult =
        withContext(Dispatchers.IO) {
            withProgress("Merging ${branch.name}") {
                val ref = repository.exactRef(branch.refName)
                    ?: throw GitMessageException("Branch not found.")
                Git.wrap(repository).use { it.merge().include(ref).setCommit(true).call() }
            }
        }

    suspend fun abortMerge(repository: Repository) = withContext(Dispatchers.IO) {
        withProgress("Aborting merge") {
            Git.wrap(repository).use {
                it.reset().setMode(ResetCommand.ResetType.HARD).setRef("ORIG_HEAD").call()
            }
        }
        Unit
    }

    suspend fun stage(repository: Repository, root: File, change: GitChange) = withContext(Dispatchers.IO) {
        withProgress("Staging ${change.path}") {
            Git.wrap(repository).use { git ->
                if (change.status == 'D') {
                    git.rm().setCached(true).addFilepattern(change.path).call()
                } else {
                    git.add().addFilepattern(change.path).call()
                }
            }
        }
        Unit
    }

    suspend fun unstage(repository: Repository, change: GitChange) = withContext(Dispatchers.IO) {
        withProgress("Unstaging ${change.path}") {
            Git.wrap(repository).use { git ->
                if (repository.resolve("HEAD") == null) {
                    git.rm().setCached(true).addFilepattern(change.path).call()
                } else {
                    git.reset().addPath(change.path).call()
                }
            }
        }
        Unit
    }

    suspend fun discard(repository: Repository, root: File, change: GitChange) = withContext(Dispatchers.IO) {
        withProgress("Discarding ${change.path}") {
            if (change.status == 'U') {
                ProjectFiles.delete(root, change.path)
            } else {
                Git.wrap(repository).use { it.checkout().addPath(change.path).call() }
            }
        }
        Unit
    }

    suspend fun commit(
        repository: Repository,
        authorName: String,
        authorEmail: String,
        message: String,
    ) = withContext(Dispatchers.IO) {
        withProgress("Committing") {
            Git.wrap(repository).use {
                it.commit()
                    .setMessage(message)
                    .setAuthor(authorName, authorEmail)
                    .setCommitter(authorName, authorEmail)
                    .call()
            }
        }
        Unit
    }

    suspend fun history(repository: Repository, skip: Int, limit: Int): List<GitCommitUi> =
        withContext(Dispatchers.IO) {
            if (repository.resolve("HEAD") == null) return@withContext emptyList()
            Git.wrap(repository).use { git ->
                val commits = git.log().setSkip(skip).setMaxCount(limit).call()
                commits.map { commit ->
                    GitCommitUi(
                        hash = commit.name,
                        shortHash = commit.name.take(7),
                        author = commit.authorIdent.name,
                        timeMillis = commit.commitTime * 1000L,
                        subject = commit.shortMessage,
                        message = commit.fullMessage,
                    )
                }
            }
        }

    suspend fun commitFiles(repository: Repository, hash: String): List<GitCommitFile> =
        withContext(Dispatchers.IO) {
            RevWalk(repository).use { walk ->
                val commit = walk.parseCommit(repository.resolve(hash) ?: return@withContext emptyList())
                val parent = if (commit.parentCount > 0) walk.parseCommit(commit.getParent(0)) else null
                DiffFormatter(DisabledOutputStream.INSTANCE).use { formatter ->
                    formatter.setRepository(repository)
                    formatter.setDetectRenames(true)
                    val entries = formatter.scan(parent?.tree, commit.tree)
                    entries.take(200).map { entry ->
                        val status = when (entry.changeType) {
                            DiffEntry.ChangeType.ADD -> 'A'
                            DiffEntry.ChangeType.MODIFY -> 'M'
                            DiffEntry.ChangeType.DELETE -> 'D'
                            DiffEntry.ChangeType.RENAME -> 'R'
                            DiffEntry.ChangeType.COPY -> 'C'
                        }
                        GitCommitFile(entry.newPath, entry.oldPath, status)
                    }
                }
            }
        }

    suspend fun workingTreeDiff(repository: Repository, root: File, path: String): GitDiffUi =
        withContext(Dispatchers.IO) {
            val headTree = headTree(repository)
            val old = if (headTree != null) loadText(repository, headTree, path) else null
            val file = ProjectFiles.resolve(root, path)
            val bytes = runCatching { file?.takeIf { it.isFile }?.readBytes() }.getOrNull()
            val binary = bytes == null || bytes.size > MAX_DIFF_BYTES || looksBinary(bytes)
            val newText = if (binary) null else runCatching { String(bytes!!, Charsets.UTF_8) }.getOrNull()
            if (binary) {
                GitDiffUi(path, "Working tree vs HEAD", LineDiff.skipped(), canOpenFile = file?.isFile == true)
            } else {
                val diff = if (old == null) LineDiff.write(null, newText.orEmpty()) else LineDiff.edit(old, newText.orEmpty())
                GitDiffUi(path, "Working tree vs HEAD", diff, canOpenFile = file?.isFile == true)
            }
        }

    suspend fun indexDiff(repository: Repository, root: File, path: String): GitDiffUi =
        withContext(Dispatchers.IO) {
            val headTree = headTree(repository)
            val old = if (headTree != null) loadText(repository, headTree, path) else null
            val new = loadIndexText(repository, path)
            val file = ProjectFiles.resolve(root, path)
            if (old == null && new == null) {
                GitDiffUi(path, "Index vs HEAD", LineDiff.skipped(), canOpenFile = file?.isFile == true)
            } else {
                val diff = if (old == null) LineDiff.write(null, new.orEmpty()) else LineDiff.edit(old, new.orEmpty())
                GitDiffUi(path, "Index vs HEAD", diff, canOpenFile = file?.isFile == true)
            }
        }

    suspend fun commitDiff(
        repository: Repository,
        commitHash: String,
        path: String,
        root: File,
    ): GitDiffUi = withContext(Dispatchers.IO) {
        RevWalk(repository).use { walk ->
            val commit = walk.parseCommit(repository.resolve(commitHash) ?: return@withContext GitDiffUi(
                path, "Commit ${commitHash.take(7)}", LineDiff.skipped(), canOpenFile = false,
            ))
            val parent = if (commit.parentCount > 0) walk.parseCommit(commit.getParent(0)) else null
            val old = if (parent != null) loadText(repository, parent.tree, path) else null
            val new = loadText(repository, commit.tree, path)
            val file = ProjectFiles.resolve(root, path)
            if (old == null && new == null) {
                GitDiffUi(path, "Commit ${commitHash.take(7)}", LineDiff.skipped(), canOpenFile = false)
            } else {
                val diff = if (old == null) LineDiff.write(null, new.orEmpty()) else LineDiff.edit(old, new.orEmpty())
                GitDiffUi(
                    path,
                    "Commit ${commitHash.take(7)}",
                    diff,
                    canOpenFile = file?.isFile == true,
                )
            }
        }
    }

    private fun headTree(repository: Repository): org.eclipse.jgit.revwalk.RevTree? =
        runCatching {
            val head = repository.resolve("HEAD") ?: return null
            RevWalk(repository).use { it.parseCommit(head).tree }
        }.getOrNull()

    private fun loadText(
        repository: Repository,
        tree: org.eclipse.jgit.revwalk.RevTree,
        path: String,
    ): String? {
        val walk = TreeWalk.forPath(repository, path, tree) ?: return null
        try {
            val loader = repository.open(walk.getObjectId(0), Constants.OBJ_BLOB)
            if (loader.size > MAX_DIFF_BYTES) return null
            val bytes = loader.bytes
            if (looksBinary(bytes)) return null
            return String(bytes, Charsets.UTF_8)
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { walk.close() }
        }
    }

    private fun loadIndexText(repository: Repository, path: String): String? = runCatching {
        val entry = repository.readDirCache().getEntry(path) ?: return null
        val loader = repository.open(entry.objectId, Constants.OBJ_BLOB)
        if (loader.size > MAX_DIFF_BYTES) return null
        val bytes = loader.bytes
        if (looksBinary(bytes)) return null
        String(bytes, Charsets.UTF_8)
    }.getOrNull()

    suspend fun fetch(repository: Repository, credential: UsernamePasswordCredentialsProvider?) =
        withContext(Dispatchers.IO) {
            withProgress("Fetching") {
                Git.wrap(repository).use {
                    it.fetch()
                        .setRemote("origin")
                        .setCredentialsProvider(credential)
                        .setProgressMonitor(monitor("Fetching"))
                        .call()
                }
            }
            Unit
        }

    suspend fun pull(repository: Repository, credential: UsernamePasswordCredentialsProvider?) =
        withContext(Dispatchers.IO) {
            withProgress("Pulling") {
                Git.wrap(repository).use {
                    it.pull()
                        .setRebase(false)
                        .setCredentialsProvider(credential)
                        .setProgressMonitor(monitor("Pulling"))
                        .call()
                }
            }
        }

    suspend fun push(repository: Repository, credential: UsernamePasswordCredentialsProvider?) =
        withContext(Dispatchers.IO) {
            withProgress("Pushing") {
                Git.wrap(repository).use { git ->
                    val branch = repository.branch
                        ?: throw GitMessageException("Detached HEAD: check out a branch before pushing.")
                    val config = repository.config
                    val remote = config.getString("branch", branch, "remote")
                        ?.takeIf { it.isNotBlank() } ?: "origin"
                    val url = config.getString("remote", remote, "url")
                        ?.takeIf { it.isNotBlank() }
                        ?: throw GitNoRemoteException()
                    val hasUpstream = BranchConfig(config, branch).merge != null
                    val command = git.push()
                        .setRemote(remote)
                        .setCredentialsProvider(credential)
                        .setProgressMonitor(monitor("Pushing"))
                    if (!hasUpstream) {
                        command.setRefSpecs(
                            RefSpec("refs/heads/$branch:refs/heads/$branch"),
                        )
                    }
                    val results: Iterable<PushResult> = command.call()
                    if (!hasUpstream) {
                        config.setString("branch", branch, "remote", remote)
                        config.setString("branch", branch, "merge", "refs/heads/$branch")
                        config.save()
                    }
                    var notFastForward = false
                    results.forEach { result ->
                        result.remoteUpdates.forEach { update ->
                            if (update.status == RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD) {
                                notFastForward = true
                            }
                        }
                    }
                    if (notFastForward) {
                        throw GitMessageException("The remote has newer commits. Pull first.")
                    }
                }
            }
            Unit
        }

    suspend fun stashCreate(repository: Repository, name: String, email: String) =
        withContext(Dispatchers.IO) {
            withProgress("Stashing changes") {
                Git.wrap(repository).use {
                    it.stashCreate()
                        .setIncludeUntracked(true)
                        .setPerson(PersonIdent(name, email))
                        .call()
                }
            }
            Unit
        }

    suspend fun stashList(repository: Repository): List<GitStashUi> = withContext(Dispatchers.IO) {
        runCatching {
            Git.wrap(repository).use { git ->
                git.stashList().call().mapIndexed { index, commit ->
                    GitStashUi(
                        index = index,
                        message = commit.shortMessage,
                        timeMillis = commit.commitTime * 1000L,
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun stashApply(repository: Repository, index: Int) = withContext(Dispatchers.IO) {
        withProgress("Applying stash") {
            Git.wrap(repository).use {
                it.stashApply()
                    .setStashRef("stash@{$index}")
                    .setRestoreUntracked(true)
                    .call()
            }
        }
        Unit
    }

    suspend fun stashDrop(repository: Repository, index: Int) = withContext(Dispatchers.IO) {
        withProgress("Dropping stash") {
            Git.wrap(repository).use { it.stashDrop().setStashRef(index).call() }
        }
        Unit
    }

    suspend fun remotes(repository: Repository): List<GitRemoteUi> = withContext(Dispatchers.IO) {
        val config = repository.config
        config.getSubsections("remote").mapNotNull { name ->
            val url = config.getString("remote", name, "url") ?: return@mapNotNull null
            GitRemoteUi(name, url)
        }.sortedBy { it.name }
    }

    suspend fun addRemote(repository: Repository, name: String, url: String) =
        withContext(Dispatchers.IO) {
            GitEnvironment.validateUrl(url)?.let { throw GitMessageException(it) }
            val config = repository.config
            config.setString("remote", name.trim(), "url", url.trim())
            config.save()
            Unit
        }

    suspend fun removeRemote(repository: Repository, name: String) = withContext(Dispatchers.IO) {
        val config = repository.config
        config.unsetSection("remote", name)
        config.save()
        Unit
    }

    suspend fun currentRemote(repository: Repository): String? = withContext(Dispatchers.IO) {
        repository.config.getString("remote", "origin", "url")
    }

    suspend fun credentialFor(repository: Repository): UsernamePasswordCredentialsProvider? =
        withContext(Dispatchers.IO) {
            val url = currentRemote(repository) ?: return@withContext null
            val host = GitEnvironment.hostOf(url) ?: return@withContext null
            val credential = settingsRepository.getGitCredential(host) ?: return@withContext null
            UsernamePasswordCredentialsProvider(credential.username, credential.token)
        }

    suspend fun initRepository(root: File): String? = withContext(Dispatchers.IO) {
        try {
            GitEnvironment.init(context)
            Git.init()
                .setDirectory(root)
                .setInitialBranch("main")
                .call()
                .use { GitEnvironment.fileModeOff(it.repository) }
            null
        } catch (t: Throwable) {
            mapError(t).message
        }
    }

    // ---------------------------------------------------------------- clone

    fun cloneRepository(
        url: String,
        folderName: String,
        token: String?,
        saveToken: Boolean,
        shallow: Boolean,
        onFinished: (ProjectEntity?) -> Unit = {},
    ) {
        if (_cloneState.value.running) return
        val validation = GitEnvironment.validateUrl(url)
        if (validation != null) {
            _cloneState.value = GitCloneState(error = GitErrorUi(validation, ""))
            return
        }
        GitEnvironment.init(context)
        val name = folderName.trim().ifBlank { GitEnvironment.folderNameFromUrl(url) }
        val dirName = projectStore.newDirName(name)
        val dir = projectStore.dirFor(dirName)
        if (dir == null) {
            _cloneState.value = GitCloneState(error = GitErrorUi("Invalid project folder", ""))
            return
        }
        cloneJob = appScope.launch(Dispatchers.IO) {
            _cloneState.value = GitCloneState(running = true, task = "Cloning…")
            try {
                val host = GitEnvironment.hostOf(url)
                val stored = host?.let { settingsRepository.getGitCredential(it) }
                val username = stored?.username ?: "x-access-token"
                val effectiveToken = token?.takeIf { it.isNotBlank() } ?: stored?.token
                val credentials = effectiveToken?.takeIf { it.isNotBlank() }?.let {
                    UsernamePasswordCredentialsProvider(username, it)
                }
                val monitor = JobProgressMonitor(
                    currentCoroutineContext()[Job],
                    onProgress = { title, fraction ->
                        _cloneState.update {
                            it.copy(task = title.ifBlank { "Cloning…" }, fraction = fraction)
                        }
                    },
                )
                val git = Git.cloneRepository()
                    .setURI(url.trim())
                    .setDirectory(dir)
                    .setCloneSubmodules(false)
                    .setProgressMonitor(monitor)
                    .apply { if (credentials != null) setCredentialsProvider(credentials) }
                    .call()
                git.use { GitEnvironment.fileModeOff(it.repository) }
                if (saveToken && !token.isNullOrBlank() && host != null) {
                    runCatching { settingsRepository.saveGitCredential(host, username, token) }
                }
                val entity = projectStore.addClonedProject(name, dirName)
                _cloneState.value = GitCloneState(running = false, projectId = entity?.id)
                onFinished(entity)
            } catch (ce: CancellationException) {
                runCatching { dir.deleteRecursively() }
                _cloneState.value = GitCloneState(running = false)
                throw ce
            } catch (t: Throwable) {
                runCatching { dir.deleteRecursively() }
                _cloneState.value = GitCloneState(running = false, error = mapError(t))
            }
        }
    }

    fun cancelClone() {
        cloneJob?.cancel()
        cloneJob = null
        _cloneState.value = GitCloneState()
    }

    fun dismissCloneError() {
        _cloneState.value = _cloneState.value.copy(error = null)
    }

    /** Maps a JGit failure into a short readable message and scrubbed details. */
    suspend fun mapError(t: Throwable): GitErrorUi {
        val tokens = runCatching { settingsRepository.gitStoredTokens() }.getOrDefault(emptyList())
        fun scrub(value: String?): String {
            var out = value.orEmpty()
            tokens.forEach { token -> if (token.isNotEmpty()) out = out.replace(token, "***") }
            return out
        }
        val raw = scrub(t.message).ifBlank { t.javaClass.simpleName }
        val chain = generateSequence(t) { it.cause }.toList()
        val message = when {
            t is GitMessageException -> raw
            t is GitNoRemoteException -> "No remote is configured. Add one in Git settings > Remotes."
            t is GitIdentityRequiredException -> "Set your Git name and email in Git settings first."
            chain.any { it is UnknownHostException } -> {
                val host = chain.filterIsInstance<UnknownHostException>().firstOrNull()?.message
                "Can't reach ${host ?: "the remote"}. Check your connection."
            }
            raw.contains("not authorized", true) || raw.contains("401") || raw.contains("403") ||
                raw.contains("authentication", true) || raw.contains("invalid credentials", true) ->
                "Authentication failed. Check your access token in Git settings."
            t is org.eclipse.jgit.api.errors.TransportException ||
                chain.any { it is org.eclipse.jgit.errors.TransportException } ->
                if (raw.contains("not found", true)) {
                    "Repository not found. Check the URL and your access."
                } else {
                    raw.ifBlank { "Network error." }
                }
            t is InvalidRemoteException || raw.contains("not found", true) ->
                "Repository not found. Check the URL and your access."
            t is CheckoutConflictException || t is org.eclipse.jgit.errors.CheckoutConflictException ||
                raw.contains("would be overwritten", true) ->
                "Your local changes would be overwritten. Commit or stash them first."
            t is org.eclipse.jgit.errors.LockFailedException || raw.contains("index.lock", true) ->
                "Another Git process is using this repository. Try again in a moment."
            t is NoHeadException -> "This repository has no commits yet."
            t is NotMergedException -> "That branch is not fully merged."
            t is CannotDeleteCurrentBranchException -> "You can't delete the branch that is checked out."
            else -> raw.ifBlank { t.javaClass.simpleName }
        }
        return GitErrorUi(message, "${t.javaClass.name}: $raw")
    }

    private companion object {
        const val MAX_DIFF_BYTES = 200 * 1024
    }
}
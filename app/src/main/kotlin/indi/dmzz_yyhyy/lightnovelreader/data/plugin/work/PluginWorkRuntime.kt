package indi.dmzz_yyhyy.lightnovelreader.data.plugin.work

import android.os.Build
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.Result
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.coroutines.runSuspendCatching
import com.github.michaelbull.result.flatten
import com.github.michaelbull.result.onErr
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.HostPluginScope
import indi.dmzz_yyhyy.lightnovelreader.data.plugin.TopActivityProvider
import indi.dmzz_yyhyy.lightnovelreader.data.userdata.UserDataRepository
import io.nightfish.lightnovelreader.api.plugin.PluginTransferProgress
import io.nightfish.lightnovelreader.api.plugin.PluginWorkHandle
import io.nightfish.lightnovelreader.api.plugin.PluginWorkRegistrar
import io.nightfish.lightnovelreader.api.plugin.PluginWorkState
import io.nightfish.lightnovelreader.api.plugin.RegisteredPluginTransfer
import io.nightfish.lightnovelreader.api.plugin.RegisteredPluginWork
import io.nightfish.lightnovelreader.api.userdata.UserDataPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PluginWorkRuntime @Inject constructor(
    private val userData: UserDataRepository,
    private val backend: PluginWorkBackend,
    private val activityProvider: TopActivityProvider
) {
    private class Definition(
        val transfer: Boolean,
        val execute: suspend (String, PluginTransferProgress) -> Result<Unit, Throwable>
    )

    private class Session(val owner: String, val scope: HostPluginScope) {
        val ready = CompletableDeferred<Boolean>()
        val scheduling = Mutex()
        val definitions = mutableMapOf<String, Definition>()
        val running = mutableMapOf<String, Deferred<Result<Unit, Throwable>>>()
        val handles = mutableMapOf<String, MutableStateFlow<PluginWorkState>>()
        val cancelled = mutableSetOf<String>()
        var accepting = true
    }

    private val initialized = CompletableDeferred<Unit>()
    private val sessions = ConcurrentHashMap<String, Session>()
    private val notificationIds = AtomicInteger()

    fun nextNotificationId(): Int = notificationIds.getAndIncrement() or Int.MIN_VALUE

    fun prepare(owner: String, scope: HostPluginScope): Result<Unit, Throwable> = runSuspendCatching {
        val session = Session(owner, scope)
        val previous = scope.register(this, cleanup = {
            closeAdmission(session)
            sessions.remove(owner, session)
        }) {
            sessions.putIfAbsent(owner, session)
        }
        if (previous == null) Ok(Unit) else Err(IllegalStateException("Plugin work is already registered for $owner"))
    }.flatten()

    fun activate(owner: String) {
        sessions[owner]?.ready?.complete(true)
    }

    fun startupFinished() {
        initialized.complete(Unit)
    }

    fun registrar(owner: String, scope: HostPluginScope): PluginWorkRegistrar? =
        sessions[owner]?.takeIf { it.scope === scope }?.let(::Registrar)

    fun closeAdmission(owner: String) {
        sessions[owner]?.let(::closeAdmission)
    }

    fun deactivateDisabledScopes(enabled: Set<String>): Set<String> =
        sessions.values.filterNot { it.owner in enabled }.mapTo(mutableSetOf()) { session ->
            closeAdmission(session)
            session.scope.deactivate()
            session.owner
        }

    suspend fun stop(owner: String): Result<Unit, Throwable> {
        val session = sessions[owner]
        if (session == null) return cancelScheduled(owner)
        closeAdmission(session)
        return session.scheduling.withLock {
            cancelScheduled(owner).andThen {
                synchronized(session) {
                    val queued = session.handles.keys.filterNot(session.running::containsKey)
                    queued.forEach { id -> session.handles.remove(id)?.value = PluginWorkState.Cancelled }
                }
                Ok(Unit)
            }
        }
    }

    private suspend fun cancelScheduled(owner: String): Result<Unit, Throwable> =
        runSuspendCatching { userData.remove(generationPath(owner)) }.andThen { backend.cancelOwner(owner) }

    private fun closeAdmission(session: Session) {
        val running = synchronized(session) {
            session.accepting = false
            session.ready.complete(false)
            session.running.values.toList()
        }
        running.forEach { it.cancel() }
    }

    suspend fun awaitWorkers(owner: String) {
        val session = sessions[owner] ?: return
        val running = synchronized(session) { session.running.values.toList() }
        running.joinAll()
        synchronized(session) {
            if (!session.accepting) {
                session.handles.values.forEach { it.value = PluginWorkState.Cancelled }
                session.handles.clear()
            }
        }
    }

    suspend fun run(
        request: PluginWorkRequest,
        progress: PluginTransferProgress
    ): Result<Unit, Throwable> {
        initialized.await()
        val session = sessions[request.owner]
            ?: return Err(IllegalStateException("Plugin is unavailable: ${request.owner}"))
        if (!session.ready.await()) return Err(IllegalStateException("Plugin is unloading: ${request.owner}"))
        val generation = runSuspendCatching { userData.userData(generationPath(request.owner)).get() }
            .andThen { value ->
                if (value == request.generation) Ok(Unit) else Err(IllegalStateException("Plugin work belongs to an unloaded version"))
            }
        if (generation.isErr) return generation

        val worker = synchronized(session) {
            if (!session.accepting || !session.scope.isActive) {
                return Err(IllegalStateException("Plugin is unloading: ${request.owner}"))
            }
            if (request.id in session.cancelled) return Err(IllegalStateException("Plugin task was cancelled"))
            val definition = session.definitions[request.name]
                ?: return Err(IllegalArgumentException("Unknown plugin task: ${request.name}"))
            if (definition.transfer != (request.backend != PluginWorkBackendType.WORK)) {
                return Err(IllegalStateException("Plugin task type changed: ${request.name}"))
            }
            if (request.id in session.running) return Err(IllegalStateException("Plugin task is already executing: ${request.id}"))
            session.scope.coroutineScope.async(start = CoroutineStart.LAZY) {
                definition.execute(request.payload) { bytes, total ->
                    if (bytes < 0L || (total != null && total < bytes)) {
                        Err(IllegalArgumentException("Invalid download progress: $bytes/$total"))
                    } else {
                        progress.report(bytes, total)
                    }
                }.onErr { error ->
                    if (error is CancellationException) cancel(error)
                }
            }.also {
                session.running[request.id] = it
                session.handles[request.id]?.value = PluginWorkState.Running
            }
        }
        try {
            return runSuspendCatching { worker.await() }.flatten()
        } finally {
            worker.cancel()
            withContext(NonCancellable) { worker.join() }
            synchronized(session) {
                session.running.remove(request.id, worker)
            }
        }
    }

    fun publish(request: PluginWorkRequest, state: PluginWorkState) {
        val session = sessions[request.owner] ?: return
        synchronized(session) {
            val terminal = if (!session.accepting || request.id in session.cancelled) PluginWorkState.Cancelled else state
            session.handles.remove(request.id)?.value = terminal
        }
    }

    fun workerStopped(request: PluginWorkRequest, platformMayReschedule: Boolean) {
        val session = sessions[request.owner] ?: return
        synchronized(session) {
            if (!platformMayReschedule || !session.accepting || request.id in session.cancelled) {
                session.handles.remove(request.id)?.value = PluginWorkState.Cancelled
            } else {
                session.handles[request.id]?.value = PluginWorkState.Queued
            }
        }
    }

    private fun generationPath(owner: String) = UserDataPath("plugin.work.generation.$owner", String.serializer())

    private suspend fun <Input> enqueue(
        session: Session,
        name: String,
        serializer: KSerializer<Input>,
        input: Input,
        backendType: PluginWorkBackendType,
        title: String? = null
    ): Result<PluginWorkHandle, Throwable> = runSuspendCatching {
        if (!session.ready.await()) return@runSuspendCatching Err(IllegalStateException("Plugin is unloading: ${session.owner}"))
        session.scheduling.withLock {
            if (!synchronized(session) { session.accepting && session.scope.isActive }) {
                return@withLock Err(IllegalStateException("Plugin is unloading: ${session.owner}"))
            }
            val stored = userData.userData(generationPath(session.owner))
            val generation = stored.get() ?: UUID.randomUUID().toString().also { stored.set(it) }
            val request = PluginWorkRequest(
                UUID.randomUUID().toString(), session.owner, generation, name,
                Json.encodeToString(serializer, input), backendType, title
            )
            val state = MutableStateFlow<PluginWorkState>(PluginWorkState.Queued)
            synchronized(session) { session.handles[request.id] = state }
            var submitted = false
            try {
                withContext(NonCancellable) {
                    backend.enqueue(request).andThen {
                        submitted = true
                        Ok(Handle(session, request, state))
                    }
                }.also { currentCoroutineContext().ensureActive() }
            } finally {
                if (!submitted) synchronized(session) { session.handles.remove(request.id) }
            }
        }
    }.flatten()

    private inner class Handle(
        private val session: Session,
        private val request: PluginWorkRequest,
        mutableState: MutableStateFlow<PluginWorkState>
    ) : PluginWorkHandle {
        override val id = request.id
        override val state = mutableState.asStateFlow()

        override suspend fun cancel(): Result<Unit, Throwable> = session.scheduling.withLock {
            if (!synchronized(session) { id in session.handles }) return@withLock Ok(Unit)
            withContext(NonCancellable) {
                backend.cancel(request).andThen {
                    val running = synchronized(session) {
                        session.cancelled.add(id)
                        session.running[id].also {
                            if (it == null) session.handles.remove(id)?.value = PluginWorkState.Cancelled
                        }
                    }
                    running?.cancel()
                    Ok(Unit)
                }
            }.also { currentCoroutineContext().ensureActive() }
        }
    }

    private inner class Registrar(private val session: Session) : PluginWorkRegistrar {
        private fun register(name: String, definition: Definition): Result<Unit, Throwable> = synchronized(session) {
            when {
                !session.accepting || !session.scope.isActive -> Err(IllegalStateException("Plugin is unloading: ${session.owner}"))
                !name.matches(Regex("[A-Za-z0-9_.-]+")) -> Err(IllegalArgumentException("Invalid plugin task name: $name"))
                name in session.definitions -> Err(IllegalArgumentException("Plugin task is already registered: $name"))
                else -> {
                    session.definitions[name] = definition
                    Ok(Unit)
                }
            }
        }

        override fun <Input> registerWork(
            name: String,
            serializer: KSerializer<Input>,
            execute: suspend (Input) -> Result<Unit, Throwable>
        ): Result<RegisteredPluginWork<Input>, Throwable> =
            register(name, Definition(false) { payload, _ -> execute(Json.decodeFromString(serializer, payload)) })
                .andThen {
                    Ok(object : RegisteredPluginWork<Input> {
                        override suspend fun enqueue(input: Input) =
                            enqueue(session, name, serializer, input, PluginWorkBackendType.WORK)
                    })
                }

        override fun <Input> registerTransfer(
            name: String,
            serializer: KSerializer<Input>,
            execute: suspend (Input, PluginTransferProgress) -> Result<Unit, Throwable>
        ): Result<RegisteredPluginTransfer<Input>, Throwable> =
            register(name, Definition(true) { payload, progress -> execute(Json.decodeFromString(serializer, payload), progress) })
                .andThen {
                    Ok(object : RegisteredPluginTransfer<Input> {
                        @Composable
                        override fun DownloadButton(
                            input: Input,
                            title: String,
                            modifier: Modifier,
                            enabled: Boolean,
                            onSubmitted: (Result<PluginWorkHandle, Throwable>) -> Unit
                        ) {
                            val scope = rememberCoroutineScope()
                            Button(
                                modifier = modifier,
                                enabled = enabled,
                                onClick = {
                                    if (activityProvider.getTopActivity() == null) {
                                        onSubmitted(Err(IllegalStateException("A visible activity is required to start a download")))
                                    } else {
                                        scope.launch {
                                            val backendType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                                PluginWorkBackendType.UIDT
                                            } else {
                                                PluginWorkBackendType.FOREGROUND_WORK
                                            }
                                            onSubmitted(enqueue(session, name, serializer, input, backendType, title))
                                        }
                                    }
                                }
                            ) { Text(title) }
                        }
                    })
                }
    }
}

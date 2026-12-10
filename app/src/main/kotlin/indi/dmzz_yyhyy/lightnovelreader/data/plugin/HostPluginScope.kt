package indi.dmzz_yyhyy.lightnovelreader.data.plugin

import io.nightfish.lightnovelreader.api.plugin.PluginScope
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class HostPluginScope private constructor(
    private val parent: HostPluginScope?,
    private val job: CompletableJob
) : PluginScope, AutoCloseable {
    constructor() : this(null, SupervisorJob())

    private data class Cleanup(val key: Any, val action: () -> Unit)

    private val lock = Any()
    private val cleanups = mutableListOf<Cleanup>()

    @Volatile
    private var active = true
    private var closed = false

    override val coroutineScope = CoroutineScope(job + Dispatchers.Default)
    override val isActive: Boolean get() = active && parent?.isActive != false

    override fun <T> register(key: Any, cleanup: () -> Unit, block: () -> T): T =
        synchronized(lock) {
            check(isActive) { "Plugin scope is closed" }
            if (cleanups.none { it.key === key }) cleanups.add(Cleanup(key, cleanup))
            block()
        }

    fun child(): HostPluginScope = synchronized(lock) {
        check(isActive) { "Plugin scope is closed" }
        HostPluginScope(this, SupervisorJob(job)).also { child ->
            cleanups.add(Cleanup(child, child::close))
        }
    }

    fun deactivate() {
        synchronized(lock) { active = false }
        job.cancel()
    }

    suspend fun awaitTermination() = job.join()

    override fun close() {
        val pending = synchronized(lock) {
            if (closed) return
            closed = true
            active = false
            cleanups.asReversed().toList().also { cleanups.clear() }
        }
        parent?.detach(this)
        var failure: Throwable? = null
        fun clean(action: () -> Unit) {
            try {
                action()
            } catch (error: Throwable) {
                val previous = failure
                if (previous == null) failure =
                    error else if (previous !== error) previous.addSuppressed(error)
            }
        }
        clean { job.cancel() }
        pending.forEach { clean(it.action) }
        failure?.let { throw it }
    }

    private fun detach(child: HostPluginScope) = synchronized(lock) {
        cleanups.removeAll { it.key === child }
    }
}

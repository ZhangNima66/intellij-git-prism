package io.github.zhangnima66.gitprism.log

import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.diagnostic.Logger
import java.util.IdentityHashMap
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/** Guard only Git Prism's optional UI work. Never wrap native actions or the native Log factory. */
internal class UiFeature(
    private val name: String,
    private val warn: (String, Throwable) -> Unit = { message, cause ->
        Logger.getInstance(UiFeature::class.java).warn(message, cause)
    },
) {
    private val reported = AtomicBoolean()

    inline fun <T> attempt(action: () -> T): T? {
        try {
            return action()
        } catch (e: Exception) {
            failed(e)
        } catch (e: LinkageError) {
            failed(e)
        }
        return null
    }

    private fun failed(error: Throwable) {
        error.rethrowControlFlow()
        if (reported.compareAndSet(false, true)) warn("Git Prism: $name unavailable. Keeping native UI.", error)
    }
}

// Method.invoke, constructors and service lookup may wrap cancellation or fatal errors.
private fun Throwable.rethrowControlFlow() {
    val seen = IdentityHashMap<Throwable, Boolean>()
    for (cause in generateSequence(this) { it.cause }) {
        if (seen.put(cause, true) != null) break
        if (cause is CancellationException || cause is ControlFlowException || cause is InterruptedException) throw cause
        if (cause is Error && cause !is LinkageError) throw cause
    }
}

/** Restore partially installed UI before the feature guard handles the failure, including cancellation. */
internal inline fun withRollback(rollback: () -> Unit, install: () -> Unit) {
    try {
        install()
    } catch (failure: Throwable) {
        try {
            rollback()
        } catch (cleanup: Throwable) {
            cleanup.rethrowControlFlow()
            if (cleanup !== failure) failure.addSuppressed(cleanup)
        }
        throw failure
    }
}

package no.nav.hjelpemidler.infotrygd.poller.scheduler

import com.github.kagkarlsson.scheduler.task.ExecutionContext
import com.github.kagkarlsson.scheduler.task.TaskInstance

fun interface ExecutionHandler<T : Any, R : Any> {
    suspend fun execute(taskInstance: TaskInstance<T>, executionContext: ExecutionContext): R
}

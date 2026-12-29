package no.nav.hjelpemidler.infotrygd.poller.scheduler

import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.slf4j.MDCContext

fun <T : Any> Tasks.RecurringTaskBuilder<T>.coExecute(
    handler: ExecutionHandler<T, Unit>,
): RecurringTask<T> = execute { taskInstance, executionContext ->
    runBlocking(MDCContext()) {
        handler.execute(taskInstance, executionContext)
    }
}

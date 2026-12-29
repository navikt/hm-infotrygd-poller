package no.nav.hjelpemidler.infotrygd.poller.db

import com.github.kagkarlsson.scheduler.Scheduler
import com.github.kagkarlsson.scheduler.SchedulerBuilder
import no.nav.hjelpemidler.database.PostgreSQL
import no.nav.hjelpemidler.database.Transaction
import no.nav.hjelpemidler.database.TransactionContext
import no.nav.hjelpemidler.database.createDataSource
import no.nav.hjelpemidler.database.migrate
import no.nav.hjelpemidler.database.transaction
import java.io.Closeable

class Database :
    Transaction,
    Closeable {
    private val dataSource = createDataSource(PostgreSQL) {
        envVarPrefix = "DB"
        // NB! Databasen har flere kolonner uten timezone, antar 'Europe/Oslo' fra tidligere
        connectionInitSql = "SET TIMEZONE TO 'Europe/Oslo'"
    }

    fun migrate() {
        dataSource.migrate()
    }

    override suspend fun <T> invoke(block: suspend context(TransactionContext) () -> T): T = transaction(dataSource) {
        block()
    }

    fun schedulerBuilder(): SchedulerBuilder = Scheduler.create(dataSource)

    override fun close() {
        if (dataSource is Closeable) dataSource.close()
    }
}

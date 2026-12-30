package no.nav.hjelpemidler.infotrygd.poller.db

import no.nav.hjelpemidler.database.Testcontainers
import no.nav.hjelpemidler.database.Transaction
import no.nav.hjelpemidler.database.TransactionContext
import no.nav.hjelpemidler.database.createDataSource
import no.nav.hjelpemidler.database.createRole
import no.nav.hjelpemidler.database.flyway
import no.nav.hjelpemidler.database.transaction

object TestDatabase : Transaction {
    private val dataSource = createDataSource(Testcontainers) {
        tag = "15-alpine"
        connectionInitSql = "SET TIMEZONE TO 'Europe/Oslo'"
    }

    init {
        dataSource
            .flyway { createRole("cloudsqliamuser") }
            .apply { migrate() }
    }

    override suspend fun <T> invoke(block: suspend context(TransactionContext) () -> T): T = transaction(dataSource) { block() }
}

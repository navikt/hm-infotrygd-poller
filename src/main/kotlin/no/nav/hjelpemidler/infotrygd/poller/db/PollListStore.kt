package no.nav.hjelpemidler.infotrygd.poller.db

import io.github.oshai.kotlinlogging.KotlinLogging
import no.nav.hjelpemidler.database.TransactionContext
import java.time.LocalDateTime
import java.util.UUID

private val log = KotlinLogging.logger {}

data class Poll(
    val søknadId: UUID,
    val fnrBruker: String,
    val trygdekontorNr: String,
    val saksblokk: String,
    val saksnr: String,
    val numberOfPollings: Int,
    val lastPolled: LocalDateTime?,
    val created: LocalDateTime?,
)

class PollListStore {
    context(tx: TransactionContext)
    fun add(
        søknadId: UUID,
        fnrBruker: String,
        trygdekontorNr: String,
        saksblokk: String,
        saksnr: String,
    ): Int = time("add") {
        tx.update(
            sql = """
                INSERT INTO v1_poll_list (soknads_id,
                                          fnr_bruker,
                                          tknr,
                                          saksblokk,
                                          saksnr)
                VALUES (:soknadId, :fnrBruker, :trygdekontorNr, :saksblokk, :saksnr)
                ON CONFLICT DO NOTHING
            """.trimIndent(),
            queryParameters = mapOf(
                "soknadId" to søknadId,
                "fnrBruker" to fnrBruker,
                "trygdekontorNr" to trygdekontorNr,
                "saksblokk" to saksblokk,
                "saksnr" to saksnr,
            ),
        ).actualRowCount
    }

    context(tx: TransactionContext)
    fun remove(søknadId: UUID) {
        time("remove") {
            tx.execute(
                sql = """
                    DELETE
                    FROM v1_poll_list
                    WHERE soknads_id = :soknadId
                """.trimIndent(),
                queryParameters = mapOf("soknadId" to søknadId),
            )
        }
    }

    context(tx: TransactionContext)
    fun getPollListSize(): Int = time("getPollListSize") {
        tx.single("SELECT COUNT(1) FROM v1_poll_list") { it.int(1) }
    }

    context(tx: TransactionContext)
    fun getOldestInPollList(): LocalDateTime? = time("getOldestInPollList") {
        tx.singleOrNull("SELECT MIN(created) AS created FROM v1_poll_list") { it.localDateTimeOrNull(1) }
    }

    context(tx: TransactionContext)
    fun getPollingBatch(size: Int): List<Poll> = time("getPollingBatch") {
        tx.list(
            sql = """
                    SELECT soknads_id,
                           fnr_bruker,
                           tknr,
                           saksblokk,
                           saksnr,
                           number_of_pollings,
                           last_poll,
                           created
                    FROM v1_poll_list
                    WHERE created > (NOW() - '12 months'::INTERVAL)
                      AND (
                        (last_poll IS NULL AND created + '10 minutes'::INTERVAL < NOW())
                            OR
                        (number_of_pollings <= 720 AND last_poll <= NOW() - '60 minutes'::INTERVAL)
                            OR
                        (number_of_pollings > 720 AND last_poll <= NOW() - '24 hours'::INTERVAL)
                      )
                    ORDER BY last_poll NULLS FIRST
                    LIMIT :size
            """.trimIndent(),
            queryParameters = mapOf("size" to size),
        ) {
            Poll(
                søknadId = it.uuid("soknads_id"),
                fnrBruker = it.string("fnr_bruker"),
                trygdekontorNr = it.string("tknr"),
                saksblokk = it.string("saksblokk"),
                saksnr = it.string("saksnr"),
                numberOfPollings = it.int("number_of_pollings"),
                lastPolled = it.localDateTimeOrNull("last_poll"),
                created = it.localDateTimeOrNull("created"),
            )
        }
    }

    /**
     * Update number_of_pollings and last_poll columns for the rows we picked out to poll.
     */
    context(tx: TransactionContext)
    fun postPollingUpdate(list: List<Poll>) {
        val effectedRows = time("postPollingUpdate") {
            tx.update(
                sql = """
                    UPDATE v1_poll_list
                    SET number_of_pollings = number_of_pollings + 1,
                        last_poll          = NOW()
                    WHERE soknads_id = ANY (:soknadIder)                
                """.trimIndent(),
                queryParameters = mapOf(
                    "soknadIder" to list.map { it.søknadId }.toTypedArray(),
                ),
            ).actualRowCount
        }

        if (effectedRows != list.size) {
            error("The number of updated rows does not match the number of rows selected for polling")
        }
    }

    private inline fun <T : Any?> time(queryName: String, function: () -> T) = function()
}

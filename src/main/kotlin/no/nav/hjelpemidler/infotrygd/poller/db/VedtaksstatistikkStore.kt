package no.nav.hjelpemidler.infotrygd.poller.db

import io.github.oshai.kotlinlogging.KotlinLogging
import no.nav.hjelpemidler.database.TransactionContext
import no.nav.hjelpemidler.infotrygd.poller.client.InfotrygdClient
import java.time.LocalDate

private val log = KotlinLogging.logger {}

class VedtaksstatistikkStore {
    context(tx: TransactionContext)
    fun slettPeriode(minVedtaksdato: LocalDate, maksVedtaksdato: LocalDate): Int = tx.update(
        sql = """
            DELETE
            FROM v1_vedtaksstatistikk
            WHERE dato >= :minVedtaksdato
              AND dato <= :maksVedtaksdato
        """.trimIndent(),
        queryParameters = mapOf(
            "minVedtaksdato" to minVedtaksdato,
            "maksVedtaksdato" to maksVedtaksdato,
        ),
    ).actualRowCount

    context(tx: TransactionContext)
    fun lagre(vedtaksstatistikk: List<InfotrygdClient.Vedtaksstatistikk>): List<Int> = tx.batch(
        sql = """
            INSERT INTO v1_vedtaksstatistikk (enhet, dato, valg, undervalg, type, resultat, antall)
            VALUES (:enhet, :dato, :valg, :undervalg, :type, :resultat, :antall)
        """.trimIndent(),
        queryParameters = vedtaksstatistikk.map {
            mapOf(
                "enhet" to it.enhet,
                "dato" to it.dato,
                "valg" to it.valg,
                "undervalg" to it.undervalg,
                "type" to it.type,
                "resultat" to it.resultat,
                "antall" to it.antall,
            )
        },
    )
}

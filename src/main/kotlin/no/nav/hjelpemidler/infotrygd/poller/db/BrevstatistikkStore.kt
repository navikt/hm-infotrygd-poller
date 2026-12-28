package no.nav.hjelpemidler.infotrygd.poller.db

import io.github.oshai.kotlinlogging.KotlinLogging
import no.nav.hjelpemidler.database.TransactionContext
import java.time.LocalDate

private val log = KotlinLogging.logger {}

class BrevstatistikkStore {
    context(tx: TransactionContext)
    fun slettPeriode(enheter: Set<String>, minVedtaksdato: LocalDate, maksVedtaksdato: LocalDate) {
        enheter.forEach { enhet ->
            tx.update(
                sql = """
                    DELETE
                    FROM v1_brevstatistikk
                    WHERE enhet = :enhet
                      AND dato >= :minVedtaksdato
                      AND dato <= :maksVedtaksdato
                """.trimIndent(),
                queryParameters = mapOf(
                    "enhet" to enhet,
                    "minVedtaksdato" to minVedtaksdato,
                    "maksVedtaksdato" to maksVedtaksdato,
                ),
            )
        }
    }

    context(tx: TransactionContext)
    fun lagre(
        enhet: String,
        dato: LocalDate,
        digital: Boolean,
        brevkode: String,
        valg: String,
        undervalg: String,
        type: String,
        resultat: String,
        antall: Int,
    ): Int = tx.update(
        sql = """
            INSERT INTO v1_brevstatistikk (enhet, dato, digital, brevkode, valg, undervalg, type, resultat, antall)
            VALUES (:enhet, :dato, :digital, :brevkode, :valg, :undervalg, :type, :resultat, :antall)
        """.trimIndent(),
        queryParameters = mapOf(
            "enhet" to enhet,
            "dato" to dato,
            "digital" to digital,
            "brevkode" to brevkode,
            "valg" to valg,
            "undervalg" to undervalg,
            "type" to type,
            "resultat" to resultat,
            "antall" to antall,
        ),
    ).actualRowCount
}

package no.nav.hjelpemidler.infotrygd.poller.db

import no.nav.hjelpemidler.database.TransactionContext
import no.nav.hjelpemidler.infotrygd.poller.client.InfotrygdClient
import java.time.LocalDate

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
    fun lagre(brevstatistikk: InfotrygdClient.Brevstatistikk): Int = tx.update(
        sql = """
            INSERT INTO v1_brevstatistikk (enhet, dato, digital, brevkode, valg, undervalg, type, resultat, antall)
            VALUES (:enhet, :dato, :digital, :brevkode, :valg, :undervalg, :type, :resultat, :antall)
        """.trimIndent(),
        queryParameters = brevstatistikk.toQueryParameters(),
    ).actualRowCount
}

package no.nav.hjelpemidler.infotrygd.poller

import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.server.request.receive
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import no.nav.hjelpemidler.database.Transaction
import no.nav.hjelpemidler.infotrygd.poller.client.InfotrygdClient
import no.nav.hjelpemidler.infotrygd.poller.client.SøknadsbehandlingClient
import no.nav.hjelpemidler.infotrygd.poller.db.BrevstatistikkStore
import no.nav.hjelpemidler.infotrygd.poller.db.VedtaksstatistikkStore
import java.time.LocalDate

private val log = KotlinLogging.logger {}

fun Route.internal(
    transaction: Transaction,
    brevstatistikkStore: BrevstatistikkStore,
    vedtaksstatistikkStore: VedtaksstatistikkStore,
    infotrygdClient: InfotrygdClient,
    søknadsbehandlingClient: SøknadsbehandlingClient,
) {
    post("/internal/brevstatistikk") {
        data class RequestBody(
            val enheter: Set<String>,
            val minVedtaksdato: LocalDate,
            val maksVedtaksdato: LocalDate,
        )

        val requestBody = call.receive<RequestBody>()

        log.info { "brevstatistikk (1/3): Henter infotrygd pker for digitale vedtak fra soknadsbehandling-db" }
        val pker = søknadsbehandlingClient.hentInfotrygdPker(
            requestBody.minVedtaksdato.minusDays(5),
            requestBody.maksVedtaksdato.plusDays(5),
        )

        // Oppdater brevstatistikk
        log.info { "brevstatistikk (2/3): Henter brevstatistikk (manuelt): enhet=${requestBody.enheter}, minVedtaksdato=${requestBody.minVedtaksdato}, maksVedtaksdato=${requestBody.maksVedtaksdato}, antallPkerForDigitaleVedtak=${pker.count()}" }
        val brevstatistikk = infotrygdClient.hentBrevstatistikk(
            requestBody.enheter,
            requestBody.minVedtaksdato,
            requestBody.maksVedtaksdato,
            pker,
        )

        val eldste = brevstatistikk.fold(LocalDate.EPOCH) { eldste, row ->
            if (eldste == LocalDate.EPOCH) return@fold row.dato
            if (row.dato.isBefore(eldste)) {
                row.dato
            } else {
                eldste
            }
        }
        log.info {
            "brevstatistikk (3/3): Fant ${brevstatistikk.count()} rader med brevstatistikk (eldste=$eldste, enheterMedStatistikk=${
                brevstatistikk.distinctBy { it.enhet }.map { it.enhet }
            })"
        }
        transaction {
            brevstatistikkStore.slettPeriode(
                requestBody.enheter,
                requestBody.minVedtaksdato,
                requestBody.maksVedtaksdato,
            )
            brevstatistikk.forEach { row ->
                brevstatistikkStore.lagre(
                    row.enhet,
                    row.dato,
                    row.digital,
                    row.brevkode,
                    row.valg,
                    row.undervalg,
                    row.type,
                    row.resultat,
                    row.antall,
                )
            }
        }

        call.respondText("OK")
    }

    post("/internal/vedtaksstatistikk") {
        data class RequestBody(
            val minVedtaksdato: LocalDate,
            val maksVedtaksdato: LocalDate,
        )

        val requestBody = call.receive<RequestBody>()

        // Oppdater brevstatistikk
        log.info { "vedtaksstatistikk (1/2): Henter vedtaksstatistikk (manuelt): minVedtaksdato=${requestBody.minVedtaksdato}, maksVedtaksdato=${requestBody.maksVedtaksdato}" }
        val vedtaksstatistikk = infotrygdClient.hentVedtaksstatistikk(
            requestBody.minVedtaksdato,
            requestBody.maksVedtaksdato,
        )

        val eldste = vedtaksstatistikk.fold(LocalDate.EPOCH) { eldste, row ->
            if (eldste == LocalDate.EPOCH) return@fold row.dato
            if (row.dato.isBefore(eldste)) {
                row.dato
            } else {
                eldste
            }
        }
        log.info {
            "vedtaksstatistikk (2/2): Fant ${vedtaksstatistikk.count()} rader med vedtaksstatistikk (eldste=$eldste, enheterMedStatistikk=${
                vedtaksstatistikk.distinctBy { it.enhet }.map { it.enhet }
            })"
        }
        transaction {
            vedtaksstatistikkStore.slettPeriode(requestBody.minVedtaksdato, requestBody.maksVedtaksdato)
            vedtaksstatistikkStore.lagre(vedtaksstatistikk)
        }
        call.respondText("OK")
    }
}

package no.nav.hjelpemidler.infotrygd.poller.metrics

import com.github.navikt.tbd_libs.rapids_and_rivers_api.MessageContext
import io.github.oshai.kotlinlogging.KotlinLogging
import io.micrometer.core.instrument.Counter
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import no.nav.hjelpemidler.kafka.BigQueryHendelse
import no.nav.hjelpemidler.rapids_and_rivers.publish
import java.time.LocalDateTime

private val log = KotlinLogging.logger {}

class Metrics(
    meterRegistry: PrometheusMeterRegistry,
    private val messageContext: MessageContext,
) {
    private val meldingTilRapidSuccessCounter: Counter = Counter.builder("melding.til.rapid")
        .description("Antall meldinger forsøkt sendt til Rapid")
        .tag("status", "success")
        .register(meterRegistry)

    private val meldingTilRapidErrorCounter: Counter = Counter.builder("melding.til.rapid")
        .description("Antall meldinger forsøkt sendt til Rapid")
        .tag("status", "error")
        .register(meterRegistry)

    fun meldingTilRapidSuccess() = meldingTilRapidSuccessCounter.increment()
    fun meldingTilRapidError() = meldingTilRapidErrorCounter.increment()

    fun registrerVedtaksresultat(resultat: String) {
        publish(navn = "$POLLER.result.type", data = mapOf("resultat_type" to resultat))
    }

    fun timeElapsedInPollingList(days: Long) {
        publish(navn = "$POLLER.poll.time.elapsed.in.list", data = mapOf("days_elapsed" to days))
    }

    private fun publish(navn: String, data: Map<String, Any>) {
        try {
            log.debug { "BigQueryHendelse-publish, navn: $navn, data: $data" }
            messageContext.publish(
                BigQueryHendelse(
                    schemaId = "hendelse_v2",
                    payload = mapOf(
                        "navn" to navn,
                        "data" to data,
                        "kilde" to "hm-infotrygd-poller",
                        "opprettet" to LocalDateTime.now(),
                    ),
                ),
            )
        } catch (e: Exception) {
            log.warn(e) { "registerPoint feilet" }
        }
    }

    companion object {
        private const val POLLER = "hm-infotrygd-poller"
    }
}

package no.nav.hjelpemidler.infotrygd.poller.task

import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.github.kagkarlsson.scheduler.task.schedule.FixedDelay
import com.github.navikt.tbd_libs.rapids_and_rivers_api.MessageContext
import com.github.navikt.tbd_libs.rapids_and_rivers_api.OutgoingMessage
import io.github.oshai.kotlinlogging.KotlinLogging
import no.nav.hjelpemidler.collections.mapToSet
import no.nav.hjelpemidler.configuration.Environment
import no.nav.hjelpemidler.database.Transaction
import no.nav.hjelpemidler.infotrygd.poller.client.InfotrygdClient
import no.nav.hjelpemidler.infotrygd.poller.db.PollListStore
import no.nav.hjelpemidler.infotrygd.poller.metrics.Metrics
import no.nav.hjelpemidler.infotrygd.poller.scheduler.coExecute
import no.nav.hjelpemidler.kafka.KafkaMessage
import no.nav.hjelpemidler.serialization.jackson.jsonMapper
import no.nav.hjelpemidler.time.ZONE_ID_EUROPE_OSLO
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

private val log = KotlinLogging.logger {}

const val BATCH_SIZE = 100

fun pollingTask(
    transaction: Transaction,
    pollListStore: PollListStore,
    infotrygdClient: InfotrygdClient,
    messageContext: MessageContext,
    metrics: Metrics,
): RecurringTask<Void> = Tasks
    .recurring("PollingTask", FixedDelay.ofSeconds(10))
    .onFailure(
        FailureHandler.maxRetries<Void>(5)
            .withBackoff(1.minutes.toJavaDuration(), 2.0)
            .then(FailureHandler.OnFailureRetryLater(30.minutes.toJavaDuration())),
    )
    .coExecute { _, _ ->
        // Henter neste batch vi skal hente vedtaksresultater for
        val batch = transaction { pollListStore.getPollingBatch(BATCH_SIZE) }
        if (batch.isEmpty()) {
            log.debug { "Tom batch" }
            return@coExecute
        }

        log.info { "Starter behandling av batch (size: ${batch.size})" }
        if (!Environment.current.isProd) log.debug { "Batch: $batch" }

        val requests = batch.map {
            InfotrygdClient.Request(
                id = it.søknadId,
                fnr = it.fnrBruker,
                trygdekontorNr = it.trygdekontorNr,
                saksblokk = it.saksblokk,
                saksnr = it.saksnr,
            )
        }

        // Hvis hm-infotrygd-proxy ikke svarer, så vil jobbens feilhåndtering prøve igjen senere
        val results = infotrygdClient.batchQueryVedtakResultat(requests)
            .map {
                // Bruk et fiktivt vedtaksresultat i dev, siden Infotrygd-databasen er statisk
                if (Environment.current.isDev) {
                    it.toDevResponse()
                } else {
                    it
                }
            }

        if (!Environment.current.isProd) log.debug { "Vedtaksresultater fra Infotrygd: $results" }

        // Vi har nå sjekket hele batchen, og oppdaterer nå tidspunktet for
        // siste polling og antall pollinger for hver søknad i batchen
        transaction { pollListStore.postPollingUpdate(batch) }

        val now = LocalDateTime.now(ZONE_ID_EUROPE_OSLO)
        val messages = results.mapNotNull { it.toVedtaksresultatMessage(now) }

        if (messages.isNotEmpty()) {
            val (sent, failed) = messageContext.publish(messages.map { it.asOutgoingMessage() })

            // index viser til meldingens plass i listen vi publiserte
            val sentMessages = sent.map { messages[it.index] }
            val failedMessages = failed.map { messages[it.index] }

            if (sentMessages.isNotEmpty()) {
                val søknadIder = sentMessages.mapToSet { it.søknadId }
                transaction { pollListStore.removeAll(søknadIder) }
                log.info { "Vedtaksresultater publisert, søknadIder: $søknadIder" }
            }

            val createdBySøknadId = batch.associate { it.søknadId to it.created }
            sentMessages.forEach { message ->
                metrics.meldingTilRapidSuccess()
                metrics.registrerVedtaksresultat(message.vedtaksresultat)
                createdBySøknadId[message.søknadId]?.let { created ->
                    metrics.timeElapsedInPollingList(Duration.between(created, now).toDays())
                }
            }

            // Meldinger som feilet blir liggende i listen, og forsøkes på nytt ved en senere polling
            if (failedMessages.isNotEmpty()) {
                failedMessages.forEach { _ -> metrics.meldingTilRapidError() }
                log.error(failed.first().error) {
                    "Kunne ikke publisere vedtaksresultater, søknadIder: ${failedMessages.map { it.søknadId }}"
                }
            }
        }

        val avgQueryTime = results
            .filter { it.error == null }
            .map { it.queryTimeElapsedMs }
            .takeIf { it.isNotEmpty() }
            ?.average()
        log.info {
            "Batch ferdig behandlet (vedtaksresultater funnet / batch-størrelse): ${messages.size}/${batch.size}, avgQueryTime: ${avgQueryTime}ms"
        }

        val oldest = transaction { pollListStore.findOldestInPollList() }
        log.info { "Eldste i polling: $oldest" }
    }

/**
 * Returnerer meldingen som skal publiseres, eller `null` hvis vedtaksresultatet ikke er tilgjengelig.
 */
internal fun InfotrygdClient.Response.toVedtaksresultatMessage(now: LocalDateTime): VedtaksresultatMessage? {
    val søknadId = request.id
    if (error != null) {
        log.warn { "Vedtaksresultatet inneholder feil, søknadId: $søknadId, feil: $error" }
        return null
    }

    val vedtaksresultat = vedtaksresultat
    if (vedtaksresultat.isNullOrEmpty()) return null // Vedtaksresultatet er ikke kjent ennå

    val vedtaksdato = vedtaksdato
    if (vedtaksdato == null) {
        log.warn { "Vedtaksresultat uten vedtaksdato, søknadId: $søknadId" }
        return null
    }

    // Utsett publisering av vedtaksresultatet til 06:00 neste dag, slik at saksbehandlere har mulighet til å endre det
    val waitUntil = vedtaksdato.plusDays(1).atTime(6, 0)
    if (now.isBefore(waitUntil)) {
        log.debug { "Vedtaksresultatet er kjent, men vi venter til $waitUntil før vi publiserer, søknadId: $søknadId" }
        return null
    }

    return VedtaksresultatMessage(
        søknadId = søknadId,
        vedtaksresultat = vedtaksresultat,
        vedtaksdato = vedtaksdato,
        fnrBruker = request.fnr,
        trygdekontorNr = request.trygdekontorNr,
        søknadstype = søknadstype ?: "",
    )
}

/**
 * Setter vedtaksdato tilbake i tid slik at det blir publisert melding for dette resultatet.
 */
private fun InfotrygdClient.Response.toDevResponse(): InfotrygdClient.Response = copy(
    error = null,
    vedtaksresultat = "IM",
    vedtaksdato = LocalDate.now(ZONE_ID_EUROPE_OSLO).minusDays(2),
)

data class VedtaksresultatMessage(
    val søknadId: UUID,
    val vedtaksresultat: String,
    val vedtaksdato: LocalDate,
    val fnrBruker: String,
    val trygdekontorNr: String,
    val søknadstype: String,
    override val eventId: UUID = UUID.randomUUID(),
    override val opprettet: Instant = Instant.now(),
) : KafkaMessage {
    override val eventName: String = "hm-VedtaksResultatFraInfotrygd"

    @Deprecated("Bruk vedtaksresultat")
    val vedtaksResultat by this::vedtaksresultat

    @Deprecated("Bruk vedtaksdato")
    val vedtaksDato by this::vedtaksdato

    @Deprecated("Bruk søknadId")
    val søknadID by this::søknadId

    @Deprecated("Bruk søknadstype")
    val soknadsType by this::søknadstype

    fun asOutgoingMessage(): OutgoingMessage = OutgoingMessage(
        body = jsonMapper.writeValueAsString(this),
        key = søknadId.toString(),
    )
}

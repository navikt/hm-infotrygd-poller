package no.nav.hjelpemidler.infotrygd.poller

import com.fasterxml.jackson.annotation.JsonFormat
import com.fasterxml.jackson.annotation.JsonProperty
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.engine.cio.CIO
import io.ktor.http.ContentType
import io.ktor.serialization.jackson3.JacksonConverter
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import no.nav.helse.rapids_rivers.RapidApplication
import no.nav.hjelpemidler.configuration.Environment
import no.nav.hjelpemidler.http.openid.TexasClient
import no.nav.hjelpemidler.infotrygd.poller.client.InfotrygdClient
import no.nav.hjelpemidler.infotrygd.poller.client.SøknadsbehandlingClient
import no.nav.hjelpemidler.infotrygd.poller.db.BrevstatistikkStore
import no.nav.hjelpemidler.infotrygd.poller.db.Database
import no.nav.hjelpemidler.infotrygd.poller.db.PollListStore
import no.nav.hjelpemidler.infotrygd.poller.db.VedtaksstatistikkStore
import no.nav.hjelpemidler.infotrygd.poller.metrics.Metrics
import no.nav.hjelpemidler.infotrygd.poller.rivers.InfotrygdAddToPollVedtakListRiver
import no.nav.hjelpemidler.infotrygd.poller.rivers.LogRiver
import no.nav.hjelpemidler.kafka.KafkaMessage
import no.nav.hjelpemidler.rapids_and_rivers.publish
import no.nav.hjelpemidler.serialization.jackson.jsonMapper
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val log = KotlinLogging.logger {}

fun main() {
    val database = Database()
    database.migrate()

    val brevstatistikkStore = BrevstatistikkStore()
    val pollListStore = PollListStore()
    val vedtaksstatistikkStore = VedtaksstatistikkStore()

    val engine = CIO.create()
    val texas = TexasClient(engine)
    val infotrygdClient = InfotrygdClient(engine, texas)
    val søknadsbehandlingClient = SøknadsbehandlingClient(engine, texas)

    // Define our rapid and rivers app
    val rapidApp = RapidApplication.create(
        System.getenv(),
        builder = {
            withKtorModule {
                install(ContentNegotiation) {
                    register(ContentType.Application.Json, JacksonConverter(jsonMapper, streamBody = true))
                }
                routing {
                    internal(
                        transaction = database,
                        brevstatistikkStore = brevstatistikkStore,
                        vedtaksstatistikkStore = vedtaksstatistikkStore,
                        infotrygdClient = infotrygdClient,
                        søknadsbehandlingClient = søknadsbehandlingClient,
                    )
                }
            }
        },
    ).apply {
        if (!Environment.current.isProd) LogRiver(this)
        InfotrygdAddToPollVedtakListRiver(rapidsConnection = this, transaction = database, store = pollListStore)
    }

    val metrics = Metrics(rapidApp)

    // Run background daemon for polling Infotrygd
    thread(isDaemon = true) {
        log.info { "Poller daemon starting" }

        while (true) {
            // Check every 10s
            Thread.sleep(10.seconds.inWholeMilliseconds)

            // Catch any and all database errors
            try {
                // Get the next batch to check for results:
                val list = runBlocking { database { pollListStore.getPollingBatch(100) } }
                if (list.isEmpty()) continue

                log.info { "Batch processing starting (size: ${list.size})" }
                if (!Environment.current.isProd) log.debug { "Batch: $list" }

                val innerList: MutableList<InfotrygdClient.Request> = mutableListOf()
                for (poll in list) {
                    innerList.add(
                        InfotrygdClient.Request(
                            poll.søknadId.toString(),
                            poll.fnrBruker,
                            poll.trygdekontorNr,
                            poll.saksblokk,
                            poll.saksnr,
                        ),
                    )
                }

                var results: List<InfotrygdClient.Response>?

                // Catch any Infotrygd related errors specially here since we expect lots of downtime
                try {
                    results = runBlocking { infotrygdClient.batchQueryVedtakResultat(innerList) }
                } catch (e: Exception) {
                    log.warn(e) {
                        """
                            Problem polling Infotrygd, some downtime is expected though (up to 24hrs now and then) 
                            so we only warn here
                        """.trimIndent()
                    }

                    log.warn(e) { "Sleeping for 1 minute due to error, before continuing" }
                    Thread.sleep(1.minutes.inWholeMilliseconds)
                    continue
                }

                if (!Environment.current.isProd) {
                    log.debug { "Infotrygd results:" }
                    for (result in results) log.debug { "result: $result" }
                }

                // We have successfully batch checked for decisions on Vedtaker, now updating
                // last polled timestamp and number of pulls for each of the items in the list
                runBlocking { database { pollListStore.postPollingUpdate(list) } }

                // Check for decisions found:
                var decisionsMade = 0
                var avgQueryTimeElapsedCounter = 0.0
                var avgQueryTimeElapsedTotal = 0.0

                for (result in results) {
                    if (Environment.current.isDev) {
                        val mockVedtaksresultat = "IM"

                        // NOTE: Mocking out answer due to dev having a static database
                        avgQueryTimeElapsedCounter += result.queryTimeElapsedMs
                        avgQueryTimeElapsedTotal += 1.0

                        decisionsMade++
                        try {
                            rapidApp.publish(
                                VedtakResultat(
                                    "hm-VedtaksResultatFraInfotrygd",
                                    UUID.fromString(result.req.id),
                                    mockVedtaksresultat,
                                    LocalDate.now(),
                                    result.req.fnr,
                                    result.req.tknr,
                                    result.soknadsType ?: "",
                                ),
                            )
                            metrics.meldingTilRapidSuksess()
                        } catch (e: Exception) {
                            log.error(e) { "Sending hm-VedtaksResultatFraInfotrygd to rapid failed" }
                            metrics.meldingTilRapidFeilet()
                            throw e
                        }

                        // Metrics on the different possible result types
                        metrics.vedtakResultatType(mockVedtaksresultat)

                        log.debug { "Removing from store: $result" }
                        runBlocking { database { pollListStore.remove(UUID.fromString(result.req.id)) } }

                        log.info { "Vedtak decision found for søknadId: ${result.req.id}, queryTimeElapsed: ${result.queryTimeElapsedMs}ms" }

                        continue
                    }

                    if (result.error != null) {
                        log.warn { "Decision polling failed with error: ${result.error}" }
                        continue
                    }

                    avgQueryTimeElapsedCounter += result.queryTimeElapsedMs
                    avgQueryTimeElapsedTotal += 1.0

                    if (result.vedtaksResult == "") { // No decision made yet
                        continue
                    }

                    log.debug { "Søknadstype: ${result.soknadsType}" }

                    // Make the result available to the rest of the infrastructure some time after 06:00 the following
                    // day after the decision is made. This allows caseworkers to fix mistakes within the same day.
                    val waitUntil = result.vedtaksDate!!.plusDays(1).atTime(6, 0, 0)
                    if (LocalDateTime.now().isBefore(waitUntil)) {
                        log.debug {
                            """
                                Decision has been made but we will wait until after 06:00 the next day before 
                                passing it on to the rapid, requestId: ${result.req.id}, 
                                vedtaksdato: ${result.vedtaksDate}, waitUntil: $waitUntil, now: ${LocalDateTime.now()}
                            """.trimIndent()
                        }
                        continue
                    }

                    // Decision made, lets send it out on the rapid and then delete it from the polling list.
                    decisionsMade++
                    try {
                        rapidApp.publish(
                            VedtakResultat(
                                "hm-VedtaksResultatFraInfotrygd",
                                UUID.fromString(result.req.id),
                                result.vedtaksResult!!,
                                result.vedtaksDate,
                                result.req.fnr,
                                result.req.tknr,
                                result.soknadsType ?: "",
                            ),
                        )
                        log.info { "Sent vedtaksresultat to rapid with søknadstype: ${result.soknadsType}" }
                        metrics.meldingTilRapidSuksess()
                    } catch (e: Exception) {
                        log.error(e) { "Sending hm-VedtaksResultatFraInfotrygd to rapid failed" }
                        metrics.meldingTilRapidFeilet()
                        throw e
                    }

                    // Find original item in list that matches this result and report the elapsed time in the polling
                    // list before the decision was made (note: number in calendar days)
                    var created: LocalDateTime? = null
                    for (item in list) {
                        if (item.søknadId.toString() == result.req.id) {
                            created = item.created
                            break
                        }
                    }
                    if (created != null) {
                        val elapsed = Duration.between(created, LocalDateTime.now())
                        metrics.timeElapsedInPollingList(elapsed.toDays())
                    }

                    // Metrics on the different possible result types
                    metrics.vedtakResultatType(result.vedtaksResult)

                    runBlocking { database { pollListStore.remove(UUID.fromString(result.req.id)) } }
                    log.info { "Vedtak decision found for søknadId: ${result.req.id}, queryTimeElapsed: ${result.queryTimeElapsedMs}ms" }
                }

                val avgQueryTime = avgQueryTimeElapsedCounter / avgQueryTimeElapsedTotal
                log.info {
                    """
                        Processed batch successfully (decisions made / total batch size): $decisionsMade/${list.size}. 
                        Avg. time elapsed: $avgQueryTime
                    """.trimIndent()
                }

                val oldest = runBlocking { database { pollListStore.getOldestInPollList() } }
                if (oldest != null) {
                    log.info { "Oldest in polling: $oldest" }
                } else {
                    log.info { "getOldestInPollList returned null" }
                }
            } catch (e: Exception) {
                log.error(e) { "Encountered an exception while processing Infotrygd polls" }

                // log.error("error: sleeping for 10min due to error, before continuing")
                // Thread.sleep(10.minutes.inWholeMilliseconds)

                Thread.sleep(1.seconds.inWholeMilliseconds)
                continue
            }
        }
    }

    // Run background daemon for polling Infotrygd
    thread(isDaemon = true) {
        log.info { "Brevstatistikk/vedtaksstatistikk daemon starting" }

        val nesteSkanning = {
            LocalDateTime.now().let {
                if (it.hour >= 3) it.plusDays(1) else it
            }.withHour(3).withMinute(0).withSecond(0)
        }

        while (true) {
            // Vent til neste skanning
            val neste = nesteSkanning()
            log.info { "Venter til neste skanning: $neste" }
            Thread.sleep(LocalDateTime.now().until(neste, ChronoUnit.MILLIS))

            // Oppdater brevstatistikk fra de siste syv dagene (i tilfelle noe endrer seg underveis)
            log.info { "Oppdaterer brevstatistikk" }
            runCatching {
                val enheter = setOf("4702", "4703", "4707")
                val minVedtaksdato = LocalDate.now().minusDays(8)
                val maksVedtaksdato = LocalDate.now().minusDays(1)

                log.info { "brevstatistikk (1/3): Henter infotrygd pker for digitale vedtak fra soknadsbehandling-db" }
                val pker = runBlocking {
                    søknadsbehandlingClient.hentInfotrygdPker(
                        minVedtaksdato.minusDays(5),
                        maksVedtaksdato.plusDays(5),
                    )
                }

                log.info { "brevstatistikk (2/3): Henter brevstatistikk: enhet=$enheter, minVedtaksdato=$minVedtaksdato, maksVedtaksdato=$maksVedtaksdato, antallPkerForDigitaleVedtak=${pker.count()}" }
                val brevstatistikk = runBlocking {
                    infotrygdClient.hentBrevstatistikk(enheter, minVedtaksdato, maksVedtaksdato, pker)
                }
                val eldste = brevstatistikk.fold(LocalDate.EPOCH) { eldste, row ->
                    if (eldste == LocalDate.EPOCH) return@fold row.dato
                    if (row.dato.isBefore(eldste)) {
                        row.dato
                    } else {
                        eldste
                    }
                }
                log.info { "brevstatistikk (3/3): Fant ${brevstatistikk.count()} rader med brevstatistikk (eldste=$eldste)" }

                runBlocking {
                    database {
                        brevstatistikkStore.slettPeriode(enheter, minVedtaksdato, maksVedtaksdato)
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
                }
            }.getOrElse { e ->
                log.error(e) { "Feil ved oppdatering av brevstatistikk, prøver igjen i morgen!" }
            }

            // Oppdater vedtaksstatistikk fra de siste dagene
            log.info { "Oppdaterer vedtaksstatistikk" }
            runCatching {
                val minVedtaksdato = LocalDate.now().minusDays(2)
                val maksVedtaksdato = LocalDate.now().minusDays(1)

                log.info { "vedtaksstatistikk (1/2): Henter vedtaksstatistikk: minVedtaksdato=$minVedtaksdato, maksVedtaksdato=$maksVedtaksdato" }
                val vedtaksstatistikk = runBlocking {
                    infotrygdClient.hentVedtaksstatistikk(minVedtaksdato, maksVedtaksdato)
                }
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
                runBlocking {
                    database {
                        vedtaksstatistikkStore.slettPeriode(minVedtaksdato, maksVedtaksdato)
                        vedtaksstatistikkStore.lagre(vedtaksstatistikk)
                    }
                }
            }.getOrElse { e ->
                log.error(e) { "Feil ved oppdatering av vedtaksstatistikk, prøver igjen i morgen!" }
            }
        }
    }

    // Run our rapid and rivers implementation
    log.info { "Starting Rapid & Rivers app" }
    rapidApp.start()
    log.info { "Application ending." }
}

data class VedtakResultat(
    @JsonProperty("eventName")
    override val eventName: String,
    @JsonProperty("søknadID")
    val søknadID: UUID,
    @JsonProperty("vedtaksResultat")
    val vedtaksResultat: String,
    @JsonFormat(shape = JsonFormat.Shape.STRING)
    @JsonProperty("vedtaksDato")
    val vedtaksDato: LocalDate,
    @JsonProperty("fnrBruker")
    val fnrBruker: String,
    @JsonProperty("trygdekontorNr")
    val trygdekontorNr: String,
    @JsonProperty("soknadsType")
    val soknadsType: String,
    override val eventId: UUID = UUID.randomUUID(),
    override val opprettet: Instant = Instant.now(),
) : KafkaMessage

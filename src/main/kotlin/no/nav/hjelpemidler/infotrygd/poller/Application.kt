package no.nav.hjelpemidler.infotrygd.poller

import com.github.navikt.tbd_libs.kafka.AivenConfig
import com.github.navikt.tbd_libs.kafka.ConsumerProducerFactory
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.engine.cio.CIO
import io.ktor.http.ContentType
import io.ktor.serialization.jackson3.JacksonConverter
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import no.nav.helse.rapids_rivers.RapidApplication
import no.nav.hjelpemidler.configuration.ClusterEnvironment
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
import no.nav.hjelpemidler.infotrygd.poller.task.brevstatistikkTask
import no.nav.hjelpemidler.infotrygd.poller.task.pollingTask
import no.nav.hjelpemidler.infotrygd.poller.task.vedtaksstatistikkTask
import no.nav.hjelpemidler.rapids_and_rivers.LocalConfig
import no.nav.hjelpemidler.serialization.jackson.jsonMapper
import java.time.Duration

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

    val meterRegistry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)

    val rapidApp = RapidApplication.create(
        env = no.nav.hjelpemidler.configuration.Configuration,
        consumerProducerFactory = ConsumerProducerFactory(
            if (Environment.current is ClusterEnvironment) {
                AivenConfig.default
            } else {
                LocalConfig.default
            },
        ),
        meterRegistry = meterRegistry,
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

    val metrics = Metrics(meterRegistry, messageContext = rapidApp)

    val scheduler = database.schedulerBuilder()
        .startTasks(
            brevstatistikkTask(
                transaction = database,
                brevstatistikkStore = brevstatistikkStore,
                infotrygdClient,
                søknadsbehandlingClient,
            ),
            pollingTask(
                transaction = database,
                pollListStore,
                infotrygdClient,
                messageContext = rapidApp,
                metrics,
            ),
            vedtaksstatistikkTask(
                transaction = database,
                vedtaksstatistikkStore,
                infotrygdClient,
            ),
        )
        .registerShutdownHook()
        .shutdownMaxWait(Duration.ofSeconds(10))
        .build()

    try {
        log.info { "Starter hm-infotrygd-poller" }
        if (Environment.current is ClusterEnvironment) scheduler.start()
        rapidApp.start()
    } finally {
        scheduler.stop()
        log.info { "hm-infotrygd-poller stoppet" }
    }
}

package no.nav.hjelpemidler.infotrygd.poller.task

import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.github.kagkarlsson.scheduler.task.schedule.Schedules
import io.github.oshai.kotlinlogging.KotlinLogging
import no.nav.hjelpemidler.database.Transaction
import no.nav.hjelpemidler.infotrygd.poller.client.InfotrygdClient
import no.nav.hjelpemidler.infotrygd.poller.client.eldste
import no.nav.hjelpemidler.infotrygd.poller.db.VedtaksstatistikkStore
import no.nav.hjelpemidler.infotrygd.poller.scheduler.coExecute
import no.nav.hjelpemidler.time.ZONE_ID_EUROPE_OSLO
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

private val log = KotlinLogging.logger {}

/**
 *  Oppdater vedtaksstatistikk fra de siste dagene.
 */
fun vedtaksstatistikkTask(
    transaction: Transaction,
    vedtaksstatistikkStore: VedtaksstatistikkStore,
    infotrygdClient: InfotrygdClient,
): RecurringTask<Void> = Tasks
    .recurring("VedtaksstatistikkTask", Schedules.cron("0 0 3 * * *", ZONE_ID_EUROPE_OSLO))
    .onFailure(FailureHandler.OnFailureRetryLater(10.minutes.toJavaDuration()))
    .coExecute { _, _ ->
        val now = LocalDate.now()
        val minVedtaksdato = now.minusDays(2)
        val maksVedtaksdato = now.minusDays(1)

        log.info { "vedtaksstatistikk (1/2): Henter vedtaksstatistikk, minVedtaksdato: $minVedtaksdato, maksVedtaksdato: $maksVedtaksdato" }
        val vedtaksstatistikk = infotrygdClient.hentVedtaksstatistikk(minVedtaksdato, maksVedtaksdato)
        val eldste = vedtaksstatistikk.eldste()
        log.info {
            "vedtaksstatistikk (2/2): Fant ${vedtaksstatistikk.size} rader med vedtaksstatistikk (eldste: $eldste, enheterMedStatistikk: ${
                vedtaksstatistikk.distinctBy { it.enhet }.map { it.enhet }
            })"
        }

        log.info { "Oppdaterer vedtaksstatistikk" }
        transaction {
            vedtaksstatistikkStore.slettPeriode(minVedtaksdato, maksVedtaksdato)
            vedtaksstatistikkStore.lagre(vedtaksstatistikk)
        }
    }

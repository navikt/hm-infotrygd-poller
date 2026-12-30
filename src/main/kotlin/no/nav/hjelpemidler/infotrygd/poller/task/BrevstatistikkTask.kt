package no.nav.hjelpemidler.infotrygd.poller.task

import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.RecurringTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import com.github.kagkarlsson.scheduler.task.schedule.Schedules
import io.github.oshai.kotlinlogging.KotlinLogging
import no.nav.hjelpemidler.database.Transaction
import no.nav.hjelpemidler.infotrygd.poller.client.InfotrygdClient
import no.nav.hjelpemidler.infotrygd.poller.client.SøknadsbehandlingClient
import no.nav.hjelpemidler.infotrygd.poller.client.eldste
import no.nav.hjelpemidler.infotrygd.poller.db.BrevstatistikkStore
import no.nav.hjelpemidler.infotrygd.poller.scheduler.coExecute
import no.nav.hjelpemidler.time.ZONE_ID_EUROPE_OSLO
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

private val log = KotlinLogging.logger {}

private val enheter = setOf("4702", "4703", "4707")

/**
 * Oppdater brevstatistikk fra de siste syv dagene (i tilfelle noe endrer seg underveis).
 */
fun brevstatistikkTask(
    transaction: Transaction,
    brevstatistikkStore: BrevstatistikkStore,
    infotrygdClient: InfotrygdClient,
    søknadsbehandlingClient: SøknadsbehandlingClient,
): RecurringTask<Void> = Tasks
    .recurring("BrevstatistikkTask", Schedules.cron("0 0 3 * * *", ZONE_ID_EUROPE_OSLO))
    .onFailure(FailureHandler.OnFailureRetryLater(10.minutes.toJavaDuration()))
    .coExecute { _, _ ->
        val now = LocalDate.now()
        val minVedtaksdato = now.minusDays(8)
        val maksVedtaksdato = now.minusDays(1)

        log.info { "brevstatistikk (1/3): Henter Infotrygd-PK-er for digitale vedtak fra hm-soknadsbehandling-db" }
        val pker = søknadsbehandlingClient.hentInfotrygdPker(
            fraOgMedDato = minVedtaksdato.minusDays(5),
            tilOgMedDato = maksVedtaksdato.plusDays(5),
        )

        log.info { "brevstatistikk (2/3): Henter brevstatistikk, enheter: $enheter, minVedtaksdato: $minVedtaksdato, maksVedtaksdato: $maksVedtaksdato, antallPkerForDigitaleVedtak: ${pker.size}" }
        val brevstatistikk = infotrygdClient.hentBrevstatistikk(enheter, minVedtaksdato, maksVedtaksdato, pker)
        val eldste = brevstatistikk.eldste()
        log.info { "brevstatistikk (3/3): Fant ${brevstatistikk.size} rader med brevstatistikk (eldste: $eldste)" }

        log.info { "Oppdaterer brevstatistikk" }
        transaction {
            brevstatistikkStore.slettPeriode(enheter, minVedtaksdato, maksVedtaksdato)
            brevstatistikk.forEach { brevstatistikkStore.lagre(it) }
        }
    }

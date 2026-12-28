package no.nav.hjelpemidler.infotrygd.poller.rivers

import com.github.navikt.tbd_libs.rapids_and_rivers.River
import com.github.navikt.tbd_libs.rapids_and_rivers_api.MessageContext
import com.github.navikt.tbd_libs.rapids_and_rivers_api.MessageMetadata
import com.github.navikt.tbd_libs.rapids_and_rivers_api.MessageProblems
import io.github.oshai.kotlinlogging.KotlinLogging
import no.nav.hjelpemidler.logging.teamInfo

private val log = KotlinLogging.logger {}

interface PacketListenerWithOnError : River.PacketListener {
    override fun onError(problems: MessageProblems, context: MessageContext, metadata: MessageMetadata) {
        log.info { "Validering av melding feilet, se Team Logs for detaljer" }
        log.teamInfo { "Validering av melding feilet: '${problems.toExtendedReport()}'" }
        error("Validering av melding feilet, se Team Logs for detaljer")
    }
}

package no.nav.hjelpemidler.infotrygd.poller.rivers

import com.github.navikt.tbd_libs.rapids_and_rivers.JsonMessage
import com.github.navikt.tbd_libs.rapids_and_rivers.River
import com.github.navikt.tbd_libs.rapids_and_rivers_api.MessageContext
import com.github.navikt.tbd_libs.rapids_and_rivers_api.MessageMetadata
import com.github.navikt.tbd_libs.rapids_and_rivers_api.RapidsConnection
import io.github.oshai.kotlinlogging.KotlinLogging
import io.micrometer.core.instrument.MeterRegistry
import no.nav.hjelpemidler.configuration.Environment
import no.nav.hjelpemidler.logging.teamDebug

private val log = KotlinLogging.logger {}

class LogRiver(
    rapidsConnection: RapidsConnection,
) : PacketListenerWithOnError {
    init {
        River(rapidsConnection).register(this)
    }

    override fun onPacket(packet: JsonMessage, context: MessageContext, metadata: MessageMetadata, meterRegistry: MeterRegistry) {
        if (!Environment.current.isProd) {
            val rawJson = packet.toJson()
            log.teamDebug { "Mottok pakke med Json: '$rawJson'" }
        }
    }
}

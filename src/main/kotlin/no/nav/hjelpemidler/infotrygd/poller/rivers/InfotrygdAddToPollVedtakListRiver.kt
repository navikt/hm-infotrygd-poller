package no.nav.hjelpemidler.infotrygd.poller.rivers

import com.github.navikt.tbd_libs.rapids_and_rivers.JsonMessage
import com.github.navikt.tbd_libs.rapids_and_rivers.River
import com.github.navikt.tbd_libs.rapids_and_rivers_api.MessageContext
import com.github.navikt.tbd_libs.rapids_and_rivers_api.MessageMetadata
import com.github.navikt.tbd_libs.rapids_and_rivers_api.RapidsConnection
import io.github.oshai.kotlinlogging.KotlinLogging
import io.micrometer.core.instrument.MeterRegistry
import kotlinx.coroutines.runBlocking
import no.nav.hjelpemidler.database.Transaction
import no.nav.hjelpemidler.infotrygd.poller.db.PollListStore
import no.nav.hjelpemidler.serialization.jackson.uuidValue

private val log = KotlinLogging.logger {}

class InfotrygdAddToPollVedtakListRiver(
    rapidsConnection: RapidsConnection,
    private val transaction: Transaction,
    private val store: PollListStore,
) : PacketListenerWithOnError {
    init {
        River(rapidsConnection).apply {
            this.precondition { it.requireValue("eventName", "hm-InfotrygdAddToPollVedtakList") }
            this.validate { it.requireKey("søknadId", "fnrBruker", "trygdekontorNr", "saksblokk", "saksnr") }
        }.register(this)
    }

    override fun onPacket(
        packet: JsonMessage,
        context: MessageContext,
        metadata: MessageMetadata,
        meterRegistry: MeterRegistry,
    ) {
        val søknadId = packet["søknadId"].uuidValue()
        val fnrBruker = packet["fnrBruker"].stringValue()
        val trygdekontorNr = packet["trygdekontorNr"].stringValue()
        val saksblokk = packet["saksblokk"].stringValue()
        val saksnr = packet["saksnr"].stringValue()

        runCatching {
            runBlocking {
                transaction {
                    store.add(søknadId, fnrBruker, trygdekontorNr, saksblokk, saksnr)
                }
            }
        }.onSuccess {
            if (it > 0) {
                log.info { "Lagret søknad for polling mot Infotrygd, søknadId: $søknadId" }
            } else {
                log.warn { "Kunne ikke lagre søknad for polling mot Infotrygd, den kan være lagret allerede, søknadId: $søknadId" }
            }
        }.onFailure {
            log.error(it) { "Kunne ikke lagre søknad for polling mot Infotrygd, søknadId: $søknadId" }
        }.getOrThrow()
    }
}

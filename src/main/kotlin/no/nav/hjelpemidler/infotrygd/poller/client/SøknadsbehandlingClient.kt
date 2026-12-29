package no.nav.hjelpemidler.infotrygd.poller.client

import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.accept
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import no.nav.hjelpemidler.http.correlationId
import no.nav.hjelpemidler.http.createHttpClient
import no.nav.hjelpemidler.http.openid.IdentityProvider
import no.nav.hjelpemidler.http.openid.Texas
import no.nav.hjelpemidler.http.openid.openId
import no.nav.hjelpemidler.infotrygd.poller.Configuration
import java.io.Closeable
import java.time.LocalDate

private val log = KotlinLogging.logger {}

class SøknadsbehandlingClient(
    engine: HttpClientEngine,
    texas: Texas,
) : Closeable {
    private val baseUrl = Configuration.SOKNADSBEHANDLING_BASE_URL
    private val client = createHttpClient(engine) {
        expectSuccess = true
        openId(texas, IdentityProvider.ENTRA_ID, Configuration.SOKNADSBEHANDLING_TARGET)
        defaultRequest {
            accept(ContentType.Application.Json)
            correlationId()
        }
        install(HttpRequestRetry) {
            retryOnServerErrors(maxRetries = 5)
            exponentialDelay()
        }
    }

    suspend fun hentInfotrygdPker(fraOgMedDato: LocalDate, tilOgMedDato: LocalDate): List<InfotrygdPrimaryKey> = try {
        client
            .post("$baseUrl/api/infotrygd/digitale-vedtak-nokler") {
                contentType(ContentType.Application.Json)
                setBody(
                    mapOf(
                        "fraOgMedDato" to fraOgMedDato,
                        "tilOgMedDato" to tilOgMedDato,
                    ),
                )
            }
            .body()
    } catch (e: Exception) {
        log.error(e) { "hentInfotrygdPker feilet" }
        throw e
    }

    override fun close() {
        client.close()
    }

    data class InfotrygdPrimaryKey(
        val fnr: String,
        val trygdekontornummer: String,
        val saksblokk: String,
        val saksnummer: String,
    )
}

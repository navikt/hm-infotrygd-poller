package no.nav.hjelpemidler.infotrygd.poller.client

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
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
import no.nav.hjelpemidler.configuration.Environment
import no.nav.hjelpemidler.core.QueryParametersProvider
import no.nav.hjelpemidler.http.correlationId
import no.nav.hjelpemidler.http.createHttpClient
import no.nav.hjelpemidler.http.openid.IdentityProvider
import no.nav.hjelpemidler.http.openid.Texas
import no.nav.hjelpemidler.http.openid.openId
import no.nav.hjelpemidler.infotrygd.poller.Configuration
import no.nav.hjelpemidler.infotrygd.poller.db.Poll
import java.io.Closeable
import java.time.LocalDate
import java.util.UUID

private val log = KotlinLogging.logger {}

class InfotrygdClient(
    engine: HttpClientEngine,
    texas: Texas,
) : Closeable {
    private val baseUrl = Configuration.INFOTRYGD_PROXY_BASE_URL
    private val client = createHttpClient(engine) {
        expectSuccess = true
        openId(texas, IdentityProvider.ENTRA_ID, Configuration.INFOTRYGD_PROXY_TARGET)
        defaultRequest {
            accept(ContentType.Application.Json)
            correlationId()
        }
        install(HttpRequestRetry) {
            retryOnServerErrors(maxRetries = 5)
            exponentialDelay()
        }
    }

    suspend fun batchQueryVedtakResultat(requests: List<Request>): List<Response> {
        if (!Environment.current.isProd) {
            log.debug { "batchQueryVedtakResultat, requests: '$requests'" }
        }

        return try {
            client
                .post("$baseUrl/vedtak-resultat") {
                    contentType(ContentType.Application.Json)
                    setBody(requests)
                }
                .body()
        } catch (e: Exception) {
            log.warn(e) { "batchQueryVedtakResultat feilet" }
            throw e
        }
    }

    suspend fun hentBrevstatistikk(
        enheter: Set<String>,
        minVedtaksdato: LocalDate,
        maksVedtaksdato: LocalDate,
        pker: List<SøknadsbehandlingClient.InfotrygdPrimaryKey>,
    ): List<Brevstatistikk> = try {
        client
            .post("$baseUrl/hent-brevstatistikk2") {
                contentType(ContentType.Application.Json)
                setBody(
                    mapOf(
                        "enheter" to enheter,
                        "minVedtaksdato" to minVedtaksdato,
                        "maksVedtaksdato" to maksVedtaksdato,
                        "pker" to pker,
                    ),
                )
            }
            .body()
    } catch (e: Exception) {
        log.warn(e) { "hentBrevstatistikk feilet" }
        throw e
    }

    suspend fun hentVedtaksstatistikk(minVedtaksdato: LocalDate, maksVedtaksdato: LocalDate): List<Vedtaksstatistikk> = try {
        client
            .post("$baseUrl/hent-vedtaksstatistikk") {
                contentType(ContentType.Application.Json)
                setBody(
                    mapOf(
                        "minVedtaksdato" to minVedtaksdato,
                        "maksVedtaksdato" to maksVedtaksdato,
                    ),
                )
            }
            .body()
    } catch (e: Exception) {
        log.warn(e) { "hentVedtaksstatistikk feilet" }
        throw e
    }

    override fun close() {
        client.close()
    }

    data class Request(
        @JsonProperty("id")
        val id: UUID,
        @JsonProperty("fnr")
        val fnr: String,
        @JsonProperty("tknr")
        val trygdekontorNr: String,
        @JsonProperty("saksblokk")
        val saksblokk: String,
        @JsonProperty("saksnr")
        val saksnr: String,
    ) {
        constructor(poll: Poll) : this(poll.søknadId, poll.fnrBruker, poll.trygdekontorNr, poll.saksblokk, poll.saksnr)
    }

    data class Response(
        @JsonProperty("req")
        val request: Request,
        @JsonProperty("vedtaksResult")
        val vedtaksresultat: String? = null,
        @JsonProperty("vedtaksDate")
        val vedtaksdato: LocalDate? = null,
        @JsonProperty("soknadsType")
        val søknadstype: String? = null,
        @JsonProperty("error")
        val error: String? = null,
        @JsonProperty("queryTimeElapsedMs")
        val queryTimeElapsedMs: Double = 0.0,
    ) {
        val søknadId: UUID @JsonIgnore get() = request.id
    }

    sealed interface Statistikk : QueryParametersProvider {
        val enhet: String
        val dato: LocalDate
        val valg: String
        val undervalg: String
        val type: String
        val resultat: String
        val antall: Int
    }

    data class Brevstatistikk(
        override val enhet: String,
        override val dato: LocalDate,
        override val valg: String,
        override val undervalg: String,
        override val type: String,
        override val resultat: String,
        override val antall: Int,
        val brevkode: String,
        val digital: Boolean,
    ) : Statistikk {
        override fun toQueryParameters(): Map<String, Any?> = mapOf(
            "enhet" to enhet,
            "dato" to dato,
            "digital" to digital,
            "brevkode" to brevkode,
            "valg" to valg,
            "undervalg" to undervalg,
            "type" to type,
            "resultat" to resultat,
            "antall" to antall,
        )
    }

    data class Vedtaksstatistikk(
        override val enhet: String,
        override val dato: LocalDate,
        override val valg: String,
        override val undervalg: String,
        override val type: String,
        override val resultat: String,
        override val antall: Int,
    ) : Statistikk {
        override fun toQueryParameters(): Map<String, Any?> = mapOf(
            "enhet" to enhet,
            "dato" to dato,
            "valg" to valg,
            "undervalg" to undervalg,
            "type" to type,
            "resultat" to resultat,
            "antall" to antall,
        )
    }
}

fun <T : InfotrygdClient.Statistikk> Iterable<T>.eldste(): LocalDate? = minOfOrNull { it.dato } ?: LocalDate.EPOCH

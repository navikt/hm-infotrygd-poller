package no.nav.hjelpemidler.infotrygd.poller.client

import com.fasterxml.jackson.annotation.JsonFormat
import com.fasterxml.jackson.annotation.JsonProperty
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.accept
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import no.nav.hjelpemidler.configuration.Environment
import no.nav.hjelpemidler.http.correlationId
import no.nav.hjelpemidler.http.createHttpClient
import no.nav.hjelpemidler.http.openid.IdentityProvider
import no.nav.hjelpemidler.http.openid.Texas
import no.nav.hjelpemidler.http.openid.openId
import no.nav.hjelpemidler.infotrygd.poller.Configuration
import java.time.LocalDate

private val log = KotlinLogging.logger {}

class InfotrygdClient(
    engine: HttpClientEngine,
    texas: Texas,
) {
    private val baseUrl = Configuration.INFOTRYGD_PROXY_BASE_URL
    private val client = createHttpClient(engine) {
        expectSuccess = true
        openId(texas, IdentityProvider.ENTRA_ID, Configuration.INFOTRYGD_PROXY_TARGET)
        defaultRequest {
            accept(ContentType.Application.Json)
            correlationId()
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
            log.error(e) { "batchQueryVedtakResultat feilet" }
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
        log.error(e) { "hentBrevstatistikk feilet" }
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
        log.error(e) { "hentVedtaksstatistikk feilet" }
        throw e
    }

    data class Request(
        @JsonProperty("id")
        val id: String,
        @JsonProperty("fnr")
        val fnr: String,
        @JsonProperty("tknr")
        val tknr: String,
        @JsonProperty("saksblokk")
        val saksblokk: String,
        @JsonProperty("saksnr")
        val saksnr: String,
    )

    data class Response(
        @JsonProperty("req")
        val req: Request,
        @JsonProperty("vedtaksResult")
        val vedtaksResult: String? = null,
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        @JsonProperty("vedtaksDate")
        val vedtaksDate: LocalDate? = null,
        @JsonProperty("soknadsType")
        val soknadsType: String? = null,
        @JsonProperty("error")
        val error: String? = null,
        @JsonProperty("queryTimeElapsedMs")
        val queryTimeElapsedMs: Double,
    )

    data class Brevstatistikk(
        val enhet: String,
        val dato: LocalDate,
        val digital: Boolean,
        val brevkode: String,
        val valg: String,
        val undervalg: String,
        val type: String,
        val resultat: String,
        val antall: Int,
    )

    data class Vedtaksstatistikk(
        val enhet: String,
        val dato: LocalDate,
        val valg: String,
        val undervalg: String,
        val type: String,
        val resultat: String,
        val antall: Int,
    )
}

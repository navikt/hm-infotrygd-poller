package no.nav.hjelpemidler.infotrygd.poller.client

import io.github.oshai.kotlinlogging.KotlinLogging
import no.nav.hjelpemidler.infotrygd.poller.task.VedtaksresultatMessage
import no.nav.hjelpemidler.serialization.jackson.jsonMapper
import no.nav.hjelpemidler.text.toUUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.readValue
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

private val log = KotlinLogging.logger {}

class InfotrygdClientTest {
    @Test
    fun `Parse vedtaksdato to LocalDate`() {
        val result: InfotrygdClient.Response = jsonMapper.readValue(
            """
            {
                "req": {
                    "id": "c8a92a89-dedd-42b2-a977-1447bcc2a121",
                    "fnr": "12345678910",
                    "tknr": "1000",
                    "saksblokk": "A",
                    "saksnr": "04"
                },
                "vedtaksResult": "IM",
                "vedtaksDate": "2021-03-23",
                "queryTimeElapsedMs": 1.480892
            }
            """.trimIndent(),
        )

        assertEquals("c8a92a89-dedd-42b2-a977-1447bcc2a121".toUUID(), result.request.id)
        assertEquals("12345678910", result.request.fnr)
        assertEquals("1000", result.request.trygdekontorNr)
        assertEquals("A", result.request.saksblokk)
        assertEquals("04", result.request.saksnr)
        assertEquals("IM", result.vedtaksresultat)
        assertEquals(LocalDate.of(2021, 3, 23), result.vedtaksdato)
        assertEquals(1.480892, result.queryTimeElapsedMs)
    }

    @Test
    fun `Marshal LocalDate with Jackson`() {
        val expectedDate = LocalDate.now()
        val rawJson = jsonMapper.writeValueAsString(
            VedtaksresultatMessage(
                søknadId = UUID.randomUUID(),
                vedtaksresultat = "I",
                vedtaksdato = expectedDate,
                fnrBruker = "10127622634",
                trygdekontorNr = "",
                søknadstype = "",
            ),
        )

        val contains = expectedDate.format(DateTimeFormatter.ISO_DATE)

        assertTrue(rawJson.contains(contains))
    }

    @Test
    fun `Test delaying results based on vedtaksDato`() {
        val now = LocalDateTime.of(2021, 11, 1, 6, 5, 32)

        val results = listOf(
            InfotrygdClient.Response(
                InfotrygdClient.Request(UUID.randomUUID(), "", "", "", ""),
                "I",
                LocalDate.of(2021, 10, 31),
                "",
                "",
                1.0,
            ),
            InfotrygdClient.Response(
                InfotrygdClient.Request(UUID.randomUUID(), "", "", "", ""),
                "A",
                LocalDate.of(2021, 11, 1),
                "",
                "",
                1.0,
            ),
            InfotrygdClient.Response(
                InfotrygdClient.Request(UUID.randomUUID(), "", "", "", ""),
                "DI",
                LocalDate.of(2021, 11, 2),
                "",
                "",
                1.0,
            ),
        )

        for (result in results) {
            val waitUntil = result.vedtaksdato!!.plusDays(1).atTime(6, 0, 0)
            if (now.isBefore(waitUntil)) {
                log.debug { "Decision has been made but, we will wait until after 06:00 the next day before passing it on to the rapid, vedtaksdato: ${result.vedtaksdato}, waitUntil: $waitUntil, now: $now" }
                continue
            }
            log.info { "Decision made $waitUntil < $now" }
        }
    }
}

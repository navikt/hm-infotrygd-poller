package no.nav.hjelpemidler.infotrygd.poller.task

import com.github.kagkarlsson.scheduler.task.CompletionHandler
import com.github.kagkarlsson.scheduler.task.ExecutionContext
import com.github.navikt.tbd_libs.rapids_and_rivers_api.FailedMessage
import com.github.navikt.tbd_libs.rapids_and_rivers_api.MessageContext
import com.github.navikt.tbd_libs.rapids_and_rivers_api.OutgoingMessage
import com.github.navikt.tbd_libs.rapids_and_rivers_api.SentMessage
import io.kotest.matchers.collections.exist
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.should
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNot
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import no.nav.hjelpemidler.database.Row
import no.nav.hjelpemidler.database.TransactionContext
import no.nav.hjelpemidler.infotrygd.poller.client.InfotrygdClient
import no.nav.hjelpemidler.infotrygd.poller.db.Poll
import no.nav.hjelpemidler.infotrygd.poller.db.PollListStore
import no.nav.hjelpemidler.infotrygd.poller.db.TestDatabase
import no.nav.hjelpemidler.infotrygd.poller.db.toPoll
import no.nav.hjelpemidler.infotrygd.poller.metrics.Metrics
import no.nav.hjelpemidler.text.toUUID
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID

class PollingTaskTest {
    private val pollListStore = PollListStore()
    private val infotrygdClient = mockk<InfotrygdClient>()
    private val messageContext = mockk<MessageContext>()
    private val metrics = mockk<Metrics>(relaxed = true)

    private val executionContext = mockk<ExecutionContext>(relaxed = true)

    private val task = pollingTask(
        transaction = TestDatabase,
        pollListStore = pollListStore,
        infotrygdClient = infotrygdClient,
        messageContext = messageContext,
        metrics = metrics,
    )

    @BeforeEach
    fun setUp() = runTest {
        TestDatabase { deleteAllPolls() }
    }

    private fun runTask(): CompletionHandler<Void> {
        val taskInstance = task.instance("PollingTaskTest")
        return task.execute(taskInstance, executionContext)
    }

    @Test
    fun `Vedtaksresultat mottatt for søknad`() = runTest {
        val poll = TestDatabase { addPoll() }

        var allPolls = TestDatabase { getAllPolls() }
        allPolls should exist { it.søknadId == poll.søknadId }

        infotrygdClient.answerForPoll(poll, "IM", LocalDate.now().minusDays(2))
        messageContext.answer(sent = setOf(poll.søknadId))

        runTask()

        verify(exactly = 1) { messageContext.publish(any<List<OutgoingMessage>>()) }

        allPolls = TestDatabase { getAllPolls() }
        allPolls shouldNot exist { it.søknadId == poll.søknadId }
    }

    @Test
    fun `Søknad beholdes når svaret inneholder feil`() = runTest {
        // Resultat og dato er gyldige, slik at det kun er feilen som hindrer publisering
        val poll = TestDatabase { addPoll() }
        infotrygdClient.answerForPoll(
            poll,
            vedtaksresultat = "IM",
            vedtaksdato = LocalDate.now().minusDays(2),
            error = "Ukjent feil",
        )

        runTask()

        poll.shouldRemainWithoutPublishing()
    }

    @Test
    fun `Søknad beholdes når vedtaksresultat mangler`() = runTest {
        val poll = TestDatabase { addPoll() }
        infotrygdClient.answerForPoll(poll, vedtaksresultat = null, vedtaksdato = LocalDate.now().minusDays(2))

        runTask()

        poll.shouldRemainWithoutPublishing()
    }

    @Test
    fun `Søknad beholdes når vedtaksresultat er tomt`() = runTest {
        val poll = TestDatabase { addPoll() }
        infotrygdClient.answerForPoll(poll, vedtaksresultat = "", vedtaksdato = LocalDate.now().minusDays(2))

        runTask()

        poll.shouldRemainWithoutPublishing()
    }

    @Test
    fun `Søknad beholdes når vedtaksdato mangler`() = runTest {
        val poll = TestDatabase { addPoll() }
        infotrygdClient.answerForPoll(poll, vedtaksresultat = "IM", vedtaksdato = null)

        runTask()

        poll.shouldRemainWithoutPublishing()
    }

    @Test
    fun `Søknad beholdes når vedtaket ble fattet i dag`() = runTest {
        val poll = TestDatabase { addPoll() }
        infotrygdClient.answerForPoll(poll, vedtaksresultat = "IM", vedtaksdato = LocalDate.now())

        runTask()

        poll.shouldRemainWithoutPublishing()
    }

    @Test
    fun `Søknad beholdes når publisering feiler`() = runTest {
        val poll = TestDatabase { addPoll() }
        infotrygdClient.answerForPoll(poll, vedtaksresultat = "IM", vedtaksdato = LocalDate.now().minusDays(2))
        messageContext.answer(sent = emptySet(), failed = setOf(poll.søknadId))

        runTask()

        poll.shouldRemainAfterPolling()
    }

    @Test
    fun `Vedtaksresultat publiseres tidligst klokken 06 dagen etter vedtaksdato`() {
        val vedtaksdato = LocalDate.of(2025, 1, 31)
        val klokken06 = LocalDateTime.of(2025, 2, 1, 6, 0)
        val response = InfotrygdClient.Response(
            request = InfotrygdClient.Request(
                id = UUID.randomUUID(),
                fnr = "00000000000",
                trygdekontorNr = "1234",
                saksblokk = "A",
                saksnr = "01",
            ),
            vedtaksresultat = "IM",
            vedtaksdato = vedtaksdato,
        )

        response.toVedtaksresultatMessage(klokken06.minusNanos(1)).shouldBeNull()

        val message = response.toVedtaksresultatMessage(klokken06).shouldNotBeNull()
        message.søknadId shouldBe response.søknadId
        message.vedtaksresultat shouldBe "IM"
        message.vedtaksdato shouldBe vedtaksdato
        message.søknadstype shouldBe ""
    }

    private suspend fun Poll.shouldRemainWithoutPublishing() {
        shouldRemainAfterPolling()
        verify(exactly = 0) { messageContext.publish(any<List<OutgoingMessage>>()) }
    }
}

/**
 * Sjekker også antall pollinger, slik at testen feiler hvis søknaden aldri var med i batchen.
 */
private suspend fun Poll.shouldRemainAfterPolling() {
    val remaining = TestDatabase { getAllPolls() }.single { it.søknadId == søknadId }
    remaining.numberOfPollings shouldBe numberOfPollings + 1
}

private fun InfotrygdClient.answerForPoll(
    poll: Poll,
    vedtaksresultat: String? = null,
    vedtaksdato: LocalDate? = null,
    error: String? = null,
) {
    coEvery {
        batchQueryVedtakResultat(listOf(InfotrygdClient.Request(poll)))
    } answers {
        firstArg<List<InfotrygdClient.Request>>().map {
            InfotrygdClient.Response(
                request = it,
                vedtaksresultat = vedtaksresultat,
                vedtaksdato = vedtaksdato,
                error = error,
            )
        }
    }
}

private val testError = IllegalStateException("testError")
private fun MessageContext.answer(sent: Set<UUID>, failed: Set<UUID> = emptySet()) {
    coEvery {
        publish(any<List<OutgoingMessage>>())
    } answers {
        val responses = firstArg<List<OutgoingMessage>>().mapIndexedNotNull { index, message ->
            val søknadId = message.key?.toUUID()
            when (søknadId) {
                in sent -> SentMessage(index, message, 0, 0)
                in failed -> FailedMessage(index, message, testError)
                else -> null
            }
        }
        responses.filterIsInstance<SentMessage>() to responses.filterIsInstance<FailedMessage>()
    }
}

context(tx: TransactionContext)
private fun addPoll(created: LocalDateTime = LocalDateTime.now().minusDays(5)): Poll = tx.single(
    sql = """
        INSERT INTO v1_poll_list
        VALUES (gen_random_uuid(), '00000000000', '1234', 'A', '01', 0, :created, NULL)
        RETURNING *
    """.trimIndent(),
    queryParameters = mapOf(
        "created" to created,
    ),
    mapper = Row::toPoll,
)

context(tx: TransactionContext)
private fun getAllPolls(): List<Poll> = tx.list(sql = "SELECT * FROM v1_poll_list", mapper = Row::toPoll)

context(tx: TransactionContext)
private fun deleteAllPolls() {
    tx.execute(sql = "DELETE FROM v1_poll_list WHERE TRUE")
}

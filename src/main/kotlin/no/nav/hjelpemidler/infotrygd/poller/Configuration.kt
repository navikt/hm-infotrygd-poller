package no.nav.hjelpemidler.infotrygd.poller

import no.nav.hjelpemidler.configuration.EnvironmentVariable

object Configuration {
    val INFOTRYGD_PROXY_BASE_URL by EnvironmentVariable
    val INFOTRYGD_PROXY_TARGET by EnvironmentVariable

    val SOKNADSBEHANDLING_BASE_URL by EnvironmentVariable
    val SOKNADSBEHANDLING_TARGET by EnvironmentVariable
}

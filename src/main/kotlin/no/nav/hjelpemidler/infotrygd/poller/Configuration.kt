package no.nav.hjelpemidler.infotrygd.poller

import no.nav.hjelpemidler.configuration.EnvironmentVariable

object Configuration {
    val INFOTRYGD_PROXY_BASE_URL by EnvironmentVariable.Companion
    val INFOTRYGD_PROXY_TARGET by EnvironmentVariable.Companion

    val SOKNADSBEHANDLING_BASE_URL by EnvironmentVariable.Companion
    val SOKNADSBEHANDLING_TARGET by EnvironmentVariable.Companion
}

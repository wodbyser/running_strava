package com.running.config

import com.fasterxml.jackson.databind.ObjectMapper
import com.running.weather.OpenMeteoClient
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.http.HttpClient

/**
 * Dedicated HTTP client for Open-Meteo with connect and read timeouts. It is built here instead of reusing the
 * shared Strava [RestClient], so a slow weather service can never hold a sync request indefinitely and the Strava
 * client keeps its existing behaviour.
 */
@Configuration
class WeatherConfig {

    @Bean
    @ConditionalOnProperty(prefix = "weather", name = ["enabled"], havingValue = "true", matchIfMissing = true)
    fun openMeteoWeatherProvider(
        builder: RestClient.Builder,
        properties: WeatherProperties,
        mapper: ObjectMapper,
    ): OpenMeteoClient = OpenMeteoClient(
        builder.clone().requestFactory(weatherRequestFactory(properties)).build(),
        mapper,
    )

    internal fun weatherRequestFactory(properties: WeatherProperties): JdkClientHttpRequestFactory {
        val http = HttpClient.newBuilder().connectTimeout(properties.timeout).build()
        return JdkClientHttpRequestFactory(http).apply { setReadTimeout(properties.timeout) }
    }
}

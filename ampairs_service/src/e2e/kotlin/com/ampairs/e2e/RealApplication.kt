package com.ampairs.e2e

import com.ampairs.AmpairsApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import tools.jackson.databind.JsonNode

/**
 * What a shop owner must be able to rely on, checked over HTTP against the real application and a
 * PostgreSQL built by the real migrations.
 *
 * The scenarios state requirements. If one fails, the change is wrong, not the scenario: only the
 * repository owner changes an existing one. See `docs/guides/end-to-end-scenarios.md`.
 */
@SpringBootTest(
    classes = [AmpairsApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    // The only differences from a development server: no reCAPTCHA (a browser is needed) and no request limits.
    properties = ["google.recaptcha.enabled=false", "application.security.rate-limiting.enabled=false"],
)
abstract class RealApplication {

    @LocalServerPort
    private var port = 0
    protected val baseUrl get() = "http://localhost:$port/api"

    protected fun assertAmount(expected: Double, actual: JsonNode) = assertAmount(expected, actual.asDouble())
    protected fun assertAmount(expected: Double, actual: Double) = assertEquals(expected, actual, 0.001)

    companion object {
        // Never closed: Testcontainers removes it when the JVM exits.
        private val database = PostgreSQLContainer(DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"))
            .apply { start() }

        @JvmStatic
        @DynamicPropertySource
        fun useThrowawayDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", database::getJdbcUrl)
            registry.add("spring.datasource.username", database::getUsername)
            registry.add("spring.datasource.password", database::getPassword)
        }
    }
}

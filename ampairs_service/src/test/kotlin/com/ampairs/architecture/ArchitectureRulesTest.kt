package com.ampairs.architecture

import com.ampairs.core.domain.dto.ApiResponse
import com.ampairs.core.domain.dto.PageResponse
import com.tngtech.archunit.base.DescribedPredicate.describe
import com.tngtech.archunit.core.domain.JavaClass
import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.domain.JavaMethod
import com.tngtech.archunit.core.domain.JavaModifier
import com.tngtech.archunit.core.domain.JavaParameterizedType
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.ArchCondition
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.ConditionEvents
import com.tngtech.archunit.lang.SimpleConditionEvent
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import com.tngtech.archunit.library.freeze.FreezingArchRule.freeze
import org.junit.jupiter.api.Test
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.annotation.ValueConstants

/**
 * Executable form of the rules in `.claude/rules/` and `docs/guides/offline-sync-contract.md`.
 *
 * Every rule is frozen: violations that existed when it was introduced are listed in
 * `src/test/resources/archunit/` and tolerated; any new one fails the build. The lists only shrink.
 * See `docs/guides/architecture-rules.md`.
 */
class ArchitectureRulesTest {

    @Test
    fun `timestamps use Instant, never LocalDateTime`() = check(
        classes().should(notUseLocalDateTime)
            .`as`("01-timestamps: no class uses LocalDateTime")
    )

    @Test
    fun `controllers never accept or return JPA entities`() = check(
        methods().that(areEndpoints).should(notExposeEntities)
            .`as`("02-dto-isolation: controllers do not accept or return JPA entities")
    )

    @Test
    fun `endpoints return ApiResponse`() = check(
        methods().that(areEndpoints).should(returnApiResponse)
            .`as`("04-api-response: endpoints return ApiResponse, except file downloads")
    )

    @Test
    fun `services never set the tenant`() = check(
        noClasses().that().resideInAPackage("..service..")
            .should().callMethodWhere(
                describe("set the current tenant") { call ->
                    call.targetOwner.name == "com.ampairs.core.multitenancy.TenantContextHolder" &&
                        call.target.name == "setCurrentTenant"
                }
            )
            .`as`("05-multi-tenancy: services do not set the tenant")
    )

    @Test
    fun `repositories are only used inside their own module`() = check(
        classes().should(notUseAnotherModulesRepository)
            .`as`("06-data-access: repositories are only used inside their own module")
    )

    @Test
    fun `entities extend a shared base domain`() = check(
        classes().that().areAnnotatedWith("jakarta.persistence.Entity")
            .should().beAssignableTo("com.ampairs.core.domain.model.BaseDomain")
            .`as`("08-module-boundaries: entities extend BaseDomain or OwnableBaseDomain")
    )

    @Test
    fun `sync endpoints follow the offline-sync contract`() = check(
        methods().that(areSyncEndpoints).should(followSyncContract)
            .`as`("offline-sync-contract: GET and POST sync endpoints have the canonical shape")
    )

    private fun check(rule: ArchRule) = freeze(rule).check(production)

    private companion object {
        val production: JavaClasses = ClassFileImporter()
            .withImportOption(ImportOption.DoNotIncludeTests())
            .importPackages("com.ampairs")

        val SYNC_PARAMS = listOf("last_sync", "page", "size", "sort_by", "sort_dir")

        /** Packages owned by a Gradle module of a different name. */
        val PACKAGE_OWNER = mapOf("inventory" to "product", "account" to "ampairs_service", "config" to "ampairs_service")

        fun moduleOf(type: JavaClass): String? {
            val pkg = type.packageName.removePrefix("com.ampairs").removePrefix(".").substringBefore('.')
            if (!type.packageName.startsWith("com.ampairs")) return null
            return PACKAGE_OWNER[pkg] ?: pkg.ifEmpty { "ampairs_service" }
        }

        fun isEntity(type: JavaClass) = type.isAnnotatedWith("jakarta.persistence.Entity")

        /** Merged mapping, so `@GetMapping` and friends resolve to method + paths. */
        fun mappingOf(method: JavaMethod): RequestMapping? =
            if (!method.owner.isAnnotatedWith(RestController::class.java)) null
            else AnnotatedElementUtils.findMergedAnnotation(method.reflect(), RequestMapping::class.java)

        val areEndpoints = describe<JavaMethod>("are endpoints") {
            JavaModifier.SYNTHETIC !in it.modifiers && mappingOf(it) != null
        }

        val areSyncEndpoints = describe<JavaMethod>("are sync endpoints") {
            mappingOf(it)?.path?.any { path -> path == "sync" || path.endsWith("/sync") } == true
        }

        fun condition(description: String, problems: (JavaMethod) -> List<String>) =
            object : ArchCondition<JavaMethod>(description) {
                override fun check(method: JavaMethod, events: ConditionEvents) = problems(method).forEach {
                    events.add(SimpleConditionEvent.violated(method, "${method.fullName} $it"))
                }
            }

        val notExposeEntities = condition("not expose JPA entities") { method ->
            val exposed = method.returnType.allInvolvedRawTypes + method.parameterTypes.flatMap { it.allInvolvedRawTypes }
            // @RequestAttribute values are set by our own interceptors, not read from the request.
            val attributes = method.parameters
                .filter { it.isAnnotatedWith("org.springframework.web.bind.annotation.RequestAttribute") }
                .map { it.rawType }
            exposed.filter(::isEntity).distinct().filterNot { it in attributes }.map { "exposes entity ${it.name}" }
        }

        val returnApiResponse = condition("return ApiResponse unless they stream a file") { method ->
            val types = method.returnType.allInvolvedRawTypes
            val isDownload = types.any {
                it.isAssignableTo("org.springframework.core.io.Resource") ||
                    it.name == "byte" || // ArchUnit reports ByteArray as its component type
                    it.isAssignableTo("org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody")
            }
            if (isDownload || method.rawReturnType.isEquivalentTo(ApiResponse::class.java)) emptyList()
            else listOf("returns ${method.rawReturnType.simpleName} instead of ApiResponse")
        }

        /** One violation per class: per-instruction ones would change with every Kotlin compiler upgrade. */
        val notUseLocalDateTime = object : ArchCondition<JavaClass>("not use LocalDateTime") {
            override fun check(type: JavaClass, events: ConditionEvents) {
                if (type.directDependenciesFromSelf.any { it.targetClass.name == "java.time.LocalDateTime" }) {
                    events.add(SimpleConditionEvent.violated(type, "${type.name} uses LocalDateTime"))
                }
            }
        }

        val notUseAnotherModulesRepository = object : ArchCondition<JavaClass>("not use another module's repository") {
            override fun check(type: JavaClass, events: ConditionEvents) {
                type.directDependenciesFromSelf.map { it.targetClass }
                    .filter { ".repository" in it.packageName && moduleOf(it) != null && moduleOf(it) != moduleOf(type) }
                    .map { it.name }.distinct().sorted()
                    .forEach { events.add(SimpleConditionEvent.violated(type, "${type.name} uses $it")) }
            }
        }

        val followSyncContract = condition("follow the sync contract") { method ->
            when (val verb = mappingOf(method)!!.method.singleOrNull()) {
                RequestMethod.GET -> pullProblems(method)
                RequestMethod.POST -> pushProblems(method)
                else -> listOf("maps /sync to $verb; only GET and POST are allowed")
            }
        }

        fun pullProblems(method: JavaMethod): List<String> = buildList {
            val params = method.reflect().parameters.mapNotNull { it.getAnnotation(RequestParam::class.java) }
            val names = params.map { it.name.ifEmpty { it.value } }
            if (names.sorted() != SYNC_PARAMS.sorted()) add("must take exactly the query params $SYNC_PARAMS")
            if (params.any { it.required && it.defaultValue == NO_DEFAULT }) add("must not have mandatory query params")
            if (!wraps(method, PageResponse::class.java)) add("must return ApiResponse<PageResponse<T>>")
        }

        fun pushProblems(method: JavaMethod): List<String> = buildList {
            val body = method.parameters.singleOrNull { it.isAnnotatedWith(RequestBody::class.java) }
            if (body == null || !body.rawType.isEquivalentTo(List::class.java)) add("must take a List request body")
            if (!wraps(method, List::class.java)) add("must return ApiResponse<List<T>>")
        }

        const val NO_DEFAULT = ValueConstants.DEFAULT_NONE

        fun wraps(method: JavaMethod, inner: Class<*>): Boolean {
            val type = method.returnType as? JavaParameterizedType ?: return false
            return method.rawReturnType.isEquivalentTo(ApiResponse::class.java) &&
                type.actualTypeArguments.single().toErasure().isEquivalentTo(inner)
        }
    }
}

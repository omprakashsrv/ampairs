package com.ampairs.contract

import com.ampairs.core.domain.dto.ApiResponse
import com.ampairs.core.domain.dto.PageResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.type.filter.AnnotationTypeFilter
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JavaType
import tools.jackson.databind.introspect.BeanPropertyDefinition
import tools.jackson.databind.json.JsonMapper
import java.io.File
import java.lang.reflect.Method
import java.math.BigDecimal
import java.math.BigInteger
import java.time.temporal.Temporal
import java.util.TreeMap
import kotlin.reflect.KParameter
import kotlin.reflect.full.memberProperties
import kotlin.reflect.full.primaryConstructor
import kotlin.reflect.jvm.isAccessible

/**
 * Keeps `src/test/resources/contracts/sync.json` equal to the JSON the `/sync` endpoints really read
 * and write. The mobile app tests its models against that file, so a change here is a change to what
 * installed apps receive. See `docs/guides/sync-contract-test.md`.
 */
class SyncContractTest {

    @Test
    fun `the recorded sync contract is up to date`() {
        val actual = ApplicationContextRunner()
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration::class.java))
            .let { runner ->
                var json = ""
                runner.run { json = SyncContract(it.getBean(JsonMapper::class.java)).render() }
                json
            }
        val file = File("src/test/resources/contracts/sync.json")
        if (System.getProperty("updateSyncContract") != null) {
            file.parentFile.mkdirs()
            file.writeText(actual)
        }
        assertEquals(
            file.takeIf { it.exists() }?.readText(), actual,
            "The JSON of a /sync endpoint changed. If intended, check docs/guides/sync-contract-test.md for what installed " +
                "apps tolerate, then run: ./gradlew :ampairs_service:test -PupdateSyncContract",
        )
    }
}

/**
 * Describes every `/sync` endpoint with the application's own [mapper], so naming strategy and Jackson
 * annotations count.
 *
 * Types: `string`, `integer`, `number`, `boolean`, `any`, `{T}` (map), `[T]` (list), `enum(A|B)` or the
 * name of an entry in `types`; a trailing `?` means null is possible. A request field is either
 * `<type> required` or `<type> = <what the server assumes when it is missing>`.
 */
private class SyncContract(private val mapper: JsonMapper) {
    private val types = TreeMap<String, Map<String, String>>()
    private val names = mutableMapOf<String, Class<*>>()

    fun render(): String {
        val endpoints = TreeMap<String, Any>()
        controllers().forEach { controller ->
            val bases = mapping(controller)?.path?.toList().orEmpty().ifEmpty { listOf("") }
            controller.declaredMethods.filterNot { it.isSynthetic }.forEach { method ->
                val mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping::class.java)
                for (path in mapping?.path.orEmpty().filter { it == "sync" || it.endsWith("/sync") }) for (base in bases) {
                    endpoints["${mapping!!.method.single()} $base/${path.trimStart('/')}"] = describe(method)
                }
            }
        }
        check(endpoints.isNotEmpty()) { "No sync endpoints found" }
        return mapper.writerWithDefaultPrettyPrinter()
            .writeValueAsString(linkedMapOf("endpoints" to endpoints, "types" to types)) + "\n"
    }

    private fun controllers() = ClassPathScanningCandidateComponentProvider(false)
        .apply { addIncludeFilter(AnnotationTypeFilter(RestController::class.java)) }
        .findCandidateComponents("com.ampairs").map { Class.forName(it.beanClassName) }

    private fun mapping(type: Class<*>) = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping::class.java)

    private fun describe(method: Method): Map<String, String> = buildMap {
        method.parameters.singleOrNull { it.isAnnotationPresent(RequestBody::class.java) }?.let {
            put("request", nameOf(mapper.constructType(it.parameterizedType), request = true))
        }
        var response = mapper.constructType(method.genericReturnType)
        while (response.rawClass == ApiResponse::class.java || response.rawClass == PageResponse::class.java) {
            response = response.containedType(0)
        }
        put("response", nameOf(response, request = false))
    }

    private fun nameOf(type: JavaType, request: Boolean): String {
        val raw = type.rawClass
        return when {
            type.isMapLikeType -> "{${nameOf(type.contentType, request)}}"
            raw == ByteArray::class.java -> "string"
            type.isContainerType -> "[${nameOf(type.contentType, request)}]"
            raw.isEnum -> raw.enumConstants.joinToString("|", "enum(", ")") { mapper.valueToTree<tools.jackson.databind.JsonNode>(it).asString() }
            CharSequence::class.java.isAssignableFrom(raw) || Temporal::class.java.isAssignableFrom(raw) -> "string"
            raw in INTEGERS -> "integer"
            raw in NUMBERS -> "number"
            raw in BOOLEANS -> "boolean"
            raw.name.startsWith("com.ampairs.") -> objectName(type, request)
            else -> "any"
        }
    }

    private fun objectName(type: JavaType, request: Boolean): String {
        val module = type.rawClass.name.removePrefix("com.ampairs.").substringBefore('.')
        val name = "$module.${type.rawClass.simpleName}" + if (request) " (in)" else " (out)"
        check(names.getOrPut(name) { type.rawClass } == type.rawClass) { "Two sync types are called $name" }
        if (name !in types) {
            types[name] = emptyMap() // stops recursion
            types[name] = if (request) requestFields(type) else responseFields(type)
        }
        return name
    }

    private fun responseFields(type: JavaType): Map<String, String> {
        val config = mapper.serializationConfig()
        val introspector = config.classIntrospectorInstance()
        val bean = introspector.introspectForSerialization(type, introspector.introspectClassAnnotations(type))
        return TreeMap(bean.findProperties().filter { it.couldSerialize() }.associate { property ->
            property.name to nameOf(property.accessor.type, false) + if (isNullable(type.rawClass, property)) "?" else ""
        })
    }

    private fun requestFields(type: JavaType): Map<String, String> {
        val config = mapper.deserializationConfig()
        val introspector = config.classIntrospectorInstance()
        val bean = introspector.introspectForDeserialization(type, introspector.introspectClassAnnotations(type))
        val constructor = type.rawClass.kotlin.primaryConstructor?.also { it.isAccessible = true }
        val defaults = constructor?.let(::defaultsOf)
        return TreeMap(bean.findProperties().filter { it.couldDeserialize() }.associate { property ->
            val parameter = constructor?.parameters?.find { it.name == property.internalName }
            val typeName = nameOf(property.primaryType, true) + if (isNullable(type.rawClass, property)) "?" else ""
            property.name to when {
                parameter != null && !parameter.isOptional && !parameter.type.isMarkedNullable ->
                    "$typeName required"
                else -> "$typeName = ${mapper.writeValueAsString(defaults?.get(property.internalName))}"
            }
        })
    }

    private fun isNullable(owner: Class<*>, property: BeanPropertyDefinition): Boolean =
        owner.kotlin.memberProperties.find { it.name == property.internalName }?.returnType?.isMarkedNullable ?: true

    /** The field values of an instance created from its required parameters only. */
    private fun defaultsOf(constructor: kotlin.reflect.KFunction<Any>): Map<String, Any?> {
        val arguments = constructor.parameters.filterNot { it.isOptional }.associateWith(::placeholder)
        val instance = constructor.callBy(arguments)
        return instance::class.memberProperties.associate { property ->
            property.isAccessible = true
            property.name to property.getter.call(instance)
        }
    }

    private fun placeholder(parameter: KParameter): Any? {
        if (parameter.type.isMarkedNullable) return null
        val type = parameter.type.classifier as kotlin.reflect.KClass<*>
        return when {
            type == String::class -> ""
            type == Boolean::class -> false
            type == Int::class -> 0
            type == Long::class -> 0L
            type == Double::class -> 0.0
            type == BigDecimal::class -> BigDecimal.ZERO
            type == java.time.Instant::class -> java.time.Instant.EPOCH
            type == List::class -> emptyList<Any>()
            type == Map::class -> emptyMap<Any, Any>()
            type.java.isEnum -> type.java.enumConstants.first()
            else -> type.primaryConstructor!!.let { it.callBy(it.parameters.filterNot(KParameter::isOptional).associateWith(::placeholder)) }
        }
    }

    private companion object {
        val INTEGERS = setOf(
            Int::class.javaPrimitiveType, Int::class.javaObjectType, Long::class.javaPrimitiveType, Long::class.javaObjectType,
            Short::class.javaPrimitiveType, Short::class.javaObjectType, BigInteger::class.java,
        )
        val NUMBERS = setOf(
            Double::class.javaPrimitiveType, Double::class.javaObjectType, Float::class.javaPrimitiveType, Float::class.javaObjectType,
            BigDecimal::class.java,
        )
        val BOOLEANS = setOf(Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType)
    }
}

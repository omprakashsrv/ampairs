package com.ampairs.e2e

import org.junit.jupiter.api.Assertions.assertTrue
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

typealias Json = Map<String, Any?>

private val mapper: JsonMapper = JsonMapper.builder().build()
private val counter = AtomicLong(System.currentTimeMillis())

fun uid(prefix: String) = "$prefix${counter.incrementAndGet()}"

class Answer(val status: Int, val body: JsonNode) {
    val data: JsonNode get() = body.path("data")
}

/** One signed-in device talking to the server over HTTP, exactly like the mobile app. */
class Device(private val baseUrl: String, private val deviceId: String, private val token: String?, val workspace: String?) {

    fun request(method: String, path: String, body: Any? = null): Answer {
        val request = HttpRequest.newBuilder(URI("$baseUrl$path"))
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(it)) } ?: HttpRequest.BodyPublishers.noBody())
            .header("Content-Type", "application/json")
            .header("X-Platform", "Android")
            .header("X-Device-ID", deviceId)
        token?.let { request.header("Authorization", "Bearer $it") }
        workspace?.let { request.header("X-Workspace-ID", it) }
        val response = client.send(request.build(), BodyHandlers.ofString())
        return Answer(response.statusCode(), mapper.readTree(response.body().ifBlank { "{}" }))
    }

    private fun ok(method: String, path: String, body: Any? = null): JsonNode {
        val answer = request(method, path, body)
        assertTrue(answer.status in 200..299) { "${answer.status} " + "$method $path: ${answer.body}" }
        return answer.data
    }

    fun get(path: String) = ok("GET", path)
    fun post(path: String, body: Any? = null) = ok("POST", path, body)

    /** Sends rows the way a push does and returns what the server stored. */
    fun push(resource: String, vararg rows: Json): List<JsonNode> = post("$resource/sync", rows.toList()).toList()

    /** Reads the whole feed page by page, optionally only what changed since [since]. */
    fun pull(resource: String, since: String? = null, size: Int = 100): List<JsonNode> = buildList {
        val cursor = since?.let { "&last_sync=" + URLEncoder.encode(it, Charsets.UTF_8) }.orEmpty()
        var page = 0
        do {
            val answer = get("$resource/sync?page=$page&size=$size&sort_by=updatedAt&sort_dir=ASC$cursor")
            addAll(answer.path("content"))
            page++
        } while (answer.path("has_next").asBoolean())
    }

    companion object {
        private val client: HttpClient = HttpClient.newHttpClient()

        fun signIn(baseUrl: String, phone: String, deviceId: String, workspace: String? = null): Device {
            val anonymous = Device(baseUrl, deviceId, token = null, workspace = null)
            val session = anonymous.post(
                "/auth/v1/init",
                mapOf("country_code" to 91, "phone" to phone, "device_id" to deviceId, "device_type" to "Mobile", "platform" to "Android"),
            )
            val tokens = anonymous.post(
                "/auth/v1/verify",
                mapOf("session_id" to session["session_id"].asString(), "otp" to "123456", "auth_mode" to "OTP", "device_id" to deviceId),
            )
            return Device(baseUrl, deviceId, tokens["access_token"].asString(), workspace)
        }
    }
}

/** A new owner with a new workspace that holds one customer and one product. */
class Shop(private val baseUrl: String) {
    private val phone = (9_000_000_000 + counter.incrementAndGet() % 999_999_999).toString()
    val phoneDevice: Device
    val customer = uid("CUS")
    private val product = uid("PRD")

    init {
        val owner = Device.signIn(baseUrl, phone, "phone-$phone")
        val workspace = owner.post("/workspace/v1/workspaces", mapOf("name" to "Asha Traders", "slug" to "asha-$phone"))
        phoneDevice = Device.signIn(baseUrl, phone, "phone-$phone", workspace["id"].asString())
        phoneDevice.push("/customer/v1/customers", mapOf("uid" to customer, "name" to "Ravi Stores", "phone" to "9876543210", "country_code" to 91))
        phoneDevice.push("/product/v1/products", mapOf("id" to product, "name" to "Rice 5kg", "code" to "R5", "mrp" to 500.0, "tax_code" to "1006", "active" to true))
    }

    /** The same owner on another device. */
    fun secondDevice() = Device.signIn(baseUrl, phone, "tablet-$phone", phoneDevice.workspace)

    /** Two bags of rice at 500 plus 5% tax: 1050. */
    private fun line(id: String): Json = mapOf(
        "id" to id, "product_id" to product, "description" to "Rice 5kg", "quantity" to 2.0, "price" to 500.0,
        "product_price" to 500.0, "mrp" to 500.0, "base_price" to 1000.0, "total_tax" to 50.0, "total_cost" to 1050.0,
        "tax_code" to "1006", "item_no" to 1,
        "tax_infos" to listOf("CGST", "SGST").map {
            mapOf("id" to it, "name" to it, "percentage" to 2.5, "formatted_name" to "$it 2.5%", "tax_spec" to "INTRA", "value" to 25.0)
        },
    )

    private val totals: Json = mapOf(
        "customer_id" to customer, "customer_name" to "Ravi Stores", "base_price" to 1000.0, "total_tax" to 50.0,
        "total_cost" to 1050.0, "total_items" to 1, "total_quantity" to 2.0,
    )

    fun order(id: String = uid("ORD"), item: String = uid("OIT")): Json =
        totals + mapOf("id" to id, "status" to "CONFIRMED", "order_date" to "2026-04-01T10:00:00Z", "order_items" to listOf(line(item)))

    fun invoice(number: Int, id: String = uid("INV"), order: Json? = null, status: String = "NEW"): Json = totals + mapOf(
        "id" to id, "status" to status, "series" to "INV", "sequence_number" to number, "invoice_number" to "INV-$number",
        "order_ref_id" to order?.get("id"), "invoice_date" to "2026-04-01T11:00:00Z", "invoice_items" to listOf(line(uid("IIT"))),
    )

    /** What the app itself posts to the party ledger when it bills an invoice. */
    fun ledgerEntryFor(invoice: Json): Json = mapOf(
        "uid" to "LDG_${invoice["id"]}", "party_uid" to customer, "entry_type" to "SALES_INVOICE", "direction" to "DR",
        "amount" to invoice["total_cost"], "source_type" to "INVOICE", "source_uid" to invoice["id"],
        "entry_date" to invoice["invoice_date"], "voucher_no" to invoice["invoice_number"],
    )

    fun receipt(amount: Double, id: String = uid("PAY")): Json = mapOf(
        "uid" to id, "party_uid" to customer, "direction" to "RECEIVED", "total_amount" to amount, "payment_mode" to "CASH",
        "voucher_date" to Instant.parse("2026-04-02T10:00:00Z").toString(), "active" to true,
    )

    fun allocation(receipt: Json, invoice: Json, amount: Double): Json = mapOf(
        "uid" to uid("PAL"), "payment_voucher_uid" to receipt["uid"], "target_type" to "INVOICE", "target_uid" to invoice["id"],
        "amount" to amount, "active" to true,
    )
}

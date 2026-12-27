package com.ampairs.e2e

import com.ampairs.AmpairsApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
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
 * These scenarios state requirements. If one fails, the change is wrong, not the scenario: only the
 * repository owner changes an existing one. See `docs/guides/end-to-end-scenarios.md`.
 */
@SpringBootTest(
    classes = [AmpairsApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    // The only differences from a development server: no reCAPTCHA (a browser is needed) and no request limits.
    properties = ["google.recaptcha.enabled=false", "application.security.rate-limiting.enabled=false"],
)
class OrderToPaymentScenarios {

    @LocalServerPort
    private var port = 0
    private val baseUrl get() = "http://localhost:$port/api"

    @Test
    fun `an order is invoiced and partly paid, and the owner's other device sees all of it`() {
        val shop = Shop(baseUrl)
        val order = shop.order()
        val invoice = shop.sell(1, order)
        val receipt = shop.receipt(400.0)
        shop.phoneDevice.push(VOUCHERS, receipt)
        shop.phoneDevice.push(ALLOCATIONS, shop.allocation(receipt, invoice, 400.0))

        val tablet = shop.secondDevice()

        val seenOrder = tablet.pull(ORDERS).single()
        assertEquals("INVOICED", seenOrder["status"].asString())
        assertEquals(invoice["id"], seenOrder["invoice_ref_id"].asString())
        val seenInvoice = tablet.pull(INVOICES).single()
        assertEquals(order["id"], seenInvoice["order_ref_id"].asString())
        assertEquals("INV-1", seenInvoice["invoice_number"].asString())
        assertAmount(1050.0, seenInvoice["total_cost"])
        assertAmount(50.0, seenInvoice["total_tax"])
        val seenLine = seenInvoice["invoice_items"].single()
        assertAmount(2.0, seenLine["quantity"])
        assertEquals(listOf("CGST", "SGST"), seenLine["tax_infos"].toList().map { it["name"].asString() })
        assertEquals("CLEARED", tablet.pull(VOUCHERS).single()["clearance_status"].asString())
        assertAmount(0.0, tablet.pull(VOUCHERS).single()["unallocated_amount"])
        assertAmount(400.0, tablet.pull(ALLOCATIONS).single()["amount"])
        assertAmount(650.0, tablet.pull(CUSTOMERS).single()["outstanding_amount"])
        shop.assertOwes(650.0)
        val bill = shop.phoneDevice.get("/payment/v1/parties/${shop.customer}/open-bills").single()
        assertAmount(650.0, bill["outstanding"])
    }

    @Test
    fun `sending everything again after a lost response changes nothing`() {
        val shop = Shop(baseUrl)
        val order = shop.order()
        val invoice = shop.invoice(1, order = order)
        val receipt = shop.receipt(400.0)
        val allocation = shop.allocation(receipt, invoice, 400.0)

        repeat(3) {
            shop.phoneDevice.push(ORDERS, order)
            shop.phoneDevice.push(INVOICES, invoice)
            shop.phoneDevice.push(LEDGER, shop.ledgerEntryFor(invoice))
            shop.phoneDevice.push(VOUCHERS, receipt)
            shop.phoneDevice.push(ALLOCATIONS, allocation)
        }

        listOf(ORDERS to 1, INVOICES to 1, VOUCHERS to 1, ALLOCATIONS to 1, LEDGER to 2).forEach { (resource, rows) ->
            assertEquals(rows, shop.phoneDevice.pull(resource).size, resource)
        }
        assertEquals(1, shop.phoneDevice.pull(ORDERS).single()["order_items"].size())
        assertEquals(1, shop.phoneDevice.pull(INVOICES).single()["invoice_items"].size())
        shop.assertOwes(650.0)
    }

    @Test
    fun `a deleted payment is owed again and the deletion reaches other devices`() {
        val shop = Shop(baseUrl)
        val invoice = shop.sell(1)
        val receipt = shop.receipt(1050.0)
        shop.phoneDevice.push(VOUCHERS, receipt)
        shop.phoneDevice.push(ALLOCATIONS, shop.allocation(receipt, invoice, 1050.0))
        shop.assertOwes(0.0)
        val tablet = shop.secondDevice()
        val lastSync = tablet.pull(VOUCHERS).single()["updated_at"].asString()

        shop.phoneDevice.push(VOUCHERS, receipt + ("active" to false))

        shop.assertOwes(1050.0)
        assertEquals(false, tablet.pull(VOUCHERS, since = lastSync).single()["active"].asBoolean())
    }

    @Test
    fun `another shop can neither see nor change the documents`() {
        val shop = Shop(baseUrl)
        val invoice = shop.sell(1)
        val stranger = Shop(baseUrl)

        listOf(ORDERS, INVOICES, LEDGER, VOUCHERS).forEach {
            assertEquals(emptyList<JsonNode>(), stranger.phoneDevice.pull(it), it)
        }
        stranger.phoneDevice.request("POST", "$INVOICES/sync", listOf(invoice + ("total_cost" to 1.0)))
        assertAmount(1050.0, shop.phoneDevice.pull(INVOICES).single()["total_cost"])

        val intruder = Device.signIn(baseUrl, "9123456780", "intruder", shop.phoneDevice.workspace)
        assertEquals(403, intruder.request("GET", "$INVOICES/sync").status)
    }

    @Test
    fun `two devices cannot both use the same invoice number`() {
        val shop = Shop(baseUrl)
        val first = shop.sell(1)
        val second = shop.invoice(1)

        val stored = shop.secondDevice().push(INVOICES, second, shop.invoice(2))

        assertEquals(listOf("INV-2"), stored.map { it["invoice_number"].asString() })
        assertTrue(shop.phoneDevice.pull(INVOICES).none { it["id"].asString() == second["id"] })
        assertTrue(shop.phoneDevice.pull(INVOICES).any { it["id"].asString() == first["id"] })
    }

    @Test
    fun `the server invoices a saved order once, however often it is asked`() {
        val shop = Shop(baseUrl)
        shop.sell(1) // numbers the app gave out, such as INV-1 and ORD-0001, must not get in the way
        val order = shop.order()
        val saved = shop.phoneDevice.push(ORDERS, order).single()
        val request = order + ("order_number" to saved["order_number"].asString())

        val references = List(2) { shop.phoneDevice.post("$ORDERS/create-invoice", request)["invoice_ref_id"].asString() }

        val invoice = shop.phoneDevice.pull(INVOICES).single { it["order_ref_id"].asString() == order["id"] }
        assertEquals(listOf(invoice["id"].asString()), references.distinct())
        assertAmount(1050.0, invoice["total_cost"])
        assertEquals(1, invoice["invoice_items"].size())
        val invoicedOrder = shop.phoneDevice.pull(ORDERS).single { it["id"].asString() == order["id"] }
        assertEquals("INVOICED", invoicedOrder["status"].asString())
        assertEquals(1, invoicedOrder["order_items"].size())
    }

    @Test
    fun `every unpaid invoice is an open bill, however many there are`() {
        val shop = Shop(baseUrl)
        val invoices = (1..60).map { shop.invoice(it) }
        shop.phoneDevice.push(INVOICES, *invoices.toTypedArray())
        shop.phoneDevice.push(LEDGER, *invoices.map(shop::ledgerEntryFor).toTypedArray())
        shop.phoneDevice.push(INVOICES, shop.invoice(61, status = "DRAFT")) // not billed yet

        val bills = shop.phoneDevice.get("/payment/v1/parties/${shop.customer}/open-bills")

        assertEquals(60, bills.size())
        assertAmount(60 * 1050.0, bills.sumOf { it["outstanding"].asDouble() })
        shop.assertOwes(60 * 1050.0)
        assertEquals(61, shop.secondDevice().pull(INVOICES, size = 25).distinctBy { it["id"].asString() }.size)
    }

    /** Orders, invoices and bills like the app does, returning the invoice. */
    private fun Shop.sell(number: Int, order: Json = order()): Json {
        val numbered = order + ("order_number" to "ORD-000$number")
        phoneDevice.push(ORDERS, numbered)
        val invoice = invoice(number, order = order)
        phoneDevice.push(INVOICES, invoice)
        phoneDevice.push(ORDERS, numbered + mapOf("status" to "INVOICED", "invoice_ref_id" to invoice["id"]))
        phoneDevice.push(LEDGER, ledgerEntryFor(invoice))
        return invoice
    }

    /** The stored balance, the statement and a recomputation from scratch all agree on [amount]. */
    private fun Shop.assertOwes(amount: Double) {
        assertAmount(amount, phoneDevice.pull(BALANCES).single()["cached_closing_balance"])
        assertAmount(amount, phoneDevice.get("/payment/v1/parties/$customer/statement")["closing_balance"])
        val recomputed = phoneDevice.post("/payment/v1/parties/$customer/recompute-balance")
        assertAmount(amount, recomputed["recomputed"])
        assertTrue(recomputed["tie_out_ok"].asBoolean())
    }

    private fun assertAmount(expected: Double, actual: JsonNode) = assertAmount(expected, actual.asDouble())
    private fun assertAmount(expected: Double, actual: Double) = assertEquals(expected, actual, 0.001)

    private companion object {
        const val CUSTOMERS = "/customer/v1/customers"
        const val ORDERS = "/order/v1/orders"
        const val INVOICES = "/invoice/v1/invoices"
        const val VOUCHERS = "/payment/v1/vouchers"
        const val ALLOCATIONS = "/payment/v1/allocations"
        const val LEDGER = "/payment/v1/ledger-entries"
        const val BALANCES = "/payment/v1/party-balances"

        // Never closed: Testcontainers removes it when the JVM exits.
        val database = PostgreSQLContainer(DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"))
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
